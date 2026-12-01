package edu.jhuapl.trinity.data.graph.semantics;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphRelationship;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Built-in and graph-specific predicate definitions. Legacy labels are read
 * without rewriting the source graph or inventing provenance/evidence.
 * Unknown explicit predicates remain intact for later registration.
 */
public final class GraphSemanticCatalog {
    private final Map<String, GraphPredicateDefinition> definitions = new LinkedHashMap<>();

    /** Approved source-extraction ontology. Not an allowlist for legacy/imported graphs. */
    public static final String EXTRACTION_CATALOG_VERSION = "TRINITY_SEMANTIC_PREDICATES_V2";
    private static final List<String> EXTRACTION_IDS = List.of(
        "SUBCLASS_OF", "INSTANCE_OF", "PART_OF", "LOCATED_IN",
        "USES", "OPERATED_BY", "PARTICIPATES_IN", "CONNECTED_TO",
        "DEPENDS_ON", "PRODUCES", "AFFECTS", "CAUSES");
    private static final Map<String, String> EXTRACTION_MEANINGS = Map.ofEntries(
        Map.entry("SUBCLASS_OF", "class -> broader superclass; specialization"),
        Map.entry("INSTANCE_OF", "individual instance -> class/type"),
        Map.entry("PART_OF", "component/constituent/member -> whole, system, network, group, or organization"),
        Map.entry("CONNECTED_TO", "network node or network -> physically/logically connected node or network; symmetric"),
        Map.entry("USES", "user/actor/system -> used resource or capability"),
        Map.entry("LOCATED_IN", "located entity -> physical, geographic, or logical location/environment"),
        Map.entry("OPERATED_BY", "operated system/process/asset -> operator"),
        Map.entry("PARTICIPATES_IN", "participant -> event or activity"),
        Map.entry("DEPENDS_ON", "dependent entity -> necessary dependency"),
        Map.entry("PRODUCES", "producer/activity -> output or result"),
        Map.entry("AFFECTS", "influencing entity/event -> affected entity/event"),
        Map.entry("CAUSES", "explicit cause -> effect/outcome"));

    /** Ordered canonical source predicate IDs, never extended from model responses. */
    public static List<String> extractionPredicateIds() { return EXTRACTION_IDS; }

    /** Only case and surrounding whitespace are normalized; meaning and direction are not guessed. */
    public static String canonicalExtractedPredicate(String candidate) {
        if (candidate == null) return null;
        String normalized = candidate.strip().toUpperCase(Locale.ROOT);
        return EXTRACTION_IDS.contains(normalized) ? normalized : null;
    }

    public static String extractionCatalogInstructions() {
        StringBuilder text = new StringBuilder("Canonical source predicates ("
            + EXTRACTION_CATALOG_VERSION + "; subject -> object):\n");
        for (String id : EXTRACTION_IDS) {
            text.append("- ").append(id).append(": ").append(EXTRACTION_MEANINGS.get(id)).append('\n');
        }
        text.append("PART_OF includes explicit composition or group/network membership. "
            + "LOCATED_IN describes physical/geographic/logical placement, not automatic membership. "
            + "CONNECTED_TO describes an explicit physical or logical link between devices or networks; "
            + "it is symmetric, not hierarchical. Do not infer connections from shared network membership "
            + "or location. Do not invent predicates or substitute vaguely similar predicates. "
            + "Reverse endpoints for inverse wording only when meaning is explicit.\n");
        return text.toString();
    }

    public GraphSemanticCatalog() {
        builtin("SUBCLASS_OF", GraphPredicateFamily.STRUCTURAL, "subclass", "superclass", true, true, true);
        builtin("INSTANCE_OF", GraphPredicateFamily.STRUCTURAL, "instance", "class", true, false, false);
        builtin("PART_OF", GraphPredicateFamily.STRUCTURAL, "component or member", "whole or group", true, false, false);
        // Structural family means green edge styling; LOCATED_IN does not establish hierarchy levels.
        builtin("LOCATED_IN", GraphPredicateFamily.STRUCTURAL, "located entity", "physical or logical location", false, false, false);
        builtin("USES", GraphPredicateFamily.FUNCTIONAL_CONTEXTUAL, "user", "resource", false, false, false);
        builtin("OPERATED_BY", GraphPredicateFamily.FUNCTIONAL_CONTEXTUAL, "operated entity", "operator", false, false, false);
        builtin("PARTICIPATES_IN", GraphPredicateFamily.FUNCTIONAL_CONTEXTUAL, "participant", "event", false, false, false);
        GraphPredicateDefinition connected = builtin("CONNECTED_TO", GraphPredicateFamily.FUNCTIONAL_CONTEXTUAL,
            "connected endpoint", "connected endpoint", false, false, false);
        connected.setSymmetric(true);
        builtin("DEPENDS_ON", GraphPredicateFamily.DEPENDENCIES_OUTCOMES, "dependent", "dependency", false, false, false);
        builtin("PRODUCES", GraphPredicateFamily.DEPENDENCIES_OUTCOMES, "producer", "output", false, false, false);
        builtin("AFFECTS", GraphPredicateFamily.DEPENDENCIES_OUTCOMES, "influence", "affected", false, false, false);
        builtin("CAUSES", GraphPredicateFamily.DEPENDENCIES_OUTCOMES, "cause", "effect", false, false, false);
        // Older/system relationships are readable but never source-extraction choices.
        builtin("IS_A", GraphPredicateFamily.CLASSIFICATION, "subject", "classification", false, false, false);
        GraphPredicateDefinition contains = builtin("CONTAINS", GraphPredicateFamily.SOURCE_STRUCTURE,
            "container", "contained", true, true, false);
        contains.setHierarchyOrientation(GraphHierarchyOrientation.SUBJECT_IS_PARENT);
        builtin("MENTIONED_IN", GraphPredicateFamily.SOURCE_REFERENCE, "mention", "source", false, false, false);
        builtin("DERIVED_FROM", GraphPredicateFamily.PROVENANCE, "derived", "source", false, false, false);
        GraphPredicateDefinition umap = builtin("UMAP_FUZZY_ASSOCIATION",
            GraphPredicateFamily.DERIVED_ASSOCIATION, "member", "neighbor", false, false, false);
        umap.setSymmetric(true);
    }

