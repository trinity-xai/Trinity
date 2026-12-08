package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/**
 * Refine only non-root, singly connected leaves of an already positioned graph.
 * A proposed move rotates around the actual sole neighbor in its local Poincare
 * chart. No new edge, distance rescaling, arbitrary offset, or coordinate fallback.
 * Component anchors and their supporting points are fixed by the caller.
 */
final class ContextGraphLeafRefinement {
    private static final double MAX_NORM = 0.985;
    private static final double EPS = 1e-10;
    private static final double MIN_GAIN = 0.01; // weighted mean hyperbolic distance units
    // Small normalized chart-space exclusion neighborhood. At the default 600
    // display radius and radius-1 nodes this is one node diameter, before any warp.
    private static final double CLOSE = 1.0 / 300.0;
    private static final int MAX_DIRECTIONS = 4;

    private ContextGraphLeafRefinement() { }

    record Move(String neighbor, String strongestTarget, int targetCount, double angleDegrees) { }
    record Result(Map<String, Move> moves, int eligible, int supported, int pairs,
                  double before, double after, long elapsedNanos) {
        Result { moves = Map.copyOf(moves); }
        String summary() {
            return String.format(Locale.ROOT,
                "Contextual leaf refinement: moved=%d/%d eligible (supported=%d); affinity pairs=%d; weighted mean distance=%.5f -> %.5f; %.1f ms",
                moves.size(), eligible, supported, pairs, before, after, elapsedNanos / 1_000_000.0);
        }
    }
    private record Pair(String a, String b) implements Comparable<Pair> {
        static Pair of(String a, String b) { return a.compareTo(b) < 0 ? new Pair(a, b) : new Pair(b, a); }
        @Override public int compareTo(Pair o) { int c = a.compareTo(o.a); return c == 0 ? b.compareTo(o.b) : c; }
    }
    private record Target(String id, double weight) { }
    private record Metric(double weight, double distance) { }

