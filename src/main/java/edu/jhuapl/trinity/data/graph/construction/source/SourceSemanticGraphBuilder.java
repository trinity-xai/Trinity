package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import edu.jhuapl.trinity.data.graph.GraphNode;
import edu.jhuapl.trinity.data.graph.GraphRelationship;
import edu.jhuapl.trinity.data.graph.semantics.GraphAssertionOrigin;
import edu.jhuapl.trinity.data.graph.semantics.GraphEvidence;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CancellationException;

/**
 * Builds a semantic-only Context Graph from document-derived LLM output.
 * Reported quotes are retained without asserting exact source positions.
 * Source document structure remains provenance, NOT 3D nodes.
 *
 * Names are reconciled within a document by normalized spelling and (optionally)
 * strictly source-backed alias definitions. This does not imply truth or resolve
 * cross-document identity, ambiguous roles or unsubstantiated synonyms.
 */
public final class SourceSemanticGraphBuilder {
    private SourceSemanticGraphBuilder() { }

    /** Evidence report; offset = -1 denotes a quotation reported but not source-matched. */
    public record QuotePart(String passageId, String quote, int offsetWithinPassage,
                            String sourceBlockId) {
        public QuotePart(String passageId, String quote, int offsetWithinPassage) {
            this(passageId, quote, offsetWithinPassage, null);
        }
    }

    public record Mention(String name, String kind, String passageId,
                          String quote, int offsetWithinPassage, List<QuotePart> quoteParts, String sourceWindowId) {
        public Mention(String name, String kind, String passageId,
                       String quote, int offsetWithinPassage) {
            this(name, kind, passageId, quote, offsetWithinPassage,
                List.of(new QuotePart(passageId, quote, offsetWithinPassage)), null);
        }
        public Mention(String name, String kind, String passageId, String quote,
                       int offsetWithinPassage, List<QuotePart> quoteParts) {
            this(name, kind, passageId, quote, offsetWithinPassage, quoteParts, null);
        }
        public Mention { quoteParts = List.copyOf(quoteParts); }
    }

