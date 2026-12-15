package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphNode;
import edu.jhuapl.trinity.data.graph.semantics.GraphAssertionOrigin;
import edu.jhuapl.trinity.data.graph.semantics.GraphHierarchyIndex;
import edu.jhuapl.trinity.data.graph.semantics.GraphHierarchyKey;
import edu.jhuapl.trinity.data.graph.semantics.GraphHierarchyLink;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Graph-scoped snapshot of eligible source hierarchy assertions. No legacy
 * label interpretation, community membership, or implicit cross-scope union.
 * Build off the FX thread; replace when the source graph changes.
 */
public final class ContextGraphSourceHierarchyCatalog {
    private static final String TAXONOMY = "SUBCLASS_OF";
    private static final String CLASSIFICATION = "INSTANCE_OF";
    private static final String COMPOSITION = "PART_OF";
    private static final String TAXONOMY_PREFIX = "extracted-taxonomy:";
    private static final String CLASSIFICATION_PREFIX = "extracted-classification:";
    private static final Set<String> PREDICATES = Set.of(TAXONOMY, CLASSIFICATION, COMPOSITION);

    /** A scope is one exact hierarchy key, or a compatible taxonomy/classification pair. */
    public record Scope(List<GraphHierarchyKey> keys) {
        public Scope {
            keys = keys.stream().distinct().sorted().toList();
            if (keys.isEmpty() || keys.size() > 2 || keys.stream().anyMatch(k -> !PREDICATES.contains(k.predicateId())))
                throw new IllegalArgumentException("Select a source hierarchy scope");
            if (keys.size() == 2) {
                var taxonomy = keys.stream().filter(k -> TAXONOMY.equals(k.predicateId())).findFirst();
                var classification = keys.stream().filter(k -> CLASSIFICATION.equals(k.predicateId())).findFirst();
                if (taxonomy.isEmpty() || classification.isEmpty() || !compatible(taxonomy.get(), classification.get()))
                    throw new IllegalArgumentException("Incompatible hierarchy scopes");
            }
        }
        @Override public String toString() {
            String kind = keys.size() == 2 ? "Taxonomy + Classification" : switch (keys.getFirst().predicateId()) {
                case TAXONOMY -> "Taxonomy";
                case CLASSIFICATION -> "Classification";
                default -> "Composition / Membership";
            };
            return kind + " [" + keys.stream().map(k -> Objects.toString(k.hierarchyScopeId(), "unscoped"))
                .distinct().reduce((a,b) -> a + " + " + b).orElse("") + "]";
        }
    }

    /** Original normalized assertion, qualified by predicate and scope. */
    public record Assertion(GraphHierarchyKey key, GraphHierarchyLink link) { }

    private final List<String> entityIds;
    private final Map<GraphHierarchyKey, List<Assertion>> byKey;
    private final List<Scope> scopes;
    private final int excludedOriginCount;
    private final String unavailableReason;

    private ContextGraphSourceHierarchyCatalog(List<String> entityIds,
            Map<GraphHierarchyKey, List<Assertion>> byKey, List<Scope> scopes, int excludedOriginCount, String unavailableReason) {
        this.entityIds = List.copyOf(entityIds);
        this.byKey = Collections.unmodifiableMap(new LinkedHashMap<>(byKey));
        this.scopes = List.copyOf(scopes);
        this.excludedOriginCount = excludedOriginCount;
        this.unavailableReason = unavailableReason;
    }

