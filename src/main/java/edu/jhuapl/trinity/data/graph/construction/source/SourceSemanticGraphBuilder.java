package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import edu.jhuapl.trinity.data.graph.GraphNode;
import edu.jhuapl.trinity.data.graph.GraphRelationship;
import edu.jhuapl.trinity.data.graph.semantics.GraphAssertionOrigin;
import edu.jhuapl.trinity.data.graph.semantics.GraphEvidence;
import edu.jhuapl.trinity.data.graph.semantics.GraphPredicateDefinition;
import edu.jhuapl.trinity.data.graph.semantics.GraphPredicateFamily;
import edu.jhuapl.trinity.data.graph.semantics.GraphRelationshipSemantics;
import edu.jhuapl.trinity.data.graph.semantics.GraphRunProvenance;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticCatalog;
import edu.jhuapl.trinity.data.graph.semantics.GraphSemanticValidator;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Builds a semantic-only Context Graph from quoted passages in ordinary prose.
 * Source document/page/passage structure remains as provenance, NOT 3D nodes.
 *
 * Names are conservatively reconciled only within a document revision by exact
 * case/whitespace-normalized spelling AND entity kind. No inferred synonym or
 * acronym equivalences, cross-document identity, or automatic truth judgments.
 */
public final class SourceSemanticGraphBuilder {
    private SourceSemanticGraphBuilder() { }

    public record Mention(String name, String kind, String passageId,
                          String quote, int offsetWithinPassage) { }
    public record Claim(String subject, String subjectKind, String predicate,
                        String object, String objectKind, String passageId,
                        String quote, int offsetWithinPassage) { }

    public static GraphDirectedCollection build(SourceDocumentSnapshot source, String model,
            Collection<Mention> mentions, Collection<Claim> claims, int rejectedRecords) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(mentions, "mentions");
        Objects.requireNonNull(claims, "claims");
        GraphDirectedCollection graph = new GraphDirectedCollection();
        graph.setSchemaVersion(2);
        String runId = SourceDocumentIdentity.structuralId("semantic-run",
            source.documentId(), source.documentRevision(), model);
        graph.setGraphId("knowledge:" + runId);
        GraphRunProvenance run = new GraphRunProvenance();
        run.setRunId(runId);
        run.setProducer("Trinity Hyperdrive");
        run.setMethod("LLM_PASSAGE_QUOTE_GROUNDED_EXTRACTION");
        run.setSourceDocumentIds(List.of(source.documentId()));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sourceName", source.sourceName());
        if (source.sourcePath() != null) params.put("sourcePath", source.sourcePath());
        params.put("sourceRevision", source.documentRevision());
        params.put("model", model);
        params.put("inputPassages", source.passages().size());
        params.put("rejectedExtractionRecords", rejectedRecords);
        params.put("evidenceCheck", "literal passage quote occurrence; not entailment or truth verification");
        params.put("entityResolution", "document-local normalized name + kind; no synonym merging");
        run.setParameters(params);
        graph.setRunProvenance(run);

        Map<String, SourceDocumentSnapshot.Passage> passages = new HashMap<>();
        for (var passage : source.passages()) passages.put(passage.passageId(), passage);
        Map<String, GraphNode> nodesByKey = new LinkedHashMap<>();
        Map<String, GraphEvidence> evidenceById = new LinkedHashMap<>();
        Set<String> assertionIds = new HashSet<>();
        Set<String> customPredicates = new LinkedHashSet<>();
        GraphSemanticCatalog catalog = new GraphSemanticCatalog();
        long[] nodeNumber = {1L};
        long relationNumber = 1;

