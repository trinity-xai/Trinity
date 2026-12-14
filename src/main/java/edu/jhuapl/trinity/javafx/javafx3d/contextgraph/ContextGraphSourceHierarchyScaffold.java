package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import edu.jhuapl.trinity.javafx.javafx3d.contextgraph.ContextGraphSourceHierarchyCatalog.Assertion;
import edu.jhuapl.trinity.javafx.javafx3d.contextgraph.ContextGraphSourceHierarchyCatalog.Scope;

import java.util.*;
import java.util.function.BooleanSupplier;

import static edu.jhuapl.trinity.javafx.javafx3d.contextgraph.ContextGraphSourceHierarchyCatalog.checkCancelled;

/**
 * Immutable source hierarchy for layout, independent of community analysis.
 * SCCs are placement units, not entities; all original assertions survive.
 * A missing semantic depth is represented by OptionalInt.empty(), never zero.
 */
public final class ContextGraphSourceHierarchyScaffold {
    /** Group IDs index groups(). anchorParent == -1 denotes a condensed DAG root. */
    public record Group(int id, List<String> members, boolean cyclic,
            List<Integer> parents, List<Integer> children, int depth,
            int anchorParent, Assertion anchorAssertion, int anchorSubtreeMass,
            int componentId) {
        public Group {
            members = List.copyOf(members);
            parents = List.copyOf(parents);
            children = List.copyOf(children);
        }
    }

    public record Diagnostics(int totalEntities, int hierarchyEntities, int assertions,
            int condensedGroups, int weakComponents, int roots, int maxDepth,
            int cyclicGroups, int cyclicEntities, int multiParentEntities,
            int alternateParentArcs, int internalCycleAssertions) { }

    private final Scope scope;
    private final List<Group> groups;
    private final List<Integer> topologicalOrder;
    private final List<Integer> roots;
    private final List<String> noHierarchyIds;
    private final List<Assertion> assertions;
    private final Map<String, Integer> groupByEntity;
    private final Map<String, List<Assertion>> parentAssertions;
    private final Diagnostics diagnostics;

    private ContextGraphSourceHierarchyScaffold(Scope scope, List<Group> groups,
            List<Integer> topologicalOrder, List<Integer> roots, List<String> noHierarchyIds,
            List<Assertion> assertions, Map<String, Integer> groupByEntity,
            Map<String, List<Assertion>> parentAssertions, Diagnostics diagnostics) {
        this.scope = scope;
        this.groups = List.copyOf(groups);
        this.topologicalOrder = List.copyOf(topologicalOrder);
        this.roots = List.copyOf(roots);
        this.noHierarchyIds = List.copyOf(noHierarchyIds);
        this.assertions = List.copyOf(assertions);
        this.groupByEntity = Map.copyOf(groupByEntity);
        Map<String, List<Assertion>> frozen = new HashMap<>();
        parentAssertions.forEach((id, links) -> frozen.put(id, List.copyOf(links)));
        this.parentAssertions = Map.copyOf(frozen);
        this.diagnostics = diagnostics;
    }

    public Scope scope() { return scope; }
    public List<Group> groups() { return groups; }
    public List<Integer> topologicalOrder() { return topologicalOrder; }
    public List<Integer> roots() { return roots; }
    public List<String> noHierarchyIds() { return noHierarchyIds; }
    public List<Assertion> assertions() { return assertions; }
    public Diagnostics diagnostics() { return diagnostics; }
    public OptionalInt groupOf(String entityId) {
        if (entityId == null) return OptionalInt.empty();
        Integer index = groupByEntity.get(entityId);
        return index == null ? OptionalInt.empty() : OptionalInt.of(index);
    }
    public OptionalInt depthOf(String entityId) {
        var group = groupOf(entityId);
        return group.isEmpty() ? OptionalInt.empty() : OptionalInt.of(groups.get(group.getAsInt()).depth());
    }
    /** Includes alternate parents, parallel assertions, and internal cycle edges. */
    public List<Assertion> parentAssertions(String entityId) {
        return entityId == null ? List.of() : parentAssertions.getOrDefault(entityId, List.of());
    }

