package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.messages.llm.SemanticResponseJackson;
import edu.jhuapl.trinity.data.messages.llm.SourceSemanticExtractionResponse;
import edu.jhuapl.trinity.data.messages.llm.SourceSemanticIdentityResponse;
import edu.jhuapl.trinity.data.messages.llm.SourceSemanticLateIdentityResponse;
import edu.jhuapl.trinity.data.messages.llm.SourceSemanticReviewResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.jhuapl.trinity.data.messages.llm.Prompts;
import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Source-grounded semantic extraction from ordinary prose. Ingestion passages
 * remain unchanged. Extraction windows can cross adjacent source passages only
 * when those passages have contiguous, verified offsets in canonical text.
 * Extracted entities and relationships retain LLM-reported quotations without
 * attempting to match them back to the source. The source document and request
 * window are already known; unverified quotes have no invented text offsets.
 */
public final class SourceSemanticExtractionEngine {
    private static final Logger LOG = LoggerFactory.getLogger(SourceSemanticExtractionEngine.class);
    /** Former fixed-window defaults are retained as aliases for compatibility. */
    public static final int WINDOW_CHARS = KnowledgeGraphExtractionConfig.defaults().maxWindowCharacters();
    public static final int WINDOW_OVERLAP = KnowledgeGraphExtractionConfig.defaults().overlapCharacters();
    public static final int MAX_BATCH_CHARS = WINDOW_CHARS;
    private static final int MAX_OUTPUT_RECORDS_PER_BATCH = 40; // Identity response prompt target.
    private static final int MAX_RESPONSE_REVIEW_OR_ALIAS_RECORDS = 2000;
    // Independent safety ceilings: configured counts are *prompt targets*, not hard validation caps.
    private static final int MAX_RESPONSE_ENTITY_RECORDS = 2000;
    private static final int MAX_RESPONSE_RELATION_RECORDS = 2000;
    private static final int LINKING_ENDPOINTS_PER_RELATION = 2;
    private static final int MAX_GLOBAL_CONTEXT_ENTITIES = 180;
    private static final int MAX_REVIEW_ACTIONS = 40;
    private static final int REVIEW_CLAIM_TARGET = 30;
    private static final int REVIEW_CLAIM_CONTEXT_CHARS = 14000;
    private static final int CONTEXT_ENTITY_TARGET = 80;
    private static final int CONTEXT_CLAIM_TARGET = 40;
    private static final int CROSS_WINDOW_CONTEXT_CHARS = 4000;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ObjectMapper RESPONSE_MAPPER = SemanticResponseJackson.createMapper();
    /** Whitespace-only recovery preserves every non-whitespace source character. */
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final String FLEXIBLE_SPACE = "\\s{1,32}";

    @FunctionalInterface public interface Responder {
        String respond(String prompt) throws Exception;
    }

    /** Independent phase batches are scheduled by the caller's existing Services infrastructure.
     * Results must be returned in input order. The coordinator owns all aggregate mutations. */
    public interface LocalExecutor {
        <T> List<T> execute(List<Callable<T>> tasks, BooleanSupplier cancelled) throws Exception;
    }
    public static final class LocalRequestFailure extends Exception {
        private final int index;
        public LocalRequestFailure(int index, String status, Throwable cause) {
            super("Request job " + (index + 1) + " failed (" + status + ")"
                + (cause == null ? "" : ": " + cause.getMessage()), cause);
            this.index = index;
        }
        public int index() { return index; }
    }
    private static final LocalExecutor SEQUENTIAL = new LocalExecutor() {
        @Override public <T> List<T> execute(List<Callable<T>> tasks, BooleanSupplier cancelled) throws Exception {
            List<T> results = new ArrayList<>(tasks.size());
            for (Callable<T> task : tasks) {
                checkCancelled(cancelled);
                results.add(task.call());
            }
            return List.copyOf(results);
        }
    };

    /** Transport throws this when a chat choice has finish_reason=length. */
    public static final class OutputTruncatedException extends Exception {
        public OutputTruncatedException(String diagnostic) {
            super(diagnostic);
        }
    }

    /** Counts completed requests out of the planned, fixed set of windows. */
    public record Progress(int completedRequests, int totalRequests) { }
    /** Per-window completion, accumulated across one extraction run. */
    public record WindowProgress(int completedRequests, int totalRequests,
                                 int acceptedEntities, int acceptedRelations, int rejectedRecords,
                                 int whitespaceRecovered, String phase) { }
    public record Result(GraphDirectedCollection graph, int requests,
                         int extractedMentions, int extractedClaims, int rejectedRecords,
                         Map<String, Integer> rejectionReasons, int whitespaceRecovered,
                         int explicitAliases, int documentLinkClaims,
                         int documentHierarchyClaims, int contextNamesOmitted,
                         int endpointEntitiesRecovered, int endpointKindsInferred,
                         int endpointKindsUnresolved, int endpointKindConflicts,
                         int endpointKindsUpgraded, int newDocumentLinkEntities,
                         int reviewRequests, int reviewCorrections, int reviewRemovals,
                         int reviewFlags, int reviewMergeSuggestions,
                         int enrichmentRequests, int enrichmentClaims, int enrichmentNewEntities) {
        public Result { rejectionReasons = Map.copyOf(rejectionReasons); }
    }

    /** One-window transport/JSON diagnostic; never publishes a graph. */
    public record Diagnostic(String windowId, int sourceCharacters, int acceptedEntities,
                             int acceptedRelations, int rejectedRecords,
                             Map<String, Integer> rejectionReasons, int whitespaceRecovered,
                             int endpointEntitiesRecovered, int endpointKindsInferred,
                             int endpointKindsUnresolved, int endpointKindConflicts) {
        public Diagnostic { rejectionReasons = Map.copyOf(rejectionReasons); }
    }

    /** Window offsets refer to actual passage slices, not reconstructed text. */
    public record Segment(String passageId, int offsetWithinPassage,
                          int startInWindow, int endInWindow) { }

    /** Stable within one source passage; offsets in the window refer to literal window text. */
    public record SourceBlock(String blockId, String passageId, String kind,
                              int startInWindow, int endInWindow) { }

    public record Window(String windowId, String passageId, int offsetWithinPassage,
                         String text, List<Segment> segments, List<SourceBlock> blocks) {
        public Window {
            segments = List.copyOf(segments);
            blocks = List.copyOf(blocks);
        }
        public Window(String windowId, String passageId, int offsetWithinPassage,
                      String text, List<Segment> segments) {
            this(windowId, passageId, offsetWithinPassage, text, segments, List.of());
        }
    }

    private record NamedEvidence(String name, String kind, String windowId, String quote) { }
    private record IdentityPass(List<SourceSemanticGraphBuilder.SupportedAlias> aliases,
                                Map<String, Integer> rejections) { }
    private record KindReconciliation(List<SourceSemanticGraphBuilder.Mention> mentions,
                                      List<SourceSemanticGraphBuilder.Claim> claims,
                                      int namesUpgraded) { }
    private record ClassificationReconciliation(List<SourceSemanticGraphBuilder.Mention> mentions,
                                                List<SourceSemanticGraphBuilder.Claim> claims,
                                                int kindsCorrected) { }
    private record ReviewDelta(int corrected, int removed, int flagged,
                               int mergeSuggestions, int rejected, int returned, Map<String, Integer> reasons) { }
    private record Parsed(List<SourceSemanticGraphBuilder.Mention> mentions,
                          List<SourceSemanticGraphBuilder.Claim> claims, int rejectedRecords,
                          Map<String, Integer> rejectionReasons, int whitespaceRecovered,
                          int recoveredEndpointEntities, int inferredEndpointKinds,
                          int unresolvedEndpointKinds, int endpointKindConflicts,
                          int returnedEntities, int returnedRelations) {
        private Parsed {
            mentions = List.copyOf(mentions);
            claims = List.copyOf(claims);
            rejectionReasons = Map.copyOf(rejectionReasons);
        }
    }

    /** Verify an identity decision's source quote in the occurrence's actual window/passage. */
    static List<SourceSemanticGraphBuilder.QuotePart> verifyLateIdentityQuote(Window window,
            String passageId, String quote) {
        AnchorResult matched = anchor(List.of(window), window.windowId(), passageId, quote);
        return matched.match() == null ? List.of() : matched.match().parts();
    }

    /** Exact anchoring is retained for identity decisions, not normal extraction. */
    private record AnchorMatch(String quote, List<SourceSemanticGraphBuilder.QuotePart> parts) { }
    private record AnchorResult(AnchorMatch match, String rejectionReason, boolean whitespaceRecovered) {
        private static AnchorResult rejected(String reason) { return new AnchorResult(null, reason, false); }
        private static AnchorResult accepted(AnchorMatch match, boolean recovered) {
            return new AnchorResult(match, null, recovered);
        }
    }

    private SourceSemanticExtractionEngine() { }

    /** Estimated request count before review partitioning; no hidden retries or output token budgets. */
    public static int requestCount(SourceDocumentSnapshot source) {
        return requestCount(source, KnowledgeGraphExtractionConfig.defaults());
    }

    public static int requestCount(SourceDocumentSnapshot source, KnowledgeGraphExtractionConfig config) {
        List<List<Window>> planned = batches(source, config);
        int windows = planned.size();
        if (windows == 0) return 0;
        int count = windows;
        if (config.initialIdentityReconciliation() && windows > 1) count++;
        if (config.documentLinking() && windows > 1) count += windows;
        if (config.semanticReview()) count += windows; // Estimate until claims have been extracted.
        if (config.hierarchyEnrichment()) count += windows;
        if (config.lateIdentityReconciliation()) count += windows;
        return count;
    }

    /**
     * Probe only the first real source window using the same prompt and validator
     * as full extraction. Returns counts even when no relation was accepted.
     * Does not build or publish an incomplete graph.
     */
    public static Diagnostic diagnoseFirstWindow(SourceDocumentSnapshot source, String model,
            Responder responder, BooleanSupplier cancelled) throws Exception {
        return diagnoseFirstWindow(source, model, KnowledgeGraphExtractionConfig.defaults(),
            responder, cancelled);
    }

    public static Diagnostic diagnoseFirstWindow(SourceDocumentSnapshot source, String model,
            KnowledgeGraphExtractionConfig config, Responder responder,
            BooleanSupplier cancelled) throws Exception {
        Objects.requireNonNull(source, "source");
        if (model == null || model.isBlank()) throw new IllegalArgumentException("A chat model is required");
        Objects.requireNonNull(responder, "responder");
        Objects.requireNonNull(cancelled, "cancelled");
        List<List<Window>> planned = batches(source, config);
        if (planned.isEmpty()) throw new IllegalArgumentException("Source contains no extraction windows");
        List<Window> batch = planned.get(0);
        Window window = batch.get(0);
        checkCancelled(cancelled);
        String response;
        try {
            response = responder.respond(prompt(batch, config));
        } catch (OutputTruncatedException truncated) {
            checkCancelled(cancelled);
            throw new IllegalStateException("Diagnostic window " + window.windowId()
                + " returned truncated output; no retry was made", truncated);
        }
        checkCancelled(cancelled);
        Parsed parsed;
        try {
            parsed = parseBatch(response, batch, List.of(), List.of(),
                config.maxEntities(), config.maxRelations(), false);
        } catch (JsonProcessingException | IllegalArgumentException malformed) {
            checkCancelled(cancelled);
            String detail = responseContractDiagnostic(malformed);
            throw new IllegalStateException("Diagnostic window " + window.windowId()
                + " failed JSON parsing: " + detail, malformed);
        }
        checkCancelled(cancelled);
        return new Diagnostic(window.windowId(), window.text().length(),
            parsed.mentions().size(), parsed.claims().size(), parsed.rejectedRecords(),
            parsed.rejectionReasons(), parsed.whitespaceRecovered(),
            parsed.recoveredEndpointEntities(), parsed.inferredEndpointKinds(),
            parsed.unresolvedEndpointKinds(), parsed.endpointKindConflicts());
    }

    /**
     * Run a single extraction request per window. The transport is responsible for
     * using the selected model and its configured request settings. No completion
     * budget is imposed by the extraction engine, and failures are reported at
     * their original source window rather than triggering expensive retry trees.
     * A graph is only published if every requested window was processed.
     */
    public static Result extract(SourceDocumentSnapshot source, String model,
            Responder responder, BooleanSupplier cancelled,
            BiConsumer<Integer, Integer> onProgress) throws Exception {
        return extract(source, model, KnowledgeGraphExtractionConfig.defaults(), responder,
            cancelled, p -> {
                if (onProgress != null) onProgress.accept(p.completedRequests(), p.totalRequests());
            });
    }

    public static Result extract(SourceDocumentSnapshot source, String model,
            KnowledgeGraphExtractionConfig config, Responder responder,
            BooleanSupplier cancelled, java.util.function.Consumer<WindowProgress> onProgress) throws Exception {
        return extract(source, model, config, responder, cancelled, onProgress, SEQUENTIAL, null);
    }

    public static Result extract(SourceDocumentSnapshot source, String model,
            KnowledgeGraphExtractionConfig config, Responder responder,
            BooleanSupplier cancelled, Consumer<WindowProgress> onProgress,
            LocalExecutor localExecutor, Consumer<SemanticExtractionProgress.Snapshot> onRequestProgress) throws Exception {
        return execute(source, model, config, responder, cancelled, onProgress, localExecutor,
            onRequestProgress, null, null, null);
    }

    /** Optional input is a validated phase barrier; previous phases are never replayed. */
    public static Result execute(SourceDocumentSnapshot source, String model,
            KnowledgeGraphExtractionConfig selectedConfig, Responder responder,
            BooleanSupplier cancelled, Consumer<WindowProgress> onProgress,
            LocalExecutor localExecutor, Consumer<SemanticExtractionProgress.Snapshot> onRequestProgress,
            SemanticExtractionCheckpoint input, Consumer<SemanticExtractionCheckpoint> onCheckpoint,
            String reasoningEffort) throws Exception {
        Objects.requireNonNull(source, "source");
        if (input != null) {
            input.validateWindows();
            if (!input.source().equals(source)) throw new IllegalArgumentException("Checkpoint source differs from selected source");
        }
        KnowledgeGraphExtractionConfig config = input == null ? selectedConfig : input.remaining(selectedConfig);
        if (model == null || model.isBlank()) throw new IllegalArgumentException("A chat model is required");
        Objects.requireNonNull(responder, "responder");
        Objects.requireNonNull(cancelled, "cancelled");
        Objects.requireNonNull(localExecutor, "localExecutor");
        List<List<Window>> planned = batches(source, config);
        int phases = (input == null ? 1 : 0) + (config.initialIdentityReconciliation() && planned.size() > 1 ? 1 : 0)
            + (config.documentLinking() && planned.size() > 1 ? 1 : 0)
            + (config.lateIdentityReconciliation() ? 1 : 0)
            + (config.semanticReview() ? 1 : 0) + (config.hierarchyEnrichment() ? 1 : 0);
        int estimate = requestCount(source, config) - (input == null ? 0 : planned.size());
        SemanticExtractionProgress progress = new SemanticExtractionProgress(Math.max(1, phases),
            estimate, onRequestProgress);
        if (!config.semanticReview() && !config.lateIdentityReconciliation()) progress.setTotalPlanned(estimate);
        try {
            Result result = extractRun(source, model, config, responder, cancelled, onProgress,
                localExecutor, progress, planned, input, onCheckpoint, reasoningEffort);
            checkCancelled(cancelled);
            progress.finishRun();
            return result;
        } catch (Exception failure) {
            progress.abort(cancelled.getAsBoolean() || failure instanceof CancellationException
                || failure instanceof InterruptedException);
            throw failure;
        }
    }