        for (Mention mention : mentions) {
            checkAnchor(passages, mention.passageId(), mention.quote(), mention.offsetWithinPassage());
            GraphNode node = node(source, nodesByKey, nodeNumber, mention.name(), mention.kind());
            GraphEvidence evidence = evidence(source, passages.get(mention.passageId()),
                mention.quote(), mention.offsetWithinPassage(), runId, evidenceById);
            @SuppressWarnings("unchecked")
            List<String> ids = (List<String>) node.getProperties().computeIfAbsent(
                "mentionEvidenceIds", ignored -> new ArrayList<String>());
            if (!ids.contains(evidence.getEvidenceId())) ids.add(evidence.getEvidenceId());
        }
        for (Claim claim : claims) {
            checkAnchor(passages, claim.passageId(), claim.quote(), claim.offsetWithinPassage());
            String predicate = claim.predicate();
            if (!validPredicate(predicate) || predicate.equals("CONTAINS")
                    || predicate.equals("UMAP_FUZZY_ASSOCIATION")
                    || predicate.equals("IS_A") || predicate.equals("MENTIONED_IN")
                    || predicate.equals("DERIVED_FROM")) {
                throw new IllegalArgumentException("Unsupported/ambiguous extracted predicate: " + predicate);
            }
            GraphNode subject = node(source, nodesByKey, nodeNumber, claim.subject(), claim.subjectKind());
            GraphNode object = node(source, nodesByKey, nodeNumber, claim.object(), claim.objectKind());
            GraphEvidence evidence = evidence(source, passages.get(claim.passageId()),
                claim.quote(), claim.offsetWithinPassage(), runId, evidenceById);
            String assertionId = SourceDocumentIdentity.structuralId("semantic-assertion",
                runId, subject.getEntityID(), predicate, object.getEntityID(), evidence.getEvidenceId());
            if (!assertionIds.add(assertionId)) continue; // overlapping windows / duplicate model output
            if (catalog.definition(predicate) == null) customPredicates.add(predicate);
            GraphRelationshipSemantics semantics = new GraphRelationshipSemantics();
            semantics.setPredicateId(predicate);
            semantics.setOrigin(GraphAssertionOrigin.SOURCE_ASSERTED); // assertion is attributed to source, not certified true
            semantics.setEvidenceIds(List.of(evidence.getEvidenceId()));
            if (predicate.equals("SUBCLASS_OF") || predicate.equals("INSTANCE_OF")) {
                semantics.setHierarchyScopeId("extracted-taxonomy:" + source.documentId());
            } else if (predicate.equals("PART_OF") || predicate.equals("MEMBER_OF")) {
                semantics.setHierarchyScopeId("extracted-membership:" + source.documentId());
            }
            GraphRelationship relation = new GraphRelationship();
            relation.setIdentity(relationNumber++);
            relation.getLabels().add(predicate); // legacy display/color filters still work
            relation.setSemantics(semantics);
            relation.getProperties().put("reviewStatus", "UNREVIEWED");
            relation.getProperties().put("extractionModel", model);
            GraphEdge edge = new GraphEdge();
            edge.setEdgeId(assertionId);
            edge.setStartID(subject.getEntityID());
            edge.setEndID(object.getEntityID());
            edge.setRelationship(relation);
            graph.getEdges().add(edge);
        }
        graph.getNodes().addAll(nodesByKey.values());
        graph.setEvidenceRecords(new ArrayList<>(evidenceById.values()));
        List<GraphPredicateDefinition> definitions = new ArrayList<>();
        for (String id : customPredicates) {
            GraphPredicateDefinition def = new GraphPredicateDefinition();
            def.setPredicateId(id);
            def.setFamily(GraphPredicateFamily.DOMAIN_ASSERTION);
            def.setSubjectRole("subject");
            def.setObjectRole("object");
            def.setHierarchy(false);
            def.setSymmetric(false);
            definitions.add(def);
        }
        graph.setPredicateDefinitions(definitions);
        // Never silently discard contradictory source claims, including cycles.
        // Strict validation warns about some inferred taxonomy cycles; record
        // those diagnostics but leave the independently evidenced edges intact.
        GraphSemanticValidator.Result validation = GraphSemanticValidator.validate(graph,
            GraphSemanticValidator.Mode.STRICT_TYPED);
        List<String> problems = validation.issues().stream()
            .filter(i -> i.severity() == GraphSemanticValidator.Severity.ERROR)
            .map(i -> i.code() + ": " + i.message()).toList();
        if (!problems.isEmpty()) {
            boolean onlyCycles = validation.issues().stream()
                .filter(i -> i.severity() == GraphSemanticValidator.Severity.ERROR)
                .allMatch(i -> "HIERARCHY_CYCLE".equals(i.code()));
            if (!onlyCycles) throw new IllegalStateException("Extracted graph violates semantic contract: " + problems);
            params.put("hierarchyCycleWarnings", problems);
        }
        SemanticGraphInitialLayout.assign(graph, () -> false);
        return graph;
    }

    private static GraphNode node(SourceDocumentSnapshot source, Map<String, GraphNode> nodes,
                                  long[] number, String name, String kind) {
        if (name == null || name.isBlank() || name.length() > 160 || kind == null || kind.isBlank()) {
            throw new IllegalArgumentException("Entity name and kind required");
        }
        String canonicalKind = kind.strip().toUpperCase(Locale.ROOT);
        String normalized = Normalizer.normalize(name.strip(), Normalizer.Form.NFKC)
            .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String key = canonicalKind + "\u0000" + normalized;
        return nodes.computeIfAbsent(key, ignored -> {
            GraphNode result = new GraphNode();
            result.setEntityID(SourceDocumentIdentity.structuralId("entity",
                source.documentId(), canonicalKind, normalized));
            result.setIdentity(number[0]++);
            result.setNodeKind(canonicalKind);
            result.getLabels().add(canonicalKind);
            result.getProperties().put("name", name.strip());
            result.getProperties().put("sourceDocumentId", source.documentId());
            result.getProperties().put("reviewStatus", "UNREVIEWED");
            return result;
        });
    }

    private static void checkAnchor(Map<String, SourceDocumentSnapshot.Passage> passages,
                                    String passageId, String quote, int offset) {
        SourceDocumentSnapshot.Passage passage = passages.get(passageId);
        if (passage == null || quote == null || quote.isBlank() || offset < 0
            || quote.length() > 1200 || offset + quote.length() > passage.text().length()
            || !passage.text().regionMatches(offset, quote, 0, quote.length())) {
            throw new IllegalArgumentException("Evidence quote does not exactly match its imported passage");
        }
    }

    private static GraphEvidence evidence(SourceDocumentSnapshot source,
            SourceDocumentSnapshot.Passage passage, String quote, int offset, String runId,
            Map<String, GraphEvidence> byId) {
        String evidenceId = SourceDocumentIdentity.structuralId("semantic-evidence",
            passage.passageId(), Integer.toString(offset), quote);
        return byId.computeIfAbsent(evidenceId, ignored -> {
            GraphEvidence evidence = new GraphEvidence();
            evidence.setEvidenceId(evidenceId);
            evidence.setDocumentId(source.documentId());
            evidence.setDocumentRevision(source.documentRevision());
            evidence.setPassageId(passage.passageId());
            evidence.setPageNumber(passage.pageNumber());
            if (passage.hasExactSpan()) {
                evidence.setStartOffset((long) passage.startOffset() + offset);
                evidence.setEndOffset((long) passage.startOffset() + offset + quote.length());
                evidence.setSpanCoordinateSystem(SourceDocumentSnapshot.SPAN_COORDINATE_SYSTEM);
            }
            evidence.setQuote(quote);
            evidence.setExtractionRunId(runId);
            evidence.setExtractionMethod("LLM_QUOTE_MATCHED");
            evidence.setReviewStatus("UNREVIEWED");
            return evidence;
        });
    }

    public static boolean validPredicate(String predicate) {
        return predicate != null && predicate.matches("[A-Z][A-Z0-9_]{1,63}");
    }
}
