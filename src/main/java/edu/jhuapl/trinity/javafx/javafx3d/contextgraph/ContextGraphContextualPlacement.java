package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/**
 * Experimental context-informed placement of weak components. Source graph edges
 * are never augmented or modified. Only anchor-eligible affinities participate.
 * Begin with the reference component's exact Classic structural embedding and
 * translate other components using evidence-supported member/target correspondences.
 * A subsequent constrained leaf pass may rotate eligible singly connected nodes,
 * leaving component roots, anchoring correspondences and other structural nodes fixed.
 * Components without a path to the reference are intentionally unpositioned.
 */
final class ContextGraphContextualPlacement {
    private static final double COMPETING_GROUP_FRACTION = 0.75;
    private static final int MAX_TARGET_GROUPS = 3;
    private static final double SINGLE_TARGET_NEIGHBOR_WEIGHT = 0.25;
    // Same existing model cap as Classic, not automatic distance budgeting.
    private static final double MAX_NORM = 0.985;

    private ContextGraphContextualPlacement() { }

    record Link(String sourceId, String targetId, double weight) { }
    record AnchorPlan(int component, int round, int groups, List<Link> links) {
        AnchorPlan { links = List.copyOf(links); }
    }
    record Basis(int round, int targetGroups, int targetEntities, String strongestTarget) { }
    record Result(ContextGraphHyperbolicLayout.LayoutResult layout, Map<String, Basis> basis,
                  int totalEntities, int totalComponents, int referenceComponent,
                  boolean structuralReference, int placedComponents, int isolatedEntities,
                  int placedIsolates, int directComponents, int maxRound, int multiGroupComponents,
                  int singleTargetComponents, int localClamps, int referenceClamps, int translationClamps,
                  int coincidentEntities, double meanAnchorDistance,
                  ContextGraphLeafRefinement.Result refinement, long elapsedNanos) {
        Result { basis = Map.copyOf(basis); }
        String coverage() {
            return String.format(Locale.ROOT, "Context-Aware: %d/%d entities positioned; %d unresolved (Search or Classic to inspect)",
                layout.positions().size(), totalEntities, totalEntities - layout.positions().size())
                + (referenceComponent < 0 && totalEntities > 1 ? "; no explicit connected reference component" : "");
        }
        String summary() {
            return coverage() + String.format(Locale.ROOT,
                "%nComponents positioned=%d/%d; reference=%d (%s); directly anchored=%d; maximum round=%d; isolates=%d/%d"
                + "%nMulti-neighborhood components=%d; single-target components=%d; embedding clamps=%d (reference=%d); translation clamps=%d"
                + "%nCoincident positioned entities=%d; mean weighted anchor hyperbolic distance=%.4f; placement %.1f ms",
                placedComponents, totalComponents, referenceComponent,
                referenceComponent < 0 ? "none" : structuralReference ? "explicit connectivity" : "single entity",
                directComponents, maxRound, placedIsolates, isolatedEntities, multiGroupComponents,
                singleTargetComponents, localClamps, referenceClamps, translationClamps, coincidentEntities,
                meanAnchorDistance, elapsedNanos / 1_000_000.0) + "\n" + refinement.summary();
        }
    }