    private static Result extractRun(SourceDocumentSnapshot source, String model,
            KnowledgeGraphExtractionConfig config, Responder responder, BooleanSupplier cancelled,
            Consumer<WindowProgress> onProgress, LocalExecutor localExecutor,
            SemanticExtractionProgress progress, List<List<Window>> planned,
            SemanticExtractionCheckpoint input, Consumer<SemanticExtractionCheckpoint> onCheckpoint,
            String reasoningEffort) throws Exception {
        int total = requestCount(source, config) - (input == null ? 0 : planned.size());
        List<Window> allSourceWindows = planned.stream().map(batch -> batch.get(0)).toList();
        Map<String, Map<String, String>> precedingContext = precedingContext(source, allSourceWindows);
        List<Map<String, Object>> contextBatchSummaries = new ArrayList<>();
        int enrichmentStandaloneMentions = 0;
        int reviewClaimsAssigned = 0, reviewClaimsEligible = 0;
        // Diagnostic summaries use the existing logger only; no diagnostic files are created.
        int completed = 0;
        int rejected = 0;
        int whitespaceRecovered = 0;
        int endpointEntitiesRecovered = 0;
        int endpointKindsInferred = 0;
        int endpointKindsUnresolved = 0;
        int endpointKindConflicts = 0;
        int endpointKindsUpgraded = 0;
        int classificationKindsCorrected = 0;
        int newDocumentLinkEntities = 0;
        int reviewRequests = 0;
        int reviewCorrections = 0;
        int reviewRemovals = 0;
        int reviewFlags = 0;
        int reviewMergeSuggestions = 0;
        int reviewClaimsOmitted = 0;
        int reviewActionsReturned = 0, reviewRejectedActions = 0;
        Map<String, Integer> reviewRejectionReasons = new LinkedHashMap<>();
        int enrichmentRequests = 0;
        int enrichmentClaims = 0;
        int enrichmentNewEntities = 0;
        List<Map<String, Object>> semanticReviewAudit = new ArrayList<>(input == null ? List.of() : input.reviewAudit());
        int inheritedReviewAuditCount = semanticReviewAudit.size();
        List<Map<String, Object>> reviewRequestSummaries = new ArrayList<>();
        Set<String> retiredReviewAssertions = new HashSet<>(input == null ? Set.of() : input.retiredAssertions());
        Map<String, String> reviewCanonicalNames = new LinkedHashMap<>();
        int enrichmentRetiredAssertions = 0;
        Map<String, Integer> rejectionReasons = new java.util.LinkedHashMap<>();
        List<SourceSemanticGraphBuilder.Mention> mentions = new ArrayList<>(input == null ? List.of() : input.mentions());
        List<SourceSemanticGraphBuilder.Claim> claims = new ArrayList<>(input == null ? List.of() : input.claims());
        List<SourceSemanticGraphBuilder.SupportedAlias> verifiedAliases = input == null ? List.of() : input.aliases();
        SemanticExtractionCheckpoint.Phase lastPhase = input == null ? SemanticExtractionCheckpoint.Phase.LOCAL : input.after();
        if (input != null && onCheckpoint != null) onCheckpoint.accept(input);
        if (input == null) {
            progress.begin("Local extraction", planned.stream().map(SourceSemanticExtractionEngine::batchId).toList());
            List<Callable<Parsed>> localJobs = new ArrayList<>(planned.size());
            // Freeze the local template once, avoiding a second in-memory copy of every rendered prompt.
            String localTemplate = Prompts.loadKnowledgeGraphExtractionPrompt(false);
            String locatorContract = Prompts.loadKnowledgeGraphLocatorContract();
            for (List<Window> batch : planned) {
                localJobs.add(() -> extractLocal(batch, localTemplate, locatorContract, precedingContext.getOrDefault(batch.get(0).windowId(), Map.of()), config, responder, cancelled, progress));
            }
            List<Parsed> localResults;
            try {
                localResults = localExecutor.execute(List.copyOf(localJobs), cancelled);
            } catch (LocalRequestFailure failure) {
                progress.failed(batchId(planned.get(failure.index())));
                throw failure;
            }
            checkCancelled(cancelled);
            for (int index = 0; index < planned.size(); index++) {
                checkCancelled(cancelled);
                Window window = planned.get(index).get(0);
                Parsed parsed = localResults.get(index);
                logPhaseCounts("LOCAL_EXTRACTION", window.windowId(),
                    config.maxEntities(), config.maxRelations(),
                    parsed.returnedEntities(), parsed.returnedRelations(),
                    parsed.mentions().size() - parsed.recoveredEndpointEntities(),
                    parsed.recoveredEndpointEntities(), parsed.claims().size(), parsed.rejectedRecords());
                mentions.addAll(parsed.mentions());
                claims.addAll(parsed.claims());
                rejected += parsed.rejectedRecords();
                whitespaceRecovered += parsed.whitespaceRecovered();
                endpointEntitiesRecovered += parsed.recoveredEndpointEntities();
                endpointKindsInferred += parsed.inferredEndpointKinds();
                endpointKindsUnresolved += parsed.unresolvedEndpointKinds();
                endpointKindConflicts += parsed.endpointKindConflicts();
                parsed.rejectionReasons().forEach((key, count) -> rejectionReasons.merge(key, count, Integer::sum));
                completed++;
                logPhaseState("LOCAL_" + window.windowId(), mentions, claims, rejected);
                if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                    mentions.size(), claims.size(), rejected, whitespaceRecovered, "Local extraction"));
            }
            checkCancelled(cancelled);
            KindReconciliation localReconciliation = reconcileOtherKinds(mentions, claims);
            mentions = new ArrayList<>(localReconciliation.mentions());
            claims = new ArrayList<>(localReconciliation.claims());
            endpointKindsUpgraded += localReconciliation.namesUpgraded();
            ClassificationReconciliation localClasses = normalizeClassificationKinds(mentions, claims);
            mentions = new ArrayList<>(localClasses.mentions());
            claims = new ArrayList<>(localClasses.claims());
            classificationKindsCorrected += localClasses.kindsCorrected();
            logPhaseState("POST_LOCAL_RECONCILIATION", mentions, claims, rejected);
            progress.finishPhase();
            lastPhase = SemanticExtractionCheckpoint.Phase.LOCAL;
            if (onCheckpoint != null) onCheckpoint.accept(SemanticExtractionCheckpoint.capture(lastPhase,
                source, config, allSourceWindows, mentions, claims, verifiedAliases, retiredReviewAssertions,
                semanticReviewAudit, input, progress.runId(), model, reasoningEffort, completed, progress.retryAttempts(), rejected, LateSemanticIdentityResolution.EMPTY));
        }
        int documentLinkClaims = 0;
        int documentHierarchyClaims = 0;
        int contextNamesOmitted = 0;
        int identityCatalogNamesOmitted = 0;
        if (config.initialIdentityReconciliation() && planned.size() > 1) {
            List<Window> allWindows = planned.stream().map(batch -> batch.get(0)).toList();
            List<NamedEvidence> catalog = nameCatalog(mentions, claims, allWindows);
            // Identity suggestions are source-checked; uncertain aliases never merge nodes.
            checkCancelled(cancelled);
            logPhaseStart("IDENTITY_RECONCILIATION", allWindows);
            String identityBatch = batchId(allWindows);
            progress.begin("Entity reconciliation", List.of(identityBatch));
            IdentityPass identity = resolveIdentities(catalog, allWindows,
                prompt -> request(progress, identityBatch, responder, prompt, cancelled), cancelled);
            // Imported verified aliases are retained. Do not replace or chain them.
            List<SourceSemanticGraphBuilder.SupportedAlias> combinedAliases = new ArrayList<>(verifiedAliases);
            Set<String> priorAliasKeys = new HashSet<>();
            Set<String> priorCanonicalKeys = new HashSet<>();
            for (var a : verifiedAliases) {
                priorAliasKeys.add(SourceSemanticGraphBuilder.nameKey(a.alias(), a.kind()));
                priorCanonicalKeys.add(SourceSemanticGraphBuilder.nameKey(a.canonical(), a.kind()));
            }
            for (var a : identity.aliases()) {
                String ak = SourceSemanticGraphBuilder.nameKey(a.alias(), a.kind());
                String ck = SourceSemanticGraphBuilder.nameKey(a.canonical(), a.kind());
                if (priorAliasKeys.contains(ak) || priorAliasKeys.contains(ck) || priorCanonicalKeys.contains(ak)) {
                    rejectionReasons.merge("identity: conflicts with inherited alias", 1, Integer::sum);
                    rejected++;
                } else { combinedAliases.add(a); priorAliasKeys.add(ak); priorCanonicalKeys.add(ck); }
            }
            verifiedAliases = List.copyOf(combinedAliases);
            identity.rejections().forEach((key, count) -> rejectionReasons.merge(key, count, Integer::sum));
            rejected += identity.rejections().values().stream().mapToInt(Integer::intValue).sum();
            completed++;
            LOG.warn("Semantic extraction IDENTITY OUTCOME verifiedAliases={} rejectedRecords={}",
                verifiedAliases.size(), rejected);
            logPhaseState("IDENTITY_RECONCILIATION", mentions, claims, rejected);
            if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                mentions.size(), claims.size(), rejected, whitespaceRecovered, "Entity reconciliation"));

            progress.validated(identityBatch);
            progress.finishPhase();
            identityCatalogNamesOmitted = Math.max(0, catalog.size() - MAX_GLOBAL_CONTEXT_ENTITIES);
            lastPhase = SemanticExtractionCheckpoint.Phase.INITIAL_IDENTITY;
            if (onCheckpoint != null) onCheckpoint.accept(SemanticExtractionCheckpoint.capture(lastPhase,
                source, config, allSourceWindows, mentions, claims, verifiedAliases, retiredReviewAssertions,
                semanticReviewAudit, input, progress.runId(), model, reasoningEffort, completed, progress.retryAttempts(), rejected, LateSemanticIdentityResolution.EMPTY));
        }
        for (var alias : verifiedAliases) reviewCanonicalNames.put(
            SourceSemanticGraphBuilder.nameKey(alias.alias(), alias.kind()), alias.canonical());
        if (config.documentLinking() && planned.size() > 1) {
            List<Window> allWindows = allSourceWindows;
            List<NamedEvidence> catalog = nameCatalog(mentions, claims, allWindows);
            Map<String, String> canonical = new LinkedHashMap<>();
            for (var alias : verifiedAliases) {
                canonical.put(SourceSemanticGraphBuilder.nameKey(alias.alias(), alias.kind()),
                    alias.canonical());
                reviewCanonicalNames.put(SourceSemanticGraphBuilder.nameKey(alias.alias(), alias.kind()), alias.canonical());
            }
            Map<String, NamedEvidence> globalCatalog = new LinkedHashMap<>();
            for (NamedEvidence name : catalog) {
                String selectedName = canonical.getOrDefault(
                    SourceSemanticGraphBuilder.nameKey(name.name(), name.kind()), name.name());
                String key = SourceSemanticGraphBuilder.nameKey(selectedName, name.kind());
                globalCatalog.putIfAbsent(key, new NamedEvidence(selectedName, name.kind(),
                    name.windowId(), name.quote()));
            }
            // Each primary window receives its own targeted catalog/neighborhood.
            // All windows are visited, even when local extraction found no claims there.
            Set<String> initialCatalogKeys = new HashSet<>(globalCatalog.keySet());
            Set<String> suppliedLinkKeys = new HashSet<>();
            progress.begin("Document linking", allWindows.stream().map(Window::windowId).toList());
            // Phase barrier: every discovery request sees the same prior-phase inventory.
            List<SourceSemanticGraphBuilder.Mention> frozenMentions = List.copyOf(mentions);
            List<SourceSemanticGraphBuilder.Claim> frozenClaims = List.copyOf(claims);
            Map<String, String> frozenNames = Map.copyOf(canonical);
            List<Callable<DiscoveryResult>> jobs = new ArrayList<>();
            for (Window primary : allWindows) {
                jobs.add(() -> discoverBatch(List.of(primary), allSourceWindows, frozenMentions,
                    frozenClaims, frozenNames, precedingContext, config, responder, cancelled, progress, false));
            }
            List<DiscoveryResult> results = executePhase(localExecutor, jobs,
                allWindows.stream().map(Window::windowId).toList(), "Document linking", cancelled, progress);
            for (DiscoveryResult result : results) {
                checkCancelled(cancelled);
                List<Window> group = result.windows();
                Window primary = group.get(0);
                BatchContext context = result.context();
                for (var entity : context.entities()) suppliedLinkKeys.add(SourceSemanticGraphBuilder.nameKey(
                    (String) entity.get("name"), (String) entity.get("kind")));
                contextBatchSummaries.add(contextSummary("DOCUMENT_LINKING", primary.windowId(), context, result.promptChars(), 0, group));
                Parsed linked = result.parsed();
                logPhaseCounts("DOCUMENT_LINKING", group.get(0).windowId(),
                    Math.max(config.maxEntities(), LINKING_ENDPOINTS_PER_RELATION * config.maxRelations()),
                    config.maxRelations(), linked.returnedEntities(), linked.returnedRelations(),
                    linked.mentions().size() - linked.recoveredEndpointEntities(),
                    linked.recoveredEndpointEntities(), linked.claims().size(), linked.rejectedRecords());
                rejected += linked.rejectedRecords();
                whitespaceRecovered += linked.whitespaceRecovered();
                endpointEntitiesRecovered += linked.recoveredEndpointEntities();
                endpointKindsInferred += linked.inferredEndpointKinds();
                endpointKindsUnresolved += linked.unresolvedEndpointKinds();
                endpointKindConflicts += linked.endpointKindConflicts();
                linked.rejectionReasons().forEach((key, count) -> rejectionReasons.merge(
                    "document-linking: " + key, count, Integer::sum));
                Set<String> linkedEndpointKeys = new HashSet<>();
                for (SourceSemanticGraphBuilder.Claim claim : linked.claims()) {
                    String subject = canonical.getOrDefault(
                        SourceSemanticGraphBuilder.nameKey(claim.subject(), claim.subjectKind()), claim.subject());
                    String object = canonical.getOrDefault(
                        SourceSemanticGraphBuilder.nameKey(claim.object(), claim.objectKind()), claim.object());
                    if (!config.lateIdentityReconciliation() && subject.equalsIgnoreCase(object) && claim.subjectKind().equals(claim.objectKind())) {
                        reject(rejectionReasons, "document-linking: self relationship");
                        rejected++;
                        continue;
                    }
                    SourceSemanticGraphBuilder.Claim accepted = new SourceSemanticGraphBuilder.Claim(
                        config.lateIdentityReconciliation() ? claim.subject() : subject, claim.subjectKind(), claim.predicate(),
                        config.lateIdentityReconciliation() ? claim.object() : object, claim.objectKind(),
                        claim.passageId(), claim.quote(), claim.offsetWithinPassage(),
                        claim.quoteParts(), "DOCUMENT_LINKING", claim.sourceWindowId());
                    claims.add(accepted);
                    documentLinkClaims++;
                    if (Set.of("PART_OF", "SUBCLASS_OF", "INSTANCE_OF")
                            .contains(claim.predicate())) documentHierarchyClaims++;
                    linkedEndpointKeys.add(SourceSemanticGraphBuilder.nameKey(subject, claim.subjectKind()));
                    linkedEndpointKeys.add(SourceSemanticGraphBuilder.nameKey(object, claim.objectKind()));
                }
                // The model may discover a source-supported entity during the
                // relationship pass. Preserve it and its reported evidence rather
                // than rejecting the relationship against an earlier snapshot.
                for (SourceSemanticGraphBuilder.Mention mention : linked.mentions()) {
                    String selected = canonical.getOrDefault(
                        SourceSemanticGraphBuilder.nameKey(mention.name(), mention.kind()), mention.name());
                    String key = SourceSemanticGraphBuilder.nameKey(selected, mention.kind());
                    if (!linkedEndpointKeys.contains(key)) continue;
                    mentions.add(new SourceSemanticGraphBuilder.Mention(config.lateIdentityReconciliation() ? mention.name() : selected, mention.kind(),
                        mention.passageId(), mention.quote(), mention.offsetWithinPassage(), mention.quoteParts(), mention.sourceWindowId()));
                    if (!globalCatalog.containsKey(key)) {
                        globalCatalog.put(key, new NamedEvidence(selected, mention.kind(),
                            mention.sourceWindowId(), mention.quote()));
                        newDocumentLinkEntities++;
                    }
                }
                completed++;
                logPhaseState("DOCUMENT_LINKING_" + group.get(0).windowId(), mentions, claims, rejected);
                if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                    mentions.size(), claims.size(), rejected, whitespaceRecovered,
                    "Relationship and hierarchy discovery"));
            }
            initialCatalogKeys.removeAll(suppliedLinkKeys);
            contextNamesOmitted = initialCatalogKeys.size();
            progress.finishPhase();
            lastPhase = SemanticExtractionCheckpoint.Phase.LINKING;
            if (onCheckpoint != null) onCheckpoint.accept(SemanticExtractionCheckpoint.capture(lastPhase,
                source, config, allSourceWindows, mentions, claims, verifiedAliases, retiredReviewAssertions,
                semanticReviewAudit, input, progress.runId(), model, reasoningEffort, completed, progress.retryAttempts(), rejected, LateSemanticIdentityResolution.EMPTY));
        }
        checkCancelled(cancelled);
        // A correction phase works against stable claim IDs and source windows,
        // rather than generating another unrestricted list of relationships.
        if (config.semanticReview()) {
            List<Window> windows = planned.stream().map(batch -> batch.get(0)).toList();
            for (var alias : verifiedAliases) reviewCanonicalNames.put(
                SourceSemanticGraphBuilder.nameKey(alias.alias(), alias.kind()), alias.canonical());
            // Review the same normalized classification roles the builder will publish.
            ClassificationReconciliation reviewClasses = normalizeClassificationKinds(mentions, claims);
            mentions = new ArrayList<>(reviewClasses.mentions());
            claims = new ArrayList<>(reviewClasses.claims());
            classificationKindsCorrected += reviewClasses.kindsCorrected();
            Map<String, SourceSemanticGraphBuilder.Claim> reviewClaims = new LinkedHashMap<>();
            for (int i = 0; i < claims.size(); i++) reviewClaims.put("c" + (i + 1), claims.get(i));
            reviewClaimsEligible = reviewClaims.size();
            List<ReviewBatch> reviewBatches = reviewBatches(windows, reviewClaims);
            total = total - windows.size() + reviewBatches.size();
            progress.setTotalPlanned(total, !config.lateIdentityReconciliation());
            progress.begin("Semantic review", reviewBatches.stream().map(ReviewBatch::id).toList());
            List<SourceSemanticGraphBuilder.Mention> frozenMentions = List.copyOf(mentions);
            List<SourceSemanticGraphBuilder.Claim> frozenClaims = List.copyOf(reviewClaims.values());
            Map<String, String> frozenNames = Map.copyOf(reviewCanonicalNames);
            List<Callable<ReviewWorkResult>> jobs = new ArrayList<>();
            for (ReviewBatch batch : reviewBatches) {
                jobs.add(() -> reviewBatch(batch, allSourceWindows, frozenMentions, frozenClaims,
                    frozenNames, precedingContext, responder, cancelled, progress));
            }
            List<ReviewWorkResult> results = executePhase(localExecutor, jobs,
                reviewBatches.stream().map(ReviewBatch::id).toList(), "Semantic review", cancelled, progress);
            for (ReviewWorkResult result : results) {
                checkCancelled(cancelled);
                ReviewBatch batch = result.batch();
                List<Window> group = batch.windows();
                Map<String, SourceSemanticGraphBuilder.Claim> selected = batch.claims();
                reviewClaimsAssigned += selected.size();
                contextBatchSummaries.add(contextSummary("SEMANTIC_REVIEW", batch.id(), result.context(), result.promptChars(), selected.size(), group));
                // Disjoint claim IDs; endpoint eligibility is evaluated against the frozen inventory.
                ReviewDelta change = applyReview(result.actions(), group, selected, reviewClaims,
                    frozenMentions, frozenClaims, semanticReviewAudit, retiredReviewAssertions,
                    reviewCanonicalNames, progress.runId(), batch.id(), result.context());
                reviewRequests++;
                reviewCorrections += change.corrected();
                reviewRemovals += change.removed();
                reviewFlags += change.flagged();
                reviewMergeSuggestions += change.mergeSuggestions();
                rejected += change.rejected();
                reviewRequestSummaries.add(Map.of("batch", batch.id(), "modelActionsReturned", change.returned(),
                    "appliedCorrections", change.corrected(), "appliedRemovals", change.removed(),
                    "appliedFlags", change.flagged(), "suggestedMerges", change.mergeSuggestions(),
                    "rejectedActions", change.rejected(), "rejectionReasons", change.reasons()));
                reviewActionsReturned += change.returned();
                reviewRejectedActions += change.rejected();
                change.reasons().forEach((reason, count) -> {
                    rejectionReasons.merge("semantic-review: " + reason, count, Integer::sum);
                    reviewRejectionReasons.merge(reason, count, Integer::sum);
                });
                completed++;
                LOG.warn("Semantic extraction REVIEW OUTCOME run={} batch={} modelActionsReturned={} corrected={} removed={} "
                        + "flagged={} mergeSuggestions={} rejectedActions={} reasons={}",
                    progress.runId(), batch.id(), change.returned(), change.corrected(), change.removed(),
                    change.flagged(), change.mergeSuggestions(), change.rejected(), change.reasons());
                logPhaseState("SEMANTIC_REVIEW_" + group.get(0).windowId(), mentions,
                    new ArrayList<>(reviewClaims.values()), rejected);
                if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                    mentions.size(), reviewClaims.size(), rejected, whitespaceRecovered,
                    "Semantic graph review"));
            }
            progress.finishPhase();
            reviewClaimsOmitted = Math.max(0, reviewClaimsEligible - reviewClaimsAssigned);
            if (reviewClaimsOmitted != 0) throw new IllegalStateException("Incomplete semantic review assignment");
            claims = new ArrayList<>(reviewClaims.values());
            logPhaseState("POST_SEMANTIC_REVIEW", mentions, claims, rejected);
            lastPhase = SemanticExtractionCheckpoint.Phase.REVIEW;
            if (onCheckpoint != null) onCheckpoint.accept(SemanticExtractionCheckpoint.capture(lastPhase,
                source, config, allSourceWindows, mentions, claims, verifiedAliases, retiredReviewAssertions,
                semanticReviewAudit, input, progress.runId(), model, reasoningEffort, completed, progress.retryAttempts(), rejected, LateSemanticIdentityResolution.EMPTY));
        }
        checkCancelled(cancelled);
        if (config.hierarchyEnrichment()) {
            List<Window> allWindows = planned.stream().map(batch -> batch.get(0)).toList();
            List<List<Window>> groups = allWindows.stream().map(List::of).toList();
            progress.begin("Hierarchy enrichment", groups.stream().map(SourceSemanticExtractionEngine::batchId).toList());
            List<SourceSemanticGraphBuilder.Mention> frozenMentions = List.copyOf(mentions);
            List<SourceSemanticGraphBuilder.Claim> frozenClaims = List.copyOf(claims);
            Map<String, String> frozenNames = Map.copyOf(reviewCanonicalNames);
            List<Callable<DiscoveryResult>> jobs = new ArrayList<>();
            for (List<Window> windows : groups) {
                jobs.add(() -> discoverBatch(windows, allSourceWindows, frozenMentions, frozenClaims,
                    frozenNames, precedingContext, config, responder, cancelled, progress, true));
            }
            List<DiscoveryResult> results = new ArrayList<>(executePhase(localExecutor, jobs,
                groups.stream().map(SourceSemanticExtractionEngine::batchId).toList(),
                "Hierarchy enrichment", cancelled, progress));
            // Retry only syntax-failed batches. A second scheduler wave gives every retry its
            // own normal network timeout/pacing slot (not the remainder of the first job timeout).
            List<Integer> retryIndices = new ArrayList<>();
            List<Callable<DiscoveryResult>> retryJobs = new ArrayList<>();
            List<String> retryIds = new ArrayList<>();
            for (int i = 0; i < results.size(); i++) {
                DiscoveryResult result = results.get(i);
                if (result.retryPrompt() == null) continue;
                String id = batchId(result.windows());
                progress.retry(id);
                retryIndices.add(i);
                retryIds.add(id);
                retryJobs.add(() -> retryEnrichment(result, frozenMentions, frozenClaims,
                    config, responder, cancelled, progress));
            }
            List<DiscoveryResult> retried = executePhase(localExecutor, retryJobs, retryIds,
                "Hierarchy enrichment JSON retry", cancelled, progress);
            for (int i = 0; i < retried.size(); i++) results.set(retryIndices.get(i), retried.get(i));
            for (DiscoveryResult result : results) {
                checkCancelled(cancelled);
                List<Window> windows = result.windows();
                contextBatchSummaries.add(contextSummary("HIERARCHY_ENRICHMENT", batchId(windows), result.context(), result.promptChars(), 0, windows));
                Parsed enriched = result.parsed();
                logPhaseCounts("HIERARCHY_ENRICHMENT", windows.get(0).windowId(),
                    Math.max(config.maxEntities(), LINKING_ENDPOINTS_PER_RELATION * config.maxRelations()),
                    config.maxRelations(), enriched.returnedEntities(), enriched.returnedRelations(),
                    enriched.mentions().size() - enriched.recoveredEndpointEntities(),
                    enriched.recoveredEndpointEntities(), enriched.claims().size(), enriched.rejectedRecords());
                rejected += enriched.rejectedRecords();
                endpointEntitiesRecovered += enriched.recoveredEndpointEntities();
                endpointKindsInferred += enriched.inferredEndpointKinds();
                endpointKindsUnresolved += enriched.unresolvedEndpointKinds();
                endpointKindConflicts += enriched.endpointKindConflicts();
                enriched.rejectionReasons().forEach((reason, count) -> rejectionReasons.merge(
                    "enrichment: " + reason, count, Integer::sum));
                Set<String> known = new HashSet<>();
                for (SourceSemanticGraphBuilder.Mention mention : mentions)
                    known.add(SourceSemanticGraphBuilder.nameKey(mention.name(), mention.kind()));
                for (SourceSemanticGraphBuilder.Claim claim : claims) {
                    known.add(SourceSemanticGraphBuilder.nameKey(claim.subject(), claim.subjectKind()));
                    known.add(SourceSemanticGraphBuilder.nameKey(claim.object(), claim.objectKind()));
                }
                Set<String> acceptedEndpoints = new HashSet<>();
                for (SourceSemanticGraphBuilder.Claim claim : enriched.claims()) {
                    String key = reviewAssertionKey(claim, reviewCanonicalNames);
                    if (retiredReviewAssertions.contains(key)) {
                        enrichmentRetiredAssertions++;
                        continue;
                    }
                    if (!config.lateIdentityReconciliation() && claim.subject().equalsIgnoreCase(claim.object())
                            && claim.subjectKind().equals(claim.objectKind())) {
                        reject(rejectionReasons, "enrichment: self relationship");
                        rejected++;
                        continue;
                    }
                    claims.add(new SourceSemanticGraphBuilder.Claim(claim.subject(),
                        claim.subjectKind(), claim.predicate(), claim.object(), claim.objectKind(),
                        claim.passageId(), claim.quote(), claim.offsetWithinPassage(),
                        claim.quoteParts(), "HIERARCHY_ENRICHMENT", claim.sourceWindowId()));
                    acceptedEndpoints.add(SourceSemanticGraphBuilder.nameKey(claim.subject(), claim.subjectKind()));
                    acceptedEndpoints.add(SourceSemanticGraphBuilder.nameKey(claim.object(), claim.objectKind()));
                    enrichmentClaims++;
                }
                for (SourceSemanticGraphBuilder.Mention mention : enriched.mentions()) {
                    String key = SourceSemanticGraphBuilder.nameKey(mention.name(), mention.kind());
                    // Preserve valid standalone mentions, but make expansion without an assertion visible.
                    if (known.add(key)) {
                        enrichmentNewEntities++;
                        if (!acceptedEndpoints.contains(key)) enrichmentStandaloneMentions++;
                    }
                    mentions.add(mention);
                }
                enrichmentRequests++;
                completed++;
                logPhaseState("HIERARCHY_ENRICHMENT_" + windows.get(0).windowId(),
                    mentions, claims, rejected);
                if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                    mentions.size(), claims.size(), rejected, whitespaceRecovered,
                    "Conceptual hierarchy enrichment"));
            }
            progress.finishPhase();
            lastPhase = SemanticExtractionCheckpoint.Phase.ENRICHMENT;
            if (onCheckpoint != null) onCheckpoint.accept(SemanticExtractionCheckpoint.capture(lastPhase,
                source, config, allSourceWindows, mentions, claims, verifiedAliases, retiredReviewAssertions,
                semanticReviewAudit, input, progress.runId(), model, reasoningEffort, completed, progress.retryAttempts(), rejected, LateSemanticIdentityResolution.EMPTY));
        }
        checkCancelled(cancelled);
        // A post-late barrier already contains normalized records and the identity overlay.
        if (input == null || input.after() != SemanticExtractionCheckpoint.Phase.LATE_IDENTITY) {
            KindReconciliation finalReconciliation = reconcileOtherKinds(mentions, claims);
            mentions = finalReconciliation.mentions();
            claims = finalReconciliation.claims();
            endpointKindsUpgraded += finalReconciliation.namesUpgraded();
            ClassificationReconciliation finalClasses = normalizeClassificationKinds(mentions, claims);
            mentions = new ArrayList<>(finalClasses.mentions());
            claims = new ArrayList<>(finalClasses.claims());
            classificationKindsCorrected += finalClasses.kindsCorrected();
            logPhaseState("FINAL_NORMALIZED_BEFORE_BUILD", mentions, claims, rejected);
        }
        LateSemanticIdentityResolution lateResolution = input != null && input.resolution() != null
            ? input.resolution().restore() : LateSemanticIdentityResolution.EMPTY;
        if (config.lateIdentityReconciliation()) {
            // Freeze the final discovery inventory. Requests propose identity
            // decisions only; no mutations until all required batches validate.
            LateSemanticIdentityReconciler reconciler = new LateSemanticIdentityReconciler(
                allSourceWindows, mentions, claims, reviewCanonicalNames, cancelled);
            List<LateSemanticIdentityReconciler.Batch> lateBatches = reconciler.plan(cancelled);
            LOG.warn("Semantic late identity PLAN requests={} counts={}", lateBatches.size(), reconciler.planCounts());
            total = total - allSourceWindows.size() + lateBatches.size();
            progress.setTotalPlanned(total);
            progress.begin("Late identity reconciliation", lateBatches.stream()
                .map(LateSemanticIdentityReconciler.Batch::id).toList());
            String template = lateBatches.isEmpty() ? null : Prompts.loadKnowledgeGraphLateIdentityPrompt();
            List<Callable<List<SourceSemanticLateIdentityResponse.Action>>> jobs = new ArrayList<>();
            for (var batch : lateBatches) {
                jobs.add(() -> lateIdentityBatch(batch, template, responder, cancelled, progress));
            }
            List<List<SourceSemanticLateIdentityResponse.Action>> results = executePhase(localExecutor,
                jobs, lateBatches.stream().map(LateSemanticIdentityReconciler.Batch::id).toList(),
                "Late identity reconciliation", cancelled, progress);
            for (int i = 0; i < lateBatches.size(); i++) {
                checkCancelled(cancelled);
                var batch = lateBatches.get(i);
                reconciler.accept(batch, results.get(i), cancelled);
                completed++;
                if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                    mentions.size(), claims.size(), rejected, whitespaceRecovered, "Late identity reconciliation"));
            }
            lateResolution = reconciler.resolve(lateBatches.size(), cancelled);
            int lateRejected = ((Number) lateResolution.metrics.get("lateIdentityRejectedActions")).intValue();
            rejected += lateRejected;
            // Counts and controlled rejection reasons only, never source content.
            LOG.warn("Semantic late identity COMPLETE requests={} occurrenceGroups={} pairs={} merges={} distinctions={} flags={} rejected={}",
                lateBatches.size(), lateResolution.metrics.get("lateIdentityOccurrenceGroups"),
                lateResolution.metrics.get("lateIdentityCandidatePairs"), lateResolution.metrics.get("lateIdentityMerges"),
                lateResolution.metrics.get("lateIdentityDistinctions"), lateResolution.metrics.get("lateIdentityFlags"), lateRejected);
            @SuppressWarnings("unchecked")
            Map<String, Integer> lateReasons = (Map<String, Integer>) lateResolution.metrics.get("lateIdentityRejectionReasons");
            lateReasons.forEach((key, count) -> rejectionReasons.merge("late-identity: " + key, count, Integer::sum));
            progress.finishPhase();
            lastPhase = SemanticExtractionCheckpoint.Phase.LATE_IDENTITY;
            if (onCheckpoint != null) onCheckpoint.accept(SemanticExtractionCheckpoint.capture(lastPhase,
                source, config, allSourceWindows, mentions, claims, verifiedAliases, retiredReviewAssertions,
                semanticReviewAudit, input, progress.runId(), model, reasoningEffort, completed, progress.retryAttempts(), rejected, lateResolution));
        }
        checkCancelled(cancelled);
        progress.building();
        GraphDirectedCollection graph = SourceSemanticGraphBuilder.build(source, model,
            mentions, claims, rejected, verifiedAliases, lateResolution, cancelled, input == null ? null : input.parentGraph());
        for (var node : graph.getNodes()) {
            if ("OTHER".equals(node.getNodeKind())) {
                node.getProperties().put("entityKindReviewRecommended", true);
            }
        }
        // Record the actual runtime settings for later comparisons and audits.
        if (graph.getRunProvenance() != null) {
            Map<String, Object> params = new java.util.LinkedHashMap<>(
                graph.getRunProvenance().getParameters());
            params.put("windowStrategy", config.windowStrategy().name());
            params.put("maxWindowCharacters", config.maxWindowCharacters());
            params.put("overlapCharacters", config.overlapCharacters());
            params.put("maxEntitiesPerRequest", config.maxEntities());
            params.put("maxRelationsPerRequest", config.maxRelations());
            params.put("extractionRequests", completed);
            params.put("extractionExecutionId", progress.runId());
            params.put("extractionPhaseInputPolicy", "FROZEN_PHASE_SNAPSHOT_ORDERED_COMMIT");
            if (config.lateIdentityReconciliation()) params.put("lateIdentityCandidatePolicy", "SOURCE_EXPLICIT_ALIAS_AND_CONFLICTING_SCOPE_V1");
            if (reasoningEffort != null) params.put("reasoningEffort", reasoningEffort);
            params.put("extractionRejectionReasons", Map.copyOf(rejectionReasons));
            params.put("aliasWhitespaceRecoveredEvidenceRecords", whitespaceRecovered);
            params.put("quoteValidation", "NONE_FOR_ENTITIES_AND_RELATIONSHIPS");
            params.put("sourceLocatorPolicy", "KNOWN_WINDOW_REQUIRED; PASSAGE_OPTIONAL; WINDOW_ONLY_ON_UNRESOLVED_PASSAGE; REPORTED_QUOTE_UNVERIFIED");
            params.put("sourceWindowManifest", windowManifest(allSourceWindows));
            params.put("windowOnlyMentionRecords", mentions.stream().filter(m -> m.passageId() == null).count());
            params.put("windowOnlyClaimRecords", claims.stream().filter(c -> c.passageId() == null).count());
            params.put("hierarchyEnrichmentJsonRetries", progress.retryAttempts());
            params.put("extractionNetworkAttempts", completed + progress.retryAttempts());
            params.put("documentWideAnalysis", config.documentWideAnalysis());
            params.put("initialIdentityReconciliationEnabled", config.initialIdentityReconciliation());
            params.put("documentLinkingEnabled", config.documentLinking());
            params.put("semanticReviewEnabled", config.semanticReview());
            params.put("hierarchyEnrichmentEnabled", config.hierarchyEnrichment());
            params.put("lateIdentityReconciliationEnabled", config.lateIdentityReconciliation());
            params.put("acceptedExplicitEntityAliases", verifiedAliases.size());
            params.put("documentLinkCandidateClaims", documentLinkClaims);
            params.put("documentHierarchyCandidateClaims", documentHierarchyClaims);
            params.put("documentCatalogNamesOmitted", contextNamesOmitted);
            params.put("initialIdentityCatalogNamesOmitted", identityCatalogNamesOmitted);
            params.put("relationEndpointEntitiesRecovered", endpointEntitiesRecovered);
            params.put("relationEndpointKindsInferred", endpointKindsInferred);
            params.put("relationEndpointKindsUnresolved", endpointKindsUnresolved);
            params.put("relationEndpointKindConflicts", endpointKindConflicts);
            params.put("unresolvedKindsUpgradedFromLaterEvidence", endpointKindsUpgraded);
            params.put("newDocumentLinkEntities", newDocumentLinkEntities);
            params.put("classificationEndpointKindsNormalized", classificationKindsCorrected);
            params.put("classificationKindPolicy", "INSTANCE_OF object and SUBCLASS_OF endpoints are CLASS; no new classification edges inferred");
            params.put("endpointIdentityPolicy", lateResolution != LateSemanticIdentityResolution.EMPTY
                ? "Occurrence-aware late reconciliation; source-anchored decisions; unresolved context flagged"
                : "Exact normalized names and unique known kinds only; explicit kind conflicts remain separate");
            params.put("semanticReviewRequests", reviewRequests);
            params.put("semanticReviewClaimsOmittedFromPrompt", reviewClaimsOmitted);
            params.put("semanticReviewCorrectedClaims", reviewCorrections);
            params.put("semanticReviewRemovedClaims", reviewRemovals);
            params.put("semanticReviewFlaggedClaims", reviewFlags);
            params.put("semanticReviewMergeSuggestions", reviewMergeSuggestions);
            params.put("semanticReviewModelActionsReturned", reviewActionsReturned);
            params.put("semanticReviewRejectedActions", reviewRejectedActions);
            params.put("semanticReviewRejectionReasons", Map.copyOf(reviewRejectionReasons));
            params.put("semanticReviewRequestSummaries", List.copyOf(reviewRequestSummaries));
            params.put("semanticReviewAudit", List.copyOf(semanticReviewAudit));
            params.put("reviewPolicy", "LLM proposals; not source-verified or human-approved; identity merges review-only");
            params.put("hierarchyEnrichmentRequests", enrichmentRequests);
            params.put("hierarchyEnrichmentCandidateClaims", enrichmentClaims);
            params.put("hierarchyEnrichmentRetiredAssertionsSkipped", enrichmentRetiredAssertions);
            params.put("hierarchyEnrichmentNewIdentities", enrichmentNewEntities);
            params.put("hierarchyEnrichmentStandaloneNewIdentities", enrichmentStandaloneMentions);
            params.put("semanticReviewEligibleClaims", reviewClaimsEligible);
            params.put("semanticReviewAssignedClaims", reviewClaimsAssigned);
            params.put("contextBatchPolicy", "PRIMARY_SOURCE_WINDOW_RELEVANT_TYPED_NEIGHBORHOOD_V1");
            params.put("contextBatchSummaries", List.copyOf(contextBatchSummaries));
            if (input != null) {
                boolean reconstructedInput = input.parentGraph() != null && input.history().isEmpty();
                params.put("extractionInputMode", reconstructedInput ? "RECONSTRUCTED_GRAPH" : "EXACT_PHASE_CHECKPOINT");
                params.put("resumedAfterPhase", reconstructedInput ? "RECONSTRUCTED_FINAL_GRAPH" : input.after().name());
                params.put("originReconstructedGraph", input.parentGraph() != null);
                params.put("inheritedCandidateMentions", input.mentions().size());
                params.put("inheritedCandidateClaims", input.claims().size());
                params.put("inheritedReviewAuditCount", inheritedReviewAuditCount);
                params.put("inheritedRetiredAssertionCount", input.retiredAssertions().size());
                params.put("priorExecutionSegments", input.history());
                params.put("identityResolutionReplay", input.after() == SemanticExtractionCheckpoint.Phase.LATE_IDENTITY);
                if (input.resolution() != null) {
                    params.put("inheritedLateIdentityMetrics", input.resolution().metrics());
                    // Current execution made no late identity requests. Other late metrics describe the retained overlay.
                    params.put("lateIdentityRequests", 0);
                    params.put("lateIdentityRejectedActions", 0);
                    params.put("lateIdentityRejectionReasons", Map.of());
                }
                if (input.parentGraph() != null) SemanticGraphRefinement.attachLineage(graph, input.parentGraph(), params);
                // An assertion can have contributors from multiple executions. Do not label all inherited evidence
                // as having been extracted by this execution's model.
                for (var edge : graph.getEdges()) {
                    edge.getRelationship().getProperties().remove("extractionModel");
                    edge.getRelationship().getProperties().put("extractionModelAttribution", "SEE_EXECUTION_AND_PARENT_PROVENANCE");
                }
            }
            graph.getRunProvenance().setParameters(params);
        }
        if (enrichmentRetiredAssertions > 0) LOG.warn("Semantic enrichment skipped {} assertions retired by review", enrichmentRetiredAssertions);
        LOG.warn("Semantic extraction GRAPH BUILT requests={} entities={} relations={} rejected={}",
            completed, graph.getNodes().size(), graph.getEdges().size(), rejected);
        if (graph.getEdges().isEmpty()) {
            throw new IllegalStateException("No canonical relationships were extracted. "
                + "The source may lack explicit relationships or the selected model may not follow "
                + "the requested JSON contract. Completed " + completed + " model requests; "
                + "rejected " + rejected + " model records.");
        }
        return new Result(graph, completed, mentions.size(), claims.size(), rejected,
            rejectionReasons, whitespaceRecovered, verifiedAliases.size(), documentLinkClaims,
            documentHierarchyClaims, contextNamesOmitted, endpointEntitiesRecovered,
            endpointKindsInferred, endpointKindsUnresolved, endpointKindConflicts,
            endpointKindsUpgraded, newDocumentLinkEntities, reviewRequests,
            reviewCorrections, reviewRemovals, reviewFlags, reviewMergeSuggestions,
            enrichmentRequests, enrichmentClaims, enrichmentNewEntities);
    }

    static List<Map<String, Object>> windowManifest(List<Window> windows) {
        return windows.stream().map(w -> Map.<String, Object>of(
            "windowId", w.windowId(), "segments", w.segments().stream().map(seg -> Map.of(
                "passageId", seg.passageId(), "offsetWithinPassage", seg.offsetWithinPassage(),
                "length", seg.endInWindow() - seg.startInWindow())).toList())).toList();
    }

    public static int remainingRequestCount(SourceDocumentSnapshot source, KnowledgeGraphExtractionConfig config,
            SemanticExtractionCheckpoint input) {
        if (input == null) return requestCount(source, config);
        return requestCount(source, input.remaining(config)) - input.windows().size();
    }

    private static String batchId(List<Window> windows) {
        return windows.size() == 1 ? windows.get(0).windowId()
            : windows.get(0).windowId() + "-" + windows.get(windows.size() - 1).windowId();
    }

    private record DiscoveryResult(List<Window> windows, BatchContext context, int promptChars,
            Parsed parsed, String retryPrompt) { }
    private record ReviewWorkResult(ReviewBatch batch, BatchContext context, int promptChars,
            List<SourceSemanticReviewResponse.Action> actions) { }

    private static <T> List<T> executePhase(LocalExecutor executor, List<Callable<T>> jobs,
            List<String> ids, String phase, BooleanSupplier cancelled,
            SemanticExtractionProgress progress) throws Exception {
        if (jobs.isEmpty()) return List.of();
        try {
            List<T> results = executor.execute(List.copyOf(jobs), cancelled);
            checkCancelled(cancelled);
            if (results.size() != jobs.size()) throw new IllegalStateException("Incomplete " + phase + " results");
            return results;
        } catch (LocalRequestFailure failure) {
            String id = ids.get(failure.index());
            progress.failed(id);
            throw new IllegalStateException(phase + " failed in " + id + ": " + failure.getMessage()
                + "; no partial graph was published", failure);
        }
    }

    private static DiscoveryResult discoverBatch(List<Window> windows, List<Window> allWindows,
            List<SourceSemanticGraphBuilder.Mention> mentions, List<SourceSemanticGraphBuilder.Claim> claims,
            Map<String, String> canonical, Map<String, Map<String, String>> preceding,
            KnowledgeGraphExtractionConfig config, Responder responder, BooleanSupplier cancelled,
            SemanticExtractionProgress progress, boolean enrichment) throws Exception {
        String id = batchId(windows);
        String phase = enrichment ? "HIERARCHY_ENRICHMENT" : "DOCUMENT_LINKING";
        try {
            checkCancelled(cancelled);
            BatchContext context = batchContext(windows.get(0), allWindows, mentions, claims,
                List.of(), canonical, preceding);
            String prompt = enrichment ? enrichmentPrompt(windows, context, config) : linkingPrompt(windows, context, config);
            logPhaseStart(phase, windows);
            String response = request(progress, id, responder, prompt, cancelled);
            Parsed parsed;
            try {
                parsed = parseDiscovery(response, windows, mentions, claims, config);
            } catch (JsonParseException syntax) {
                if (!enrichment) throw syntax;
                LOG.warn("Semantic enrichment JSON RETRY batch={} diagnostic={} maxAdditionalAttempts=1",
                    id, responseContractDiagnostic(syntax));
                progress.retryPending(id);
                return new DiscoveryResult(windows, context, prompt.length(), null, prompt);
            }
            checkCancelled(cancelled);
            progress.validated(id);
            return new DiscoveryResult(windows, context, prompt.length(), parsed, null);
        } catch (JsonProcessingException | IllegalArgumentException malformed) {
            progress.failed(id);
            throw new IllegalStateException("Semantic batch " + id + ": " + responseContractDiagnostic(malformed), malformed);
        } catch (Exception failure) {
            if (!cancelled.getAsBoolean() && !(failure instanceof CancellationException)
                    && !(failure instanceof InterruptedException)) progress.failed(id);
            throw failure;
        }
    }

    private static Parsed parseDiscovery(String response, List<Window> windows,
            List<SourceSemanticGraphBuilder.Mention> mentions, List<SourceSemanticGraphBuilder.Claim> claims,
            KnowledgeGraphExtractionConfig config) throws JsonProcessingException {
        return parseBatch(response, windows, mentions, claims,
            Math.max(config.maxEntities(), LINKING_ENDPOINTS_PER_RELATION * config.maxRelations()),
            config.maxRelations(), true);
    }

    private static DiscoveryResult retryEnrichment(DiscoveryResult first,
            List<SourceSemanticGraphBuilder.Mention> mentions, List<SourceSemanticGraphBuilder.Claim> claims,
            KnowledgeGraphExtractionConfig config, Responder responder, BooleanSupplier cancelled,
            SemanticExtractionProgress progress) throws Exception {
        String id = batchId(first.windows());
        try {
            String response = request(progress, id, responder, first.retryPrompt()
                + "\nJSON FORMAT RETRY: Return one complete valid JSON object only. Escape quotation marks, backslashes and line breaks inside strings. No trailing commas or commentary. Keep supporting quotations short. Preserve all supported records.", cancelled);
            Parsed parsed = parseDiscovery(response, first.windows(), mentions, claims, config);
            checkCancelled(cancelled);
            progress.validated(id);
            return new DiscoveryResult(first.windows(), first.context(), first.promptChars(), parsed, null);
        } catch (JsonProcessingException | IllegalArgumentException malformed) {
            progress.failed(id);
            throw new IllegalStateException("Semantic batch " + id + ": " + responseContractDiagnostic(malformed), malformed);
        }
    }

    private static ReviewWorkResult reviewBatch(ReviewBatch batch, List<Window> allWindows,
            List<SourceSemanticGraphBuilder.Mention> mentions, List<SourceSemanticGraphBuilder.Claim> claims,
            Map<String, String> canonical, Map<String, Map<String, String>> preceding,
            Responder responder, BooleanSupplier cancelled, SemanticExtractionProgress progress) throws Exception {
        String id = batch.id();
        try {
            checkCancelled(cancelled);
            List<Window> group = batch.windows();
            BatchContext context = batchContext(group.get(0), allWindows, mentions, claims,
                batch.claims().values(), canonical, preceding);
            String prompt = reviewPrompt(group, batch.claims(), context);
            logPhaseStart("SEMANTIC_REVIEW", group);
            String response = request(progress, id, responder, prompt, cancelled);
            var payload = readResponse(response, SourceSemanticReviewResponse.class);
            var actions = recordsOrEmpty(payload.actions(), "review", id, "actions");
            if (actions.size() > MAX_RESPONSE_REVIEW_OR_ALIAS_RECORDS)
                throw new IllegalArgumentException("Response contract: review actions exceed parser safety ceiling");
            checkCancelled(cancelled);
            progress.validated(id);
            return new ReviewWorkResult(batch, context, prompt.length(), actions);
        } catch (JsonProcessingException | IllegalArgumentException malformed) {
            progress.failed(id);
            throw new IllegalStateException("Semantic batch " + id + ": " + responseContractDiagnostic(malformed), malformed);
        }
    }

    private static List<SourceSemanticLateIdentityResponse.Action> lateIdentityBatch(
            LateSemanticIdentityReconciler.Batch batch, String template, Responder responder,
            BooleanSupplier cancelled, SemanticExtractionProgress progress) throws Exception {
        String id = batch.id();
        try {
            checkCancelled(cancelled);
            String prompt = Prompts.insertKnowledgeGraphLateIdentityVariables(template,
                MAPPER.writeValueAsString(batch.payload()));
            String response = request(progress, id, responder, prompt, cancelled);
            var payload = readResponse(response, SourceSemanticLateIdentityResponse.class);
            var actions = recordsOrEmpty(payload.actions(), "late identity", id, "actions");
            if (actions.size() > MAX_RESPONSE_REVIEW_OR_ALIAS_RECORDS)
                throw new IllegalArgumentException("Response contract: late identity actions exceed parser safety ceiling");
            checkCancelled(cancelled);
            progress.validated(id);
            return actions;
        } catch (JsonProcessingException | IllegalArgumentException malformed) {
            progress.failed(id);
            throw new IllegalStateException("Semantic batch " + id + ": " + responseContractDiagnostic(malformed), malformed);
        }
    }

    private static String request(SemanticExtractionProgress progress, String id,
            Responder responder, String prompt, BooleanSupplier cancelled) throws Exception {
        checkCancelled(cancelled);
        progress.start(id);
        try {
            String response = responder.respond(prompt);
            checkCancelled(cancelled);
            progress.response(id);
            return response;
        } catch (Exception failure) {
            if (!cancelled.getAsBoolean() && !(failure instanceof CancellationException)
                    && !(failure instanceof InterruptedException)) progress.failed(id);
            throw failure;
        }
    }

    private static Parsed extractLocal(List<Window> batch, String template, String locatorContract, Map<String, String> preceding,
            KnowledgeGraphExtractionConfig config, Responder responder, BooleanSupplier cancelled,
            SemanticExtractionProgress progress) throws Exception {
        String id = batchId(batch);
        logPhaseStart("LOCAL_EXTRACTION", batch);
        try {
            String response = request(progress, id, responder, prompt(batch, config, template, locatorContract) + "\nPRECEDING SOURCE CONTEXT ONLY (not evidence for this request):\n" + MAPPER.writeValueAsString(preceding), cancelled);
            Parsed parsed = parseBatch(response, batch, List.of(), List.of(),
                config.maxEntities(), config.maxRelations(), false);
            checkCancelled(cancelled);
            progress.validated(id);
            return parsed;
        } catch (OutputTruncatedException truncated) {
            progress.failed(id);
            throw new IllegalStateException("Knowledge extraction stopped at window " + id
                + ": " + truncated.getMessage() + ". No automatic retries were made.", truncated);
        } catch (JsonProcessingException | IllegalArgumentException malformed) {
            progress.failed(id);
            throw new IllegalStateException("Knowledge extraction stopped at window " + id
                + ": " + responseContractDiagnostic(malformed) + ". No automatic retries were made.", malformed);
        } catch (Exception failure) {
            if (!cancelled.getAsBoolean() && !(failure instanceof CancellationException)
                    && !(failure instanceof InterruptedException)) progress.failed(id);
            throw failure;
        }
    }

    /**
     * Phase-level diagnostics use Trinity's existing SLF4J configuration.
     * No source text, quotes, prompts, model responses or filesystem operations.
     */
    private static void logPhaseStart(String phase, List<Window> windows) {
        LOG.warn("Semantic extraction PHASE START phase={} windows={}", phase,
            windows.stream().map(Window::windowId).toList());
    }

    /** Report the prompt targets separately from returned/accepted records. */
    private static void logPhaseCounts(String phase, String windowId,
            int targetEntities, int targetRelations,
            int returnedEntities, int returnedRelations, int acceptedEntities,
            int recoveredEndpointEntities, int acceptedRelations, int rejectedRecords) {
        LOG.warn("Semantic extraction COUNTS phase={} window={} entityTarget={} relationTarget={} "
                + "returnedEntities={} returnedRelations={} acceptedEntities={} "
                + "recoveredEndpoints={} acceptedRelations={} rejected={} "
                + "entityOverTarget={} relationOverTarget={}",
            phase, windowId, targetEntities, targetRelations, returnedEntities, returnedRelations,
            acceptedEntities, recoveredEndpointEntities, acceptedRelations, rejectedRecords,
            Math.max(0, returnedEntities - targetEntities),
            Math.max(0, returnedRelations - targetRelations));
    }

    /** Aggregates only; never includes entity names, evidence or other source content. */
    private static void logPhaseState(String stage,
            List<SourceSemanticGraphBuilder.Mention> mentions,
            List<SourceSemanticGraphBuilder.Claim> claims, int rejected) {
        Map<String, Integer> kinds = new LinkedHashMap<>();
        Map<String, Integer> predicates = new LinkedHashMap<>();
        Map<String, Integer> originStages = new LinkedHashMap<>();
        for (var mention : mentions) kinds.merge(mention.kind(), 1, Integer::sum);
        for (var claim : claims) {
            predicates.merge(claim.predicate(), 1, Integer::sum);
            originStages.merge(claim.extractionStage(), 1, Integer::sum);
        }
        LOG.warn("Semantic extraction PHASE STATE stage={} mentions={} claims={} rejected={} "
                + "kinds={} predicates={} claimOrigins={}",
            stage, mentions.size(), claims.size(), rejected, kinds, predicates, originStages);
    }

    private static List<NamedEvidence> nameCatalog(
            List<SourceSemanticGraphBuilder.Mention> mentions,
            List<SourceSemanticGraphBuilder.Claim> claims, List<Window> windows) {
        Map<String, NamedEvidence> names = new LinkedHashMap<>();
        for (SourceSemanticGraphBuilder.Mention mention : mentions) {
            addName(names, windows, mention.name(), mention.kind(), mention.passageId(),
                mention.offsetWithinPassage(), mention.quote(), mention.sourceWindowId());
        }
        for (SourceSemanticGraphBuilder.Claim claim : claims) {
            addName(names, windows, claim.subject(), claim.subjectKind(), claim.passageId(),
                claim.offsetWithinPassage(), claim.quote(), claim.sourceWindowId());
            addName(names, windows, claim.object(), claim.objectKind(), claim.passageId(),
                claim.offsetWithinPassage(), claim.quote(), claim.sourceWindowId());
        }
        return List.copyOf(names.values());
    }

    private static void addName(Map<String, NamedEvidence> names, List<Window> windows,
            String name, String kind, String passageId, int offset, String quote, String windowId) {
        String key = SourceSemanticGraphBuilder.nameKey(name, kind);
        if (names.containsKey(key)) return;
        if (offset < 0) {
            for (Window window : windows) {
                if (window.windowId().equals(windowId)) {
                    names.put(key, new NamedEvidence(name, kind, windowId, quote == null ? "" : quote));
                    return;
                }
            }
        }
        for (Window window : windows) {
            for (Segment segment : window.segments()) {
                if (!segment.passageId().equals(passageId)
                        || offset < segment.offsetWithinPassage()
                        || offset >= segment.offsetWithinPassage()
                            + segment.endInWindow() - segment.startInWindow()) continue;
                int inWindow = segment.startInWindow() + offset - segment.offsetWithinPassage();
                int excerptStart = Math.max(0, inWindow - 100);
                int excerptEnd = Math.min(window.text().length(),
                    inWindow + Math.min(quote.length(), 260) + 100);
                names.put(key, new NamedEvidence(name, kind, window.windowId(),
                    window.text().substring(excerptStart, excerptEnd)));
                return;
            }
        }
        // No invented source locator; this name can still appear in linking catalog.
        names.put(key, new NamedEvidence(name, kind, "", ""));
    }

    private static IdentityPass resolveIdentities(List<NamedEvidence> catalog,
            List<Window> windows, Responder responder, BooleanSupplier cancelled) throws Exception {
        // A compact first-pass inventory, not a full text re-read. For very large
        // sources, only bounded candidates are proposed; omissions are reported.
        List<Map<String, Object>> supplied = new ArrayList<>();
        for (NamedEvidence entry : catalog) {
            if (supplied.size() >= MAX_GLOBAL_CONTEXT_ENTITIES) break;
            supplied.add(Map.of("name", entry.name(), "kind", entry.kind(),
                "windowId", entry.windowId(), "quote", entry.quote()));
        }
        String prompt = Prompts.insertKnowledgeGraphIdentityVariables(
            Prompts.loadKnowledgeGraphIdentityPrompt(), MAPPER.writeValueAsString(supplied));
        String response = responder.respond(prompt);
        checkCancelled(cancelled);
        SourceSemanticIdentityResponse payload = readResponse(response, SourceSemanticIdentityResponse.class);
        List<SourceSemanticIdentityResponse.Alias> aliases = recordsOrEmpty(payload.aliases(), "identity", batchId(windows), "aliases");
        if (aliases.size() > MAX_RESPONSE_REVIEW_OR_ALIAS_RECORDS) {
            throw new IllegalArgumentException("Response contract: aliases[] exceeds parser safety ceiling "
                + MAX_RESPONSE_REVIEW_OR_ALIAS_RECORDS);
        }
        Map<String, NamedEvidence> known = new LinkedHashMap<>();
        for (NamedEvidence item : catalog.stream().limit(MAX_GLOBAL_CONTEXT_ENTITIES).toList()) {
            known.put(SourceSemanticGraphBuilder.nameKey(item.name(), item.kind()), item);
        }
        List<SourceSemanticGraphBuilder.SupportedAlias> accepted = new ArrayList<>();
        Map<String, Integer> reasons = new LinkedHashMap<>();
        Set<String> usedAliases = new HashSet<>();
        Set<String> usedCanonicals = new HashSet<>();
        for (SourceSemanticIdentityResponse.Alias value : aliases) {
            if (value == null) {
                reject(reasons, "identity: invalid alias record");
                continue;
            }
            if (!validName(value.alias()) || !validName(value.canonical()) || kind(value.kind()) == null) {
                reject(reasons, "identity: invalid names or kind");
                continue;
            }
            String aliasKey = SourceSemanticGraphBuilder.nameKey(value.alias(), value.kind());
            String canonKey = SourceSemanticGraphBuilder.nameKey(value.canonical(), value.kind());
            if (aliasKey.equals(canonKey) || !known.containsKey(aliasKey) || !known.containsKey(canonKey)) {
                reject(reasons, "identity: unknown or equivalent entity names");
                continue;
            }
            if (usedAliases.contains(aliasKey) || usedAliases.contains(canonKey)
                    || usedCanonicals.contains(aliasKey)) {
                reject(reasons, "identity: conflicting or chained alias");
                continue;
            }
            String quoted = value.quote();
            if (!explicitEquivalence(quoted, value.alias(), value.canonical())) {
                reject(reasons, "identity: no explicit two-name equivalence in quote");
                continue;
            }
            AnchorResult anchor = anchor(windows, value.windowId(), null, quoted);
            if (anchor.rejectionReason() != null) {
                reject(reasons, "identity: " + anchor.rejectionReason());
                continue;
            }
            accepted.add(new SourceSemanticGraphBuilder.SupportedAlias(value.alias(),
                value.canonical(), value.kind(), anchor.match().quote(), anchor.match().parts()));
            usedAliases.add(aliasKey);
            usedCanonicals.add(canonKey);
        }
        return new IdentityPass(List.copyOf(accepted), Map.copyOf(reasons));
    }

    static boolean explicitEquivalence(String quote, String alias, String canonical) {
        if (quote == null || quote.isBlank() || quote.length() > 1200) return false;
        String normalized = quote.toLowerCase(Locale.ROOT);
        String aliasText = alias.strip().toLowerCase(Locale.ROOT);
        String canonicalText = canonical.strip().toLowerCase(Locale.ROOT);
        int aliasAt = normalized.indexOf(aliasText);
        int canonicalAt = normalized.indexOf(canonicalText);
        if (aliasAt < 0 || canonicalAt < 0 || Math.abs(aliasAt - canonicalAt) > 180) return false;
        if (Set.of("company", "the company", "system", "the system", "organization",
                "office", "the office", "enterprise", "the enterprise", "it").contains(aliasText)) {
            return false;
        }
        int afterEarlier = aliasAt < canonicalAt
            ? aliasAt + aliasText.length() : canonicalAt + canonicalText.length();
        int beforeLater = Math.max(aliasAt, canonicalAt);
        String between = afterEarlier <= beforeLater
            ? normalized.substring(afterEarlier, beforeLater) : "";
        boolean explicitSignal = between.contains("also known as")
            || between.contains("referred to as") || between.contains("hereinafter")
            || between.contains("abbreviated") || between.contains("stands for")
            || between.contains("short for") || between.contains("also called");
        boolean adjacentParenthesis = normalized.contains(aliasText + " (")
            && normalized.contains("(" + canonicalText + ")")
            || normalized.contains(canonicalText + " (")
            && normalized.contains("(" + aliasText + ")");
        return explicitSignal || adjacentParenthesis;
    }

    /** Only selected claims are mutable; other relationships are context, not review targets. */
    private record ReviewBatch(String id, List<Window> windows,
            Map<String, SourceSemanticGraphBuilder.Claim> claims) { }
    private record BatchContext(String primaryWindowId, List<Map<String, Object>> entities,
            List<Map<String, Object>> claims, List<Map<String, Object>> excerpts,
            Map<String, String> preceding, int catalogSize, int candidateClaims) { }
    private record ContextEntity(String name, String kind, Set<String> windows) { }

    private static boolean hierarchical(SourceSemanticGraphBuilder.Claim claim) {
        return Set.of("INSTANCE_OF", "PART_OF", "SUBCLASS_OF").contains(claim.predicate());
    }

    private static String contextKey(String name, String kind, Map<String, String> aliases) {
        return reviewEntityKey(name, kind, aliases);
    }

    private static Set<String> endpoints(SourceSemanticGraphBuilder.Claim c, Map<String, String> aliases) {
        Set<String> keys = new HashSet<>();
        keys.add(contextKey(c.subject(), c.subjectKind(), aliases));
        keys.add(contextKey(c.object(), c.objectKind(), aliases));
        return keys;
    }

    private static int reviewCost(SourceSemanticGraphBuilder.Claim c) {
        // A character-budget approximation, not a tokenizer or hard response limit.
        return 350 + c.subject().length() + c.object().length() + c.quote().length();
    }

    /** Partition by evidence window, hierarchy priority and shared endpoints; never omit a claim. */
    private static List<ReviewBatch> reviewBatches(List<Window> windows,
            Map<String, SourceSemanticGraphBuilder.Claim> claims) {
        Map<String, List<Map.Entry<String, SourceSemanticGraphBuilder.Claim>>> byWindow = new LinkedHashMap<>();
        for (Window window : windows) byWindow.put(window.windowId(), new ArrayList<>());
        for (var entry : claims.entrySet()) {
            var bucket = byWindow.get(entry.getValue().sourceWindowId());
            if (bucket == null) throw new IllegalStateException("Review claim has no recognized source window");
            bucket.add(entry);
        }
        List<ReviewBatch> result = new ArrayList<>();
        Set<String> assigned = new HashSet<>();
        for (Window window : windows) {
            var remaining = byWindow.get(window.windowId());
            remaining.sort(java.util.Comparator.comparingInt(e -> hierarchical(e.getValue()) ? 0 : 1));
            int ordinal = 0;
            while (!remaining.isEmpty()) {
                Map<String, SourceSemanticGraphBuilder.Claim> selected = new LinkedHashMap<>();
                Set<String> keys = new HashSet<>();
                int chars = 0;
                while (!remaining.isEmpty() && selected.size() < REVIEW_CLAIM_TARGET) {
                    // Prefer the same hierarchy/functional tier and shared typed endpoints.
                    int tier = hierarchical(remaining.get(0).getValue()) ? 0 : 1;
                    int best = -1, bestScore = -1;
                    for (int i = 0; i < remaining.size(); i++) {
                        var c = remaining.get(i).getValue();
                        if ((hierarchical(c) ? 0 : 1) != tier) break;
                        if (!selected.isEmpty() && chars + reviewCost(c) > REVIEW_CLAIM_CONTEXT_CHARS) continue;
                        int score = 0;
                        for (String key : endpoints(c, Map.of())) if (keys.contains(key)) score++;
                        if (score > bestScore) { best = i; bestScore = score; }
                        if (score == 2) break;
                    }
                    if (best < 0) break;
                    var entry = remaining.remove(best);
                    if (!assigned.add(entry.getKey())) throw new IllegalStateException("Duplicate review claim assignment");
                    selected.put(entry.getKey(), entry.getValue());
                    keys.addAll(endpoints(entry.getValue(), Map.of()));
                    chars += reviewCost(entry.getValue());
                }
                List<Window> evidenceWindows = new ArrayList<>(List.of(window));
                // Current extraction records have one reported evidence window. Preserve additional
                // passage contexts if a claim ever carries multi-passage evidence.
                Set<String> covered = new HashSet<>();
                for (Segment part : window.segments()) covered.add(part.passageId());
                for (var c : selected.values()) for (var part : c.quoteParts()) {
                    if (part.passageId() == null || covered.contains(part.passageId())) continue;
                    Window additional = windows.stream().filter(w -> w.segments().stream()
                        .anyMatch(seg -> seg.passageId().equals(part.passageId()))).findFirst()
                        .orElseThrow(() -> new IllegalStateException("Review evidence passage has no source window"));
                    if (!evidenceWindows.contains(additional)) evidenceWindows.add(additional);
                    for (Segment seg : additional.segments()) covered.add(seg.passageId());
                }
                // If another window has directly adjacent assertions, include its full source
                // when the combined input is bounded. Otherwise the contextual excerpts can
                // motivate flags; they cannot supply evidence for a correction.
                int sourceChars = evidenceWindows.stream().mapToInt(w -> w.text().length()).sum();
                Map<String, Integer> scores = new LinkedHashMap<>();
                for (var other : claims.values()) {
                    if (window.windowId().equals(other.sourceWindowId())) continue;
                    if (endpoints(other, Map.of()).stream().anyMatch(keys::contains))
                        scores.merge(other.sourceWindowId(), 1, Integer::sum);
                }
                Window additional = null;
                int bestScore = 0;
                for (Window candidate : windows) {
                    int score = scores.getOrDefault(candidate.windowId(), 0);
                    if (!evidenceWindows.contains(candidate) && score > bestScore
                            && sourceChars + candidate.text().length() <= 32000) {
                        additional = candidate; bestScore = score;
                    }
                }
                if (additional != null) evidenceWindows.add(additional);
                result.add(new ReviewBatch(window.windowId() + ":r" + (++ordinal), List.copyOf(evidenceWindows),
                    java.util.Collections.unmodifiableMap(selected)));
            }
        }
        if (!assigned.equals(claims.keySet())) throw new IllegalStateException("Incomplete semantic review plan");
        return List.copyOf(result);
    }

    private static void addContextEntity(Map<String, ContextEntity> entities, String name, String kind,
            String window, Map<String, String> aliases) {
        String key = contextKey(name, kind, aliases);
        String canonical = aliases.getOrDefault(SourceSemanticGraphBuilder.nameKey(name, kind), name);
        ContextEntity e = entities.computeIfAbsent(key, ignored -> new ContextEntity(canonical, kind, new java.util.LinkedHashSet<>()));
        if (window != null && !window.isBlank()) e.windows().add(window);
    }

    /** Context is ranked using actual source-window provenance, literal names and typed graph adjacency.
     *  Similar names or adjacency select context only; neither establishes an assertion or identity. */
    private static BatchContext batchContext(Window primary, List<Window> windows,
            List<SourceSemanticGraphBuilder.Mention> mentions,
            List<SourceSemanticGraphBuilder.Claim> claims,
            java.util.Collection<SourceSemanticGraphBuilder.Claim> selected,
            Map<String, String> aliases, Map<String, Map<String, String>> preceding) {
        Map<String, ContextEntity> catalog = new LinkedHashMap<>();
        for (var m : mentions) addContextEntity(catalog, m.name(), m.kind(), m.sourceWindowId(), aliases);
        for (var c : claims) {
            addContextEntity(catalog, c.subject(), c.subjectKind(), c.sourceWindowId(), aliases);
            addContextEntity(catalog, c.object(), c.objectKind(), c.sourceWindowId(), aliases);
        }
        // Keep all selected endpoints even if they are not in a relevant-name search result.
        Set<String> required = new java.util.LinkedHashSet<>();
        for (var c : selected) {
            addContextEntity(catalog, c.subject(), c.subjectKind(), c.sourceWindowId(), aliases);
            addContextEntity(catalog, c.object(), c.objectKind(), c.sourceWindowId(), aliases);
            required.addAll(endpoints(c, aliases));
        }
        String literal = primary.text();
        String lowerLiteral = literal.toLowerCase(Locale.ROOT);
        Set<String> seeds = new HashSet<>(required);
        for (var entry : catalog.entrySet()) {
            ContextEntity e = entry.getValue();
            if (e.windows().contains(primary.windowId()) || (lowerLiteral.contains(e.name().toLowerCase(Locale.ROOT)) && literalNameIndex(literal, e.name()) >= 0))
                seeds.add(entry.getKey());
        }
        List<SourceSemanticGraphBuilder.Claim> related = new ArrayList<>();
        Set<String> neighbors = new HashSet<>();
        for (var c : claims) {
            Set<String> keys = endpoints(c, aliases);
            if (primary.windowId().equals(c.sourceWindowId()) || keys.stream().anyMatch(seeds::contains)) {
                if (!selected.contains(c)) related.add(c);
                neighbors.addAll(keys);
            }
        }
        related.sort(java.util.Comparator.comparingInt((SourceSemanticGraphBuilder.Claim c) -> {
            Set<String> keys = endpoints(c, aliases);
            if (keys.stream().anyMatch(required::contains)) return 0;
            if (primary.windowId().equals(c.sourceWindowId())) return 1;
            return 2;
        }).thenComparingInt(c -> hierarchical(c) ? 0 : 1));
        Set<String> seedTokens = new HashSet<>();
        for (String key : seeds) {
            ContextEntity e = catalog.get(key);
            if (e != null) seedTokens.addAll(nameTokens(e.name()));
        }
        Set<String> lexicalCandidates = new HashSet<>();
        for (var entry : catalog.entrySet()) {
            if (seeds.contains(entry.getKey()) || neighbors.contains(entry.getKey())) continue;
            Set<String> tokens = nameTokens(entry.getValue().name());
            tokens.retainAll(seedTokens);
            if (tokens.size() >= 2 || tokens.stream().anyMatch(token -> token.length() >= 8))
                lexicalCandidates.add(entry.getKey());
        }
        List<Map.Entry<String, ContextEntity>> ranked = new ArrayList<>(catalog.entrySet());
        ranked.sort(java.util.Comparator.comparingInt(e -> required.contains(e.getKey()) ? 0
            : seeds.contains(e.getKey()) ? 1 : neighbors.contains(e.getKey()) ? 2 : lexicalCandidates.contains(e.getKey()) ? 3 : 4));
        List<Map<String, Object>> entities = new ArrayList<>();
        Set<String> included = new HashSet<>();
        int lexicalCount = 0;
        for (var entry : ranked) {
            if (!required.contains(entry.getKey()) && entities.size() >= CONTEXT_ENTITY_TARGET) break;
            if (!required.contains(entry.getKey()) && !seeds.contains(entry.getKey()) && !neighbors.contains(entry.getKey())) {
                if (!lexicalCandidates.contains(entry.getKey()) || lexicalCount >= 12) continue;
                lexicalCount++;
            }
            ContextEntity e = entry.getValue();
            entities.add(Map.of("entityRef", SourceDocumentIdentity.sha256(entry.getKey()),
                "name", e.name(), "kind", e.kind(), "sourceWindows", e.windows().stream().limit(8).toList()));
            included.add(entry.getKey());
        }
        List<Map<String, Object>> existing = new ArrayList<>();
        List<Map<String, Object>> excerpts = new ArrayList<>();
        Map<String, Window> byId = new LinkedHashMap<>();
        for (Window w : windows) byId.put(w.windowId(), w);
        Set<String> excerptKeys = new HashSet<>();
        int excerptChars = 0;
        for (var c : related) {
            if (existing.size() >= CONTEXT_CLAIM_TARGET) break;
            if (!included.containsAll(endpoints(c, aliases))) continue;
            String sub = aliases.getOrDefault(SourceSemanticGraphBuilder.nameKey(c.subject(), c.subjectKind()), c.subject());
            String obj = aliases.getOrDefault(SourceSemanticGraphBuilder.nameKey(c.object(), c.objectKind()), c.object());
            existing.add(Map.of("subject", sub, "subjectKind", c.subjectKind(), "predicate", c.predicate(),
                "object", obj, "objectKind", c.objectKind(), "sourceWindowId", Objects.toString(c.sourceWindowId(), ""),
                "llmReviewFlagged", c.llmReviewFlagged()));
            Window other = byId.get(c.sourceWindowId());
            if (other == null || other == primary || excerptChars >= CROSS_WINDOW_CONTEXT_CHARS) continue;
            String otherText = other.text();
            int at = literalNameIndex(otherText, c.subject());
            if (at < 0) at = literalNameIndex(otherText, c.object());
            if (at < 0) continue;
            int start = Math.max(0, at - 350), end = Math.min(other.text().length(), at + 650);
            for (SourceBlock block : other.blocks()) {
                if (block.startInWindow() <= at && at < block.endInWindow()) {
                    start = Math.max(0, Math.min(at, block.startInWindow()));
                    if (at - start > 650) start = at - 350;
                    end = Math.min(other.text().length(), Math.max(at + 1, Math.min(block.endInWindow(), start + 1200)));
                    break;
                }
            }
            start = safeBoundary(other.text(), start);
            end = safeBoundary(other.text(), Math.min(end, start + CROSS_WINDOW_CONTEXT_CHARS - excerptChars));
            if (end <= start || !excerptKeys.add(other.windowId() + ":" + start + ":" + end)) continue;
            String text = other.text().substring(start, end);
            excerpts.add(Map.of("windowId", other.windowId(), "startChar", start, "endChar", end, "text", text));
            excerptChars += text.length();
        }
        return new BatchContext(primary.windowId(), List.copyOf(entities), List.copyOf(existing),
            List.copyOf(excerpts), preceding.getOrDefault(primary.windowId(), Map.of()), catalog.size(), related.size());
    }

    private static Set<String> nameTokens(String name) {
        Set<String> tokens = new HashSet<>();
        for (String token : name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
            if (token.length() >= 4) tokens.add(token);
        return tokens;
    }

    /** Exact name occurrence for context retrieval only (not quote or identity validation). */
    private static int literalNameIndex(String text, String name) {
        String needle = name.strip();
        if (needle.length() < 2) return -1;
        var matcher = Pattern.compile(Pattern.quote(needle), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
        while (matcher.find()) {
            int at = matcher.start(), end = matcher.end();
            if ((at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1)))
                    && (end == text.length() || !Character.isLetterOrDigit(text.charAt(end)))) return at;
        }
        return -1;
    }

    /** Retain literal preceding text, a prior heading, and a continuing Markdown table header.
     *  These are disambiguation context only, not verified scope or evidence for this request. */
    private static Map<String, Map<String, String>> precedingContext(SourceDocumentSnapshot source, List<Window> windows) {
        Map<String, SourceDocumentSnapshot.Passage> passages = new LinkedHashMap<>();
        for (var p : source.passages()) passages.put(p.passageId(), p);
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        Pattern heading = Pattern.compile("(?m)^[ \t]{0,3}#{1,6}[ \t]+[^\r\n]+");
        Pattern separator = Pattern.compile("^[ \t]*\\|[ \t]*:?-{3,}:?[ \t]*(?:\\|[ \t]*:?-{3,}:?[ \t]*)+\\|?[ \t]*$");
        for (Window w : windows) {
            var first = w.segments().get(0);
            var passage = passages.get(first.passageId());
            if (passage == null) continue;
            String text = passage.hasExactSpan() ? source.canonicalText() : passage.text();
            int start = (passage.hasExactSpan() ? passage.startOffset() : 0) + first.offsetWithinPassage();
            if (start == 0) continue;
            int from = safeBoundary(text, Math.max(0, start - 3000));
            String prefix = text.substring(from, start);
            String preceding = text.substring(safeBoundary(text, Math.max(0, start - 40000)), start);
            Map<String, String> context = new LinkedHashMap<>();
            context.put("precedingText", prefix);
            var headings = heading.matcher(preceding);
            String previousHeading = "";
            while (headings.find()) previousHeading = headings.group();
            if (!previousHeading.isEmpty() && previousHeading.length() <= 1000 && !prefix.contains(previousHeading))
                context.put("priorHeadingNotNecessarilyEnclosing", previousHeading);
            if (w.text().stripLeading().startsWith("|")) {
                String[] lines = preceding.split("\\R", -1);
                int last = lines.length - 1;
                // Allow a line terminator, but do not jump across an intervening blank line.
                if (last >= 0 && lines[last].isEmpty()) last--;
                for (int i = last; i >= 1 && lines[i].stripLeading().startsWith("|"); i--) {
                    if (separator.matcher(lines[i]).matches() && lines[i - 1].stripLeading().startsWith("|")) {
                        String header = lines[i - 1] + "\n" + lines[i];
                        if (header.length() <= 1500 && !prefix.contains(lines[i - 1])) context.put("continuedTableHeader", header);
                        break;
                    }
                }
            }
            result.put(w.windowId(), Map.copyOf(context));
        }
        return Map.copyOf(result);
    }

    private static List<Map<String, Object>> sourcePayload(List<Window> windows) {
        List<Map<String, Object>> supplied = new ArrayList<>();
        for (Window window : windows) {
            List<Map<String, Object>> slices = new ArrayList<>();
            int index = 0;
            for (Segment segment : window.segments()) {
                slices.add(Map.of("passageId", "p" + (++index), "startChar", segment.startInWindow(),
                    "endChar", segment.endInWindow(), "text", window.text().substring(segment.startInWindow(), segment.endInWindow())));
            }
            // No duplicated full text: ordered passage slices reconstruct the exact window text.
            supplied.add(Map.of("windowId", window.windowId(), "passages", slices));
        }
        return supplied;
    }

    private static String reportedPassage(Window window, String reportedId, String blockId) {
        if (window == null) return null;
        String resolved = null;
        if (reportedId != null && !reportedId.isBlank()) {
            for (int i = 0; i < window.segments().size(); i++) {
                Segment seg = window.segments().get(i);
                if (reportedId.strip().equals("p" + (i + 1))) {
                    resolved = seg.passageId(); break;
                }
            }
            if (resolved == null) for (Segment seg : window.segments()) {
                if (reportedId.strip().equals(seg.passageId())) { resolved = seg.passageId(); break; }
            }
            if (resolved == null) return null;
        }
        if (blockId != null && !blockId.isBlank()) {
            String blockPassage = null;
            for (SourceBlock block : window.blocks()) if (block.blockId().equals(blockId)) { blockPassage = block.passageId(); break; }
            if (blockPassage == null || resolved != null && !resolved.equals(blockPassage)) return null;
            resolved = blockPassage;
        }
        if (resolved != null) return resolved;
        return window.segments().stream().map(Segment::passageId).distinct().count() == 1 ? window.segments().get(0).passageId() : null;
    }

    private static String contextSuffix(BatchContext context, boolean review, List<Window> windows) throws java.io.IOException {
        return "\n" + Prompts.loadKnowledgeGraphLocatorContract() + "\n" + Prompts.loadKnowledgeGraphContextContract()
            + "\nPRIMARY SOURCE WINDOW ID: " + context.primaryWindowId() + "\nCONTEXT ONLY (JSON):\n"
            + MAPPER.writeValueAsString(Map.of("primaryWindowId", context.primaryWindowId(),
                "typedEntities", review ? context.entities() : List.of(), "neighborClaims", review ? context.claims() : List.of(),
                "precedingSourceContext", context.preceding(), "relatedSourceExcerpts", context.excerpts().stream().filter(e -> windows.stream().noneMatch(w -> w.windowId().equals(e.get("windowId")))).toList()));
    }

    private static Map<String, Object> contextSummary(String phase, String batch, BatchContext context,
            int promptChars, int assigned, List<Window> evidenceWindows) {
        int excerptCount = (int) context.excerpts().stream().filter(e -> evidenceWindows.stream().noneMatch(w -> w.windowId().equals(e.get("windowId")))).count();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("phase", phase);
        result.put("batch", batch);
        result.put("primaryWindow", context.primaryWindowId());
        result.put("catalogEntities", context.catalogSize());
        result.put("suppliedEntities", context.entities().size());
        result.put("candidateNeighborClaims", context.candidateClaims());
        result.put("suppliedNeighborClaims", context.claims().size());
        result.put("relatedSourceExcerpts", excerptCount);
        result.put("promptChars", promptChars);
        result.put("assignedReviewClaims", assigned);
        result.put("evidenceWindows", evidenceWindows.stream().map(Window::windowId).toList());
        LOG.warn("Semantic context PLAN phase={} batch={} catalog={} suppliedEntities={} neighborCandidates={} suppliedNeighbors={} excerpts={} assignedClaims={} promptChars={}",
            phase, batch, context.catalogSize(), context.entities().size(), context.candidateClaims(), context.claims().size(), excerptCount, assigned, promptChars);
        return result;
    }

    private static String linkingPrompt(List<Window> windows, BatchContext context,
            KnowledgeGraphExtractionConfig config) throws java.io.IOException {
        return "PRIMARY SOURCE WINDOW ID: " + context.primaryWindowId() + "\n"
            + Prompts.insertKnowledgeGraphLinkingVariables(
            Prompts.loadKnowledgeGraphLinkingPrompt().replace("\"windowId\":\"w1\"", "\"windowId\":\"" + context.primaryWindowId() + "\""), MAPPER.writeValueAsString(context.entities()),
            MAPPER.writeValueAsString(context.claims()), MAPPER.writeValueAsString(sourcePayload(windows)),
            config.maxRelations()) + contextSuffix(context, false, windows);
    }

    private static String assertionKey(String subject, String subjectKind,
            String predicate, String object, String objectKind) {
        String left = SourceSemanticGraphBuilder.nameKey(subject, subjectKind);
        String right = SourceSemanticGraphBuilder.nameKey(object, objectKind);
        if ("CONNECTED_TO".equals(predicate) && left.compareTo(right) > 0) {
            String swap = left; left = right; right = swap;
        }
        return left + "|" + predicate + "|" + right;
    }

    private static String reviewEntityKey(String name, String kind, Map<String, String> aliases) {
        return SourceSemanticGraphBuilder.nameKey(aliases.getOrDefault(SourceSemanticGraphBuilder.nameKey(name, kind), name), kind);
    }

    private static String reviewAssertionKey(SourceSemanticGraphBuilder.Claim claim, Map<String, String> aliases) {
        return assertionKey(aliases.getOrDefault(SourceSemanticGraphBuilder.nameKey(claim.subject(), claim.subjectKind()), claim.subject()),
            claim.subjectKind(), claim.predicate(),
            aliases.getOrDefault(SourceSemanticGraphBuilder.nameKey(claim.object(), claim.objectKind()), claim.object()), claim.objectKind());
    }

    private static String reviewPrompt(List<Window> windows,
            Map<String, SourceSemanticGraphBuilder.Claim> claims, BatchContext context) throws java.io.IOException {
        List<Map<String, Object>> source = sourcePayload(windows);
        List<Map<String, String>> assertions = new ArrayList<>();
        for (var entry : claims.entrySet()) {
            var c = entry.getValue();
            Map<String, String> item = new LinkedHashMap<>();
            item.put("claimId", entry.getKey());
            item.put("sourceWindowId", c.sourceWindowId());
            item.put("subject", c.subject());
            item.put("subjectKind", c.subjectKind());
            item.put("predicate", c.predicate());
            item.put("object", c.object());
            item.put("objectKind", c.objectKind());
            item.put("sourceReportedQuote", c.quote());
            if (c.passageId() != null) item.put("sourcePassageId", c.passageId());
            else item.put("evidenceScope", "WINDOW_ONLY");
            for (Window w : windows) if (w.windowId().equals(c.sourceWindowId())) {
                for (int i = 0; i < w.segments().size(); i++)
                    if (w.segments().get(i).passageId().equals(c.passageId())) {
                        item.put("sourcePassageLocator", "p" + (i + 1)); break;
                    }
            }
            assertions.add(item);
        }
        return Prompts.insertKnowledgeGraphReviewVariables(
            Prompts.loadKnowledgeGraphReviewPrompt(), MAPPER.writeValueAsString(assertions),
            MAPPER.writeValueAsString(source), MAX_REVIEW_ACTIONS) + contextSuffix(context, true, windows);
    }

    /** Stable diagnostic codes; never use arbitrary model content as a reason or log field. */
    private enum ReviewRejection {
        INVALID_RECORD("CONTRACT", "Action is not an object or has non-string fields"),
        INVALID_ACTION("CONTRACT", "Missing or unsupported action"),
        MISSING_CLAIM_ID("CONTRACT", "Missing target claim ID"),
        UNKNOWN_CLAIM_ID("CONTRACT", "Target claim was not in the review request"),
        STALE_CLAIM("CONFLICT", "Target claim version is no longer current"),
        TERMINAL_ACTION_CONFLICT("CONFLICT", "A terminal action already changed this claim"),
        DUPLICATE_FLAG("CONFLICT", "Claim version was already flagged"),
        MISSING_EVIDENCE_WINDOW("CONTRACT", "Missing evidence window ID"),
        INVALID_EVIDENCE_WINDOW("CONTRACT", "Evidence window was not supplied in this request"),
        INVALID_EVIDENCE_PASSAGE("EVIDENCE", "Evidence passage is not uniquely identified in its window"),
        MISSING_REASON("CONTRACT", "Missing source-context reason"),
        MISSING_CORRECTION_EVIDENCE("CONTRACT", "Correction uses a different window without a reported quote"),
        INVALID_ENDPOINT_NAME("IDENTITY", "Invalid or missing endpoint name"),
        INVALID_ENDPOINT_KIND("IDENTITY", "Invalid or missing endpoint kind"),
        UNKNOWN_ENDPOINT("IDENTITY", "Endpoint name does not exist"),
        ENDPOINT_NOT_IN_REQUEST("IDENTITY", "Typed endpoint was not supplied in the review claims"),
        CONFLICTING_ENDPOINT_KIND("IDENTITY", "Requested kind conflicts with known identity"),
        AMBIGUOUS_ENDPOINT("IDENTITY", "OTHER cannot disambiguate multiple known kinds"),
        CLASSIFICATION_KIND_CONFLICT("PREDICATE", "Classification requires existing CLASS endpoint roles"),
        INVALID_PREDICATE("PREDICATE", "Predicate is not canonical V2"),
        SELF_RELATIONSHIP("IDENTITY", "Correction would connect an identity to itself"),
        UNCHANGED_CORRECTION("CONFLICT", "Correction does not change the assertion"),
        DUPLICATE_MERGE("CONFLICT", "Merge suggestion is identical or already suggested");
        final String category, summary;
        ReviewRejection(String category, String summary) { this.category = category; this.summary = summary; }
    }

    private static void reviewRejected(Map<String, Integer> reasons, ReviewRejection reason,
            String runId, String batch, int ordinal, String claimId, String type) {
        reject(reasons, reason.name());
        // Claim IDs and action types are either known-format identifiers or fixed placeholders.
        String safeClaim = claimId != null && claimId.matches("c[0-9]{1,12}") ? claimId : "<missing-or-invalid>";
        String safeAction = Set.of("CORRECT", "REMOVE", "FLAG", "MERGE_ENTITY").contains(type) ? type : "UNKNOWN";
        LOG.warn("Semantic review REJECTED run={} phase=SEMANTIC_REVIEW batch={} actionIndex={} claim={} action={} category={} reason={} detail={}",
            runId, batch, ordinal, safeClaim, safeAction, reason.category, reason.name(), reason.summary);
    }

    private static ReviewRejection endpointRejection(String name, String endpointKind,
            Map<String, Set<String>> knownKinds, Set<String> supplied) {
        if (!validName(name)) return ReviewRejection.INVALID_ENDPOINT_NAME;
        if (endpointKind == null) return ReviewRejection.INVALID_ENDPOINT_KIND;
        Set<String> kinds = knownKinds.get(SourceSemanticGraphBuilder.normalizeName(name));
        if (kinds == null) return ReviewRejection.UNKNOWN_ENDPOINT;
        if ("OTHER".equals(endpointKind) && kinds.size() > 1) return ReviewRejection.AMBIGUOUS_ENDPOINT;
        if (!kinds.contains(endpointKind)) return ReviewRejection.CONFLICTING_ENDPOINT_KIND;
        if (!supplied.contains(SourceSemanticGraphBuilder.nameKey(name, endpointKind)))
            return ReviewRejection.ENDPOINT_NOT_IN_REQUEST;
        return null;
    }

    private static String reviewKind(String value) { return kind(value == null ? null : value.strip()); }
    private static String reviewId(String value) { return value == null ? null : value.strip(); }
    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static ReviewDelta applyReview(List<SourceSemanticReviewResponse.Action> actions, List<Window> windows,
            Map<String, SourceSemanticGraphBuilder.Claim> selected,
            Map<String, SourceSemanticGraphBuilder.Claim> working,
            List<SourceSemanticGraphBuilder.Mention> mentions,
            List<SourceSemanticGraphBuilder.Claim> frozenClaims,
            List<Map<String, Object>> audit, Set<String> retiredReviewAssertions, Map<String, String> canonicalNames, String runId, String batch, BatchContext context) {
        Map<String, Window> validWindows = new LinkedHashMap<>();
        for (Window window : windows) validWindows.put(window.windowId(), window);
        Map<String, Set<String>> knownKinds = new LinkedHashMap<>();
        Set<String> known = new HashSet<>(), supplied = new HashSet<>();
        for (var mention : mentions) recordKind(knownKinds, known, mention.name(), mention.kind());
        for (var claim : frozenClaims) {
            recordKind(knownKinds, known, claim.subject(), claim.subjectKind());
            recordKind(knownKinds, known, claim.object(), claim.objectKind());
        }
        for (var claim : selected.values()) {
            supplied.add(SourceSemanticGraphBuilder.nameKey(claim.subject(), claim.subjectKind()));
            supplied.add(SourceSemanticGraphBuilder.nameKey(claim.object(), claim.objectKind()));
        }
        for (var entity : context.entities()) {
            supplied.add(SourceSemanticGraphBuilder.nameKey((String) entity.get("name"), (String) entity.get("kind")));
        }
        int corrected = 0, removed = 0, flagged = 0, merges = 0, ordinal = 0;
        Map<String, Integer> reasons = new LinkedHashMap<>();
        Set<String> terminal = new HashSet<>(), flaggedIds = new HashSet<>(), mergeKeys = new HashSet<>();
        for (SourceSemanticReviewResponse.Action action : actions) {
            ordinal++;
            if (action == null) {
                reviewRejected(reasons, ReviewRejection.INVALID_RECORD, runId, batch, ordinal, null, "UNKNOWN");
                continue;
            }
            String type = Objects.toString(action.action(), "").strip().toUpperCase(Locale.ROOT);
            String id = reviewId(action.claimId());
            String evidenceId = reviewId(action.evidenceWindowId());
            ReviewRejection reason = null;
            if (!Set.of("CORRECT", "REMOVE", "FLAG", "MERGE_ENTITY").contains(type)) {
                reason = ReviewRejection.INVALID_ACTION;
            } else if ("MERGE_ENTITY".equals(type)) {
                String entityKind = reviewKind(action.entityKind());
                reason = endpointRejection(action.entityName(), entityKind, knownKinds, supplied);
                if (reason == null) reason = endpointRejection(action.canonicalName(), entityKind, knownKinds, supplied);
                if (reason == null && blank(action.reason())) reason = ReviewRejection.MISSING_REASON;
                String mergeKey = null;
                if (reason == null) {
                    String left = SourceSemanticGraphBuilder.nameKey(action.entityName(), entityKind);
                    String right = SourceSemanticGraphBuilder.nameKey(action.canonicalName(), entityKind);
                    mergeKey = left.compareTo(right) <= 0 ? left + "|" + right : right + "|" + left;
                    if (left.equals(right) || mergeKeys.contains(mergeKey)) reason = ReviewRejection.DUPLICATE_MERGE;
                }
                if (reason == null) {
                    Map<String, Object> note = new LinkedHashMap<>();
                    note.put("action", "MERGE_ENTITY_SUGGESTED");
                    note.put("entityName", action.entityName());
                    note.put("canonicalName", action.canonicalName());
                    note.put("entityKind", entityKind);
                    note.put("reason", action.reason());
                    note.put("reviewBatch", batch);
                    audit.add(note);
                    mergeKeys.add(mergeKey);
                    merges++;
                    continue;
                }
            } else {
                var original = selected.get(id);
                if (blank(id)) reason = ReviewRejection.MISSING_CLAIM_ID;
                else if (original == null) reason = ReviewRejection.UNKNOWN_CLAIM_ID;
                else if (terminal.contains(id)) reason = ReviewRejection.TERMINAL_ACTION_CONFLICT;
                else if (!original.equals(working.get(id))) reason = ReviewRejection.STALE_CLAIM;
                else if ("FLAG".equals(type) && flaggedIds.contains(id)) reason = ReviewRejection.DUPLICATE_FLAG;
                else if (blank(evidenceId)) reason = ReviewRejection.MISSING_EVIDENCE_WINDOW;
                else if (!validWindows.containsKey(evidenceId)) reason = ReviewRejection.INVALID_EVIDENCE_WINDOW;
                else if (!blank(action.evidencePassageId()) && reportedPassage(validWindows.get(evidenceId), action.evidencePassageId(), null) == null)
                    reason = ReviewRejection.INVALID_EVIDENCE_PASSAGE;
                else if (blank(action.reason())) reason = ReviewRejection.MISSING_REASON;
                SourceSemanticGraphBuilder.Claim updated = null;
                if (reason == null && "CORRECT".equals(type)) {
                    String predicate = GraphSemanticCatalog.canonicalExtractedPredicate(action.predicate());
                    String subKind = reviewKind(action.subjectKind()), objKind = reviewKind(action.objectKind());
                    if (predicate == null) reason = ReviewRejection.INVALID_PREDICATE;
                    else if (("INSTANCE_OF".equals(predicate) || "SUBCLASS_OF".equals(predicate)) && !"CLASS".equals(objKind)
                            || "SUBCLASS_OF".equals(predicate) && !"CLASS".equals(subKind))
                        reason = ReviewRejection.CLASSIFICATION_KIND_CONFLICT;
                    else reason = endpointRejection(action.subject(), subKind, knownKinds, supplied);
                    if (reason == null) reason = endpointRejection(action.object(), objKind, knownKinds, supplied);
                    if (reason == null && reviewEntityKey(action.subject(), subKind, canonicalNames)
                            .equals(reviewEntityKey(action.object(), objKind, canonicalNames)))
                        reason = ReviewRejection.SELF_RELATIONSHIP;
                    if (reason == null && assertionKey(
                            canonicalNames.getOrDefault(SourceSemanticGraphBuilder.nameKey(action.subject(), subKind), action.subject()), subKind,
                            predicate, canonicalNames.getOrDefault(SourceSemanticGraphBuilder.nameKey(action.object(), objKind), action.object()), objKind)
                            .equals(reviewAssertionKey(original, canonicalNames)))
                        reason = ReviewRejection.UNCHANGED_CORRECTION;
                    if (reason == null && blank(action.evidenceQuote()) && !Objects.equals(evidenceId, original.sourceWindowId()))
                        reason = ReviewRejection.MISSING_CORRECTION_EVIDENCE;
                    Window evidence = validWindows.get(evidenceId);
                    String correctionPassage = evidence == null ? null : blank(action.evidenceQuote())
                        ? original.passageId() : reportedPassage(evidence, action.evidencePassageId(), null);
                    // A missing passage may retain the known window, but an explicit
                    // contradictory passage on a correction remains a contract error.
                    if (reason == null && (evidence == null
                            || blank(action.evidenceQuote()) && !blank(action.evidencePassageId())
                                && !Objects.equals(correctionPassage, reportedPassage(evidence, action.evidencePassageId(), null))))
                        reason = ReviewRejection.INVALID_EVIDENCE_PASSAGE;
                    if (reason == null) {
                        String quote = blank(action.evidenceQuote()) ? original.quote() : action.evidenceQuote();
                        List<SourceSemanticGraphBuilder.QuotePart> parts = blank(action.evidenceQuote())
                            ? original.quoteParts() : List.of(new SourceSemanticGraphBuilder.QuotePart(correctionPassage, quote, -1));
                        updated = new SourceSemanticGraphBuilder.Claim(action.subject().strip(), subKind,
                            predicate, action.object().strip(), objKind, correctionPassage, quote,
                            -1, parts, "SEMANTIC_REVIEW", evidenceId);
                    }
                }
                if (reason == null) {
                    // Commit only after the complete action has validated. Retain old evidence in audit.
                    Map<String, Object> note = new LinkedHashMap<>();
                    note.put("action", type);
                    note.put("claimId", id);
                    note.put("reviewBatch", batch);
                    note.put("original", assertionKey(original.subject(), original.subjectKind(), original.predicate(), original.object(), original.objectKind()));
                    note.put("sourcePassageId", original.passageId());
                    note.put("sourceWindowId", original.sourceWindowId());
                    note.put("reportedQuote", original.quote());
                    note.put("originalEvidence", original.quoteParts());
                    note.put("originalExtractionStage", original.extractionStage());
                    note.put("evidenceWindowId", evidenceId);
                    note.put("modelReason", action.reason());
                    if ("REMOVE".equals(type)) {
                        working.remove(id);
                        retiredReviewAssertions.add(reviewAssertionKey(original, canonicalNames));
                        terminal.add(id);
                        removed++;
                    } else if ("FLAG".equals(type)) {
                        flaggedIds.add(id);
                        flagged++;
                    } else {
                        note.put("proposed", assertionKey(updated.subject(), updated.subjectKind(), updated.predicate(), updated.object(), updated.objectKind()));
                        note.put("correctionReportedQuote", updated.quote());
                        note.put("correctionSourcePassageId", updated.passageId());
                        working.put(id, updated);
                        retiredReviewAssertions.add(reviewAssertionKey(original, canonicalNames));
                        terminal.add(id);
                        corrected++;
                    }
                    audit.add(note);
                    continue;
                }
            }
            reviewRejected(reasons, reason, runId, batch, ordinal, id, type);
        }
        // A flag follows its retained claim through subsequent normalization and alias resolution.
        // A terminal mutation retires the old version; its earlier flag remains in audit only.
        for (String id : flaggedIds) if (!terminal.contains(id)) working.put(id, working.get(id).withReviewFlag());
        int rejected = reasons.values().stream().mapToInt(Integer::intValue).sum();
        return new ReviewDelta(corrected, removed, flagged, merges, rejected, actions.size(), Map.copyOf(reasons));
    }

    private static String enrichmentPrompt(List<Window> windows, BatchContext context,
            KnowledgeGraphExtractionConfig config) throws java.io.IOException {
        return "PRIMARY SOURCE WINDOW ID: " + context.primaryWindowId() + "\n"
            + Prompts.insertKnowledgeGraphEnrichmentVariables(
            Prompts.loadKnowledgeGraphEnrichmentPrompt().replace("\"windowId\":\"w1\"", "\"windowId\":\"" + context.primaryWindowId() + "\""), MAPPER.writeValueAsString(context.entities()),
            MAPPER.writeValueAsString(context.claims()), MAPPER.writeValueAsString(sourcePayload(windows)),
            Math.max(config.maxEntities(), LINKING_ENDPOINTS_PER_RELATION * config.maxRelations()),
            config.maxRelations()) + contextSuffix(context, false, windows);
    }

    private static <T> T readResponse(String response, Class<T> responseType) throws JsonProcessingException {
        if (response == null || response.isBlank()) {
            throw new IllegalArgumentException("Model returned empty JSON");
        }
        String body = response.strip();
        if (body.startsWith("<think>")) {
            int end = body.indexOf("</think>");
            if (end < 0) throw new IllegalArgumentException("Unclosed reasoning block");
            body = body.substring(end + "</think>".length()).strip();
        }
        if (body.startsWith("```")) {
            int newline = body.indexOf('\n');
            int tail = body.lastIndexOf("```");
            if (newline < 0 || tail <= newline) throw new IllegalArgumentException("Invalid fenced JSON");
            body = body.substring(newline + 1, tail).strip();
        }
        try {
            T payload = RESPONSE_MAPPER.readValue(body, responseType);
            if (payload == null) throw new IllegalArgumentException("Response contract: expected non-null JSON object");
            return payload;
        } catch (JsonProcessingException malformed) {
            LOG.warn("Semantic JSON {} FAILED type={} chars={} diagnostic={}",
                malformed instanceof JsonParseException ? "PARSE" : "BINDING",
                responseType.getSimpleName(), body.length(), responseContractDiagnostic(malformed));
            throw malformed;
        }
    }

    static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Knowledge graph extraction cancelled");
        }
    }

    /** Do not divide a UTF-16 surrogate pair. */
    private static int safeBoundary(String text, int at) {
        if (at > 0 && at < text.length()
                && Character.isHighSurrogate(text.charAt(at - 1))
                && Character.isLowSurrogate(text.charAt(at))) return at - 1;
        return at;
    }

    /** Each extraction request contains one evidence-mapped source window. */
    public static List<List<Window>> batches(SourceDocumentSnapshot source) {
        return batches(source, KnowledgeGraphExtractionConfig.defaults());
    }

    public static List<List<Window>> batches(SourceDocumentSnapshot source,
            KnowledgeGraphExtractionConfig config) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(config, "config");
        List<Window> windows = new ArrayList<>();
        List<SourceDocumentSnapshot.Passage> passages = source.passages();
        for (int i = 0; i < passages.size();) {
            SourceDocumentSnapshot.Passage first = passages.get(i);
            if (first.hasExactSpan()) {
                int end = i + 1;
                while (end < passages.size()) {
                    var previous = passages.get(end - 1);
                    var next = passages.get(end);
                    if (!next.hasExactSpan() || !previous.endOffset().equals(next.startOffset())) break;
                    end++;
                }
                var run = passages.subList(i, end);
                int startOffset = first.startOffset();
                int endOffset = run.get(run.size() - 1).endOffset();
                addWindows(windows, source.canonicalText().substring(startOffset, endOffset),
                    run, startOffset, true, config);
                i = end;
            } else {
                addWindows(windows, first.text(), List.of(first), 0, false, config);
                i++;
            }
        }
        List<List<Window>> batches = new ArrayList<>(windows.size());
        for (Window window : windows) batches.add(List.of(window));
        return List.copyOf(batches);
    }

    private static void addWindows(List<Window> output, String text,
            List<SourceDocumentSnapshot.Passage> passages, int base, boolean exact,
            KnowledgeGraphExtractionConfig config) {
        Map<String, List<SourceBlock>> blocksByPassage = new LinkedHashMap<>();
        for (var passage : passages) {
            blocksByPassage.put(passage.passageId(), sourceBlocks(passage));
        }
        for (int start = 0; start < text.length();) {
            int end = safeBoundary(text, Math.min(text.length(), start + config.maxWindowCharacters()));
            if (config.windowStrategy() == KnowledgeGraphExtractionConfig.WindowStrategy.SEMANTIC
                    && end < text.length()) {
                end = semanticEnd(text, start, end);
            }
            if (end <= start) throw new IllegalStateException("Extraction window made no progress");
            List<Segment> parts = new ArrayList<>();
            for (var passage : passages) {
                int passageStart = exact ? passage.startOffset() - base : 0;
                int passageEnd = passageStart + passage.text().length();
                int begin = Math.max(start, passageStart);
                int finish = Math.min(end, passageEnd);
                if (begin < finish) {
                    parts.add(new Segment(passage.passageId(), begin - passageStart,
                        begin - start, finish - start));
                }
            }
            if (parts.isEmpty() || parts.get(0).startInWindow() != 0
                    || parts.get(parts.size() - 1).endInWindow() != end - start) {
                throw new IllegalStateException("Extraction window cannot be mapped to exact passages");
            }
            Segment first = parts.get(0);
            List<SourceBlock> blocks = new ArrayList<>();
            for (var passage : passages) {
                int passageStart = exact ? passage.startOffset() - base : 0;
                for (SourceBlock sourceBlock : blocksByPassage.get(passage.passageId())) {
                    // Source block offsets are local to original passage; project onto this window.
                    int originalStart = passageStart + sourceBlock.startInWindow();
                    int originalEnd = passageStart + sourceBlock.endInWindow();
                    int visibleStart = Math.max(originalStart, start);
                    int visibleEnd = Math.min(originalEnd, end);
                    if (visibleStart < visibleEnd) {
                        blocks.add(new SourceBlock(sourceBlock.blockId(), passage.passageId(),
                            sourceBlock.kind(), visibleStart - start, visibleEnd - start));
                    }
                }
            }
            output.add(new Window("w" + (output.size() + 1), first.passageId(),
                first.offsetWithinPassage(), text.substring(start, end), parts, blocks));
            if (end == text.length()) break;
            int next = safeBoundary(text, end - config.overlapCharacters());
            if (config.windowStrategy() == KnowledgeGraphExtractionConfig.WindowStrategy.SEMANTIC) {
                next = semanticOverlapStart(text, Math.max(start + 1, next), end);
            }
            start = Math.max(start + 1, next);
        }
    }


    /** Generic plain-text/Markdown block segmentation; no document-specific field names. */
    private static List<SourceBlock> sourceBlocks(SourceDocumentSnapshot.Passage passage) {
        String text = passage.text();
        List<SourceBlock> blocks = new ArrayList<>();
        int openStart = -1;
        int cursor = 0;
        while (cursor < text.length()) {
            int newline = text.indexOf('\n', cursor);
            int lineEnd = newline < 0 ? text.length() : newline + 1;
            String line = text.substring(cursor, lineEnd).strip();
            boolean blank = line.isEmpty();
            boolean separate = line.startsWith("|") || line.startsWith("#")
                || line.startsWith("- ") || line.startsWith("* ");
            if (blank || separate) {
                if (openStart >= 0) {
                    blocks.add(sourceBlock(passage.passageId(), "PARAGRAPH", openStart, cursor));
                    openStart = -1;
                }
                if (separate) {
                    String kind = line.startsWith("|") ? "TABLE_ROW"
                        : line.startsWith("#") ? "HEADING" : "LIST_ITEM";
                    blocks.add(sourceBlock(passage.passageId(), kind, cursor, lineEnd));
                }
            } else if (openStart < 0) {
                openStart = cursor;
            }
            cursor = lineEnd;
        }
        if (openStart >= 0) {
            blocks.add(sourceBlock(passage.passageId(), "PARAGRAPH", openStart, text.length()));
        }
        return blocks;
    }

    private static SourceBlock sourceBlock(String passageId, String kind, int start, int end) {
        return new SourceBlock(SourceDocumentIdentity.structuralId("semantic-source-block",
            passageId, Integer.toString(start), Integer.toString(end)), passageId, kind, start, end);
    }

    /**
     * Locate a meaningful break without rewriting or fabricating source text.
     * Page/section, paragraph and table-row breaks are preferred over sentences
     * and arbitrary word boundaries. Very large blocks still split at the cap.
     */
    private static int semanticEnd(String text, int start, int limit) {
        int firstCandidate = start + Math.max(192, (limit - start) * 3 / 5);
        int best = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int at = firstCandidate; at < limit; at++) {
            int score = boundaryScore(text, at);
            if (score == 0) continue;
            // Prefer structural boundaries, but strongly favor a full window.
            int rank = score * 100 + (at - firstCandidate) * 100 / Math.max(1, limit - firstCandidate);
            if (rank >= bestScore) { bestScore = rank; best = at; }
        }
        return best > start ? safeBoundary(text, best) : limit;
    }

    private static int semanticOverlapStart(String text, int desired, int end) {
        int lower = Math.max(1, desired - 80);
        int upper = Math.min(end - 1, desired + 80);
        int best = desired;
        int bestScore = Integer.MIN_VALUE;
        for (int at = lower; at <= upper; at++) {
            int score = boundaryScore(text, at);
            if (score < 2) continue;
            int rank = score * 20 - Math.abs(at - desired);
            if (rank > bestScore) { bestScore = rank; best = at; }
        }
        return safeBoundary(text, best);
    }

    private static int boundaryScore(String text, int at) {
        if (at <= 0 || at >= text.length()) return 0;
        char before = text.charAt(at - 1);
        char after = text.charAt(at);
        if (before == '\n') {
            // A Markdown page heading, document section header, or extractor block.
            if (text.startsWith("### Page ", at) || text.startsWith("EXTRACTED_TEXT:", at)
                    || text.startsWith("CONTENT_TYPE:", at) || text.startsWith("VISUAL_DESCRIPTION:", at)
                    || text.startsWith("RELATIONSHIPS:", at)
                    || (Character.isDigit(after) && at + 2 < text.length()
                        && (text.charAt(at + 1) == '.' || text.charAt(at + 1) == ' '))) return 6;
            if (at >= 2 && text.charAt(at - 2) == '\n') return 5;
            // Rows within Markdown tables can break here, never inside the row.
            if (after == '|' || (at >= 2 && text.charAt(at - 2) == '|')) return 4;
            return 3;
        }
        if ((before == '.' || before == '?' || before == '!') && Character.isWhitespace(after)) return 2;
        return Character.isWhitespace(before) ? 1 : 0;
    }

    private static String prompt(List<Window> batch, KnowledgeGraphExtractionConfig config)
            throws java.io.IOException {
        return prompt(batch, config, Prompts.loadKnowledgeGraphExtractionPrompt(false), Prompts.loadKnowledgeGraphLocatorContract());
    }

    private static String prompt(List<Window> batch, KnowledgeGraphExtractionConfig config,
            String template, String locatorContract) throws java.io.IOException {
        List<Map<String, Object>> supplied = sourcePayload(batch);
        return "PRIMARY SOURCE WINDOW ID: " + batch.get(0).windowId() + "\n"
            + Prompts.insertKnowledgeGraphVariables(template.replace("\"windowId\":\"w1\"", "\"windowId\":\"" + batch.get(0).windowId() + "\""),
            MAPPER.writeValueAsString(supplied), config.maxEntities(), config.maxRelations())
            + "\n" + locatorContract + "\nPRIMARY SOURCE WINDOW ID: " + batch.get(0).windowId();
    }

    /**
     * Configured counts guide the model but do not limit acceptance of valid JSON.
     * A separate generous safety ceiling rejects only pathological payload sizes.
     * Document-wide linking/enrichment may omit entities[] when relationships
     * provide the entity endpoints. Never truncate or silently drop overflow.
     */
    private static Parsed parseBatch(String response, List<Window> windows,
            List<SourceSemanticGraphBuilder.Mention> previousMentions,
            List<SourceSemanticGraphBuilder.Claim> previousClaims,
            int targetEntities, int targetRelations, boolean documentLinking)
            throws JsonProcessingException {
        if (response == null || response.isBlank()) {
            throw new IllegalArgumentException("Chat model returned an empty semantic extraction response");
        }
        SourceSemanticExtractionResponse payload = readResponse(response, SourceSemanticExtractionResponse.class);
        String phase = documentLinking ? "linking/enrichment" : "local";
        List<SourceSemanticExtractionResponse.Entity> entities = recordsOrEmpty(payload.entities(), phase, batchId(windows), "entities");
        List<SourceSemanticExtractionResponse.Relation> relations = recordsOrEmpty(payload.relations(), phase, batchId(windows), "relations");
        if (entities.size() > MAX_RESPONSE_ENTITY_RECORDS
                || relations.size() > MAX_RESPONSE_RELATION_RECORDS) {
            throw new IllegalArgumentException("Response contract: parser safety ceiling exceeded: "
                + "entities[] count=" + entities.size() + " (safety " + MAX_RESPONSE_ENTITY_RECORDS
                + "), relations[] count=" + relations.size() + " (safety "
                + MAX_RESPONSE_RELATION_RECORDS + "), configured targets="
                + targetEntities + "/" + targetRelations + ", phase="
                + (documentLinking ? "document-linking/enrichment" : "extraction"));
        }
        List<SourceSemanticGraphBuilder.Mention> mentions = new ArrayList<>();
        List<SourceSemanticGraphBuilder.Claim> claims = new ArrayList<>();
        Map<String, Integer> reasons = new LinkedHashMap<>();
        Map<String, Set<String>> knownKinds = new LinkedHashMap<>();
        Set<String> knownEntityKeys = new HashSet<>();
        for (SourceSemanticGraphBuilder.Mention existing : previousMentions) {
            recordKind(knownKinds, knownEntityKeys, existing.name(), existing.kind());
        }
        for (SourceSemanticGraphBuilder.Claim existing : previousClaims) {
            recordKind(knownKinds, knownEntityKeys, existing.subject(), existing.subjectKind());
            recordKind(knownKinds, knownEntityKeys, existing.object(), existing.objectKind());
        }
        int[] kindDiagnostics = new int[3]; // inferred, unresolved, explicit conflict
        int recoveredEndpointEntities = 0;
        Map<String, Integer> locatorFallbacks = new LinkedHashMap<>();
        for (SourceSemanticExtractionResponse.Entity record : entities) {
            if (record == null) {
                reject(reasons, "entity: incompatible or null record");
                continue;
            }
            if (!validName(record.name())) {
                reject(reasons, "entity: invalid name");
                continue;
            }
            String name = record.name().strip();
            Window sourceWindow = reportedWindow(windows, record.windowId());
            String passage = reportedPassage(sourceWindow, record.passageId(), record.blockId());
            if (sourceWindow == null) {
                reject(reasons, "entity: INVALID_OR_AMBIGUOUS_WINDOW");
                continue;
            }
            if (passage == null) locatorFallbacks.merge(blank(record.passageId()) && blank(record.blockId())
                ? "entity: MISSING_PASSAGE" : "entity: INVALID_PASSAGE_OR_BLOCK", 1, Integer::sum);
            String entityKind = endpointKind(name, record.kind(), knownKinds, kindDiagnostics);
            String quote = record.quote() == null ? "" : record.quote();
            var part = new SourceSemanticGraphBuilder.QuotePart(passage, quote, -1);
            mentions.add(new SourceSemanticGraphBuilder.Mention(name, entityKind,
                passage, quote, -1, List.of(part), sourceWindow.windowId()));
            recordKind(knownKinds, knownEntityKeys, name, entityKind);
        }
        for (SourceSemanticExtractionResponse.Relation record : relations) {
            if (record == null) {
                reject(reasons, "relation: incompatible or null record");
                continue;
            }
            if (!validName(record.subject()) || !validName(record.object())) {
                reject(reasons, "relation: invalid endpoint name");
                continue;
            }
            String predicate = GraphSemanticCatalog.canonicalExtractedPredicate(record.predicate());
            if (predicate == null) {
                reject(reasons, "relation: UNMAPPABLE_PREDICATE");
                continue;
            }
            String subject = record.subject().strip();
            String object = record.object().strip();
            Window sourceWindow = reportedWindow(windows, record.windowId());
            String passage = reportedPassage(sourceWindow, record.passageId(), record.blockId());
            if (sourceWindow == null) {
                reject(reasons, "relation: INVALID_OR_AMBIGUOUS_WINDOW");
                continue;
            }
            if (passage == null) locatorFallbacks.merge(blank(record.passageId()) && blank(record.blockId())
                ? "relation: MISSING_PASSAGE" : "relation: INVALID_PASSAGE_OR_BLOCK", 1, Integer::sum);
            String subjectKind = endpointKind(subject, record.subjectKind(), knownKinds, kindDiagnostics);
            String objectKind = endpointKind(object, record.objectKind(), knownKinds, kindDiagnostics);
            String quote = record.quote() == null ? "" : record.quote();
            var part = new SourceSemanticGraphBuilder.QuotePart(passage, quote, -1);
            claims.add(new SourceSemanticGraphBuilder.Claim(subject, subjectKind, predicate,
                object, objectKind, passage, quote, -1, List.of(part), "LOCAL", sourceWindow.windowId()));
            // Relationship-discovered endpoints get the same document/window
            // provenance as the claim and become real mention candidates.
            if (knownEntityKeys.add(SourceSemanticGraphBuilder.nameKey(subject, subjectKind))) {
                mentions.add(new SourceSemanticGraphBuilder.Mention(subject, subjectKind,
                    passage, quote, -1, List.of(part), sourceWindow.windowId()));
                recoveredEndpointEntities++;
            }
            recordKind(knownKinds, knownEntityKeys, subject, subjectKind);
            if (knownEntityKeys.add(SourceSemanticGraphBuilder.nameKey(object, objectKind))) {
                mentions.add(new SourceSemanticGraphBuilder.Mention(object, objectKind,
                    passage, quote, -1, List.of(part), sourceWindow.windowId()));
                recoveredEndpointEntities++;
            }
            recordKind(knownKinds, knownEntityKeys, object, objectKind);
        }
        int rejected = reasons.values().stream().mapToInt(Integer::intValue).sum();
        LOG.warn("Semantic record VALIDATION batch={} mode={} returnedEntities={} returnedRelations={} rejected={} reasons={} windowOnlyFallbacks={}",
            batchId(windows), documentLinking ? "linking/enrichment" : "local", entities.size(), relations.size(),
            rejected, reasons, locatorFallbacks);
        if (entities.size() + relations.size() > 0 && mentions.isEmpty() && claims.isEmpty()) {
            throw new IllegalArgumentException("Response contract: all returned records rejected; reasons=" + reasons);
        }
        return new Parsed(mentions, claims, rejected, Map.copyOf(reasons), 0,
            recoveredEndpointEntities, kindDiagnostics[0], kindDiagnostics[1], kindDiagnostics[2],
            entities.size(), relations.size());
    }

    /** Avoid including model text or source content in user-facing errors. */
    private static String responseContractDiagnostic(Exception malformed) {
        if (malformed instanceof IllegalArgumentException
                && malformed.getMessage() != null
                && malformed.getMessage().startsWith("Response contract:")) {
            return malformed.getMessage();
        }
        if (malformed instanceof JsonProcessingException json && json.getLocation() != null) {
            var location = json.getLocation();
            // Never use getMessage(), getOriginalMessage(), getSourceRef() or a stack trace here.
            return malformed.getClass().getSimpleName() + " at line " + location.getLineNr()
                + ", column " + location.getColumnNr() + ", charOffset " + location.getCharOffset();
        }
        return malformed.getClass().getSimpleName();
    }

    /** Missing/null collections do not invalidate other independently usable records. */
    private static <T> List<T> recordsOrEmpty(List<T> records, String phase, String batch, String field) {
        if (records != null) return records;
        LOG.warn("Semantic response COLLECTION ABSENT phase={} batch={} field={}; treating as empty", phase, batch, field);
        return List.of();
    }

    private static void recordKind(Map<String, Set<String>> byName, Set<String> entityKeys,
            String name, String kind) {
        byName.computeIfAbsent(SourceSemanticGraphBuilder.normalizeName(name),
            ignored -> new HashSet<>()).add(kind);
        entityKeys.add(SourceSemanticGraphBuilder.nameKey(name, kind));
    }

    private static String endpointKind(String name, String reportedKind,
            Map<String, Set<String>> knownKinds, int[] diagnostics) {
        String reported = kind(reportedKind);
        Set<String> previouslySeen = knownKinds.get(SourceSemanticGraphBuilder.normalizeName(name));
        if ((reported == null || "OTHER".equals(reported))
                && previouslySeen != null && previouslySeen.size() == 1) {
            String inferred = previouslySeen.iterator().next();
            if (!"OTHER".equals(inferred)) {
                diagnostics[0]++;
                return inferred;
            }
        }
        if (reported == null) {
            diagnostics[1]++;
            return "OTHER";
        }
        if (previouslySeen != null && !previouslySeen.contains(reported)
                && !previouslySeen.isEmpty()) {
            // Similar names and different declared kinds are not sufficient
            // grounds for asserting that two real-world entities are identical.
            diagnostics[2]++;
        }
        return reported;
    }

    /**
     * Classification predicate semantics already identify a type/class endpoint.
     * Correct inconsistent LLM kind labels without fabricating an INSTANCE_OF or
     * SUBCLASS_OF relation. Do not recast explicit individuals of the same name:
     * that could silently merge distinct physical devices with their model types.
     */
    private static ClassificationReconciliation normalizeClassificationKinds(
            List<SourceSemanticGraphBuilder.Mention> mentions,
            List<SourceSemanticGraphBuilder.Claim> claims) {
        Set<String> classNames = new HashSet<>();
        Set<String> individualRoles = new HashSet<>();
        for (SourceSemanticGraphBuilder.Claim claim : claims) {
            if ("INSTANCE_OF".equals(claim.predicate())) {
                classNames.add(SourceSemanticGraphBuilder.normalizeName(claim.object()));
                individualRoles.add(SourceSemanticGraphBuilder.normalizeName(claim.subject()));
            } else if ("SUBCLASS_OF".equals(claim.predicate())) {
                classNames.add(SourceSemanticGraphBuilder.normalizeName(claim.subject()));
                classNames.add(SourceSemanticGraphBuilder.normalizeName(claim.object()));
            } else {
                // If a named entity also participates in a normal factual
                // relationship, do not assume the CLASS is that same individual.
                individualRoles.add(SourceSemanticGraphBuilder.normalizeName(claim.subject()));
                individualRoles.add(SourceSemanticGraphBuilder.normalizeName(claim.object()));
            }
        }
        int corrected = 0;
        List<SourceSemanticGraphBuilder.Mention> updatedMentions = new ArrayList<>(mentions.size());
        for (SourceSemanticGraphBuilder.Mention mention : mentions) {
            String name = SourceSemanticGraphBuilder.normalizeName(mention.name());
            // A class-only name can be reconciled even if the model called it
            // SYSTEM or CONCEPT in entities[]. If it also played an individual
            // role, leave the two interpretations separate for human review.
            boolean promote = classNames.contains(name) && !individualRoles.contains(name)
                && !"CLASS".equals(mention.kind());
            if (promote) {
                corrected++;
                updatedMentions.add(new SourceSemanticGraphBuilder.Mention(mention.name(), "CLASS",
                    mention.passageId(), mention.quote(), mention.offsetWithinPassage(), mention.quoteParts(), mention.sourceWindowId()));
            } else {
                updatedMentions.add(mention);
            }
        }
        List<SourceSemanticGraphBuilder.Claim> updatedClaims = new ArrayList<>(claims.size());
        for (SourceSemanticGraphBuilder.Claim claim : claims) {
            String subjectKind = "SUBCLASS_OF".equals(claim.predicate()) ? "CLASS" : claim.subjectKind();
            String objectKind = ("INSTANCE_OF".equals(claim.predicate())
                || "SUBCLASS_OF".equals(claim.predicate())) ? "CLASS" : claim.objectKind();
            if (!subjectKind.equals(claim.subjectKind())) corrected++;
            if (!objectKind.equals(claim.objectKind())) corrected++;
            if (subjectKind.equals(claim.subjectKind()) && objectKind.equals(claim.objectKind())) {
                updatedClaims.add(claim);
            } else {
                updatedClaims.add(new SourceSemanticGraphBuilder.Claim(claim.subject(), subjectKind,
                    claim.predicate(), claim.object(), objectKind, claim.passageId(), claim.quote(),
                    claim.offsetWithinPassage(), claim.quoteParts(), claim.extractionStage(), claim.sourceWindowId(), claim.llmReviewFlagged()));
            }
        }
        return new ClassificationReconciliation(List.copyOf(updatedMentions),
            List.copyOf(updatedClaims), corrected);
    }

    /**
     * A model sometimes emits OTHER first and supplies a precise kind later.
     * Upgrade only exact-name OTHER references when every non-OTHER reference
     * agrees on one kind. Different explicit kinds are never silently merged.
     */
    private static KindReconciliation reconcileOtherKinds(
            List<SourceSemanticGraphBuilder.Mention> mentions,
            List<SourceSemanticGraphBuilder.Claim> claims) {
        Map<String, Set<String>> specificKinds = new LinkedHashMap<>();
        for (SourceSemanticGraphBuilder.Mention mention : mentions) {
            if (!"OTHER".equals(mention.kind())) {
                specificKinds.computeIfAbsent(SourceSemanticGraphBuilder.normalizeName(mention.name()),
                    ignored -> new HashSet<>()).add(mention.kind());
            }
        }
        for (SourceSemanticGraphBuilder.Claim claim : claims) {
            if (!"OTHER".equals(claim.subjectKind())) {
                specificKinds.computeIfAbsent(SourceSemanticGraphBuilder.normalizeName(claim.subject()),
                    ignored -> new HashSet<>()).add(claim.subjectKind());
            }
            if (!"OTHER".equals(claim.objectKind())) {
                specificKinds.computeIfAbsent(SourceSemanticGraphBuilder.normalizeName(claim.object()),
                    ignored -> new HashSet<>()).add(claim.objectKind());
            }
        }
        Map<String, String> upgrades = new LinkedHashMap<>();
        for (var entry : specificKinds.entrySet()) {
            if (entry.getValue().size() == 1) {
                upgrades.put(entry.getKey(), entry.getValue().iterator().next());
            }
        }
        List<SourceSemanticGraphBuilder.Mention> newMentions = new ArrayList<>(mentions.size());
        List<SourceSemanticGraphBuilder.Claim> newClaims = new ArrayList<>(claims.size());
        Set<String> upgradedNames = new HashSet<>();
        for (SourceSemanticGraphBuilder.Mention mention : mentions) {
            String kind = upgradedKind(mention.name(), mention.kind(), upgrades, upgradedNames);
            newMentions.add("OTHER".equals(mention.kind()) && !"OTHER".equals(kind)
                ? new SourceSemanticGraphBuilder.Mention(mention.name(), kind, mention.passageId(),
                    mention.quote(), mention.offsetWithinPassage(), mention.quoteParts(), mention.sourceWindowId())
                : mention);
        }
        for (SourceSemanticGraphBuilder.Claim claim : claims) {
            String subjectKind = upgradedKind(claim.subject(), claim.subjectKind(), upgrades, upgradedNames);
            String objectKind = upgradedKind(claim.object(), claim.objectKind(), upgrades, upgradedNames);
            if (!subjectKind.equals(claim.subjectKind()) || !objectKind.equals(claim.objectKind())) {
                newClaims.add(new SourceSemanticGraphBuilder.Claim(claim.subject(), subjectKind,
                    claim.predicate(), claim.object(), objectKind, claim.passageId(),
                    claim.quote(), claim.offsetWithinPassage(), claim.quoteParts(), claim.extractionStage(), claim.sourceWindowId(), claim.llmReviewFlagged()));
            } else {
                newClaims.add(claim);
            }
        }
        return new KindReconciliation(List.copyOf(newMentions), List.copyOf(newClaims),
            upgradedNames.size());
    }

    private static String upgradedKind(String name, String kind, Map<String, String> upgrades,
            Set<String> upgradedNames) {
        if (!"OTHER".equals(kind)) return kind;
        String normalizedName = SourceSemanticGraphBuilder.normalizeName(name);
        String candidate = upgrades.get(normalizedName);
        if (candidate == null) return kind;
        upgradedNames.add(normalizedName);
        return candidate;
    }

    /** Use the known request window; never search source text to accept a quotation. */
    private static Window reportedWindow(List<Window> windows, String reportedId) {
        if (reportedId != null && !reportedId.isBlank()) {
            for (Window window : windows) if (window.windowId().equals(reportedId.strip())) return window;
            return null;
        }
        return windows.size() == 1 ? windows.get(0) : null;
    }

    private static void reject(Map<String, Integer> reasons, String reason) {
        reasons.merge(reason, 1, Integer::sum);
    }

    private static boolean validName(String value) {
        return value != null && !value.isBlank() && value.length() <= 160
            && value.strip().length() >= 2;
    }

    private static final List<String> KINDS = List.of("PERSON", "ORGANIZATION", "SYSTEM", "PLACE",
        "CONCEPT", "EVENT", "CLASS", "TECHNIQUE", "OTHER");

    private static String kind(String value) {
        return value != null && KINDS.contains(value.toUpperCase(Locale.ROOT))
            ? value.toUpperCase(Locale.ROOT) : null;
    }

    /**
     * Require a unique source location, not merely a unique occurrence within a
     * temporary extraction window. An optional passageId disambiguates repeated
     * quotes across original passages. Overlapping windows pointing at the same
     * original passage offsets do not count as distinct source occurrences.
     *
     * If exact matching fails, recover ONLY differences in whitespace and retain
     * the literal matched source text. Neither punctuation nor words are modified.
     * Unresolved multiple occurrences are rejected, never anchored arbitrarily.
     */
    private static AnchorResult anchor(List<Window> windows,
            String windowId, String passageId, String quote) {
        return anchor(windows, windowId, passageId, null, quote);
    }

    private static AnchorResult anchor(List<Window> windows,
            String windowId, String passageId, String blockId, String quote) {
        if (quote == null || quote.isBlank() || quote.length() > 1200) {
            return AnchorResult.rejected("invalid or oversized quote");
        }
        if ((windowId == null || windowId.isBlank())
                && (passageId == null || passageId.isBlank())) {
            return AnchorResult.rejected("missing source locator");
        }
        List<Window> eligible = new ArrayList<>();
        for (Window window : windows) {
            if (windowId == null || window.windowId().equals(windowId)) eligible.add(window);
        }
        if (eligible.isEmpty()) return AnchorResult.rejected("unknown windowId");
        if (passageId != null && eligible.stream().noneMatch(window -> window.segments().stream()
                .anyMatch(segment -> passageId.equals(segment.passageId())))) {
            return AnchorResult.rejected("passageId outside declared window");
        }
        if (blockId != null && eligible.stream().noneMatch(window -> window.blocks().stream()
                .anyMatch(block -> block.blockId().equals(blockId)
                    && (passageId == null || block.passageId().equals(passageId))))) {
            return AnchorResult.rejected("unknown blockId or block outside source locator");
        }
        Map<List<SourceSemanticGraphBuilder.QuotePart>, AnchorMatch> found =
            collectMatches(eligible, passageId, blockId, quote, null);
        boolean recovered = false;
        if (found.isEmpty()) {
            // Require at least two lexical tokens: a one-word match cannot be
            // disambiguated safely through whitespace normalization.
            String[] tokens = WHITESPACE.split(quote.strip());
            if (tokens.length > 1) {
                StringBuilder pattern = new StringBuilder();
                for (String token : tokens) {
                    if (pattern.length() > 0) pattern.append(FLEXIBLE_SPACE);
                    pattern.append(Pattern.quote(token));
                }
                Pattern whitespaceVariant = Pattern.compile(pattern.toString(),
                    Pattern.UNICODE_CHARACTER_CLASS);
                found = collectMatches(eligible, passageId, blockId, null, whitespaceVariant);
                recovered = !found.isEmpty();
            }
        }
        if (found.isEmpty()) {
            return AnchorResult.rejected("quote not found (including whitespace-only variants)");
        }
        if (found.size() > 1) {
            return AnchorResult.rejected("quote has multiple source occurrences");
        }
        return AnchorResult.accepted(found.values().iterator().next(), recovered);
    }

    private static Map<List<SourceSemanticGraphBuilder.QuotePart>, AnchorMatch> collectMatches(
            List<Window> windows, String passageId, String blockId,
            String exact, Pattern whitespaceVariant) {
        Map<List<SourceSemanticGraphBuilder.QuotePart>, AnchorMatch> matches = new LinkedHashMap<>();
        for (Window window : windows) {
            if (exact != null) {
                int from = 0;
                int at;
                while ((at = window.text().indexOf(exact, from)) >= 0) {
                    addCandidate(matches, window, passageId, blockId, at, at + exact.length());
                    from = at + 1; // include overlapping occurrences
                }
            } else {
                Matcher matcher = whitespaceVariant.matcher(window.text());
                int from = 0;
                while (from < window.text().length() && matcher.find(from)) {
                    addCandidate(matches, window, passageId, blockId, matcher.start(), matcher.end());
                    from = matcher.start() + 1;
                }
            }
        }
        return matches;
    }

    /** An evidence match must map to contiguous, unchanged original passage slices. */
    private static void addCandidate(
            Map<List<SourceSemanticGraphBuilder.QuotePart>, AnchorMatch> matches,
            Window window, String passageId, String blockId, int start, int end) {
        if (blockId != null && window.blocks().stream().noneMatch(block ->
                blockId.equals(block.blockId()) && block.startInWindow() <= start
                    && block.endInWindow() >= end)) return;
        String literal = window.text().substring(start, end);
        if (literal.length() > 1200) return;
        List<SourceSemanticGraphBuilder.QuotePart> parts = new ArrayList<>();
        int covered = start;
        for (Segment segment : window.segments()) {
            int begin = Math.max(start, segment.startInWindow());
            int finish = Math.min(end, segment.endInWindow());
            if (begin >= finish) continue;
            if (begin != covered) return; // no fabricated gaps between passages
            String locatedBlock = null;
            for (SourceBlock block : window.blocks()) {
                if (segment.passageId().equals(block.passageId())
                        && block.startInWindow() <= begin && block.endInWindow() >= finish) {
                    locatedBlock = block.blockId();
                    break;
                }
            }
            parts.add(new SourceSemanticGraphBuilder.QuotePart(segment.passageId(),
                window.text().substring(begin, finish),
                segment.offsetWithinPassage() + begin - segment.startInWindow(), locatedBlock));
            covered = finish;
        }
        if (covered != end || parts.isEmpty()) return;
        // passageId names the starting passage; a truly contiguous source quote
        // may continue into following original passages.
        if (passageId != null && !passageId.equals(parts.get(0).passageId())) return;
        matches.putIfAbsent(List.copyOf(parts), new AnchorMatch(literal, List.copyOf(parts)));
    }

}