    private GraphPredicateDefinition builtin(String id, GraphPredicateFamily family,
                                             String subject, String object,
                                             boolean hierarchy, boolean acyclic,
                                             boolean transitive) {
        GraphPredicateDefinition def = new GraphPredicateDefinition();
        def.setPredicateId(id);
        def.setFamily(family);
        def.setSubjectRole(subject);
        def.setObjectRole(object);
        def.setSymmetric(false);
        def.setHierarchy(hierarchy);
        def.setAcyclic(acyclic);
        if (hierarchy) {
            def.setAllowsMultipleParents(true);
            def.setHierarchyOrientation(GraphHierarchyOrientation.SUBJECT_IS_CHILD);
        }
        def.setTransitive(transitive);
        definitions.put(id, def);
        return def;
    }

    /** Registers a custom definition. Built-in IDs and duplicates cannot be redefined. */
    public void register(GraphPredicateDefinition definition) {
        if (definition == null || blank(definition.getPredicateId())) {
            throw new IllegalArgumentException("Predicate definition needs a nonblank predicateId");
        }
        String id = definition.getPredicateId();
        if (definitions.containsKey(id) || BUILTIN_IDS.containsKey(normalizeLegacyLabel(id))) {
            throw new IllegalArgumentException("Duplicate or built-in predicate definition: " + id);
        }
        if (definition.getFamily() == null) {
            throw new IllegalArgumentException("Predicate " + id + " needs a family");
        }
        definitions.put(id, definition);
    }

    public static GraphSemanticCatalog forGraph(GraphDirectedCollection graph) {
        GraphSemanticCatalog catalog = new GraphSemanticCatalog();
        if (graph != null && graph.getPredicateDefinitions() != null) {
            for (GraphPredicateDefinition definition : graph.getPredicateDefinitions()) {
                // Historical extraction could register a DOMAIN_ASSERTION with a
                // name later standardized in v1. Preserve its explicit historical
                // definition when reading that graph; never rewrite its evidence.
                if (definition != null && EXTRACTION_IDS.contains(definition.getPredicateId())
                        && definition.getFamily() == GraphPredicateFamily.DOMAIN_ASSERTION) {
                    catalog.definitions.put(definition.getPredicateId(), definition);
                } else {
                    catalog.register(definition);
                }
            }
        }
        return catalog;
    }

    public GraphPredicateDefinition definition(String predicateId) {
        if (blank(predicateId)) return null;
        GraphPredicateDefinition exact = definitions.get(predicateId);
        if (exact != null) return exact;
        // Normalize only built-in spellings. Custom IDs retain exact identity.
        String normalized = normalizeLegacyLabel(predicateId);
        GraphPredicateDefinition normalizedDefinition = definitions.get(normalized);
        return normalizedDefinition != null && BUILTIN_IDS.containsKey(normalized)
            ? normalizedDefinition : null;
    }

    public Map<String, GraphPredicateDefinition> definitions() {
        return Collections.unmodifiableMap(definitions);
    }

    public Resolution resolve(GraphRelationship relationship) {
        if (relationship == null) return new Resolution(null, null, null, false, null);
        GraphRelationshipSemantics semantics = relationship.getSemantics();
        if (semantics != null) {
            String explicitId = semantics.getPredicateId();
            return new Resolution(explicitId, definition(explicitId), semantics.getOrigin(),
                false, null);
        }
        List<String> labels = relationship.getLabels();
        String unknown = null;
        if (labels != null) {
            for (String label : labels) {
                if (blank(label)) continue;
                if (unknown == null) unknown = label;
                String normalized = normalizeLegacyLabel(label);
                // Do not infer domain assertions or custom types from arbitrary
                // legacy display labels. Only documented built-ins are recognized.
                GraphPredicateDefinition def = BUILTIN_IDS.get(normalized);
                if (def != null) {
                    GraphAssertionOrigin origin = normalized.equals("UMAP_FUZZY_ASSOCIATION")
                        ? GraphAssertionOrigin.ALGORITHM_DERIVED : null;
                    return new Resolution(def.getPredicateId(), definition(def.getPredicateId()),
                        origin, true, null);
                }
            }
        }
        return new Resolution(null, null, null, true, unknown);
    }

    /** Keeps actual semantics separate from labels inferred solely for read-only compatibility. */
    public record Resolution(String predicateId, GraphPredicateDefinition definition,
                             GraphAssertionOrigin origin, boolean fromLegacyLabels,
                             String unclassifiedLegacyLabel) {
        public boolean isRecognized() { return definition != null; }
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static String normalizeLegacyLabel(String value) {
        return value.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    // A separate built-in snapshot prevents graph-custom definitions from being
    // mistaken for asserted ontology facts based only on old display labels.
    private static final Map<String, GraphPredicateDefinition> BUILTIN_IDS =
        Map.copyOf(new GraphSemanticCatalog().definitions);
}
