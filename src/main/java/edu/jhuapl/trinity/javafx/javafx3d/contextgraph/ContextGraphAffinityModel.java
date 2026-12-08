package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import edu.jhuapl.trinity.data.graph.GraphNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Immutable, geometry-independent affinity snapshot of an imported graph.
 * Build on a worker, cache for that graph revision, and discard on replacement.
 * The input graph must not be mutated while building. No model or scene objects
 * are retained or modified. This is not a semantic graph, detector or embedding.
 */
public final class ContextGraphAffinityModel {
    public static final int MAX_CANDIDATES_PER_ENTITY = 24;
    public static final int MAX_CROSS_COMPONENT_ANCHORS_PER_ENTITY = 12;
    public static final String METHOD = "context-affinity-v1";

    public enum SourceKind { BLOCK, PASSAGE, WINDOW }

    /** The strongest exact qualified source match used by this pair, if present. */
    public record SourceMatch(SourceKind kind, String documentId, String documentRevision,
                              String passageId, String sourceBlockId, String extractionRunId,
                              String sourceWindowId, int groupEntityCount) { }

    /**
     * Symmetric pair scoring, directed bounded ranking. Anchor candidates satisfy
     * an experimental heuristic, not a claim, verified relation or calibrated
     * confidence. Exploratory candidates must not drive automatic placement.
     */
    public record Candidate(String targetId, double score, boolean anchorCandidate,
                            double lexicalSimilarity, int sharedTerms, double sourceSpecificity,
                            int sharedBlocks, int sharedPassages, int sharedWindows,
                            SourceMatch strongestSource, int sharedNeighbors,
                            double structuralSimilarity) { }

    private static final Comparator<Candidate> RANK = Comparator
        .comparing(Candidate::anchorCandidate).reversed()
        .thenComparing(Comparator.comparingDouble(Candidate::score).reversed())
        .thenComparing(Candidate::targetId);

    private final List<String> entityIds;
    private final Map<String, Integer> indexById;
    private final List<List<String>> explicitNeighbors;
    private final List<List<Candidate>> candidates;
    private final List<List<Candidate>> crossComponentAnchors;
    private final int[] components;
    private final List<Integer> componentSizes;
    private final int largestComponent;
    private final ContextGraphAffinityDiagnostics diagnostics;

    private ContextGraphAffinityModel(List<String> ids, Map<String, Integer> index,
                                      List<List<String>> explicitNeighbors,
                                      List<List<Candidate>> candidates, List<List<Candidate>> crossComponentAnchors,
                                      int[] components,
                                      List<Integer> componentSizes, int largestComponent,
                                      ContextGraphAffinityDiagnostics diagnostics) {
        this.entityIds = List.copyOf(ids);
        this.indexById = Map.copyOf(index);
        this.explicitNeighbors = explicitNeighbors.stream().map(List::copyOf).toList();
        this.candidates = candidates.stream().map(List::copyOf).toList();
        this.crossComponentAnchors = crossComponentAnchors.stream().map(List::copyOf).toList();
        this.components = components.clone();
        this.componentSizes = List.copyOf(componentSizes);
        this.largestComponent = largestComponent;
        this.diagnostics = diagnostics;
    }

    public List<String> entityIds() { return entityIds; }
    public List<String> explicitNeighbors(String id) {
        Integer i = id == null ? null : indexById.get(id);
        return i == null ? List.of() : explicitNeighbors.get(i);
    }
    /** Inferred contextual candidates only; never includes self or a direct neighbor. */
    public List<Candidate> candidates(String id) {
        Integer i = id == null ? null : indexById.get(id);
        return i == null ? List.of() : candidates.get(i);
    }
    public List<Candidate> anchorCandidates(String id) {
        return candidates(id).stream().filter(Candidate::anchorCandidate).toList();
    }
    /**
     * Separately bounded anchor ranking across weak components. Local candidates
     * cannot crowd out this channel. Entries may also occur in candidates(id).
     * Do not sum the same pair twice when combining the two lists.
     */
    public List<Candidate> crossComponentAnchorCandidates(String id) {
        Integer i = id == null ? null : indexById.get(id);
        return i == null ? List.of() : crossComponentAnchors.get(i);
    }
    /** Component IDs are scoped to this snapshot and assigned by sorted entity ID. */
    public int componentOf(String id) {
        Integer i = id == null ? null : indexById.get(id);
        return i == null ? -1 : components[i];
    }
    public List<Integer> componentSizes() { return componentSizes; }
    public int largestComponent() { return largestComponent; }
    public ContextGraphAffinityDiagnostics diagnostics() { return diagnostics; }

