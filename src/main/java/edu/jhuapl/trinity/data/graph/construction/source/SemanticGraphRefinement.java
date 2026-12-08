package edu.jhuapl.trinity.data.graph.construction.source;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphNode;
import edu.jhuapl.trinity.data.graph.semantics.GraphAssertionOrigin;
import edu.jhuapl.trinity.data.graph.semantics.GraphEvidence;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticValidator;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Reconstructs a working inventory from a pre-contextual-resolution, single-document V2 export.
 * The parent export is retained as lineage, not represented as an exact earlier checkpoint. */
public final class SemanticGraphRefinement {
    private SemanticGraphRefinement() { }
    private static final Set<String> KINDS = Set.of("PERSON", "ORGANIZATION", "SYSTEM", "PLACE",
        "CONCEPT", "EVENT", "CLASS", "TECHNIQUE", "OTHER");

    public static SemanticExtractionCheckpoint read(File file, SourceDocumentSnapshot source) throws IOException {
        var graph = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .readValue(file, GraphDirectedCollection.class);
        return reconstruct(graph, source);
    }
    static SemanticExtractionCheckpoint reconstruct(GraphDirectedCollection graph, SourceDocumentSnapshot source) {
        require(source != null, "Select the original imported source before loading a graph");
        require(graph != null && GraphDirectedCollection.TYPESTRING.equals(graph.getType())
            && Integer.valueOf(2).equals(graph.getSchemaVersion()) && graph.getRunProvenance() != null,
            "Refinement requires a source-extracted schema V2 graph");
        var run = graph.getRunProvenance();
        var params = run.getParameters();
        require(params != null && GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION.equals(params.get("predicateCatalogVersion"))
            && List.of(source.documentId()).equals(run.getSourceDocumentIds())
            && source.documentRevision().equals(params.get("sourceRevision")),
            "Graph and selected source document identity/revision do not match");
        require(!Boolean.TRUE.equals(params.get("lateIdentityReconciliationEnabled"))
            && !Boolean.TRUE.equals(params.get("identityResolutionReplay")) && !params.containsKey("refinementParentGraphId"),
            "Already late-reconciled graphs require their exact checkpoint, not reconstruction");
        var validation = GraphSemanticValidator.validate(graph, GraphSemanticValidator.Mode.STRICT_TYPED);
        require(validation.issues().stream().noneMatch(i -> i.severity() == GraphSemanticValidator.Severity.ERROR
            && !"HIERARCHY_CYCLE".equals(i.code())), "Graph failed strict semantic validation");
        var config = new KnowledgeGraphExtractionConfig(
            KnowledgeGraphExtractionConfig.WindowStrategy.valueOf(Objects.toString(params.get("windowStrategy"), "")),
            number(params, "maxWindowCharacters"), number(params, "overlapCharacters"),
            number(params, "maxEntitiesPerRequest"), number(params, "maxRelationsPerRequest"),
            false, false, false, false, true);
        var windows = SourceSemanticExtractionEngine.batches(source, config).stream().map(b -> b.get(0)).toList();
        require(!windows.isEmpty() && SourceSemanticExtractionEngine.windowManifest(windows).equals(params.get("sourceWindowManifest")),
            "Original passage/window manifest differs; reimport using the original source and chunk settings");
        Map<String, SourceSemanticExtractionEngine.Window> byWindow = new HashMap<>();
        for (var w : windows) byWindow.put(w.windowId(), w);
        Map<String, SourceDocumentSnapshot.Passage> byPassage = new HashMap<>();
        for (var p : source.passages()) byPassage.put(p.passageId(), p);
        Map<String, GraphEvidence> evidence = new LinkedHashMap<>();
        require(graph.getEvidenceRecords() != null, "Graph has no source evidence");
        for (var e : graph.getEvidenceRecords()) {
            require(source.documentId().equals(e.getDocumentId()) && source.documentRevision().equals(e.getDocumentRevision()),
                "Evidence belongs to a different source revision");
            require("UNREVIEWED".equals(e.getReviewStatus()), "Refinement cannot rewrite independently reviewed evidence");
            require(e.getSourceWindowId() == null || byWindow.containsKey(e.getSourceWindowId()), "Unknown evidence window");
            part(e, byPassage); // validate every inherited evidence record before any request
            require(evidence.putIfAbsent(e.getEvidenceId(), e) == null, "Duplicate inherited evidence ID");
        }
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Set<String> keys = new HashSet<>();
        List<SourceSemanticGraphBuilder.Mention> mentions = new ArrayList<>();
        List<SourceSemanticGraphBuilder.Claim> claims = new ArrayList<>();
        List<SourceSemanticGraphBuilder.SupportedAlias> aliases = new ArrayList<>();
        Set<String> assignedAliases = new HashSet<>();
        Set<String> representedNodes = new HashSet<>();
        for (var node : graph.getNodes()) {
            String name = name(node), kind = node.getNodeKind();
            require(node.getProperties() != null && !node.getProperties().containsKey("identityContextDiscriminator")
                && kind != null && KINDS.contains(kind) && name != null && !name.isBlank() && name.length() <= 160, "Graph contains unsupported or contextual identity");
            require("UNREVIEWED".equals(node.getProperties().get("reviewStatus")), "Refinement cannot rewrite independently reviewed entities");
            require(keys.add(SourceSemanticGraphBuilder.nameKey(name, kind)), "Duplicate typed identities require an exact checkpoint");
            require(nodes.putIfAbsent(node.getEntityID(), node) == null, "Duplicate graph node ID");
            for (String id : strings(node.getProperties().get("mentionEvidenceIds"))) {
                GraphEvidence e = evidence.get(id);
                require(e != null, "Unresolved node evidence reference");
                var part = part(e, byPassage);
                String window = sourceWindow(e, windows);
                mentions.add(new SourceSemanticGraphBuilder.Mention(name, kind, e.getPassageId(), part.quote(),
                    part.offsetWithinPassage(), List.of(part), window));
                representedNodes.add(node.getEntityID());
            }
            // Prior verified aliases are not rediscovered from spelling similarity. Recover a
            // mapping only when the original verified identity evidence still explicitly contains both names.
            for (String alias : strings(node.getProperties().get("sourceVerifiedAliases"))) {
                for (String id : strings(node.getProperties().get("identityEvidenceIds"))) {
                    GraphEvidence e = evidence.get(id);
                    require(e != null, "Unresolved identity evidence reference");
                    var part = part(e, byPassage);
                    String normalized = SourceSemanticGraphBuilder.normalizeName(part.quote());
                    if (part.offsetWithinPassage() >= 0 && normalized.contains(SourceSemanticGraphBuilder.normalizeName(alias))
                        && normalized.contains(SourceSemanticGraphBuilder.normalizeName(name))
                        && !SourceSemanticGraphBuilder.nameKey(alias, kind).equals(SourceSemanticGraphBuilder.nameKey(name, kind))
                        && assignedAliases.add(SourceSemanticGraphBuilder.nameKey(alias, kind))) {
                        aliases.add(new SourceSemanticGraphBuilder.SupportedAlias(alias, name, kind, part.quote(), List.of(part)));
                        break;
                    }
                }
            }
        }
        for (var alias : aliases) require(!keys.contains(SourceSemanticGraphBuilder.nameKey(alias.alias(), alias.kind())),
            "Inherited verified alias conflicts with a separate exported entity");
        for (var edge : graph.getEdges()) {
            var subject = nodes.get(edge.getStartID()); var object = nodes.get(edge.getEndID());
            var relation = edge.getRelationship(); var semantics = relation.getSemantics();
            require(subject != null && object != null && semantics != null
                && semantics.getOrigin() == GraphAssertionOrigin.SOURCE_ASSERTED
                && SourceSemanticGraphBuilder.validPredicate(semantics.getPredicateId())
                && semantics.getEvidenceIds() != null && !semantics.getEvidenceIds().isEmpty(),
                "Refinement requires source-asserted V2 relationships with evidence");
            require("UNREVIEWED".equals(relation.getProperties().get("reviewStatus")), "Refinement cannot rewrite independently reviewed assertions");
            for (String id : semantics.getEvidenceIds()) {
                GraphEvidence e = evidence.get(id);
                require(e != null, "Unresolved relationship evidence reference");
                var part = part(e, byPassage);
                String window = sourceWindow(e, windows);
                require(window != null, "Relationship evidence has no uniquely recoverable original source window");
                claims.add(new SourceSemanticGraphBuilder.Claim(name(subject), subject.getNodeKind(), semantics.getPredicateId(),
                    name(object), object.getNodeKind(), e.getPassageId(), part.quote(), part.offsetWithinPassage(),
                    List.of(part), "IMPORTED_GRAPH_REFINEMENT", window,
                    Boolean.TRUE.equals(relation.getProperties().get("llmReviewFlagged"))));
            }
            representedNodes.add(edge.getStartID()); representedNodes.add(edge.getEndID());
        }
        // Do not silently drop a standalone graph node with only verified alias evidence.
        for (var node : nodes.values()) if (!representedNodes.contains(node.getEntityID())) {
            for (String id : strings(node.getProperties().get("identityEvidenceIds"))) {
                GraphEvidence e = evidence.get(id);
                require(e != null, "Unresolved standalone identity evidence");
                var part = part(e, byPassage);
                mentions.add(new SourceSemanticGraphBuilder.Mention(name(node), node.getNodeKind(), e.getPassageId(),
                    part.quote(), part.offsetWithinPassage(), List.of(part), sourceWindow(e, windows)));
                representedNodes.add(node.getEntityID());
            }
        }
        require(representedNodes.size() == nodes.size(), "Graph has entities without recoverable source evidence");
        // Original review retirement keys were not exported as resumable state. Preserve audit
        // in parent provenance; do not pretend original typed keys can be exactly recovered.
        return new SemanticExtractionCheckpoint(SemanticExtractionCheckpoint.FORMAT, 1,
            GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION, SemanticExtractionCheckpoint.Phase.LOCAL,
            source, config, windows, mentions, claims, aliases, Set.of(), List.of(), List.of(), null, graph);
    }
    /** Seed evidence lookup with detached copies of original evidence. New keys can differ for window-only
     * evidence when the model changes; the evidence object retains its original ID and extraction run. */
    static Map<String, GraphEvidence> seedEvidence(GraphDirectedCollection parent, SourceDocumentSnapshot source,
            Map<String, SourceDocumentSnapshot.Passage> passages, String runId) {
        Map<String, GraphEvidence> result = new LinkedHashMap<>();
        for (GraphEvidence e : parent.getEvidenceRecords()) {
            var part = part(e, passages);
            String key = SourceSemanticGraphBuilder.evidenceKey(source, passages.get(e.getPassageId()),
                part.quote(), part.offsetWithinPassage(), e.getSourceWindowId(), runId);
            // Copy all fields; never mutate the original imported graph.
            GraphEvidence copy = new GraphEvidence();
            copy.setEvidenceId(e.getEvidenceId()); copy.setDocumentId(e.getDocumentId());
            copy.setDocumentRevision(e.getDocumentRevision()); copy.setPassageId(e.getPassageId());
            copy.setSourceWindowId(e.getSourceWindowId()); copy.setSourceBlockId(e.getSourceBlockId());
            copy.setPageNumber(e.getPageNumber()); copy.setSectionId(e.getSectionId());
            copy.setStartOffset(e.getStartOffset()); copy.setEndOffset(e.getEndOffset());
            copy.setSpanCoordinateSystem(e.getSpanCoordinateSystem()); copy.setQuote(e.getQuote());
            copy.setExtractionRunId(e.getExtractionRunId()); copy.setExtractionMethod(e.getExtractionMethod());
            copy.setExtractionScore(e.getExtractionScore()); copy.setReviewStatus(e.getReviewStatus());
            require(result.putIfAbsent(key, copy) == null, "Ambiguous duplicate inherited evidence key");
        }
        return result;
    }
    static void attachLineage(GraphDirectedCollection result, GraphDirectedCollection parent, Map<String, Object> params) {
        result.getRunProvenance().setSourceCollectionId(parent.getGraphId());
        params.put("refinementParentGraphId", parent.getGraphId());
        params.put("refinementParentProvenance", parent.getRunProvenance());
        params.put("refinementReconstructionPolicy", "CANONICAL_NODE_NAMES_AND_ONE_CLAIM_PER_RETAINED_EVIDENCE; ORIGINAL_OCCURRENCES_NOT_RECOVERABLE");
        // Preserve original identity and edge associations, including observed names and supporting stages.
        // Do not copy those associations to a potentially split new node without evidence.
        params.put("refinementParentNodes", parent.getNodes().stream().map(n -> {
            Map<String, Object> note = new LinkedHashMap<>();
            note.put("entityId", n.getEntityID()); note.put("kind", n.getNodeKind());
            note.put("properties", n.getProperties()); return note;
        }).toList());
        params.put("refinementParentAssertions", parent.getEdges().stream().map(e -> {
            Map<String, Object> note = new LinkedHashMap<>();
            note.put("edgeId", e.getEdgeId()); note.put("subjectId", e.getStartID()); note.put("objectId", e.getEndID());
            note.put("semantics", e.getRelationship().getSemantics()); note.put("properties", e.getRelationship().getProperties()); return note;
        }).toList());
    }
    private static int number(Map<String,Object> params, String key) {
        require(params.get(key) instanceof Number, "Missing original window configuration");
        return ((Number) params.get(key)).intValue();
    }
    private static String name(GraphNode node) { return node.getProperties() == null ? null : Objects.toString(node.getProperties().get("name"), null); }
    private static List<String> strings(Object value) {
        if (value == null) return List.of();
        require(value instanceof List<?>, "Invalid inherited evidence or alias list");
        List<String> result = new ArrayList<>();
        for (Object item : (List<?>) value) {
            require(item instanceof String, "Invalid inherited evidence or alias value");
            result.add((String) item);
        }
        return result;
    }
    private static String sourceWindow(GraphEvidence e, List<SourceSemanticExtractionEngine.Window> windows) {
        if (e.getSourceWindowId() != null) return e.getSourceWindowId();
        // Legacy exact alias evidence can lack a window ID. Do not invent a window when ambiguous.
        var matches = windows.stream().filter(w -> w.segments().stream().anyMatch(s ->
            Objects.equals(s.passageId(), e.getPassageId()))).toList();
        return matches.size() == 1 ? matches.get(0).windowId() : null;
    }
    private static SourceSemanticGraphBuilder.QuotePart part(GraphEvidence e, Map<String, SourceDocumentSnapshot.Passage> passages) {
        String quote = Objects.toString(e.getQuote(), "");
        var p = passages.get(e.getPassageId());
        require(e.getPassageId() == null ? e.getSourceWindowId() != null : p != null, "Unknown original evidence passage");
        int offset = -1;
        if ("LLM_QUOTE_MATCHED".equals(e.getExtractionMethod())) {
            require(p != null && !quote.isBlank(), "Invalid matched evidence");
            if (e.getStartOffset() != null && p.hasExactSpan()) offset = Math.toIntExact(e.getStartOffset() - p.startOffset());
            else {
                offset = p.text().indexOf(quote);
                require(offset >= 0 && p.text().indexOf(quote, offset + 1) < 0, "Ambiguous matched evidence offset");
            }
            require(offset >= 0 && offset <= p.text().length() - quote.length()
                && p.text().startsWith(quote, offset), "Matched evidence differs from original source");
        } else require("LLM_REPORTED_QUOTE_UNVERIFIED".equals(e.getExtractionMethod())
            || "LLM_REPORTED_WINDOW_QUOTE_UNVERIFIED".equals(e.getExtractionMethod()), "Unsupported evidence method");
        return new SourceSemanticGraphBuilder.QuotePart(e.getPassageId(), quote, offset, e.getSourceBlockId());
    }
    private static void require(boolean valid, String message) { if (!valid) throw new SemanticExtractionCheckpoint.InputValidationException(message); }
}
