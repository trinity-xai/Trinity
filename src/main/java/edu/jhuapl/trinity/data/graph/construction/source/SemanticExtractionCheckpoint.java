package edu.jhuapl.trinity.data.graph.construction.source;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Explicitly exportable phase barrier. Never writes automatically. Not a graph JSON file. */
public record SemanticExtractionCheckpoint(
    String format, int version, String catalog, Phase after,
    SourceDocumentSnapshot source, KnowledgeGraphExtractionConfig config,
    List<SourceSemanticExtractionEngine.Window> windows,
    List<SourceSemanticGraphBuilder.Mention> mentions,
    List<SourceSemanticGraphBuilder.Claim> claims,
    List<SourceSemanticGraphBuilder.SupportedAlias> aliases,
    Set<String> retiredAssertions, List<Map<String, Object>> reviewAudit,
    List<RunSegment> history, Resolution resolution, GraphDirectedCollection parentGraph) {

    public static final String FORMAT = "TrinitySemanticExtractionCheckpoint";
    public enum Phase { LOCAL, INITIAL_IDENTITY, LINKING, REVIEW, ENRICHMENT, LATE_IDENTITY }
    public record RunSegment(String executionId, String model, String reasoningEffort, KnowledgeGraphExtractionConfig config,
        Phase after, int validatedRequests, int retryAttempts, int rejectedRecords) { }
    // Use an array of assignments rather than serializing complex map keys as JSON strings.
    public record Assignment(LateSemanticIdentityResolution.OccurrenceKey occurrence,
                             LateSemanticIdentityResolution.Identity identity) { }
    public record Resolution(List<Assignment> assignments, Map<String, LateSemanticIdentityResolution.Identity> refs,
        List<LateSemanticIdentityResolution.DecisionEvidence> evidence,
        List<Map<String, Object>> audit, Map<String, Object> metrics) {
        public Resolution {
            assignments = List.copyOf(assignments); refs = Map.copyOf(refs);
            evidence = List.copyOf(evidence); audit = List.copyOf(audit); metrics = Map.copyOf(metrics);
        }
        static Resolution from(LateSemanticIdentityResolution value) {
            if (value == LateSemanticIdentityResolution.EMPTY) return null;
            return new Resolution(value.assignments.entrySet().stream()
                .map(e -> new Assignment(e.getKey(), e.getValue())).toList(),
                value.refs, value.evidence, value.audit, value.metrics);
        }
        LateSemanticIdentityResolution restore() {
            Map<LateSemanticIdentityResolution.OccurrenceKey, LateSemanticIdentityResolution.Identity> map = new LinkedHashMap<>();
            for (Assignment assignment : assignments) {
                if (map.putIfAbsent(assignment.occurrence(), assignment.identity()) != null)
                    throw new InputValidationException("Duplicate checkpoint occurrence assignment");
            }
            for (var decision : evidence)
                if (!refs.containsKey(decision.leftRef()) || !refs.containsKey(decision.rightRef()))
                    throw new InputValidationException("Unresolved checkpoint identity evidence");
            return new LateSemanticIdentityResolution(map, refs, evidence, audit, metrics);
        }
    }

    public SemanticExtractionCheckpoint {
        if (!FORMAT.equals(format) || version != 1 || !GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION.equals(catalog))
            throw new InputValidationException("Unsupported semantic checkpoint format or catalog");
        Objects.requireNonNull(after); Objects.requireNonNull(source); Objects.requireNonNull(config);
        windows = List.copyOf(windows); mentions = List.copyOf(mentions); claims = List.copyOf(claims);
        aliases = List.copyOf(aliases); retiredAssertions = Set.copyOf(retiredAssertions);
        reviewAudit = List.copyOf(reviewAudit); history = List.copyOf(history);
        if (windows.isEmpty() || (after != Phase.LATE_IDENTITY && resolution != null))
            throw new InputValidationException("Invalid semantic checkpoint phase state");
    }
    public String originalModel() {
        if (!history.isEmpty()) return history.get(history.size() - 1).model();
        if (parentGraph != null && parentGraph.getRunProvenance() != null && parentGraph.getRunProvenance().getParameters() != null)
            return Objects.toString(parentGraph.getRunProvenance().getParameters().get("model"), null);
        return null;
    }
    public static final class InputValidationException extends IllegalArgumentException {
        public InputValidationException(String message) { super(message); }
    }
    public boolean permits(Phase phase) { return phase.ordinal() > after.ordinal(); }
    public KnowledgeGraphExtractionConfig remaining(KnowledgeGraphExtractionConfig selected) {
        return new KnowledgeGraphExtractionConfig(config.windowStrategy(), config.maxWindowCharacters(),
            config.overlapCharacters(), selected.maxEntities(), selected.maxRelations(),
            permits(Phase.INITIAL_IDENTITY) && selected.initialIdentityReconciliation(),
            permits(Phase.LINKING) && selected.documentLinking(),
            permits(Phase.REVIEW) && selected.semanticReview(),
            permits(Phase.ENRICHMENT) && selected.hierarchyEnrichment(),
            permits(Phase.LATE_IDENTITY) && selected.lateIdentityReconciliation());
    }
    static SemanticExtractionCheckpoint capture(Phase after, SourceDocumentSnapshot source,
        KnowledgeGraphExtractionConfig config, List<SourceSemanticExtractionEngine.Window> windows,
        List<SourceSemanticGraphBuilder.Mention> mentions, List<SourceSemanticGraphBuilder.Claim> claims,
        List<SourceSemanticGraphBuilder.SupportedAlias> aliases, Set<String> retired,
        List<Map<String, Object>> audit, SemanticExtractionCheckpoint input, String executionId,
        String model, String reasoningEffort, int completed, int retries, int rejected, LateSemanticIdentityResolution resolution) {
        List<RunSegment> history = new ArrayList<>();
        if (input != null) history.addAll(input.history());
        history.add(new RunSegment(executionId, model, reasoningEffort, config, after, completed, retries, rejected));
        return new SemanticExtractionCheckpoint(FORMAT, 1, GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION,
            after, source, config, windows, mentions, claims, aliases, retired, audit, history,
            Resolution.from(resolution), input == null ? null : input.parentGraph());
    }
    public void validateWindows() {
        if (!windows.equals(SourceSemanticExtractionEngine.batches(source, config).stream().map(b -> b.get(0)).toList()))
            throw new InputValidationException("Checkpoint windows do not match source and saved planning settings");
        var windowIds = new java.util.HashSet<String>();
        var passages = new java.util.HashSet<String>();
        for (var w : windows) windowIds.add(w.windowId());
        for (var p : source.passages()) passages.add(p.passageId());
        Set<String> kinds = Set.of("PERSON", "ORGANIZATION", "SYSTEM", "PLACE", "CONCEPT", "EVENT", "CLASS", "TECHNIQUE", "OTHER");
        for (var m : mentions) {
            validateName(m.name(), m.kind(), kinds);
            validateLocator(m.sourceWindowId(), m.passageId(), m.quoteParts(), windowIds, passages);
        }
        for (var c : claims) {
            validateName(c.subject(), c.subjectKind(), kinds); validateName(c.object(), c.objectKind(), kinds);
            if (c.sourceWindowId() == null || !windowIds.contains(c.sourceWindowId())) throw new InputValidationException("Checkpoint claim lacks source window");
            validateLocator(c.sourceWindowId(), c.passageId(), c.quoteParts(), windowIds, passages);
            if (!SourceSemanticGraphBuilder.validPredicate(c.predicate())) throw new InputValidationException("Invalid checkpoint predicate");
        }
        for (var a : aliases) {
            validateName(a.alias(), a.kind(), kinds); validateName(a.canonical(), a.kind(), kinds);
            validateLocator(null, null, a.quoteParts(), windowIds, passages);
        }
        if (resolution != null) resolution.restore();
        if (parentGraph != null) SemanticGraphRefinement.reconstruct(parentGraph, source);
    }
    private static void validateName(String name, String kind, Set<String> kinds) {
        if (name == null || name.isBlank() || name.length() > 160 || kind == null || !kinds.contains(kind))
            throw new InputValidationException("Invalid checkpoint typed identity");
    }
    private static void validateLocator(String window, String passage, List<SourceSemanticGraphBuilder.QuotePart> parts,
        Set<String> windows, Set<String> passages) {
        if ((window != null && !windows.contains(window)) || (passage != null && !passages.contains(passage)) || parts.isEmpty())
            throw new InputValidationException("Invalid checkpoint source locator");
        for (var part : parts) if ((part.passageId() != null && !passages.contains(part.passageId()))
            || (part.passageId() == null && window == null)) throw new InputValidationException("Invalid checkpoint evidence locator");
    }
    private static ObjectMapper mapper() { return new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS); }
    public static SemanticExtractionCheckpoint read(File file) throws IOException {
        var checkpoint = mapper().readValue(file, SemanticExtractionCheckpoint.class);
        checkpoint.validateWindows();
        return checkpoint;
    }
    public void write(File file) throws IOException {
        // Only invoked by an explicit Save Checkpoint action with a user-selected destination.
        mapper().writerWithDefaultPrettyPrinter().writeValue(file, this);
    }
}
