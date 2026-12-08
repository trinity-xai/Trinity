package edu.jhuapl.trinity.data.graph.construction.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Run-scoped request lifecycle. All snapshots are immutable and published in state order. */
public final class SemanticExtractionProgress {
    private static final Logger LOG = LoggerFactory.getLogger(SemanticExtractionProgress.class);
    public enum State { QUEUED, STARTED, RESPONSE_RECEIVED, RETRY_PENDING, VALIDATED, FAILED, CANCELLED }
    public enum Status { NOT_STARTED, RUNNING, COMPLETED, FAILED, CANCELLED }
    public record Snapshot(String runId, String phase, Status status, int phaseNumber,
                           int phaseCount, int planned, int completed, int active, int queued,
                           int failed, int cancelled, List<String> activeWindows,
                           int networkCompleted, int totalValidated, int totalPlanned,
                           double overallProgress, boolean totalPlanFinal, int retryAttempts) {
        public Snapshot { activeWindows = List.copyOf(activeWindows); }
        public String message() {
            if ("Final graph build".equals(phase)) return (status == Status.COMPLETED ? "Extraction complete" : phase)
                + " | " + totalValidated + "/" + totalPlanned + " requests validated";
            String windows = String.join(", ", activeWindows.stream().limit(4).toList());
            if (activeWindows.size() > 4) windows += ", +" + (activeWindows.size() - 4);
            return phase + " (" + phaseNumber + "/" + phaseCount + ") - " + completed + "/" + planned + " complete | " + active
                + " active | " + queued + " queued"
                + (failed > 0 ? " | " + failed + " failed" : "")
                + (cancelled > 0 ? " | " + cancelled + " cancelled" : "")
                + (windows.isEmpty() ? "" : " (" + windows + ")")
                + (retryAttempts == 0 ? "" : " | JSON retries: " + retryAttempts);
        }
    }

    private final String runId = UUID.randomUUID().toString();
    private final Consumer<Snapshot> listener;
    private final int phaseCount;
    private int totalPlanned;
    private boolean totalPlanFinal;
    private final Map<String, State> states = new LinkedHashMap<>();
    private final Map<String, Long> starts = new LinkedHashMap<>();
    private String phase = "Preparing extraction";
    private Status status = Status.NOT_STARTED;
    private int phaseNumber, networkCompleted, totalValidated, retryAttempts;
    private long phaseStart;
    private boolean terminal;