    private static final Comparator<Assertion> ASSERTION_ORDER = Comparator
        .comparing((Assertion a) -> a.link().childId()).thenComparing(a -> a.link().parentId())
        .thenComparing(Assertion::key)
        .thenComparing(a -> a.link().edgeId(), Comparator.nullsLast(String::compareTo))
        .thenComparingInt(a -> a.link().edgeIndex());

    static ContextGraphSourceHierarchyScaffold build(List<String> allIds, Scope scope,
            List<Assertion> sourceAssertions, BooleanSupplier cancelled) {
        checkCancelled(cancelled);
        List<Assertion> assertions = new ArrayList<>(sourceAssertions);
        assertions.sort(ASSERTION_ORDER);
        TreeSet<String> active = new TreeSet<>();
        Map<String, List<Assertion>> parentAssertions = new HashMap<>();
        for (Assertion a : assertions) {
            checkCancelled(cancelled);
            active.add(a.link().childId()); active.add(a.link().parentId());
            parentAssertions.computeIfAbsent(a.link().childId(), k -> new ArrayList<>()).add(a);
        }
        List<String> ids = List.copyOf(active);
        int n = ids.size();
        Map<String, Integer> idx = new HashMap<>();
        for (int i = 0; i < n; i++) idx.put(ids.get(i), i);
        List<SortedSet<Integer>> parents = adjacency(n), children = adjacency(n);
        for (Assertion a : assertions) {
            checkCancelled(cancelled);
            int c = idx.get(a.link().childId()), p = idx.get(a.link().parentId());
            parents.get(c).add(p); children.get(p).add(c);
        }
        int multiParent = 0;
        for (var p : parents) if (p.size() > 1) multiParent++;
        // Iterative SCC across the SELECTED union; per-predicate SCCs alone would
        // miss cycles created by a compatible classification/taxonomy union.
        List<List<Integer>> components = strongComponents(parents, children, cancelled);
        int g = components.size();
        boolean[] cyclic = new boolean[g];
        int cycles = 0, cycleNodes = 0;
        Map<String, Integer> entityGroups = new HashMap<>();
        for (int i = 0; i < g; i++) {
            checkCancelled(cancelled);
            var members = components.get(i);
            for (int v : members) entityGroups.put(ids.get(v), i);
            cyclic[i] = members.size() > 1 || parents.get(members.getFirst()).contains(members.getFirst());
            if (cyclic[i]) { cycles++; cycleNodes += members.size(); }
        }
        List<SortedSet<Integer>> gp = adjacency(g), gc = adjacency(g);
        int internal = 0;
        for (Assertion a : assertions) {
            checkCancelled(cancelled);
            int c = entityGroups.get(a.link().childId()), p = entityGroups.get(a.link().parentId());
            if (c == p) internal++;
            else { gp.get(c).add(p); gc.get(p).add(c); }
        }
        int[] depth = new int[g], indegree = new int[g], anchor = new int[g], mass = new int[g];
        Arrays.fill(anchor, -1);
        PriorityQueue<Integer> ready = new PriorityQueue<>();
        List<Integer> roots = new ArrayList<>(), order = new ArrayList<>();
        for (int i = 0; i < g; i++) {
            indegree[i] = gp.get(i).size(); mass[i] = components.get(i).size();
            if (indegree[i] == 0) { ready.add(i); roots.add(i); }
        }
        int maxDepth = 0, alternate = 0;
        while (!ready.isEmpty()) {
            checkCancelled(cancelled);
            int p = ready.remove(); order.add(p); maxDepth = Math.max(maxDepth, depth[p]);
            // Longest root-to-group path. Anchor to the deepest parent;
            // equal-depth ties are stable lexical group IDs, not factual priority.
            for (int candidate : gp.get(p)) {
                if (anchor[p] < 0 || depth[candidate] > depth[anchor[p]]) anchor[p] = candidate;
            }
            if (anchor[p] >= 0) alternate += gp.get(p).size() - 1;
            for (int c : gc.get(p)) {
                depth[c] = Math.max(depth[c], depth[p] + 1);
                if (--indegree[c] == 0) ready.add(c);
            }
        }
        if (order.size() != g) throw new IllegalStateException("Condensed hierarchy is not acyclic");
        for (int i = order.size() - 1; i >= 0; i--) {
            checkCancelled(cancelled);
            int c = order.get(i);
            if (anchor[c] >= 0) mass[anchor[c]] += mass[c];
        }
        Assertion[] anchorAssertion = new Assertion[g];
        for (Assertion a : assertions) {
            checkCancelled(cancelled);
            int c = entityGroups.get(a.link().childId()), p = entityGroups.get(a.link().parentId());
            if (anchor[c] == p && anchorAssertion[c] == null) anchorAssertion[c] = a;
        }
        int[] weak = new int[g]; Arrays.fill(weak, -1);
        int weakCount = 0;
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < g; i++) {
            checkCancelled(cancelled);
            if (weak[i] >= 0) continue;
            weak[i] = weakCount; queue.add(i);
            while (!queue.isEmpty()) {
                checkCancelled(cancelled);
                int v = queue.remove();
                for (var neighbors : List.of(gp.get(v), gc.get(v))) for (int next : neighbors) {
                    if (weak[next] < 0) { weak[next] = weakCount; queue.add(next); }
                }
            }
            weakCount++;
        }
        List<Group> groups = new ArrayList<>();
        for (int i = 0; i < g; i++) {
            checkCancelled(cancelled);
            groups.add(new Group(i, components.get(i).stream().map(ids::get).toList(), cyclic[i],
                List.copyOf(gp.get(i)), List.copyOf(gc.get(i)), depth[i], anchor[i], anchorAssertion[i], mass[i], weak[i]));
        }
        List<String> noHierarchy = new ArrayList<>();
        for (String id : allIds) { checkCancelled(cancelled); if (!active.contains(id)) noHierarchy.add(id); }
        return new ContextGraphSourceHierarchyScaffold(scope, groups, order, roots, noHierarchy,
            assertions, entityGroups, parentAssertions, new Diagnostics(allIds.size(), n, assertions.size(),
                g, weakCount, roots.size(), maxDepth, cycles, cycleNodes, multiParent, alternate, internal));
    }

    private static List<SortedSet<Integer>> adjacency(int n) {
        List<SortedSet<Integer>> result = new ArrayList<>(n);
        for (int i = 0; i < n; i++) result.add(new TreeSet<>());
        return result;
    }

    private record Frame(int node, Iterator<Integer> next) { }

    /** Stack-safe Kosaraju; stable group indices by smallest entity ID. */
    private static List<List<Integer>> strongComponents(List<SortedSet<Integer>> parents,
            List<SortedSet<Integer>> children, BooleanSupplier cancelled) {
        int n = parents.size();
        boolean[] seen = new boolean[n];
        List<Integer> finish = new ArrayList<>(n);
        ArrayDeque<Frame> stack = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            checkCancelled(cancelled);
            if (seen[i]) continue;
            seen[i] = true; stack.push(new Frame(i, parents.get(i).iterator()));
            while (!stack.isEmpty()) {
                checkCancelled(cancelled);
                Frame top = stack.peek();
                if (top.next().hasNext()) {
                    int v = top.next().next();
                    if (!seen[v]) { seen[v] = true; stack.push(new Frame(v, parents.get(v).iterator())); }
                } else { finish.add(top.node()); stack.pop(); }
            }
        }
        Arrays.fill(seen, false);
        ArrayDeque<Integer> work = new ArrayDeque<>();
        List<List<Integer>> result = new ArrayList<>();
        for (int i = finish.size() - 1; i >= 0; i--) {
            checkCancelled(cancelled);
            int start = finish.get(i);
            if (seen[start]) continue;
            List<Integer> group = new ArrayList<>();
            seen[start] = true; work.push(start);
            while (!work.isEmpty()) {
                checkCancelled(cancelled);
                int v = work.pop(); group.add(v);
                for (int next : children.get(v)) {
                    if (!seen[next]) { seen[next] = true; work.push(next); }
                }
            }
            group.sort(Integer::compareTo); result.add(group);
        }
        result.sort(Comparator.comparingInt(List::getFirst));
        return result;
    }
}