    public static ContextGraphAffinityModel build(GraphDirectedCollection graph) {
        return build(graph, () -> false);
    }

    /** Supports JavaFX Task cancellation without a JavaFX dependency. */
    public static ContextGraphAffinityModel build(GraphDirectedCollection graph, BooleanSupplier cancelled) {
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(cancelled, "cancelled");
        long start = System.nanoTime();
        checkCancelled(cancelled);
        List<GraphNode> nodes = new ArrayList<>();
        int invalidNodes = 0;
        if (graph.getNodes() != null) for (GraphNode node : graph.getNodes()) {
            checkCancelled(cancelled);
            if (node == null || node.getEntityID() == null || node.getEntityID().isBlank()) invalidNodes++;
            else nodes.add(node);
        }
        nodes.sort(Comparator.comparing(GraphNode::getEntityID));
        List<String> ids = nodes.stream().map(GraphNode::getEntityID).toList();
        int n = ids.size();
        Map<String, Integer> index = new HashMap<>();
        List<Set<Integer>> adjacent = new ArrayList<>(n);
        int[] parents = new int[n];
        for (int i = 0; i < n; i++) {
            if (index.putIfAbsent(ids.get(i), i) != null)
                throw new IllegalArgumentException("Duplicate entity ID in context affinity input: " + ids.get(i));
            adjacent.add(new TreeSet<>());
            parents[i] = i;
        }
        int invalidEdges = 0;
        long pairs = 0;
        if (graph.getEdges() != null) for (GraphEdge edge : graph.getEdges()) {
            checkCancelled(cancelled);
            Integer a = edge == null ? null : index.get(edge.getStartID());
            Integer b = edge == null ? null : index.get(edge.getEndID());
            if (a == null || b == null || a.equals(b)) { invalidEdges++; continue; }
            if (adjacent.get(a).add(b)) {
                adjacent.get(b).add(a);
                pairs++;
                int ar = root(parents, a), br = root(parents, b);
                if (ar != br) parents[Math.max(ar, br)] = Math.min(ar, br);
            }
        }
        int[] component = new int[n];
        Map<Integer, Integer> componentIds = new HashMap<>();
        List<Integer> sizes = new ArrayList<>();
        List<List<String>> neighbors = new ArrayList<>(n);
        int broadHubs = 0;
        for (int i = 0; i < n; i++) {
            checkCancelled(cancelled);
            int root = root(parents, i);
            Integer c = componentIds.get(root);
            if (c == null) {
                c = sizes.size();
                componentIds.put(root, c);
                sizes.add(0);
            }
            component[i] = c;
            sizes.set(c, sizes.get(c) + 1);
            Set<Integer> local = adjacent.get(i);
            if (local.size() > ContextGraphContextIndex.MAX_POSTING) broadHubs++;
            neighbors.add(local.stream().map(ids::get).toList());
        }
        int largest = -1;
        for (int i = 0; i < sizes.size(); i++)
            if (largest < 0 || sizes.get(i) > sizes.get(largest)) largest = i;
        ContextGraphContextIndex context = new ContextGraphContextIndex(graph, nodes, cancelled);
        List<List<Candidate>> ranked = new ArrayList<>(n);
        List<List<Candidate>> externalRanked = new ArrayList<>(n);
        List<Set<Integer>> incomingComponentAnchors = new ArrayList<>(sizes.size());
        for (int i = 0; i < sizes.size(); i++) incomingComponentAnchors.add(new TreeSet<>());
        CoverageCounter all = new CoverageCounter(), isolates = new CoverageCounter(),
            degreeOne = new CoverageCounter(), outside = new CoverageCounter();
        BitSet componentsWithAnchor = new BitSet(sizes.size());
        BitSet possible = new BitSet(n);
        long evaluated = 0, retained = 0, anchors = 0, externalAnchors = 0;
        for (int i = 0; i < n; i++) {
            checkCancelled(cancelled);
            possible.clear();
            var profile = context.profiles.get(i);
            // Index lookup, not an all-pairs matrix. Skip entire excessively broad
            // postings for generation; they can still corroborate a retrieved pair.
            for (var key : profile.sources()) {
                checkCancelled(cancelled);
                addPosting(possible, context.sourcePostings.get(key));
            }
            for (String term : profile.terms().keySet()) {
                checkCancelled(cancelled);
                addPosting(possible, context.termPostings.get(term));
            }
            for (int neighbor : adjacent.get(i)) {
                checkCancelled(cancelled);
                Set<Integer> twoHop = adjacent.get(neighbor);
                if (twoHop.size() <= ContextGraphContextIndex.MAX_POSTING)
                    for (int target : twoHop) possible.set(target);
            }
            // Remove existing direct neighbors only after all postings are combined.
            for (int neighbor : adjacent.get(i)) possible.clear(neighbor);
            possible.clear(i);
            PriorityQueue<Candidate> best = new PriorityQueue<>(MAX_CANDIDATES_PER_ENTITY, RANK.reversed());
            PriorityQueue<Candidate> bestExternal = new PriorityQueue<>(MAX_CROSS_COMPONENT_ANCHORS_PER_ENTITY,
                RANK.reversed());
            for (int j = possible.nextSetBit(0); j >= 0; j = possible.nextSetBit(j + 1)) {
                if ((evaluated++ & 127) == 0) checkCancelled(cancelled);
                Candidate candidate = score(i, j, ids, context, adjacent);
                if (candidate.score() <= 0.0) continue;
                retain(best, candidate, MAX_CANDIDATES_PER_ENTITY);
                if (candidate.anchorCandidate() && component[i] != component[j])
                    retain(bestExternal, candidate, MAX_CROSS_COMPONENT_ANCHORS_PER_ENTITY);
            }
            List<Candidate> list = best.stream().sorted(RANK).toList();
            ranked.add(list);
            retained += list.size();
            List<Candidate> external = bestExternal.stream().sorted(RANK).toList();
            externalRanked.add(external);
            externalAnchors += external.size();
            int localAnchorCount = (int) list.stream().filter(Candidate::anchorCandidate).count();
            anchors += localAnchorCount;
            boolean anchor = localAnchorCount > 0;
            boolean cross = !external.isEmpty(), toMain = false;
            if (cross) componentsWithAnchor.set(component[i]);
            for (Candidate candidate : external) {
                int targetComponent = component[index.get(candidate.targetId())];
                incomingComponentAnchors.get(targetComponent).add(component[i]);
                if (targetComponent == largest) toMain = true;
            }
            all.add(!list.isEmpty(), anchor, cross, toMain);
            if (adjacent.get(i).isEmpty()) isolates.add(!list.isEmpty(), anchor, cross, toMain);
            else if (adjacent.get(i).size() == 1) degreeOne.add(!list.isEmpty(), anchor, cross, toMain);
            if (component[i] != largest) outside.add(!list.isEmpty(), anchor, cross, toMain);
        }
        // Reachability through retained directed candidate rankings is a coverage
        // diagnostic only; it neither asserts relationships nor assigns positions.
        BitSet reachable = new BitSet(sizes.size());
        if (largest >= 0) {
            ArrayDeque<Integer> pending = new ArrayDeque<>();
            reachable.set(largest);
            pending.add(largest);
            while (!pending.isEmpty()) {
                checkCancelled(cancelled);
                for (int other : incomingComponentAnchors.get(pending.removeFirst())) {
                    if (!reachable.get(other)) {
                        reachable.set(other);
                        pending.addLast(other);
                    }
                }
            }
        }
        checkCancelled(cancelled);
        var diagnostics = new ContextGraphAffinityDiagnostics(n, pairs, sizes.size(),
            largest < 0 ? 0 : sizes.get(largest), context.nodesWithMentionEvidence,
            context.nodesWithQualifiedSource, context.nodesWithLexicalTerms,
            context.missingEvidenceReferences, context.ambiguousEvidenceIds, context.unqualifiedEvidenceReferences,
            invalidNodes, invalidEdges, context.ignoredCommonTerms, context.broadSourceGroups, broadHubs,
            evaluated, retained, anchors, externalAnchors, all.snapshot(), isolates.snapshot(), degreeOne.snapshot(), outside.snapshot(),
            componentsWithAnchor.cardinality(), reachable.cardinality(), System.nanoTime() - start);
        return new ContextGraphAffinityModel(ids, index, neighbors, ranked, externalRanked, component, sizes, largest, diagnostics);
    }

