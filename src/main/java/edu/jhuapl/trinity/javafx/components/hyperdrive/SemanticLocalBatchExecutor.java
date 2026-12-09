package edu.jhuapl.trinity.javafx.components.hyperdrive;

import edu.jhuapl.trinity.data.graph.construction.source.SourceSemanticExtractionEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BooleanSupplier;

/** Adapts the existing asynchronous Services batch manager to detached extraction phase jobs.
 * A virtual worker bridges the synchronous responder; the manager remains the only
 * concurrency/throttling scheduler. The coordinator never runs on its scheduler. */
public final class SemanticLocalBatchExecutor implements SourceSemanticExtractionEngine.LocalExecutor {
    private final int maxInFlight;
    private final long delayMillis, timeoutMillis;

    public SemanticLocalBatchExecutor(int maxInFlight, long delayMillis, long timeoutMillis) {
        this.maxInFlight = maxInFlight;
        this.delayMillis = delayMillis;
        this.timeoutMillis = timeoutMillis;
    }

    private record Job<T>(int index, Callable<T> callable) { }

    @Override public <T> List<T> execute(List<Callable<T>> tasks, BooleanSupplier cancelled) throws Exception {
        if (tasks.isEmpty()) return List.of();
        List<Job<T>> jobs = new ArrayList<>(tasks.size());
        for (int i = 0; i < tasks.size(); i++) jobs.add(new Job<>(i, tasks.get(i)));
        AtomicReferenceArray<T> values = new AtomicReferenceArray<>(tasks.size());
        BlockingQueue<BatchRequestManager.BatchResult<Job<T>>> completions = new LinkedBlockingQueue<>();
        AtomicInteger ids = new AtomicInteger();
        Object lifecycle = new Object();
        List<Thread> workers = new ArrayList<>();
        AtomicBoolean stopped = new AtomicBoolean();
        return executeJobs(jobs, values, completions, ids, lifecycle, workers, stopped, cancelled);
    }

    private <T> List<T> executeJobs(List<Job<T>> jobs, AtomicReferenceArray<T> values,
            BlockingQueue<BatchRequestManager.BatchResult<Job<T>>> completions, AtomicInteger ids,
            Object lifecycle, List<Thread> workers, AtomicBoolean stopped, BooleanSupplier cancelled) throws Exception {
        java.util.concurrent.atomic.AtomicReference<BatchRequestManager<Job<T>>> ref =
            new java.util.concurrent.atomic.AtomicReference<>();
        // The managed REST call owns the network timeout. Allow its existing 5s
        // envelope grace plus 5s for local validation. No automatic retries.
        BatchRequestManager<Job<T>> manager = new BatchRequestManager<>(maxInFlight,
            timeoutMillis + 10000L, 0, ids::incrementAndGet, ids::incrementAndGet,
            (job, batch, request) -> () -> {
                synchronized (lifecycle) {
                    if (stopped.get() || cancelled.getAsBoolean()) return;
                    Thread worker = Thread.ofVirtual().name("trinity-semantic-job-" + job.index()).unstarted(() -> {
                        try {
                            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
                                throw new CancellationException();
                            T value = job.callable().call();
                            if (!cancelled.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                                values.set(job.index(), value);
                                synchronized (lifecycle) {
                                    if (!stopped.get()) ref.get().completeSuccess(request, batch, job, 0);
                                }
                            }
                        } catch (Exception failure) {
                            synchronized (lifecycle) {
                                if (!stopped.get()) ref.get().completeFailure(request, batch, job, 0,
                                    new IllegalStateException(safeFailure(failure)));
                            }
                        } finally {
                            synchronized (lifecycle) { workers.remove(Thread.currentThread()); }
                        }
                    });
                    workers.add(worker);
                    worker.start();
                }
            }, result -> {
                if (result.status() != BatchRequestManager.BatchResult.Status.SUCCESS) stopped.set(true);
                completions.add(result);
            });
        ref.set(manager);
        manager.setRequestDelayMillis(delayMillis);
        try {
            manager.enqueue(jobs);
            for (int i = 0; i < jobs.size();) {
                if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
                    throw new CancellationException();
                var result = completions.poll(100, TimeUnit.MILLISECONDS);
                if (result == null) continue;
                if (result.status() != BatchRequestManager.BatchResult.Status.SUCCESS) {
                    throw new SourceSemanticExtractionEngine.LocalRequestFailure(result.batch().index(),
                        result.status().name(), result.exception());
                }
                i++;
            }
            if (cancelled.getAsBoolean()) throw new CancellationException();
            List<T> ordered = new ArrayList<>(jobs.size());
            for (int i = 0; i < jobs.size(); i++) ordered.add(values.get(i));
            return List.copyOf(ordered);
        } finally {
            synchronized (lifecycle) {
                stopped.set(true);
                for (Thread worker : workers) worker.interrupt();
                manager.shutdown();
            }
        }
    }

    private static String safeFailure(Exception failure) {
        String message = failure.getMessage();
        if (message != null && (message.startsWith("Knowledge extraction stopped at window ")
                || message.startsWith("Chat extraction request failed: ")
                || message.startsWith("Semantic batch ")))
            return message;
        return failure.getClass().getSimpleName();
    }
}