    public record Claim(String subject, String subjectKind, String predicate,
                        String object, String objectKind, String passageId,
                        String quote, int offsetWithinPassage, List<QuotePart> quoteParts,
                        String extractionStage, String sourceWindowId, boolean llmReviewFlagged) {
        public Claim(String subject, String subjectKind, String predicate,
                     String object, String objectKind, String passageId,
                     String quote, int offsetWithinPassage) {
            this(subject, subjectKind, predicate, object, objectKind, passageId,
                quote, offsetWithinPassage,
                List.of(new QuotePart(passageId, quote, offsetWithinPassage)), "LOCAL", null, false);
        }
        public Claim(String subject, String subjectKind, String predicate,
                     String object, String objectKind, String passageId,
                     String quote, int offsetWithinPassage, List<QuotePart> quoteParts) {
            this(subject, subjectKind, predicate, object, objectKind, passageId,
                quote, offsetWithinPassage, quoteParts, "LOCAL", null, false);
        }
        public Claim(String subject, String subjectKind, String predicate,
                     String object, String objectKind, String passageId, String quote,
                     int offsetWithinPassage, List<QuotePart> quoteParts, String extractionStage) {
            this(subject, subjectKind, predicate, object, objectKind, passageId,
                quote, offsetWithinPassage, quoteParts, extractionStage, null, false);
        }
        public Claim(String subject, String subjectKind, String predicate,
                     String object, String objectKind, String passageId, String quote,
                     int offsetWithinPassage, List<QuotePart> quoteParts, String extractionStage,
                     String sourceWindowId) {
            this(subject, subjectKind, predicate, object, objectKind, passageId, quote,
                offsetWithinPassage, quoteParts, extractionStage, sourceWindowId, false);
        }
        public Claim withReviewFlag() {
            return new Claim(subject, subjectKind, predicate, object, objectKind, passageId,
                quote, offsetWithinPassage, quoteParts, extractionStage, sourceWindowId, true);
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
        return build(source, model, mentions, claims, rejectedRecords, supportedAliases,
            LateSemanticIdentityResolution.EMPTY, () -> false);
    }

    static GraphDirectedCollection build(SourceDocumentSnapshot source, String model,
            Collection<Mention> mentions, Collection<Claim> claims, int rejectedRecords,
            Collection<SupportedAlias> supportedAliases, LateSemanticIdentityResolution resolution,
            BooleanSupplier cancelled) {
        return build(source, model, mentions, claims, rejectedRecords, supportedAliases, resolution, cancelled, null);
    }

    static GraphDirectedCollection build(SourceDocumentSnapshot source, String model,
            Collection<Mention> mentions, Collection<Claim> claims, int rejectedRecords,
            Collection<SupportedAlias> supportedAliases, LateSemanticIdentityResolution resolution,
            BooleanSupplier cancelled, GraphDirectedCollection parentGraph) {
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
        run.setMethod("LLM_DOCUMENT_EXTRACTION_WITH_REPORTED_QUOTES");
        run.setSourceDocumentIds(List.of(source.documentId()));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sourceName", source.sourceName());
        if (source.sourcePath() != null) params.put("sourcePath", source.sourcePath());
        params.put("sourceRevision", source.documentRevision());
        params.put("model", model);
        params.put("predicateCatalogVersion", GraphSemanticCatalog.EXTRACTION_CATALOG_VERSION);
        params.put("inputPassages", source.passages().size());
        params.put("rejectedExtractionRecords", rejectedRecords);
        params.put("evidenceCheck", "LLM-reported quotes retained without source-text matching or verified offsets");
        params.put("entityResolution", resolution == LateSemanticIdentityResolution.EMPTY
            ? "document-local name + kind; source-verified explicit aliases only"
            : "document-local typed identity; source-anchored contextual identity reconciliation");
        params.put("acceptedExplicitAliases", supportedAliases.size());
        run.setParameters(params);
        graph.setRunProvenance(run);

        Map<String, SourceDocumentSnapshot.Passage> passages = new HashMap<>();
        for (var passage : source.passages()) passages.put(passage.passageId(), passage);
        Map<String, GraphNode> nodesByKey = new LinkedHashMap<>();
        Map<String, GraphEvidence> evidenceById = parentGraph == null ? new LinkedHashMap<>()
            : SemanticGraphRefinement.seedEvidence(parentGraph, source, passages, runId);
        Map<String, GraphEdge> assertionByKey = new LinkedHashMap<>();
        int duplicateAssertionsConsolidated = 0;
        List<Map<String, Object>> unresolvedSelfAssertions = new ArrayList<>();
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
            checkQuoteParts(passages, mention.quote(), mention.quoteParts(), mention.sourceWindowId());
            checkCancelled(cancelled);
            var identity = resolution.identity(mention.name(), mention.kind(), mention.sourceWindowId(),
                mention.passageId(), mention.quote(), canonicalNames);
            GraphNode node = node(source, nodesByKey, nodeNumber, identity);
            if (resolution != LateSemanticIdentityResolution.EMPTY) rememberName(node, mention.name());
            if (mention.sourceWindowId() != null) {
                @SuppressWarnings("unchecked")
                List<String> windows = (List<String>) node.getProperties().computeIfAbsent(
                    "sourceWindowIds", ignored -> new ArrayList<String>());
                if (!windows.contains(mention.sourceWindowId())) windows.add(mention.sourceWindowId());
            }
            @SuppressWarnings("unchecked")
            List<String> ids = (List<String>) node.getProperties().computeIfAbsent(
                "mentionEvidenceIds", ignored -> new ArrayList<String>());
            for (QuotePart part : mention.quoteParts()) {
                GraphEvidence evidence = evidence(source, passages.get(part.passageId()),
                    part.quote(), part.offsetWithinPassage(), part.sourceBlockId(), mention.sourceWindowId(), runId, evidenceById);
                if (!ids.contains(evidence.getEvidenceId())) ids.add(evidence.getEvidenceId());
            }
        }
        for (Claim claim : claims) {
            checkQuoteParts(passages, claim.quote(), claim.quoteParts(), claim.sourceWindowId());
            String predicate = GraphSemanticCatalog.canonicalExtractedPredicate(claim.predicate());
            if (predicate == null) {
                throw new IllegalArgumentException("Predicate is not in the approved source-extraction catalog: "
                    + claim.predicate());
            }
            String subjectKind = "SUBCLASS_OF".equals(predicate) ? "CLASS" : claim.subjectKind();
            String objectKind = ("INSTANCE_OF".equals(predicate) || "SUBCLASS_OF".equals(predicate))
                ? "CLASS" : claim.objectKind();
            checkCancelled(cancelled);
            var subjectIdentity = resolution.identity(claim.subject(), subjectKind, claim.sourceWindowId(),
                claim.passageId(), claim.quote(), canonicalNames);
            var objectIdentity = resolution.identity(claim.object(), objectKind, claim.sourceWindowId(),
                claim.passageId(), claim.quote(), canonicalNames);
            GraphNode subject = node(source, nodesByKey, nodeNumber, subjectIdentity);
            GraphNode object = node(source, nodesByKey, nodeNumber, objectIdentity);
            if (resolution != LateSemanticIdentityResolution.EMPTY) {
                rememberName(subject, claim.subject());
                rememberName(object, claim.object());
            }
            List<String> evidenceIds = new ArrayList<>(claim.quoteParts().size());
            for (QuotePart part : claim.quoteParts()) {
                GraphEvidence evidence = evidence(source, passages.get(part.passageId()),
                    part.quote(), part.offsetWithinPassage(), part.sourceBlockId(), claim.sourceWindowId(), runId, evidenceById);
                evidenceIds.add(evidence.getEvidenceId());
            }
            if (resolution != LateSemanticIdentityResolution.EMPTY) {
                for (GraphNode endpoint : List.of(subject, object)) {
                    appendProperty(endpoint, "endpointEvidenceIds", evidenceIds);
                    if (claim.sourceWindowId() != null) appendProperty(endpoint, "sourceWindowIds", List.of(claim.sourceWindowId()));
                    appendProperty(endpoint, "supportingExtractionStages", List.of(claim.extractionStage()));
                }
            }
            if (resolution != LateSemanticIdentityResolution.EMPTY && subject.getEntityID().equals(object.getEntityID())) {
                // Keep the reported evidence and source provenance without creating
                // a relationship whose endpoint referents could not be distinguished.
                Map<String, Object> note = new LinkedHashMap<>();
                note.put("entityId", subject.getEntityID());
                note.put("subject", claim.subject());
                note.put("object", claim.object());
                note.put("predicate", predicate);
                note.put("extractionStage", claim.extractionStage());
                note.put("sourceWindowId", claim.sourceWindowId());
                note.put("evidenceIds", List.copyOf(evidenceIds));
                note.put("llmReviewFlagged", claim.llmReviewFlagged());
                unresolvedSelfAssertions.add(note);
                subject.getProperties().put("identityContextReviewRecommended", true);
                continue;
            }
            // Exact SPO duplicates across local, linking and enrichment passes
            // are ONE assertion, with every independently reported evidence ID.
            // Canonical symmetric CONNECTED_TO only needs one direction.
            String left = subject.getEntityID();
            String right = object.getEntityID();
            if ("CONNECTED_TO".equals(predicate) && left.compareTo(right) > 0) {
                String swap = left;
                left = right;
                right = swap;
            }
            String assertionKey = left + "|" + predicate + "|" + right;
            GraphEdge prior = assertionByKey.get(assertionKey);
            if (prior != null) {
                duplicateAssertionsConsolidated++;
                var priorSemantics = prior.getRelationship().getSemantics();
                List<String> merged = new ArrayList<>(priorSemantics.getEvidenceIds());
                for (String evidenceId : evidenceIds)
                    if (!merged.contains(evidenceId)) merged.add(evidenceId);
                priorSemantics.setEvidenceIds(merged);
                @SuppressWarnings("unchecked")
                List<String> stages = (List<String>) prior.getRelationship().getProperties()
                    .computeIfAbsent("supportingExtractionStages", unused -> new ArrayList<String>());
                if (!stages.contains(claim.extractionStage())) stages.add(claim.extractionStage());
                if (claim.llmReviewFlagged()) prior.getRelationship().getProperties().put("llmReviewFlagged", true);
                if (claim.sourceWindowId() != null) {
                    @SuppressWarnings("unchecked")
                    List<String> windows = (List<String>) prior.getRelationship().getProperties()
                        .computeIfAbsent("sourceWindowIds", unused -> new ArrayList<String>());
                    if (!windows.contains(claim.sourceWindowId())) windows.add(claim.sourceWindowId());
                }
                continue;
            }
            String assertionId = SourceDocumentIdentity.structuralId("semantic-assertion",
                runId, left, predicate, right);
            GraphRelationshipSemantics semantics = new GraphRelationshipSemantics();
            semantics.setPredicateId(predicate);
            semantics.setOrigin(GraphAssertionOrigin.SOURCE_ASSERTED); // assertion is attributed to source, not certified true
            semantics.setEvidenceIds(evidenceIds);
            switch (predicate) {
                case "SUBCLASS_OF" -> semantics.setHierarchyScopeId("extracted-taxonomy:" + source.documentId());
                case "INSTANCE_OF" -> semantics.setHierarchyScopeId("extracted-classification:" + source.documentId());
                case "PART_OF" -> semantics.setHierarchyScopeId("extracted-structure:" + source.documentId());
                default -> { /* Cross-cutting relationship, not a hierarchy level. */ }
            }
            GraphRelationship relation = new GraphRelationship();
            relation.setIdentity(relationNumber++);
            relation.getLabels().add(predicate); // legacy display/color filters still work
            relation.setSemantics(semantics);
            relation.getProperties().put("reviewStatus", "UNREVIEWED");
            if (claim.llmReviewFlagged()) relation.getProperties().put("llmReviewFlagged", true);
            relation.getProperties().put("extractionModel", model);
            relation.getProperties().put("extractionStage", claim.extractionStage());
            relation.getProperties().put("supportingExtractionStages",
                new ArrayList<>(List.of(claim.extractionStage())));
            if (claim.sourceWindowId() != null) relation.getProperties().put("sourceWindowIds",
                new ArrayList<>(List.of(claim.sourceWindowId())));
            if (evidenceIds.size() > 1) {
                // Multi-slice legacy evidence may retain several exact source locations.
                relation.getProperties().put("sourceQuote", claim.quote());
                relation.getProperties().put("spansMultiplePassages", true);
            }
            GraphEdge edge = new GraphEdge();
            edge.setEdgeId(assertionId);
            edge.setStartID(subject.getEntityID());
            edge.setEndID(object.getEntityID());
            edge.setRelationship(relation);
            graph.getEdges().add(edge);
            assertionByKey.put(assertionKey, edge);
        }
        // Alias provenance is separate from the factual claims it may help reconcile.
        // Only verified aliases have exact original quote coordinates.
        List<Map<String, Object>> unresolvedInitialAliases = new ArrayList<>();
        for (SupportedAlias alias : supportedAliases) {
            checkCancelled(cancelled);
            checkQuoteParts(passages, alias.quote(), alias.quoteParts(), null);
            List<String> aliasEvidenceIds = new ArrayList<>();
            for (QuotePart part : alias.quoteParts()) {
                GraphEvidence item = evidence(source, passages.get(part.passageId()),
                    part.quote(), part.offsetWithinPassage(), part.sourceBlockId(), null, runId, evidenceById);
                if (!aliasEvidenceIds.contains(item.getEvidenceId())) aliasEvidenceIds.add(item.getEvidenceId());
            }
            GraphNode target;
            if (resolution == LateSemanticIdentityResolution.EMPTY) {
                target = node(source, nodesByKey, nodeNumber, new LateSemanticIdentityResolution.Identity(
                    alias.canonical(), alias.kind(), null, false));
            } else {
                String canonicalKey = nameKey(alias.canonical(), alias.kind());
                String originalKey = nameKey(alias.alias(), alias.kind());
                Set<String> candidateKeys = new HashSet<>();
                for (var entry : resolution.assignments.entrySet()) {
                    var occurrence = entry.getKey();
                    String key = nameKey(occurrence.name(), occurrence.kind());
                    if (canonicalKey.equals(key) || originalKey.equals(key)) candidateKeys.add(entry.getValue().key());
                }
                target = candidateKeys.size() == 1 ? nodesByKey.get(candidateKeys.iterator().next()) : null;
            }
            if (target == null) {
                Map<String, Object> note = new LinkedHashMap<>();
                note.put("alias", alias.alias()); note.put("canonical", alias.canonical());
                note.put("kind", alias.kind()); note.put("evidenceIds", List.copyOf(aliasEvidenceIds));
                note.put("reason", "Initial alias cannot be assigned to one resolved contextual identity");
                unresolvedInitialAliases.add(note);
                continue;
            }
            appendProperty(target, "sourceVerifiedAliases", List.of(alias.alias()));
            appendProperty(target, "identityEvidenceIds", aliasEvidenceIds);
            target.getProperties().put("identityReviewStatus", "UNREVIEWED");
        }
        // Decision quotes are independently anchored for attribution only. They
        // do not turn LLM decisions into human-verified identity judgments.
        if (resolution != LateSemanticIdentityResolution.EMPTY) {
            List<Map<String, Object>> decisionAudit = new ArrayList<>();
            Map<String, List<String>> evidenceByRef = new HashMap<>();
            for (var decision : resolution.evidence) {
                checkCancelled(cancelled);
                for (String ref : List.of(decision.leftRef(), decision.rightRef())) {
                    GraphNode target = nodesByKey.get(resolution.refs.get(ref).key());
                    List<QuotePart> parts = ref.equals(decision.leftRef()) ? decision.leftParts() : decision.rightParts();
                    List<String> ids = new ArrayList<>();
                    for (QuotePart part : parts) {
                        GraphEvidence item = evidence(source, passages.get(part.passageId()), part.quote(),
                            part.offsetWithinPassage(), part.sourceBlockId(), null, runId, evidenceById);
                        ids.add(item.getEvidenceId());
                    }
                    if (target != null) {
                        appendProperty(target, "identityEvidenceIds", ids);
                        target.getProperties().put("identityReviewStatus", "UNREVIEWED");
                    }
                    List<String> refEvidence = evidenceByRef.computeIfAbsent(ref, unused -> new ArrayList<>());
                    for (String id : ids) if (!refEvidence.contains(id)) refEvidence.add(id);
                }
            }
            for (Map<String, Object> original : resolution.audit) {
                Map<String, Object> note = new LinkedHashMap<>(original);
                for (String side : List.of("left", "right")) {
                    String ref = (String) original.get(side + "Ref");
                    var identity = resolution.refs.get(ref);
                    GraphNode target = identity == null ? null : nodesByKey.get(identity.key());
                    if (target != null) note.put(side + "EntityId", target.getEntityID());
                    note.put(side + "IdentityEvidenceIds", List.copyOf(evidenceByRef.getOrDefault(ref, List.of())));
                }
                decisionAudit.add(note);
            }
            params.putAll(resolution.metrics);
            params.put("lateIdentityAudit", decisionAudit);
            params.put("lateIdentityUnresolvedInitialAliases", unresolvedInitialAliases);
            params.put("lateIdentityUnresolvedSelfAssertions", unresolvedSelfAssertions);
            params.put("lateIdentityUnresolvedSelfAssertionCount", unresolvedSelfAssertions.size());
        }
        // Different explicit kinds for the same normalized spelling are NOT
        // sufficient proof of identity; keep both nodes and mark for review.
        Map<String, Set<String>> kindsByName = new HashMap<>();
        for (GraphNode item : nodesByKey.values()) {
            String displayName = Objects.toString(item.getProperties().get("name"), "");
            kindsByName.computeIfAbsent(normalizeName(displayName), unused -> new HashSet<>())
                .add(item.getNodeKind());
        }
        int conflictingNameGroups = 0;
        for (Set<String> kinds : kindsByName.values()) if (kinds.size() > 1) conflictingNameGroups++;
        for (GraphNode item : nodesByKey.values()) {
            String displayName = Objects.toString(item.getProperties().get("name"), "");
            if (kindsByName.get(normalizeName(displayName)).size() > 1) {
                item.getProperties().put("identityKindReviewRecommended", true);
            }
        }
        params.put("identityNamesWithConflictingKinds", conflictingNameGroups);
        params.put("duplicateAssertionsConsolidated", duplicateAssertionsConsolidated);
        int formattingVariantGroups = 0;
        for (GraphNode item : nodesByKey.values()) {
            Object observed = item.getProperties().get("observedNames");
            if (observed instanceof List<?> names && names.size() > 1) formattingVariantGroups++;
        }
        params.put("identityFormattingVariantGroups", formattingVariantGroups);
        graph.getNodes().addAll(nodesByKey.values());
        graph.setEvidenceRecords(new ArrayList<>(evidenceById.values()));
        // New source graphs never register arbitrary model-proposed predicate definitions.
        graph.setPredicateDefinitions(List.of());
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
        SemanticGraphInitialLayout.assign(graph, cancelled);
        checkCancelled(cancelled);
        return graph;
    }