    static Result refine(ContextGraphClassicScaffold scaffold, ContextGraphAffinityModel affinity,
                         ContextGraphHyperbolicPackingParams params, Map<String, double[]> positions,
                         Set<String> fixed, BooleanSupplier cancelled) {
        long start = System.nanoTime();
        Map<String, String> eligible = new LinkedHashMap<>();
        for (int i = 0;i<scaffold.entityIds().size();i++) {
            check(cancelled);
            String id = scaffold.entityIds().get(i);
            if (!positions.containsKey(id) || fixed.contains(id) || scaffold.parent(i)<0
                    || !scaffold.children(i).isEmpty() || affinity.explicitNeighbors(id).size() != 1) continue;
            String neighbor = affinity.explicitNeighbors(id).get(0);
            if (positions.containsKey(neighbor) && affinity.explicitNeighbors(neighbor).size()>1)
                eligible.put(id, neighbor);
        }
        // A symmetric objective over retained, evidence-supported, within-component
        // affinities involving eligible leaves. Count each pair once, and include
        // incoming terms when evaluating a move so later moves cannot undo the
        // objective gain. Pure two-hop structural similarity is not new context.
        Map<Pair, Double> pairs = new TreeMap<>();
        for (String id : eligible.keySet()) {
            check(cancelled);
            for (var c : affinity.anchorCandidates(id)) {
                if (!positions.containsKey(c.targetId()) || affinity.componentOf(id) != affinity.componentOf(c.targetId())) continue;
                boolean specificBlock = c.strongestSource() != null
                    && c.strongestSource().kind() == ContextGraphAffinityModel.SourceKind.BLOCK
                    && c.strongestSource().groupEntityCount() <= 8;
                boolean contextual = specificBlock || (c.sharedPassages()>0 && c.lexicalSimilarity() >= 0.10)
                    || (c.sharedWindows()>0 && c.lexicalSimilarity() >= 0.25)
                    || (c.sharedTerms() >= 2 && c.lexicalSimilarity() >= 0.35);
                if (contextual) pairs.merge(Pair.of(id, c.targetId()), c.score()*c.score(), Math::max);
            }
        }
        Map<String, List<Target>> targets = new HashMap<>();
        for (var e : pairs.entrySet()) {
            check(cancelled);
            Pair p = e.getKey();
            targets.computeIfAbsent(p.a(), k->new ArrayList<>()).add(new Target(p.b(), e.getValue()));
            targets.computeIfAbsent(p.b(), k->new ArrayList<>()).add(new Target(p.a(), e.getValue()));
        }
        Metric before = measure(pairs, positions, cancelled);
        Map<String, Move> moves = new LinkedHashMap<>();
        int supported = (int)eligible.keySet().stream().filter(targets::containsKey).count();
        double maxAngle = Math.min(Math.PI/3, Math.abs(params.classicAngularScale())*Math.PI/6);
        if (params.classicDistanceScale() != 0 && maxAngle>EPS && !pairs.isEmpty()) {
            // Fixed reference charts only; this does not depend on, or change,
            // the current display exponent. Keep geometry cache independent of it.
            SpatialIndex modelIndex = new SpatialIndex(positions, 1.0, cancelled);
            SpatialIndex inwardIndex = new SpatialIndex(positions, 2.0, cancelled);
            // Single deterministic coordinate-descent sweep. Neighbors with two
            // or more explicit neighbors never move. No iterative global repack.
            for (var entry : eligible.entrySet()) {
                check(cancelled);
                String id = entry.getKey(), neighbor = entry.getValue();
                List<Target> support = targets.get(id);
                if (support == null) continue;
                double[] original = positions.get(id), anchor = positions.get(neighbor);
                double[] local = ContextGraphHyperbolicMath.recenter(original, anchor);
                double radius = norm(local);
                if (radius<EPS || radius >= 1.0-1e-7) continue;
                double[] direction = scaled(local, 1/radius);
                double originalEdge = ContextGraphHyperbolicMath.distance(original, anchor);
                double[] mean = new double[3];
                double total = 0;
                List<Target> ranked = support.stream().sorted(Comparator.comparingDouble(Target::weight).reversed()
                    .thenComparing(Target::id)).toList();
                List<double[]> directions = new ArrayList<>();
                for (Target t : ranked) {
                    double[] v = ContextGraphHyperbolicMath.recenter(positions.get(t.id()), anchor);
                    double r = norm(v); total+=t.weight();
                    if (r <= EPS) continue;
                    double[] unit = scaled(v, 1/r);
                    for (int k = 0;k<3;k++) mean[k]+=t.weight()*unit[k];
                    if (directions.size()<MAX_DIRECTIONS) directions.add(unit);
                }
                double m = norm(mean);
                if (m>EPS) directions.add(0, scaled(mean, 1/m));
                double bestCost = cost(original, support, positions)/total-MIN_GAIN;
                double[] best = null;
                double bestAngle = 0;
                Crowding originalCrowding = modelIndex.crowding(id, original);
                Crowding originalInwardCrowding = inwardIndex.crowding(id, original);
                double relativeRadius = norm(original)-norm(anchor);
                for (double[] desired : directions) {
                    double cosine = Math.max(-1, Math.min(1, ContextGraphHyperbolicMath.dot(direction, desired)));
                    double theta = Math.acos(cosine);
                    double[] perpendicular = {desired[0]-cosine*direction[0], desired[1]-cosine*direction[1], desired[2]-cosine*direction[2]};
                    double norm = norm(perpendicular);
                    if (norm<EPS || theta<EPS) continue; // no arbitrary antipodal axis
                    perpendicular = scaled(perpendicular, 1/norm);
                    for (double fraction : new double[]{1.0, 0.5, 0.25}) {
                        double angle = Math.min(theta, maxAngle)*fraction;
                        double[] rotated = new double[3];
                        for (int k = 0;k<3;k++) rotated[k] = radius*(Math.cos(angle)*direction[k]+Math.sin(angle)*perpendicular[k]);
                        double[] p = ContextGraphHyperbolicMath.add(anchor, rotated);
                        // Reject, don't clamp or rescale. Preserve the existing
                        // inward/outward relation to the sole structural neighbor.
                        double radial = norm(p);
                        if (radial>MAX_NORM+EPS || (relativeRadius>EPS && radial<norm(anchor)-EPS)
                            || (relativeRadius< -EPS && radial>norm(anchor)+EPS)) continue;
                        if (Math.abs(ContextGraphHyperbolicMath.distance(p, anchor)-originalEdge)>1e-8*Math.max(1, originalEdge)) continue;
                        double score = cost(p, support, positions)/total;
                        if (score >= bestCost) continue;
                        if (!modelIndex.crowding(id, p).noWorseThan(originalCrowding)
                            || !inwardIndex.crowding(id, p).noWorseThan(originalInwardCrowding)) continue;
                        bestCost = score; best = p; bestAngle = angle;
                    }
                }
                if (best != null) {
                    modelIndex.move(id, original, best);
                    inwardIndex.move(id, original, best);
                    positions.put(id, best);
                    moves.put(id, new Move(neighbor, ranked.get(0).id(), support.size(), Math.toDegrees(bestAngle)));
                }
            }
        }
        Metric after = measure(pairs, positions, cancelled);
        return new Result(moves, eligible.size(), supported, pairs.size(), mean(before), mean(after), System.nanoTime()-start);
    }

