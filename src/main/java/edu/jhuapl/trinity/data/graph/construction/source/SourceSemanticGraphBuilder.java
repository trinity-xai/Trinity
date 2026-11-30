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
 * Names are reconciled within a document by normalized spelling and (optionally)
 * strictly source-backed alias definitions. This does not imply truth or resolve
 * cross-document identity, ambiguous roles or unsubstantiated synonyms.
 */
public final class SourceSemanticGraphBuilder {
    private SourceSemanticGraphBuilder() { }

    /** One exact quoted slice inside one original ingestion passage. */
    public record QuotePart(String passageId, String quote, int offsetWithinPassage) { }

    public record Mention(String name, String kind, String passageId,
                          String quote, int offsetWithinPassage, List<QuotePart> quoteParts) {
        public Mention(String name, String kind, String passageId,
                       String quote, int offsetWithinPassage) {
            this(name, kind, passageId, quote, offsetWithinPassage,
                List.of(new QuotePart(passageId, quote, offsetWithinPassage)));
        }
        public Mention { quoteParts = List.copyOf(quoteParts); }
    }

    public record Claim(String subject, String subjectKind, String predicate,
                        String object, String objectKind, String passageId,
                        String quote, int offsetWithinPassage, List<QuotePart> quoteParts,
                        String extractionStage) {
        public Claim(String subject, String subjectKind, String predicate,
                     String object, String objectKind, String passageId,
                     String quote, int offsetWithinPassage) {
            this(subject, subjectKind, predicate, object, objectKind, passageId,
                quote, offsetWithinPassage,
                List.of(new QuotePart(passageId, quote, offsetWithinPassage)), "LOCAL");
        }
        public Claim(String subject, String subjectKind, String predicate,
                     String object, String objectKind, String passageId,
                     String quote, int offsetWithinPassage, List<QuotePart> quoteParts) {
            this(subject, subjectKind, predicate, object, objectKind, passageId,
                quote, offsetWithinPassage, quoteParts, "LOCAL");
        }
        public Claim {
            quoteParts = List.copyOf(quoteParts);
            if (extractionStage == null || extractionStage.isBlank()) extractionStage = "LOCAL";
        }
    }

    /** Model-suggested aliases are accepted only after source-quote validation. */
    public record SupportedAlias(String alias, String canonical, String kind,
                                 String quote, List<QuotePart> quoteParts) {
        public SupportedAlias { quoteParts = List.copyOf(quoteParts); }
    }

    public static GraphDirectedCollection build(SourceDocumentSnapshot source, String model,
            Collection<Mention> mentions, Collection<Claim> claims, int rejectedRecords) {
        return build(source, model, mentions, claims, rejectedRecords, List.of());
    }

