package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

/** Display-only radial power mapping after Mobius recentering. Not a hyperbolic isometry. */
public final class ContextGraphRadialDisplay {
    public static final double MIN_EXPONENT = 0.01;
    public static final double MAX_EXPONENT = 10.0;
    public static final double INCREMENT = 0.05;
    public static final double IDENTITY = 1.0;

    private ContextGraphRadialDisplay() { }

    public static double validateExponent(double exponent) {
        if (!Double.isFinite(exponent) || exponent < MIN_EXPONENT || exponent > MAX_EXPONENT)
            throw new IllegalArgumentException("Radial distribution must be in [0.01, 10.0]");
        return exponent;
    }

    /** Includes radius 1 for scene reference geometry; graph points remain inside the ball. */
    public static double radius(double fraction, double exponent) {
        validateExponent(exponent);
        if (!Double.isFinite(fraction) || fraction < 0.0 || fraction > 1.0)
            throw new IllegalArgumentException("Display radius fraction must be in [0, 1]");
        return exponent == IDENTITY ? fraction : Math.pow(fraction, exponent);
    }

    static double norm(double[] point) {
        return Math.hypot(Math.hypot(point[0], point[1]), point[2]);
    }

    /** Preserve the old recentering exactly at identity; pin an exact focus for nonidentity warps. */
    static double[] recenter(double[] point, double[] focus, double exponent) {
        if (exponent != IDENTITY && point[0] == focus[0]
            && point[1] == focus[1] && point[2] == focus[2]) {
            // A tiny floating-point Mobius residual could otherwise become large at gamma = 0.01.
            return new double[3];
        }
        return ContextGraphHyperbolicMath.recenter(point, focus);
    }

    /** Input is a centered coordinate. Does not mutate the input or the source embedding. */
    static double[] warp(double[] centered, double exponent) {
        validateExponent(exponent);
        if (exponent == IDENTITY) return centered;
        double r = norm(centered);
        if (r == 0.0) return centered;
        double mapped = radius(r, exponent);
        // Normalize first to avoid overflow in mapped / r for extremely small radii.
        return new double[]{(centered[0] / r) * mapped,
            (centered[1] / r) * mapped, (centered[2] / r) * mapped};
    }

    /** Match V1A radial diagnostic bins, but measured around the current focus. */
    static int radialBin(double r) {
        return r < 0.25 ? 0 : r < 0.50 ? 1 : r < 0.75 ? 2 : r < 0.90 ? 3 : 4;
    }
}