    public SemanticExtractionProgress(int phaseCount, int totalPlanned, Consumer<Snapshot> listener) {
        this.phaseCount = phaseCount;
        this.totalPlanned = totalPlanned;
        this.listener = listener;
    }
    public synchronized String runId() { return runId; }
    /** Later review planning can determine the exact request count without changing phase weights. */
    public synchronized void setTotalPlanned(int count) {
        setTotalPlanned(count, true);
    }
    public synchronized void setTotalPlanned(int count, boolean finalPlan) {
        if (terminal) return;
        totalPlanned = count;
        totalPlanFinal = finalPlan;
        if (phaseNumber > 0) publish();
    }
    public synchronized void begin(String phase, List<String> ids) {
        if (terminal) return;
        this.phase = phase;
        phaseNumber++;
        phaseStart = System.nanoTime();
        states.clear();
        starts.clear();
        for (String id : ids) states.put(id, State.QUEUED);
        status = Status.RUNNING;
        publish();
    }
    public synchronized void start(String id) {
        if (terminal || states.get(id) != State.QUEUED) return;
        states.put(id, State.STARTED);
        starts.put(id, System.nanoTime());
        LOG.warn("Semantic request START run={} phase={} batch={}", runId, phase, id);
        publish();
    }
    public synchronized void response(String id) {
        if (terminal || states.get(id) != State.STARTED) return;
        states.put(id, State.RESPONSE_RECEIVED);
        networkCompleted++;
        LOG.warn("Semantic request RESPONSE_RECEIVED run={} phase={} batch={} elapsedMs={}",
            runId, phase, id, elapsed(starts.get(id)));
        publish();
    }
    public synchronized int retryAttempts() { return retryAttempts; }
    /** A completed response awaits its one bounded enrichment retry. It is not in flight. */
    public synchronized void retryPending(String id) {
        if (terminal || states.get(id) != State.RESPONSE_RECEIVED) return;
        states.put(id, State.RETRY_PENDING);
        starts.remove(id);
        publish();
    }
    public synchronized void retry(String id) {
        if (terminal || (states.get(id) != State.RETRY_PENDING && states.get(id) != State.RESPONSE_RECEIVED))
            throw new IllegalStateException("Cannot retry an inactive semantic batch");
        retryAttempts++;
        states.put(id, State.QUEUED);
        starts.remove(id);
        LOG.warn("Semantic request RETRY run={} phase={} batch={} totalRetries={}", runId, phase, id, retryAttempts);
        publish();
    }
    public synchronized void validated(String id) {
        if (terminal || states.get(id) != State.RESPONSE_RECEIVED) return;
        states.put(id, State.VALIDATED);
        totalValidated++;
        LOG.warn("Semantic request VALIDATED run={} phase={} batch={} elapsedMs={}",
            runId, phase, id, elapsed(starts.get(id)));
        publish();
    }
    public synchronized void failed(String id) {
        State state = states.get(id);
        if (terminal || state == null || state == State.FAILED || state == State.CANCELLED) return;
        if (state == State.VALIDATED) totalValidated--;
        states.put(id, State.FAILED);
        LOG.warn("Semantic request FAILED run={} phase={} batch={} elapsedMs={}",
            runId, phase, id, elapsed(starts.get(id)));
        publish();
    }
    public synchronized void finishPhase() {
        if (terminal) return;
        status = Status.COMPLETED;
        LOG.warn("Semantic phase COMPLETE run={} phase={} requests={} elapsedMs={}",
            runId, phase, states.size(), elapsed(phaseStart));
        publish();
    }
    public synchronized void building() {
        if (terminal) return;
        phase = "Final graph build";
        status = Status.RUNNING;
        publish();
    }
    public synchronized void finishRun() {
        if (terminal) return;
        terminal = true;
        status = Status.COMPLETED;
        publish();
    }
    public synchronized void abort(boolean cancelled) {
        if (terminal) return;
        terminal = true;
        status = cancelled ? Status.CANCELLED : Status.FAILED;
        // If a coordinator failed outside a worker, attribute one active request
        // when there is only one; otherwise leave the aborted requests cancelled.
        List<String> active = states.entrySet().stream().filter(e -> isActive(e.getValue()))
            .map(Map.Entry::getKey).toList();
        if (!cancelled && active.size() == 1 && !states.containsValue(State.FAILED))
            states.put(active.get(0), State.FAILED);
        states.replaceAll((id, state) -> state == State.QUEUED || state == State.RETRY_PENDING || isActive(state)
            ? State.CANCELLED : state);
        LOG.warn("Semantic phase {} run={} phase={} elapsedMs={}", status, runId, phase, elapsed(phaseStart));
        publish();
    }
    private static boolean isActive(State state) {
        return state == State.STARTED || state == State.RESPONSE_RECEIVED;
    }
    private static long elapsed(Long start) {
        return start == null || start == 0 ? 0 : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
    private void publish() {
        int completed = 0, queued = 0, failed = 0, cancelled = 0;
        List<String> active = states.entrySet().stream().filter(e -> isActive(e.getValue()))
            .map(Map.Entry::getKey).toList();
        for (State state : states.values()) switch (state) {
            case VALIDATED -> completed++;
            case QUEUED, RETRY_PENDING -> queued++;
            case FAILED -> failed++;
            case CANCELLED -> cancelled++;
            default -> { }
        }
        double fraction = states.isEmpty() ? (status == Status.COMPLETED || "Final graph build".equals(phase) ? 1 : 0) : (double) completed / states.size();
        double overall = terminal && status == Status.COMPLETED ? 1
            : Math.min(0.99, Math.max(0, (phaseNumber - 1 + fraction) / Math.max(1, phaseCount)));
        if (listener != null) listener.accept(new Snapshot(runId, phase, status, phaseNumber,
            phaseCount, states.size(), completed, active.size(), queued, failed, cancelled,
            active, networkCompleted, totalValidated, totalPlanned, overall, totalPlanFinal, retryAttempts));
    }
}
