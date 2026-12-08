package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import edu.jhuapl.trinity.data.graph.GraphEdge;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-only structural inputs for repeated Classic embeddings of the active graph.
 * Original edge identities are retained for disclosure, never modified here.
 * Integer indices follow the original entity-ID ordering.
 */
final class ContextGraphClassicScaffold {
    private final List<String> entityIds;
    private final List<Integer> roots;
    private final List<Integer> breadthOrder;
    private final List<List<Integer>> children;
    private final int[] parent;
    private final int[] subtreeSize;
    private final int[] subtreeCommunity;
    private final int maxDepth;
    private final Set<GraphEdge> backboneEdges;
    private final Map<String, Integer> communities;
    private final int communityCount;

    ContextGraphClassicScaffold(List<String> entityIds, List<Integer> roots,
            List<Integer> breadthOrder, List<List<Integer>> children,
            int[] parent, int[] subtreeSize, int[] subtreeCommunity, int maxDepth,
            Set<GraphEdge> backboneEdges, Map<String, Integer> communities, int communityCount) {
        this.entityIds = List.copyOf(entityIds);
        this.roots = List.copyOf(roots);
        this.breadthOrder = List.copyOf(breadthOrder);
        this.children = children.stream().map(List::copyOf).toList();
        this.parent = parent.clone();
        this.subtreeSize = subtreeSize.clone();
        this.subtreeCommunity = subtreeCommunity.clone();
        this.maxDepth = maxDepth;
        Set<GraphEdge> edges = Collections.newSetFromMap(new IdentityHashMap<>());
        edges.addAll(backboneEdges);
        this.backboneEdges = Collections.unmodifiableSet(edges);
        this.communities = Collections.unmodifiableMap(new LinkedHashMap<>(communities));
        this.communityCount = communityCount;
    }

    List<String> entityIds() { return entityIds; }
    List<Integer> roots() { return roots; }
    List<Integer> breadthOrder() { return breadthOrder; }
    List<Integer> children(int index) { return children.get(index); }
    int parent(int index) { return parent[index]; }
    int subtreeSize(int index) { return subtreeSize[index]; }
    int subtreeCommunity(int index) { return subtreeCommunity[index]; }
    int maxDepth() { return maxDepth; }
    Set<GraphEdge> backboneEdges() { return backboneEdges; }
    Map<String, Integer> communities() { return communities; }
    int communityCount() { return communityCount; }
}