    private static Candidate score(int a, int b, List<String> ids, ContextGraphContextIndex context,
                                   List<Set<Integer>> adjacent) {
        var left = context.profiles.get(a);
        var right = context.profiles.get(b);
        Map<String, Double> small = left.terms(), large = right.terms();
        if (small.size() > large.size()) { var swap = small; small = large; large = swap; }
        double lexical = 0;
        int terms = 0;
        for (var term : small.entrySet()) {
            Double other = large.get(term.getKey());
            if (other != null) { lexical += term.getValue() * other; terms++; }
        }
        lexical = Math.min(1.0, lexical);
        int blocks = 0, passages = 0, windows = 0;
        double source = 0;
        boolean specificBlock = false;
        ContextGraphContextIndex.SourceKey strongest = null;
        int strongestSize = 0;
        // Sorted intersection preserves exact qualification and deduplicates evidence.
        int i = 0, j = 0;
        while (i < left.sources().size() && j < right.sources().size()) {
            var x = left.sources().get(i); var y = right.sources().get(j);
            int cmp = ContextGraphContextIndex.SourceKey.ORDER.compare(x, y);
            if (cmp < 0) { i++; continue; }
            if (cmp > 0) { j++; continue; }
            int count = context.sourcePostings.get(x).size();
            double weight = switch (x.kind()) {
                case BLOCK -> { blocks++; if (count <= 8) specificBlock = true; yield 1.0; }
                case PASSAGE -> { passages++; yield 0.75; }
                case WINDOW -> { windows++; yield 0.30; }
            };
            double specificity = weight / Math.sqrt(Math.max(1, count - 1));
            if (specificity > source) { source = specificity; strongest = x; strongestSize = count; }
            i++; j++;
        }
        Set<Integer> sa = adjacent.get(a), sb = adjacent.get(b);
        Set<Integer> fewer = sa.size() <= sb.size() ? sa : sb, more = fewer == sa ? sb : sa;
        int shared = 0;
        double structural = 0;
        for (int neighbor : fewer) if (more.contains(neighbor)) {
            shared++;
            structural += 1.0 / Math.sqrt(Math.max(1, adjacent.get(neighbor).size() - 1));
        }
        if (shared > 0) structural = Math.min(1.0, structural / Math.sqrt((double) sa.size() * sb.size()));
        // Separate correlated source levels (take strongest, do not add). All
        // weights/eligibility below are versioned heuristics, not probabilities.
        boolean anchor = specificBlock || (passages > 0 && lexical >= 0.10)
            || (windows > 0 && lexical >= 0.25) || (terms >= 2 && lexical >= 0.35)
            || structural >= 0.35 || (structural >= 0.20 && (source > 0.0 || lexical >= 0.10));
        double combined = 1.0 - (1.0 - 0.70 * lexical) * (1.0 - 0.50 * source) * (1.0 - 0.65 * structural);
        SourceMatch match = strongest == null ? null : new SourceMatch(strongest.kind(), strongest.documentId(),
            strongest.revision(), strongest.passageId(), strongest.blockId(), strongest.runId(),
            strongest.windowId(), strongestSize);
        return new Candidate(ids.get(b), combined, anchor, lexical, terms, source, blocks, passages, windows,
            match, shared, structural);
    }

    private static void retain(PriorityQueue<Candidate> best, Candidate candidate, int limit) {
        if (best.size() < limit) best.add(candidate);
        else if (RANK.compare(candidate, best.peek()) < 0) {
            best.poll();
            best.add(candidate);
        }
    }

    private static void addPosting(BitSet target, List<Integer> posting) {
        if (posting != null && posting.size() <= ContextGraphContextIndex.MAX_POSTING)
            for (int index : posting) target.set(index);
    }

    private static int root(int[] parents, int i) {
        while (parents[i] != i) { parents[i] = parents[parents[i]]; i = parents[i]; }
        return i;
    }

    static void checkCancelled(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean())
            throw new CancellationException("Context affinity construction cancelled");
    }

    private static final class CoverageCounter {
        int total, any, anchor, cross, toMain;
        void add(boolean hasAny, boolean hasAnchor, boolean hasCross, boolean hasToMain) {
            total++;
            if (hasAny) any++;
            if (hasAnchor) anchor++;
            if (hasCross) cross++;
            if (hasToMain) toMain++;
        }
        ContextGraphAffinityDiagnostics.Coverage snapshot() {
            return new ContextGraphAffinityDiagnostics.Coverage(total, any, anchor, cross, toMain);
        }
    }
}
