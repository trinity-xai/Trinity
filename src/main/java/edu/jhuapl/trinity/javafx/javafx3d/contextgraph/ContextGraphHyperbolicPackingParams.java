package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import java.util.List;

/** Geometry-only tuning. None of these parameters changes the detected communities. */
public record ContextGraphHyperbolicPackingParams(
        Placement placement, AngularAllocation allocation, double angularSpreadDegrees,
        double siblingGapDegrees, double massInfluence, RadialProfile radialProfile,
        double radialStep, List<Double> customSteps,
        double classicDistanceScale, double classicAngularScale,
        ContextGraphSourceHierarchyCatalog.Scope sourceScope) {

    /** Preserve the signed geometry construction API. */
    public ContextGraphHyperbolicPackingParams(Placement placement, AngularAllocation allocation,
            double angularSpreadDegrees, double siblingGapDegrees, double massInfluence,
            RadialProfile radialProfile, double radialStep, List<Double> customSteps,
            double classicDistanceScale, double classicAngularScale) {
        this(placement, allocation, angularSpreadDegrees, siblingGapDegrees, massInfluence,
            radialProfile, radialStep, customSteps, classicDistanceScale, classicAngularScale, null);
    }

    public static final double CLASSIC_DISTANCE_LIMIT = 10.0;
    public static final double CLASSIC_ANGULAR_LIMIT = 5.0;
    public static final double CLASSIC_SCALE_INCREMENT = 0.05;

    /** Preserve the original construction API and identity geometry. */
    public ContextGraphHyperbolicPackingParams(Placement placement, AngularAllocation allocation,
            double angularSpreadDegrees, double siblingGapDegrees, double massInfluence,
            RadialProfile radialProfile, double radialStep, List<Double> customSteps) {
        this(placement, allocation, angularSpreadDegrees, siblingGapDegrees, massInfluence,
            radialProfile, radialStep, customSteps, 1.0, 1.0);
    }

    public enum Placement {
        SEMANTIC_HIERARCHY("Multilevel semantic hierarchy"),
        RELATIONSHIP_AWARE("Relationship-aware communities"),
        SPECTRAL("Spectral community embedding"),
        GRAPH_DISTANCE_RADIAL("Graph-distance radial communities"),
        STRUCTURAL_BACKBONE("Classic Poincare (4B-A default)"),
        CONTEXT_AWARE("Context-Aware Poincare"),
        SOURCE_HIERARCHY("Source-Derived Hierarchical Poincare");
        private final String label;
        Placement(String label) { this.label = label; }
        public boolean usesSignedGeometry() {
            return this == STRUCTURAL_BACKBONE || this == CONTEXT_AWARE || this == SOURCE_HIERARCHY;
        }
        @Override public String toString() { return label; }
    }

    public enum AngularAllocation {
        WEIGHTED("Population-weighted spherical sectors"),
        EQUAL("Equal spherical sectors");
        private final String label;
        AngularAllocation(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    public enum RadialProfile {
        AUTO("Auto (coarse-to-fine adaptive)"),
        UNIFORM("Uniform hyperbolic steps"),
        DEPTH_ADAPTIVE("Depth-adaptive steps"),
        CUSTOM("Custom per-layer steps");
        private final String label;
        RadialProfile(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    public ContextGraphHyperbolicPackingParams {
        if (placement == null || allocation == null || radialProfile == null)
            throw new IllegalArgumentException("Packing modes are required");
        if (placement == Placement.SOURCE_HIERARCHY && sourceScope == null)
            throw new IllegalArgumentException("Select an available source hierarchy scope");
        if (placement != Placement.SOURCE_HIERARCHY) sourceScope = null;
        if (!Double.isFinite(angularSpreadDegrees) || angularSpreadDegrees < 20.0
                || angularSpreadDegrees > 150.0)
            throw new IllegalArgumentException("Angular spread must be in [20, 150] degrees");
        if (!Double.isFinite(siblingGapDegrees) || siblingGapDegrees < 0.0
                || siblingGapDegrees > 25.0)
            throw new IllegalArgumentException("Sibling gap must be in [0, 25] degrees");
        if (!Double.isFinite(massInfluence) || massInfluence < 0.0 || massInfluence > 1.0)
            throw new IllegalArgumentException("Mass influence must be in [0, 1]");
        if (!Double.isFinite(radialStep) || radialStep < 0.15 || radialStep > 2.0)
            throw new IllegalArgumentException("Radial step must be in [0.15, 2.0]");
        validateClassicScale(classicDistanceScale, CLASSIC_DISTANCE_LIMIT, "Classic distance scale");
        validateClassicScale(classicAngularScale, CLASSIC_ANGULAR_LIMIT, "Classic angular scale");
        // Canonicalize signed zero so it does not create duplicate cache entries.
        if (classicDistanceScale == 0.0) classicDistanceScale = 0.0;
        if (classicAngularScale == 0.0) classicAngularScale = 0.0;
        customSteps = List.copyOf(customSteps == null ? List.of() : customSteps);
        for (Double value : customSteps) {
            if (value == null || !Double.isFinite(value) || value < 0.05 || value > 4.0)
                throw new IllegalArgumentException("Custom hyperbolic steps must be in [0.05, 4.0]");
        }
        if (radialProfile == RadialProfile.CUSTOM && customSteps.isEmpty())
            throw new IllegalArgumentException("Custom radial profile requires one or more steps");
    }

    private static void validateClassicScale(double value, double limit, String name) {
        if (!Double.isFinite(value) || Math.abs(value) > limit)
            throw new IllegalArgumentException(name + " must be in [-" + limit + ", " + limit + "]");
    }

    /** Cache geometry by the parameters consumed by its placement only. */
    ContextGraphHyperbolicPackingParams geometryKey() {
        if (placement.usesSignedGeometry()) {
            ContextGraphHyperbolicPackingParams d = defaults();
            return new ContextGraphHyperbolicPackingParams(placement, d.allocation(),
                d.angularSpreadDegrees(), d.siblingGapDegrees(), d.massInfluence(),
                d.radialProfile(), d.radialStep(), d.customSteps(), classicDistanceScale, classicAngularScale, sourceScope);
        }
        return new ContextGraphHyperbolicPackingParams(placement, allocation, angularSpreadDegrees,
            siblingGapDegrees, massInfluence, radialProfile, radialStep, customSteps);
    }

    public static ContextGraphHyperbolicPackingParams defaults() {
        return new ContextGraphHyperbolicPackingParams(Placement.STRUCTURAL_BACKBONE,
            AngularAllocation.WEIGHTED, 110.0, 5.0, 0.75,
            RadialProfile.AUTO, 0.85, List.of());
    }

    /** Depth zero is the coarsest community shell; the last shell contains entities. */
    public double stepAt(int depth, int layers) {
        if (radialProfile == RadialProfile.CUSTOM)
            return customSteps.get(Math.min(depth, customSteps.size() - 1));
        double fraction = (double) depth / Math.max(1, layers - 1);
        return switch (radialProfile) {
            case AUTO -> radialStep * (1.20 - 0.35 * fraction);
            case DEPTH_ADAPTIVE -> radialStep / (1.0 + 0.75 * fraction);
            case UNIFORM -> radialStep;
            case CUSTOM -> throw new IllegalStateException("Handled above");
        };
    }
}