    private static GraphNode node(SourceDocumentSnapshot source, Map<String, GraphNode> nodes,
                                  long[] number, LateSemanticIdentityResolution.Identity identity) {
        String name = identity.name();
        String kind = identity.kind();
        if (name == null || name.isBlank() || name.length() > 160 || kind == null || kind.isBlank()) {
            throw new IllegalArgumentException("Entity name and kind required");
        }
        String canonicalKind = kind.strip().toUpperCase(Locale.ROOT);
        String normalized = normalizeName(name);
        String key = identity.key();
        GraphNode existing = nodes.get(key);
        if (existing != null) {
            @SuppressWarnings("unchecked")
            List<String> names = (List<String>) existing.getProperties().computeIfAbsent(
                "observedNames", ignored -> new ArrayList<String>());
            if (!names.contains(name.strip())) names.add(name.strip());
            return existing;
        }
        return nodes.computeIfAbsent(key, ignored -> {
            GraphNode result = new GraphNode();
            result.setEntityID(identity.discriminator() == null
                ? SourceDocumentIdentity.structuralId("entity", source.documentId(), canonicalKind, normalized)
                : SourceDocumentIdentity.structuralId("entity", source.documentId(), canonicalKind,
                    normalized, identity.discriminator()));
            if (identity.discriminator() != null) result.getProperties().put("identityContextDiscriminator", identity.discriminator());
            if (identity.reviewRecommended()) result.getProperties().put("identityContextReviewRecommended", true);
            if (identity.scope() != null) result.getProperties().put("identityContextScope", identity.scope());
            if (identity.provisional()) result.getProperties().put("identityContextProvisional", true);
            result.setIdentity(number[0]++);
            result.setNodeKind(canonicalKind);
            result.getLabels().add(canonicalKind);
            result.getProperties().put("name", name.strip());
            result.getProperties().put("observedNames", new ArrayList<>(List.of(name.strip())));
            result.getProperties().put("sourceDocumentId", source.documentId());
            result.getProperties().put("reviewStatus", "UNREVIEWED");
            return result;
        });
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static void rememberName(GraphNode node, String name) {
        appendProperty(node, "observedNames", List.of(name.strip()));
    }

    @SuppressWarnings("unchecked")
    private static void appendProperty(GraphNode node, String key, List<String> values) {
        List<String> items = (List<String>) node.getProperties().computeIfAbsent(key,
            unused -> new ArrayList<String>());
        for (String value : values) if (!items.contains(value)) items.add(value);
    }

    static String nameKey(String name, String kind) {
        return kind.strip().toUpperCase(Locale.ROOT) + "\u0000" + normalizeName(name);
    }

    static String normalizeName(String name) {
        String normalized = Normalizer.normalize(name.strip(), Normalizer.Form.NFKC)
            .replace('\u2018', '\'').replace('\u2019', '\'')
            .replace('\u201c', '"').replace('\u201d', '"')
            .replace('\u00ab', '"').replace('\u00bb', '"')
            .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        // A quoted name and an unquoted name are typographic variants,
        // not separate real-world entities. Do not remove internal qualifiers.
        if (normalized.length() > 2 && ((normalized.startsWith("\"") && normalized.endsWith("\""))
                || (normalized.startsWith("'") && normalized.endsWith("'")))) {
            normalized = normalized.substring(1, normalized.length() - 1).strip();
        }
        return normalized;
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

    /** Only legacy exact-offset evidence and strictly source-verified aliases need exact checks. */
    private static void checkQuoteParts(Map<String, SourceDocumentSnapshot.Passage> passages,
                                        String fullQuote, List<QuotePart> parts, String sourceWindowId) {
        if (parts == null || parts.isEmpty()) {
            throw new IllegalArgumentException("Evidence requires its known source window context");
        }
        // A known extraction window is sufficient for an unverified reported quote.
        // No fabricated passage ID or exact source offsets are assigned.
        if (parts.size() == 1 && parts.get(0).offsetWithinPassage() < 0) {
            if (parts.get(0).passageId() == null && sourceWindowId != null && !sourceWindowId.isBlank()) return;
            if (!passages.containsKey(parts.get(0).passageId())) {
                throw new IllegalArgumentException("Unknown original source passage");
            }
            return;
        }
        if (fullQuote == null || fullQuote.isBlank() || fullQuote.length() > 1200) {
            throw new IllegalArgumentException("Missing or oversized exact source quote");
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

    static String evidenceKey(SourceDocumentSnapshot source, SourceDocumentSnapshot.Passage passage,
            String quote, int offset, String sourceWindowId, String runId) {
        return passage == null
            ? SourceDocumentIdentity.structuralId("semantic-window-evidence", source.documentId(), source.documentRevision(),
                runId, sourceWindowId, quote == null ? "" : quote)
            : sourceWindowId == null || offset >= 0
                ? SourceDocumentIdentity.structuralId("semantic-evidence", passage.passageId(),
                    Integer.toString(offset), quote == null ? "" : quote)
                : SourceDocumentIdentity.structuralId("semantic-evidence", passage.passageId(),
                    Integer.toString(offset), quote == null ? "" : quote, sourceWindowId);
    }

    private static GraphEvidence evidence(SourceDocumentSnapshot source,
            SourceDocumentSnapshot.Passage passage, String quote, int offset, String sourceBlockId,
            String sourceWindowId, String runId, Map<String, GraphEvidence> byId) {
        String evidenceId = evidenceKey(source, passage, quote, offset, sourceWindowId, runId);
        GraphEvidence located = byId.get(evidenceId);
        if (located != null) {
            if (located.getSourceBlockId() == null && sourceBlockId != null) {
                located.setSourceBlockId(sourceBlockId);
            }
            return located;
        }
        return byId.computeIfAbsent(evidenceId, ignored -> {
            GraphEvidence evidence = new GraphEvidence();
            evidence.setSourceBlockId(offset >= 0 ? sourceBlockId : null);
            evidence.setEvidenceId(evidenceId);
            evidence.setDocumentId(source.documentId());
            evidence.setDocumentRevision(source.documentRevision());
            evidence.setPassageId(passage == null ? null : passage.passageId());
            evidence.setSourceWindowId(sourceWindowId);
            // Do not claim an exact page or character span for a model-reported quote.
            if (offset >= 0) evidence.setPageNumber(passage.pageNumber());
            if (offset >= 0 && passage.hasExactSpan()) {
                evidence.setStartOffset((long) passage.startOffset() + offset);
                evidence.setEndOffset((long) passage.startOffset() + offset + quote.length());
                evidence.setSpanCoordinateSystem(SourceDocumentSnapshot.SPAN_COORDINATE_SYSTEM);
            }
            evidence.setQuote(quote);
            evidence.setExtractionRunId(runId);
            evidence.setExtractionMethod(offset >= 0 ? "LLM_QUOTE_MATCHED"
                : passage == null ? "LLM_REPORTED_WINDOW_QUOTE_UNVERIFIED" : "LLM_REPORTED_QUOTE_UNVERIFIED");
            evidence.setReviewStatus("UNREVIEWED");
            return evidence;
        });
    }

    public static boolean validPredicate(String predicate) {
        return GraphSemanticCatalog.canonicalExtractedPredicate(predicate) != null;
    }
}