    public static ContextGraphSourceHierarchyCatalog build(GraphDirectedCollection graph, BooleanSupplier cancelled) {
        Objects.requireNonNull(graph, "graph");
        checkCancelled(cancelled);
        // The existing index resolves the catalog and normalizes child/parent orientation.
        var index = GraphHierarchyIndex.build(graph, false, cancelled);
        var ids = new TreeSet<String>();
        if (graph.getNodes() != null) for (GraphNode node : graph.getNodes()) {
            checkCancelled(cancelled);
            if (node != null && node.getEntityID() != null && !node.getEntityID().isBlank())
                ids.add(node.getEntityID());
        }
        Map<GraphHierarchyKey, List<Assertion>> byKey = new TreeMap<>();
        int excludedOrigin = 0;
        for (var entry : index.hierarchies().entrySet()) {
            checkCancelled(cancelled);
            var key = entry.getKey();
            if (!PREDICATES.contains(key.predicateId())) continue;
            List<Assertion> links = new ArrayList<>();
            for (var link : entry.getValue().links()) {
                checkCancelled(cancelled);
                // SOURCE_ASSERTED is provenance, not a certification of truth.
                // Keep curated/imported/algorithm-derived assertions outside this initial mode.
                if (link.origin() != GraphAssertionOrigin.SOURCE_ASSERTED || link.fromLegacyLabels()) {
                    excludedOrigin++;
                    continue;
                }
                links.add(new Assertion(key, link));
            }
            if (!links.isEmpty()) byKey.put(key, List.copyOf(links));
        }
        Set<Scope> scopes = new LinkedHashSet<>();
        for (var key : byKey.keySet()) scopes.add(new Scope(List.of(key)));
        for (var key : byKey.keySet()) {
            checkCancelled(cancelled);
            if (!TAXONOMY.equals(key.predicateId()) || key.hierarchyScopeId() == null) continue;
            String scope = key.hierarchyScopeId();
            addPair(scopes, byKey, key, scope);
            // This is the exact namespace contract of SourceSemanticGraphBuilder,
            // not a heuristic based on similar names or arbitrary shared suffixes.
            if (scope.startsWith(TAXONOMY_PREFIX) && scope.length() > TAXONOMY_PREFIX.length())
                addPair(scopes, byKey, key, CLASSIFICATION_PREFIX + scope.substring(TAXONOMY_PREFIX.length()));
        }
        checkCancelled(cancelled);
        return new ContextGraphSourceHierarchyCatalog(List.copyOf(ids), byKey, List.copyOf(scopes), excludedOrigin, "");
    }

    private static void addPair(Set<Scope> scopes, Map<GraphHierarchyKey, List<Assertion>> byKey,
            GraphHierarchyKey taxonomy, String classificationScope) {
        var classification = new GraphHierarchyKey(classificationScope, CLASSIFICATION);
        if (byKey.containsKey(classification)) scopes.add(new Scope(List.of(taxonomy, classification)));
    }

    private static boolean compatible(GraphHierarchyKey taxonomy, GraphHierarchyKey classification) {
        String t = taxonomy.hierarchyScopeId(), c = classification.hierarchyScopeId();
        if (t == null || c == null) return false;
        return t.equals(c) || (t.startsWith(TAXONOMY_PREFIX) && t.length() > TAXONOMY_PREFIX.length()
            && c.equals(CLASSIFICATION_PREFIX + t.substring(TAXONOMY_PREFIX.length())));
    }

    /** Failed optional indexing must not prevent an unrelated general layout from loading. */
    static ContextGraphSourceHierarchyCatalog unavailable(String reason) {
        return new ContextGraphSourceHierarchyCatalog(List.of(), Map.of(), List.of(), 0,
            reason == null ? "Invalid source hierarchy metadata" : reason);
    }
    public String unavailableReason() { return unavailableReason; }
    public List<String> entityIds() { return entityIds; }
    public List<Scope> scopes() { return scopes; }
    public int excludedOriginCount() { return excludedOriginCount; }
    public Map<GraphHierarchyKey, List<Assertion>> assertionsByKey() { return byKey; }

    /** Only explicitly available selections can be constructed; no empty/legacy fallback. */
    public ContextGraphSourceHierarchyScaffold scaffold(Scope scope, BooleanSupplier cancelled) {
        checkCancelled(cancelled);
        if (!scopes.contains(scope)) throw new IllegalArgumentException("Source hierarchy scope is not available");
        List<Assertion> assertions = new ArrayList<>();
        for (var key : scope.keys()) assertions.addAll(byKey.get(key));
        return ContextGraphSourceHierarchyScaffold.build(entityIds, scope, assertions, cancelled);
    }

    static void checkCancelled(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted() || (cancelled != null && cancelled.getAsBoolean()))
            throw new CancellationException("Source hierarchy cancelled");
    }
}