    static Result compute(ContextGraphClassicScaffold scaffold, ContextGraphAffinityModel affinity,
            ContextGraphHyperbolicPackingParams params, BooleanSupplier cancelled) {
        long started = System.nanoTime();
        check(cancelled);
        if (!scaffold.entityIds().equals(affinity.entityIds()))
            throw new IllegalArgumentException("Context affinity and structural scaffold refer to different entities");
        List<String> ids = affinity.entityIds();
        int componentCount = affinity.componentSizes().size();
        List<List<String>> members = new ArrayList<>(componentCount);
        List<Set<Integer>> incoming = new ArrayList<>(componentCount);
        for (int i = 0; i < componentCount; i++) {
            members.add(new ArrayList<>());
            incoming.add(new TreeSet<>());
        }
        int isolates = 0;
        for (String id : ids) {
            check(cancelled);
            int c = affinity.componentOf(id);
            members.get(c).add(id);
            if (affinity.explicitNeighbors(id).isEmpty()) isolates++;
            for (var candidate : affinity.crossComponentAnchorCandidates(id)) {
                int target = affinity.componentOf(candidate.targetId());
                incoming.get(target).add(c);
            }
        }
        int reference = affinity.largestComponent();
        boolean structural = reference >= 0 && affinity.componentSizes().get(reference) > 1;
        // A multi-entity graph without explicit connectivity needs a separate
        // affinity-only embedding. Starting from a singleton would collapse its
        // contextual neighbors to the same point. Do not fabricate that geometry.
        // A one-entity graph has a trivial reference frame.
        if (!structural && ids.size() > 1) reference = -1;
        // Find the existing structural root of the affinity reference component.
        // Retain its original index in the complete root list: computing Classic
        // on only the largest component would change its layout geometry.
        int referenceRoot = -1;
        if (reference >= 0) {
            for (int root : scaffold.roots()) {
                check(cancelled);
                if (affinity.componentOf(ids.get(root)) == reference) {
                    if (referenceRoot >= 0) throw new IllegalStateException("Multiple reference roots");
                    referenceRoot = root;
                }
            }
            if (referenceRoot < 0) throw new IllegalStateException("Missing reference root");
        }
        Set<String> embeddingClamps = new HashSet<>();
        var local = ContextGraphHyperbolicLayout.contextualLocalLayout(scaffold, params,
            referenceRoot, embeddingClamps);
        Set<String> clampedEntities = new HashSet<>(embeddingClamps);
        int referenceClamps = 0;
        Map<String, double[]> output = new LinkedHashMap<>();
        Map<String, Basis> basis = new LinkedHashMap<>();
        // Lock every correspondence and supporting point used for component placement,
        // as well as pre-existing clamped coordinates.
        Set<String> fixed = new HashSet<>(clampedEntities);
        int[] rounds = new int[componentCount];
        Arrays.fill(rounds, -1);
        Set<Integer> frontier = new TreeSet<>();
        int placed = 0, placedIsolates = 0, direct = 0, maxRound = 0, multi = 0, single = 0, translatedClamps = 0;
        double distanceSum = 0, weightSum = 0;
        if (reference >= 0) {
            for (String id : members.get(reference)) {
                output.put(id, local.positions().get(id));
                if (embeddingClamps.contains(id)) referenceClamps++;
                basis.put(id, new Basis(0, 0, 0, null));
            }
            rounds[reference] = 0;
            frontier.add(reference);
            placed++;
            if (members.get(reference).size() == 1) placedIsolates++;
        }
        // Frontier expansion is simultaneous per round: results do not depend on
        // within-round visitation order. Direct anchors take precedence over chains.
        // Each component is planned once; work is bounded by retained candidate lists.
        for (int round = 1; !frontier.isEmpty(); round++) {
            check(cancelled);
            Set<Integer> pending = new TreeSet<>();
            for (int target : frontier) for (int c : incoming.get(target))
                if (rounds[c] < 0) pending.add(c);
            List<AnchorPlan> plans = new ArrayList<>();
            for (int c : pending) {
                check(cancelled);
                AnchorPlan plan = plan(c, round, members.get(c), rounds, affinity, scaffold.communities(), cancelled);
                if (!plan.links().isEmpty()) plans.add(plan);
            }
            frontier.clear();
            for (AnchorPlan plan : plans) {
                check(cancelled);
                int c = plan.component();
                Center from = new Center(), to = new Center();
                Map<String, Double> targets = new TreeMap<>();
                for (Link link : plan.links()) {
                    fixed.add(link.sourceId());
                    fixed.add(link.targetId());
                    from.add(local.positions().get(link.sourceId()), link.weight());
                    to.add(output.get(link.targetId()), link.weight());
                    targets.merge(link.targetId(), link.weight(), Double::sum);
                }
                String strongest = targets.entrySet().stream().sorted(
                    Map.Entry.<String, Double>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
                    .findFirst().orElseThrow().getKey();
                // A solitary target would otherwise place an isolated entity exactly
                // on top of it. Use actual neighbors in its structural community as
                // low-weight supporting context, never an arbitrary spatial offset.
                if (targets.size() == 1) {
                    single++;
                    List<String> supportNeighbors = affinity.explicitNeighbors(strongest).stream()
                        .filter(output::containsKey)
                        .filter(id -> scaffold.communities().get(id).equals(scaffold.communities().get(strongest)))
                        .toList();
                    if (supportNeighbors.isEmpty()) supportNeighbors = affinity.explicitNeighbors(strongest).stream()
                        .filter(output::containsKey).toList();
                    if (!supportNeighbors.isEmpty()) {
                        double w = SINGLE_TARGET_NEIGHBOR_WEIGHT * targets.get(strongest) / supportNeighbors.size();
                        for (String id : supportNeighbors) {
                            fixed.add(id);
                            to.add(output.get(id), w);
                        }
                    }
                }
                double[] sourceCenter = from.point(), targetCenter = to.point();
                Basis b = new Basis(round, plan.groups(), targets.size(), strongest);
                // Translation is an isometry before the existing boundary cap.
                // No scaling/automatic compensation of the user's manual parameters.
                for (String id : members.get(c)) {
                    check(cancelled);
                    double[] displaced = ContextGraphHyperbolicMath.recenter(local.positions().get(id), sourceCenter);
                    double[] p = ContextGraphHyperbolicMath.add(targetCenter, displaced);
                    double r = Math.sqrt(ContextGraphHyperbolicMath.dot(p, p));
                    if (r > MAX_NORM) {
                        translatedClamps++;
                        clampedEntities.add(id);
                        for (int k = 0; k < 3; k++) p[k] *= MAX_NORM / r;
                    }
                    output.put(id, p);
                    basis.put(id, b);
                }
                for (Link link : plan.links()) {
                    distanceSum += link.weight() * ContextGraphHyperbolicMath.distance(
                        output.get(link.sourceId()), output.get(link.targetId()));
                    weightSum += link.weight();
                }
                rounds[c] = round;
                frontier.add(c);
                placed++;
                maxRound = round;
                if (round == 1) direct++;
                if (plan.groups() > 1) multi++;
                if (members.get(c).size() == 1) placedIsolates++;
            }
        }
        fixed.addAll(clampedEntities);
        var refinement = ContextGraphLeafRefinement.refine(scaffold, affinity, params, output, fixed, cancelled);
        // No dummy coordinates for unresolved entities. Keep the exact source edge
        // identities for topology, disclosure, and switching back to Classic.
        Map<String, double[]> sorted = new LinkedHashMap<>();
        Set<Coordinate> unique = new HashSet<>();
        int coincident = 0, placedClamps = 0;
        for (String id : ids) {
            check(cancelled);
            double[] point = output.get(id);
            if (point == null) continue;
            if (!ContextGraphHyperbolicMath.insideBall(point))
                throw new IllegalStateException("Invalid contextual coordinate: " + id);
            sorted.put(id, point);
            if (clampedEntities.contains(id)) placedClamps++;
            // A near-exact model overlap diagnostic, not a display collision metric.
            if (!unique.add(new Coordinate(Math.round(point[0] * 1e9),
                    Math.round(point[1] * 1e9), Math.round(point[2] * 1e9)))) coincident++;
        }
        var layout = new ContextGraphHyperbolicLayout.LayoutResult(Collections.unmodifiableMap(sorted),
            scaffold.backboneEdges(), scaffold.communities(), scaffold.communityCount(), placedClamps);
        return new Result(layout, basis, ids.size(), componentCount, reference, structural, placed, isolates,
            placedIsolates, direct, maxRound, multi, single, local.radialClampCount(), referenceClamps, translatedClamps,
            coincident, weightSum == 0 ? Double.NaN : distanceSum / weightSum, refinement, System.nanoTime() - started);
    }

    private record Coordinate(long x, long y, long z) { }
    private record Group(int component, int community) implements Comparable<Group> {
        @Override public int compareTo(Group other) {
            int c = Integer.compare(component, other.component);
            return c == 0 ? Integer.compare(community, other.community) : c;
        }
    }
    private record RankedTarget(String id, Group group, double weight) { }

    /** Collective member voting: one member's many candidates cannot dominate the component. */
    private static AnchorPlan plan(int component, int round, List<String> members, int[] rounds,
            ContextGraphAffinityModel affinity, Map<String, Integer> communities, BooleanSupplier cancelled) {
        Map<Group, Double> groupSupport = new TreeMap<>();
        Map<String, List<RankedTarget>> ranked = new LinkedHashMap<>();
        for (String id : members) {
            check(cancelled);
            List<RankedTarget> list = new ArrayList<>();
            Map<Group, Double> memberBest = new TreeMap<>();
            for (var candidate : affinity.crossComponentAnchorCandidates(id)) {
                int c = affinity.componentOf(candidate.targetId());
                if (rounds[c] < 0 || rounds[c] >= round) continue;
                Group group = new Group(c, communities.get(candidate.targetId()));
                double w = candidate.score() * candidate.score();
                list.add(new RankedTarget(candidate.targetId(), group, w));
                memberBest.merge(group, w, Math::max);
            }
            if (list.isEmpty()) continue;
            ranked.put(id, list);
            double total = memberBest.values().stream().mapToDouble(Double::doubleValue).sum();
            double best = memberBest.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
            for (var e : memberBest.entrySet()) groupSupport.merge(e.getKey(), e.getValue() * best / total, Double::sum);
        }
        List<Map.Entry<Group, Double>> groups = groupSupport.entrySet().stream().sorted(
            Map.Entry.<Group, Double>comparingByValue().reversed().thenComparing(Map.Entry::getKey)).toList();
        if (groups.isEmpty()) return new AnchorPlan(component, round, 0, List.of());
        double threshold = groups.get(0).getValue() * COMPETING_GROUP_FRACTION;
        Set<Group> selected = new TreeSet<>();
        for (var entry : groups) {
            if (selected.size() == MAX_TARGET_GROUPS || entry.getValue() < threshold) break;
            selected.add(entry.getKey());
        }
        List<Link> links = new ArrayList<>();
        for (var e : ranked.entrySet()) {
            List<RankedTarget> eligible = e.getValue().stream().filter(t -> selected.contains(t.group())).toList();
            double total = eligible.stream().mapToDouble(RankedTarget::weight).sum();
            double best = eligible.stream().mapToDouble(RankedTarget::weight).max().orElse(0);
            for (RankedTarget t : eligible) links.add(new Link(e.getKey(), t.id(), t.weight() * best / total));
        }
        return new AnchorPlan(component, round, selected.size(), links);
    }

    /** Normalized weighted hyperboloid centroid, mapped back to the Poincare ball. */
    private static final class Center {
        double time, x, y, z;
        void add(double[] p, double weight) {
            double rr = ContextGraphHyperbolicMath.dot(p, p);
            double factor = weight / (1.0 - rr);
            time += (1.0 + rr) * factor;
            x += 2.0 * p[0] * factor; y += 2.0 * p[1] * factor; z += 2.0 * p[2] * factor;
        }
        double[] point() {
            double spatial = Math.hypot(Math.hypot(x, y), z);
            double denominator = time + Math.sqrt(Math.max(0, (time - spatial) * (time + spatial)));
            return ContextGraphHyperbolicMath.validate(new double[]{x / denominator, y / denominator, z / denominator});
        }
    }
    private static void check(BooleanSupplier cancelled) { ContextGraphAffinityModel.checkCancelled(cancelled); }
}