    private static double mean(Metric m) { return m.weight() == 0 ? Double.NaN : m.distance()/m.weight(); }
    private static Metric measure(Map<Pair, Double> pairs, Map<String, double[]> positions, BooleanSupplier cancelled) {
        double weight = 0, distance = 0;
        for (var e : pairs.entrySet()) {
            check(cancelled);
            weight+=e.getValue();
            distance+=e.getValue()*ContextGraphHyperbolicMath.distance(positions.get(e.getKey().a()), positions.get(e.getKey().b()));
        }
        return new Metric(weight, distance);
    }
    private static double cost(double[] p, List<Target> targets, Map<String, double[]> positions) {
        double sum = 0;
        for (Target t : targets) sum+=t.weight()*ContextGraphHyperbolicMath.distance(p, positions.get(t.id()));
        return sum;
    }
    private static double norm(double[] p) { return Math.sqrt(ContextGraphHyperbolicMath.dot(p, p)); }
    private static double[] scaled(double[] p, double s) { return new double[]{p[0]*s, p[1]*s, p[2]*s}; }
    private static void check(BooleanSupplier cancelled) { ContextGraphAffinityModel.checkCancelled(cancelled); }

    private record Cell(int x, int y, int z) {
        static Cell of(double[] p) { return new Cell((int)Math.floor(p[0]/CLOSE), (int)Math.floor(p[1]/CLOSE), (int)Math.floor(p[2]/CLOSE)); }
    }
    private record Crowding(int count, double penetration) {
        boolean noWorseThan(Crowding previous) {
            return count <= previous.count && penetration <= previous.penetration+EPS;
        }
    }
    /** Fixed reference-chart check at origin focus, not a general camera/mesh collision guarantee. */
    private static final class SpatialIndex {
        private final Map<Cell, Set<String>> cells = new HashMap<>();
        private final Map<String, double[]> chartPositions = new HashMap<>();
        private final double exponent;
        private final BooleanSupplier cancelled;
        SpatialIndex(Map<String, double[]> positions, double exponent, BooleanSupplier cancelled) {
            this.exponent = exponent;
            this.cancelled = cancelled;
            for (var e : positions.entrySet()) { check(cancelled); insert(e.getKey(), chart(e.getValue())); }
        }
        private double[] chart(double[] p) { return ContextGraphRadialDisplay.warp(p, exponent); }
        void insert(String id, double[] p) {
            chartPositions.put(id, p);
            cells.computeIfAbsent(Cell.of(p), k->new HashSet<>()).add(id);
        }
        void move(String id, double[] old, double[] next) {
            Cell c = Cell.of(chart(old));
            Set<String> list = cells.get(c); list.remove(id); if (list.isEmpty()) cells.remove(c);
            insert(id, chart(next));
        }
        Crowding crowding(String id, double[] p) {
            p = chart(p);
            Cell c = Cell.of(p); int count = 0; double penetration = 0;
            for (int x = -1;x <= 1;x++) for (int y = -1;y <= 1;y++) for (int z = -1;z <= 1;z++) {
                var bucket = cells.get(new Cell(c.x()+x, c.y()+y, c.z()+z));
                if (bucket == null) continue;
                check(cancelled);
                for (String other : bucket) {
                    if (id.equals(other)) continue;
                    double[] q = chartPositions.get(other);
                    double d = Math.hypot(Math.hypot(p[0]-q[0], p[1]-q[1]), p[2]-q[2]);
                    if (d<CLOSE) { count++; penetration+=CLOSE-d; }
                }
            }
            return new Crowding(count, penetration);
        }
    }
}