    public static GraphDirectedCollection build(SourceDocumentSnapshot source, String model,
            Collection<Mention> mentions, Collection<Claim> claims, int rejectedRecords,
            Collection<SupportedAlias> supportedAliases) {
        Objects.requireNonNull(supportedAliases, "supportedAliases");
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
        params.put("entityResolution", "document-local name + kind; source-verified explicit aliases only");
        params.put("acceptedExplicitAliases", supportedAliases.size());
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

        Map<String, String> canonicalNames = new LinkedHashMap<>();
        for (SupportedAlias alias : supportedAliases) {
            String key = nameKey(alias.alias(), alias.kind());
            if (canonicalNames.putIfAbsent(key, alias.canonical()) != null) {
                throw new IllegalArgumentException("Multiple canonical identities for a source alias");
            }
        }

        for (Mention mention : mentions) {
            checkQuoteParts(passages, mention.quote(), mention.quoteParts());
            GraphNode node = node(source, nodesByKey, nodeNumber,
                canonicalName(canonicalNames, mention.name(), mention.kind()), mention.kind());
            @SuppressWarnings("unchecked")
            List<String> ids = (List<String>) node.getProperties().computeIfAbsent(
                "mentionEvidenceIds", ignored -> new ArrayList<String>());
            for (QuotePart part : mention.quoteParts()) {
                GraphEvidence evidence = evidence(source, passages.get(part.passageId()),
                    part.quote(), part.offsetWithinPassage(), runId, evidenceById);
                if (!ids.contains(evidence.getEvidenceId())) ids.add(evidence.getEvidenceId());
            }
        }
        for (Claim claim : claims) {
            checkQuoteParts(passages, claim.quote(), claim.quoteParts());
            String predicate = claim.predicate();
            if (!validPredicate(predicate) || predicate.equals("CONTAINS")
                    || predicate.equals("UMAP_FUZZY_ASSOCIATION")
                    || predicate.equals("IS_A") || predicate.equals("MENTIONED_IN")
                    || predicate.equals("DERIVED_FROM")) {
                throw new IllegalArgumentException("Unsupported/ambiguous extracted predicate: " + predicate);
            }
            GraphNode subject = node(source, nodesByKey, nodeNumber,
                canonicalName(canonicalNames, claim.subject(), claim.subjectKind()), claim.subjectKind());
            GraphNode object = node(source, nodesByKey, nodeNumber,
                canonicalName(canonicalNames, claim.object(), claim.objectKind()), claim.objectKind());
            List<String> evidenceIds = new ArrayList<>(claim.quoteParts().size());
            for (QuotePart part : claim.quoteParts()) {
                GraphEvidence evidence = evidence(source, passages.get(part.passageId()),
                    part.quote(), part.offsetWithinPassage(), runId, evidenceById);
                evidenceIds.add(evidence.getEvidenceId());
            }
            String assertionId = SourceDocumentIdentity.structuralId("semantic-assertion",
                runId, subject.getEntityID(), predicate, object.getEntityID(),
                evidenceIds.size() == 1 ? evidenceIds.get(0) : String.join("|", evidenceIds));
            if (!assertionIds.add(assertionId)) continue; // overlapping windows / duplicate model output
            if (catalog.definition(predicate) == null) customPredicates.add(predicate);
            GraphRelationshipSemantics semantics = new GraphRelationshipSemantics();
            semantics.setPredicateId(predicate);
            semantics.setOrigin(GraphAssertionOrigin.SOURCE_ASSERTED); // assertion is attributed to source, not certified true
            semantics.setEvidenceIds(evidenceIds);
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
            relation.getProperties().put("extractionStage", claim.extractionStage());
            if (evidenceIds.size() > 1) {
                // The full quote is stored for inspection; each GraphEvidence
                // retains only its exact, independently valid passage slice.
                relation.getProperties().put("sourceQuote", claim.quote());
                relation.getProperties().put("spansMultiplePassages", true);
            }
            GraphEdge edge = new GraphEdge();
            edge.setEdgeId(assertionId);
            edge.setStartID(subject.getEntityID());
            edge.setEndID(object.getEntityID());
            edge.setRelationship(relation);
            graph.getEdges().add(edge);
        }
        // Alias provenance is separate from the factual claims it may help reconcile.
        // Exact original quote coordinates are retained on node properties/evidence.
        for (SupportedAlias alias : supportedAliases) {
            checkQuoteParts(passages, alias.quote(), alias.quoteParts());
            GraphNode node = node(source, nodesByKey, nodeNumber,
                alias.canonical(), alias.kind());
            @SuppressWarnings("unchecked")
            List<String> aliasNames = (List<String>) node.getProperties().computeIfAbsent(
                "sourceVerifiedAliases", ignored -> new ArrayList<String>());
            if (!aliasNames.contains(alias.alias())) aliasNames.add(alias.alias());
            @SuppressWarnings("unchecked")
            List<String> aliasEvidenceIds = (List<String>) node.getProperties().computeIfAbsent(
                "identityEvidenceIds", ignored -> new ArrayList<String>());
            for (QuotePart part : alias.quoteParts()) {
                GraphEvidence item = evidence(source, passages.get(part.passageId()),
                    part.quote(), part.offsetWithinPassage(), runId, evidenceById);
                if (!aliasEvidenceIds.contains(item.getEvidenceId())) {
                    aliasEvidenceIds.add(item.getEvidenceId());
                }
            }
            node.getProperties().put("identityReviewStatus", "UNREVIEWED");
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
        String normalized = normalizeName(name);
        String key = nameKey(name, canonicalKind);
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

    static String nameKey(String name, String kind) {
        return kind.strip().toUpperCase(Locale.ROOT) + "\u0000" + normalizeName(name);
    }

    static String normalizeName(String name) {
        return Normalizer.normalize(name.strip(), Normalizer.Form.NFKC)
            .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static String canonicalName(Map<String, String> aliases, String name, String kind) {
        return aliases.getOrDefault(nameKey(name, kind), name);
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

    /** Check that the pieces reconstitute the complete quote without gaps. */
    private static void checkQuoteParts(Map<String, SourceDocumentSnapshot.Passage> passages,
                                        String fullQuote, List<QuotePart> parts) {
        if (parts == null || parts.isEmpty() || fullQuote == null || fullQuote.isBlank()
                || fullQuote.length() > 1200) {
            throw new IllegalArgumentException("Missing or oversized source quote");
        }
        StringBuilder combined = new StringBuilder();
        Integer previousEnd = null;
        for (QuotePart part : parts) {
            checkAnchor(passages, part.passageId(), part.quote(), part.offsetWithinPassage());
            SourceDocumentSnapshot.Passage passage = passages.get(part.passageId());
            if (parts.size() > 1) {
                if (!passage.hasExactSpan()) {
                    throw new IllegalArgumentException("Cross-passage quote lacks exact canonical offsets");
                }
                int start = passage.startOffset() + part.offsetWithinPassage();
                if (previousEnd != null && previousEnd != start) {
                    throw new IllegalArgumentException("Cross-passage evidence is not source-contiguous");
                }
                previousEnd = start + part.quote().length();
            }
            combined.append(part.quote());
        }
        if (!combined.toString().equals(fullQuote)) {
            throw new IllegalArgumentException("Evidence fragments do not reproduce the quoted statement");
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
