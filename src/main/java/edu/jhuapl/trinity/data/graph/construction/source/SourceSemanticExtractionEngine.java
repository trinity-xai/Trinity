package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.messages.llm.SourceSemanticExtractionResponse;
import edu.jhuapl.trinity.data.messages.llm.SourceSemanticIdentityResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.jhuapl.trinity.data.messages.llm.Prompts;
import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog;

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
    /** Former fixed-window defaults are retained as aliases for compatibility. */
    public static final int WINDOW_CHARS = KnowledgeGraphExtractionConfig.defaults().maxWindowCharacters();
    public static final int WINDOW_OVERLAP = KnowledgeGraphExtractionConfig.defaults().overlapCharacters();
    public static final int MAX_BATCH_CHARS = WINDOW_CHARS;
    private static final int MAX_OUTPUT_RECORDS_PER_BATCH = 40; // Identity response limit only.
    private static final int LINKING_ENDPOINTS_PER_RELATION = 2;
    private static final int LINK_WINDOWS_PER_REQUEST = 2;
    private static final int MAX_GLOBAL_CONTEXT_ENTITIES = 180;
    private static final int MAX_GLOBAL_CONTEXT_CLAIMS = 150;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Whitespace-only recovery preserves every non-whitespace source character. */
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final String FLEXIBLE_SPACE = "\\s{1,32}";

    @FunctionalInterface public interface Responder {
        String respond(String prompt) throws Exception;
    }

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
                         int endpointKindsUpgraded, int newDocumentLinkEntities) {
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
    private record Parsed(List<SourceSemanticGraphBuilder.Mention> mentions,
                          List<SourceSemanticGraphBuilder.Claim> claims, int rejectedRecords,
                          Map<String, Integer> rejectionReasons, int whitespaceRecovered,
                          int recoveredEndpointEntities, int inferredEndpointKinds,
                          int unresolvedEndpointKinds, int endpointKindConflicts) { }

    /** Exact anchoring is retained only for conservative alias merging, not normal extraction. */
    private record AnchorMatch(String quote, List<SourceSemanticGraphBuilder.QuotePart> parts) { }
    private record AnchorResult(AnchorMatch match, String rejectionReason, boolean whitespaceRecovered) {
        private static AnchorResult rejected(String reason) { return new AnchorResult(null, reason, false); }
        private static AnchorResult accepted(AnchorMatch match, boolean recovered) {
            return new AnchorResult(match, null, recovered);
        }
    }

    private SourceSemanticExtractionEngine() { }

    /** One request per source window; no hidden retries or output token budgets. */
    public static int requestCount(SourceDocumentSnapshot source) {
        return requestCount(source, KnowledgeGraphExtractionConfig.defaults());
    }

    public static int requestCount(SourceDocumentSnapshot source, KnowledgeGraphExtractionConfig config) {
        int windows = batches(source, config).size();
        return windows == 0 || !config.documentWideAnalysis() || windows == 1
            ? windows : windows + 1 + (windows + LINK_WINDOWS_PER_REQUEST - 1) / LINK_WINDOWS_PER_REQUEST;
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
        Objects.requireNonNull(source, "source");
        if (model == null || model.isBlank()) throw new IllegalArgumentException("A chat model is required");
        Objects.requireNonNull(responder, "responder");
        Objects.requireNonNull(cancelled, "cancelled");

        List<List<Window>> planned = batches(source, config);
        int total = requestCount(source, config);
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
        Map<String, Integer> rejectionReasons = new java.util.LinkedHashMap<>();
        List<SourceSemanticGraphBuilder.Mention> mentions = new ArrayList<>();
        List<SourceSemanticGraphBuilder.Claim> claims = new ArrayList<>();

        for (List<Window> batch : planned) {
            checkCancelled(cancelled);
            Window window = batch.get(0);
            String response;
            try {
                response = responder.respond(prompt(batch, config));
            } catch (OutputTruncatedException truncated) {
                checkCancelled(cancelled);
                throw new IllegalStateException("Knowledge extraction stopped at window "
                    + window.windowId() + " (" + window.text().length() + " source characters): "
                    + truncated.getMessage() + ". No automatic retries were made.", truncated);
            }
            checkCancelled(cancelled);
            Parsed parsed;
            try {
                parsed = parseBatch(response, batch, mentions, claims,
                    config.maxEntities(), config.maxRelations(), false);
            } catch (JsonProcessingException | IllegalArgumentException malformed) {
                checkCancelled(cancelled);
                throw new IllegalStateException("Knowledge extraction stopped at window "
                    + window.windowId() + " (" + window.text().length()
                    + " source characters): " + responseContractDiagnostic(malformed)
                    + ". No automatic retries were made.", malformed);
            }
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
        int documentLinkClaims = 0;
        int documentHierarchyClaims = 0;
        int contextNamesOmitted = 0;
        List<SourceSemanticGraphBuilder.SupportedAlias> verifiedAliases = List.of();
        if (config.documentWideAnalysis() && planned.size() > 1) {
            List<Window> allWindows = planned.stream().map(batch -> batch.get(0)).toList();
            List<NamedEvidence> catalog = nameCatalog(mentions, claims, allWindows);
            // Identity suggestions are source-checked; uncertain aliases never merge nodes.
            checkCancelled(cancelled);
            IdentityPass identity = resolveIdentities(catalog, allWindows, responder, cancelled);
            verifiedAliases = identity.aliases();
            identity.rejections().forEach((key, count) -> rejectionReasons.merge(key, count, Integer::sum));
            rejected += identity.rejections().values().stream().mapToInt(Integer::intValue).sum();
            completed++;
            if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                mentions.size(), claims.size(), rejected, whitespaceRecovered, "Entity reconciliation"));

            Map<String, String> canonical = new LinkedHashMap<>();
            for (var alias : verifiedAliases) {
                canonical.put(SourceSemanticGraphBuilder.nameKey(alias.alias(), alias.kind()),
                    alias.canonical());
            }
            Map<String, NamedEvidence> globalCatalog = new LinkedHashMap<>();
            for (NamedEvidence name : catalog) {
                String selectedName = canonical.getOrDefault(
                    SourceSemanticGraphBuilder.nameKey(name.name(), name.kind()), name.name());
                String key = SourceSemanticGraphBuilder.nameKey(selectedName, name.kind());
                globalCatalog.putIfAbsent(key, new NamedEvidence(selectedName, name.kind(),
                    name.windowId(), name.quote()));
            }
            int omissions = Math.max(0, globalCatalog.size() - MAX_GLOBAL_CONTEXT_ENTITIES);
            contextNamesOmitted = omissions;
            // This is context supplied to the model, not a whitelist that can
            // exclude entities newly discovered in the source windows.
            List<Map<String, Object>> compactCatalog = new ArrayList<>();
            for (NamedEvidence entry : globalCatalog.values()) {
                if (compactCatalog.size() >= MAX_GLOBAL_CONTEXT_ENTITIES) break;
                compactCatalog.add(Map.of("name", entry.name(), "kind", entry.kind()));
            }
            for (int start = 0; start < planned.size(); start += LINK_WINDOWS_PER_REQUEST) {
                checkCancelled(cancelled);
                List<Window> group = new ArrayList<>();
                for (int i = start; i < Math.min(start + LINK_WINDOWS_PER_REQUEST, planned.size()); i++) {
                    group.add(planned.get(i).get(0));
                }
                String response = responder.respond(linkingPrompt(group, compactCatalog, claims,
                    canonical, config));
                checkCancelled(cancelled);
                Parsed linked;
                try {
                    linked = parseBatch(response, group, mentions, claims,
                        Math.max(config.maxEntities(),
                            LINKING_ENDPOINTS_PER_RELATION * config.maxRelations()),
                        config.maxRelations(), true);
                } catch (JsonProcessingException | IllegalArgumentException malformed) {
                    String detail = responseContractDiagnostic(malformed);
                    throw new IllegalStateException("Document-wide relationship discovery failed in "
                        + group.get(0).windowId() + ": " + detail
                        + "; no partial graph was published", malformed);
                }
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
                    if (subject.equalsIgnoreCase(object) && claim.subjectKind().equals(claim.objectKind())) {
                        reject(rejectionReasons, "document-linking: self relationship");
                        rejected++;
                        continue;
                    }
                    SourceSemanticGraphBuilder.Claim accepted = new SourceSemanticGraphBuilder.Claim(
                        subject, claim.subjectKind(), claim.predicate(), object, claim.objectKind(),
                        claim.passageId(), claim.quote(), claim.offsetWithinPassage(),
                        claim.quoteParts(), "DOCUMENT_LINKING");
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
                    mentions.add(new SourceSemanticGraphBuilder.Mention(selected, mention.kind(),
                        mention.passageId(), mention.quote(), mention.offsetWithinPassage(), mention.quoteParts()));
                    if (!globalCatalog.containsKey(key)) {
                        globalCatalog.put(key, new NamedEvidence(selected, mention.kind(),
                            group.get(0).windowId(), mention.quote()));
                        newDocumentLinkEntities++;
                        if (compactCatalog.size() < MAX_GLOBAL_CONTEXT_ENTITIES) {
                            compactCatalog.add(Map.of("name", selected, "kind", mention.kind()));
                        } else {
                            contextNamesOmitted++;
                        }
                    }
                }
                completed++;
                if (onProgress != null) onProgress.accept(new WindowProgress(completed, total,
                    mentions.size(), claims.size(), rejected, whitespaceRecovered,
                    "Relationship and hierarchy discovery"));
            }
        }
        checkCancelled(cancelled);
        KindReconciliation finalReconciliation = reconcileOtherKinds(mentions, claims);
        mentions = finalReconciliation.mentions();
        claims = finalReconciliation.claims();
        endpointKindsUpgraded += finalReconciliation.namesUpgraded();
        ClassificationReconciliation finalClasses = normalizeClassificationKinds(mentions, claims);
        mentions = new ArrayList<>(finalClasses.mentions());
        claims = new ArrayList<>(finalClasses.claims());
        classificationKindsCorrected += finalClasses.kindsCorrected();
        GraphDirectedCollection graph = SourceSemanticGraphBuilder.build(source, model,
            mentions, claims, rejected, verifiedAliases);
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
            params.put("extractionRejectionReasons", Map.copyOf(rejectionReasons));
            params.put("aliasWhitespaceRecoveredEvidenceRecords", whitespaceRecovered);
            params.put("quoteValidation", "NONE_FOR_ENTITIES_AND_RELATIONSHIPS");
            params.put("documentWideAnalysis", config.documentWideAnalysis());
            params.put("acceptedExplicitEntityAliases", verifiedAliases.size());
            params.put("documentLinkCandidateClaims", documentLinkClaims);
            params.put("documentHierarchyCandidateClaims", documentHierarchyClaims);
            params.put("documentCatalogNamesOmitted", contextNamesOmitted);
            params.put("relationEndpointEntitiesRecovered", endpointEntitiesRecovered);
            params.put("relationEndpointKindsInferred", endpointKindsInferred);
            params.put("relationEndpointKindsUnresolved", endpointKindsUnresolved);
            params.put("relationEndpointKindConflicts", endpointKindConflicts);
            params.put("unresolvedKindsUpgradedFromLaterEvidence", endpointKindsUpgraded);
            params.put("newDocumentLinkEntities", newDocumentLinkEntities);
            params.put("classificationEndpointKindsNormalized", classificationKindsCorrected);
            params.put("classificationKindPolicy", "INSTANCE_OF object and SUBCLASS_OF endpoints are CLASS; no new classification edges inferred");
            params.put("endpointIdentityPolicy", "Exact normalized names and unique known kinds only; ambiguous identities remain separate");
            graph.getRunProvenance().setParameters(params);
        }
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
            endpointKindsUpgraded, newDocumentLinkEntities);
    }

    private static List<NamedEvidence> nameCatalog(
            List<SourceSemanticGraphBuilder.Mention> mentions,
            List<SourceSemanticGraphBuilder.Claim> claims, List<Window> windows) {
        Map<String, NamedEvidence> names = new LinkedHashMap<>();
        for (SourceSemanticGraphBuilder.Mention mention : mentions) {
            addName(names, windows, mention.name(), mention.kind(), mention.passageId(),
                mention.offsetWithinPassage(), mention.quote());
        }
        for (SourceSemanticGraphBuilder.Claim claim : claims) {
            addName(names, windows, claim.subject(), claim.subjectKind(), claim.passageId(),
                claim.offsetWithinPassage(), claim.quote());
            addName(names, windows, claim.object(), claim.objectKind(), claim.passageId(),
                claim.offsetWithinPassage(), claim.quote());
        }
        return List.copyOf(names.values());
    }

    private static void addName(Map<String, NamedEvidence> names, List<Window> windows,
            String name, String kind, String passageId, int offset, String quote) {
        String key = SourceSemanticGraphBuilder.nameKey(name, kind);
        if (names.containsKey(key)) return;
        if (offset < 0) {
            // No quotation search: use the window that produced the extraction as
            // approximate context for conservative, separately verified aliases.
            for (Window window : windows) {
                if (window.passageId().equals(passageId)) {
                    names.put(key, new NamedEvidence(name, kind, window.windowId(),
                        quote == null ? "" : quote));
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
        JsonNode root = parseJsonObject(response);
        JsonNode aliases = root.path("aliases");
        if (!aliases.isArray() || aliases.size() > MAX_OUTPUT_RECORDS_PER_BATCH) {
            throw new IllegalArgumentException("Identity response requires bounded aliases[]");
        }
        Map<String, NamedEvidence> known = new LinkedHashMap<>();
        for (NamedEvidence item : catalog.stream().limit(MAX_GLOBAL_CONTEXT_ENTITIES).toList()) {
            known.put(SourceSemanticGraphBuilder.nameKey(item.name(), item.kind()), item);
        }
        List<SourceSemanticGraphBuilder.SupportedAlias> accepted = new ArrayList<>();
        Map<String, Integer> reasons = new LinkedHashMap<>();
        Set<String> usedAliases = new HashSet<>();
        Set<String> usedCanonicals = new HashSet<>();
        for (JsonNode item : aliases) {
            if (!textFieldsOrAbsent(item, "alias", "canonical", "kind", "windowId", "quote")) {
                reject(reasons, "identity: invalid JSON field types");
                continue;
            }
            SourceSemanticIdentityResponse.Alias value;
            try {
                value = MAPPER.treeToValue(item, SourceSemanticIdentityResponse.Alias.class);
            } catch (JsonProcessingException error) {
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

    private static boolean explicitEquivalence(String quote, String alias, String canonical) {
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

    private static String linkingPrompt(List<Window> windows, List<Map<String, Object>> catalog,
            List<SourceSemanticGraphBuilder.Claim> existing, Map<String, String> canonical,
            KnowledgeGraphExtractionConfig config) throws java.io.IOException {
        List<Map<String, Object>> suppliedWindows = windows.stream().map(w ->
            Map.<String, Object>of("windowId", w.windowId(), "text", w.text())).toList();
        List<Map<String, Object>> knownClaims = new ArrayList<>();
        for (SourceSemanticGraphBuilder.Claim claim : existing) {
            if (knownClaims.size() >= MAX_GLOBAL_CONTEXT_CLAIMS) break;
            String sub = canonical.getOrDefault(SourceSemanticGraphBuilder.nameKey(
                claim.subject(), claim.subjectKind()), claim.subject());
            String obj = canonical.getOrDefault(SourceSemanticGraphBuilder.nameKey(
                claim.object(), claim.objectKind()), claim.object());
            knownClaims.add(Map.of("subject", sub, "predicate", claim.predicate(),
                "object", obj));
        }
        return Prompts.insertKnowledgeGraphLinkingVariables(
            Prompts.loadKnowledgeGraphLinkingPrompt(), MAPPER.writeValueAsString(catalog),
            MAPPER.writeValueAsString(knownClaims), MAPPER.writeValueAsString(suppliedWindows),
            config.maxRelations());
    }

    private static JsonNode parseJsonObject(String response) throws JsonProcessingException {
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
        JsonNode root = MAPPER.readTree(body);
        if (root == null || !root.isObject()) throw new IllegalArgumentException("Response is not JSON object");
        return root;
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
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
        List<Map<String, Object>> supplied = new ArrayList<>();
        for (Window window : batch) {
            supplied.add(Map.of("windowId", window.windowId(), "text", window.text()));
        }
        // External templates are reloaded before each request; the configured
        // entity/relationship limits are inserted, not hardcoded in Java prompts.
        String template = Prompts.loadKnowledgeGraphExtractionPrompt(false);
        return Prompts.insertKnowledgeGraphVariables(template,
            MAPPER.writeValueAsString(supplied), config.maxEntities(), config.maxRelations());
    }

    /**
     * Each ordinary extraction response honors the configured entity and
     * relationship limits. Document-wide linking is different: up to two
     * previously unknown endpoint entities can be named for every relationship.
     * Accepting those declared endpoints is not an unbounded model-generated
     * predicate or entity discovery mechanism.
     */
    private static Parsed parseBatch(String response, List<Window> windows,
            List<SourceSemanticGraphBuilder.Mention> previousMentions,
            List<SourceSemanticGraphBuilder.Claim> previousClaims,
            int maxEntities, int maxRelations, boolean documentLinking)
            throws JsonProcessingException {
        if (response == null || response.isBlank()) {
            throw new IllegalArgumentException("Chat model returned an empty semantic extraction response");
        }
        JsonNode root = parseJsonObject(response);
        JsonNode entities = root.get("entities");
        JsonNode relations = root.get("relations");
        // In linking only, explicit relation endpoints can supply the entity
        // identities. The normal parser already derives the missing mentions.
        if (documentLinking && entities == null && relations != null && relations.isArray()) {
            entities = MAPPER.createArrayNode();
        }
        if (entities == null || !entities.isArray() || relations == null || !relations.isArray()) {
            throw new IllegalArgumentException("Response contract: expected entities[] and relations[]"
                + " arrays; received entities=" + jsonFieldShape(entities)
                + ", relations=" + jsonFieldShape(relations)
                + ", rootKeys=" + safeJsonKeys(root));
        }
        if (entities.size() > maxEntities || relations.size() > maxRelations) {
            throw new IllegalArgumentException("Response contract: entities[] count=" + entities.size()
                + " (allowed " + maxEntities + "), relations[] count=" + relations.size()
                + " (allowed " + maxRelations + "), phase="
                + (documentLinking ? "document-linking" : "extraction"));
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
        for (JsonNode item : entities) {
            if (!textFieldsOrAbsent(item, "name", "kind", "windowId", "passageId", "blockId", "quote")) {
                reject(reasons, "entity: invalid JSON field types");
                continue;
            }
            SourceSemanticExtractionResponse.Entity record;
            try {
                record = MAPPER.treeToValue(item, SourceSemanticExtractionResponse.Entity.class);
            } catch (JsonProcessingException invalidRecord) {
                reject(reasons, "entity: incompatible JSON fields");
                continue;
            }
            if (!validName(record.name())) {
                reject(reasons, "entity: invalid name");
                continue;
            }
            String name = record.name().strip();
            String entityKind = endpointKind(name, record.kind(), knownKinds, kindDiagnostics);
            Window sourceWindow = reportedWindow(windows, record.windowId());
            String quote = record.quote() == null ? "" : record.quote();
            var part = new SourceSemanticGraphBuilder.QuotePart(sourceWindow.passageId(), quote, -1);
            mentions.add(new SourceSemanticGraphBuilder.Mention(name, entityKind,
                sourceWindow.passageId(), quote, -1, List.of(part)));
            recordKind(knownKinds, knownEntityKeys, name, entityKind);
        }
        for (JsonNode item : relations) {
            if (!textFieldsOrAbsent(item, "subject", "subjectKind", "predicate", "object",
                    "objectKind", "windowId", "passageId", "blockId", "quote")) {
                reject(reasons, "relation: invalid JSON field types");
                continue;
            }
            SourceSemanticExtractionResponse.Relation record;
            try {
                record = MAPPER.treeToValue(item, SourceSemanticExtractionResponse.Relation.class);
            } catch (JsonProcessingException invalidRecord) {
                reject(reasons, "relation: incompatible JSON fields");
                continue;
            }
            if (!validName(record.subject()) || !validName(record.object())) {
                reject(reasons, "relation: invalid endpoint name");
                continue;
            }
            String predicate = GraphSemanticCatalog.canonicalExtractedPredicate(record.predicate());
            if (predicate == null) {
                String label = record.predicate() == null ? "null"
                    : record.predicate().strip().replaceAll("[\r\n\t]", " ");
                if (label.length() > 80) label = label.substring(0, 80);
                String locator = record.blockId() == null ? record.windowId() : record.blockId();
                reject(reasons, "relation: unmappable predicate [" + label + "] at " + locator);
                continue;
            }
            String subject = record.subject().strip();
            String object = record.object().strip();
            String subjectKind = endpointKind(subject, record.subjectKind(), knownKinds, kindDiagnostics);
            String objectKind = endpointKind(object, record.objectKind(), knownKinds, kindDiagnostics);
            Window sourceWindow = reportedWindow(windows, record.windowId());
            String quote = record.quote() == null ? "" : record.quote();
            var part = new SourceSemanticGraphBuilder.QuotePart(sourceWindow.passageId(), quote, -1);
            claims.add(new SourceSemanticGraphBuilder.Claim(subject, subjectKind, predicate,
                object, objectKind, sourceWindow.passageId(), quote, -1, List.of(part)));
            // Relationship-discovered endpoints get the same document/window
            // provenance as the claim and become real mention candidates.
            if (knownEntityKeys.add(SourceSemanticGraphBuilder.nameKey(subject, subjectKind))) {
                mentions.add(new SourceSemanticGraphBuilder.Mention(subject, subjectKind,
                    sourceWindow.passageId(), quote, -1, List.of(part)));
                recoveredEndpointEntities++;
            }
            recordKind(knownKinds, knownEntityKeys, subject, subjectKind);
            if (knownEntityKeys.add(SourceSemanticGraphBuilder.nameKey(object, objectKind))) {
                mentions.add(new SourceSemanticGraphBuilder.Mention(object, objectKind,
                    sourceWindow.passageId(), quote, -1, List.of(part)));
                recoveredEndpointEntities++;
            }
            recordKind(knownKinds, knownEntityKeys, object, objectKind);
        }
        int rejected = reasons.values().stream().mapToInt(Integer::intValue).sum();
        return new Parsed(mentions, claims, rejected, Map.copyOf(reasons), 0,
            recoveredEndpointEntities, kindDiagnostics[0], kindDiagnostics[1], kindDiagnostics[2]);
    }

    /** Avoid including model text or source content in user-facing errors. */
    private static String responseContractDiagnostic(Exception malformed) {
        if (malformed instanceof IllegalArgumentException
                && malformed.getMessage() != null
                && malformed.getMessage().startsWith("Response contract:")) {
            return malformed.getMessage();
        }
        return malformed.getClass().getSimpleName();
    }

    private static String jsonFieldShape(JsonNode node) {
        if (node == null) return "missing";
        if (node.isNull()) return "null";
        if (node.isArray()) return "array(" + node.size() + ")";
        if (node.isObject()) return "object";
        if (node.isTextual()) return "string";
        if (node.isNumber()) return "number";
        if (node.isBoolean()) return "boolean";
        return "other";
    }

    /** Log field names only, never source text or generated quotations. */
    private static String safeJsonKeys(JsonNode root) {
        List<String> keys = new ArrayList<>();
        var fields = root.fieldNames();
        while (fields.hasNext() && keys.size() < 10) {
            String name = fields.next().replaceAll("[^A-Za-z0-9_]", "?");
            keys.add(name.substring(0, Math.min(name.length(), 32)));
        }
        return keys.toString();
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
                    mention.passageId(), mention.quote(), mention.offsetWithinPassage(), mention.quoteParts()));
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
                    claim.offsetWithinPassage(), claim.quoteParts(), claim.extractionStage()));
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
                    mention.quote(), mention.offsetWithinPassage(), mention.quoteParts())
                : mention);
        }
        for (SourceSemanticGraphBuilder.Claim claim : claims) {
            String subjectKind = upgradedKind(claim.subject(), claim.subjectKind(), upgrades, upgradedNames);
            String objectKind = upgradedKind(claim.object(), claim.objectKind(), upgrades, upgradedNames);
            if (!subjectKind.equals(claim.subjectKind()) || !objectKind.equals(claim.objectKind())) {
                newClaims.add(new SourceSemanticGraphBuilder.Claim(claim.subject(), subjectKind,
                    claim.predicate(), claim.object(), objectKind, claim.passageId(),
                    claim.quote(), claim.offsetWithinPassage(), claim.quoteParts(), claim.extractionStage()));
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
        if (reportedId != null) {
            for (Window window : windows) {
                if (window.windowId().equals(reportedId)) return window;
            }
        }
        return windows.get(0);
    }

    private static void reject(Map<String, Integer> reasons, String reason) {
        reasons.merge(reason, 1, Integer::sum);
    }

    private static boolean validName(String value) {
        return value != null && !value.isBlank() && value.length() <= 160
            && value.strip().length() >= 2;
    }

    /** Retain the original JsonNode parser's no-scalar-coercion rule. */
    private static boolean textFieldsOrAbsent(JsonNode item, String... fields) {
        if (item == null || !item.isObject()) return false;
        for (String field : fields) {
            JsonNode value = item.get(field);
            if (value != null && !value.isNull() && !value.isTextual()) return false;
        }
        return true;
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
