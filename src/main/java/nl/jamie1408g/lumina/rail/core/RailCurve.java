package nl.jamie1408g.lumina.rail.core;

/**
 * The shape of one rail between two nodes, like the rails of the MTR mod: it leaves node A along A's
 * direction and arrives at node B along B's direction, so curves of any angle (and S-bends) come out
 * smooth. Seen from above it is a cubic Bezier curve; the height changes evenly along the rail.
 *
 * Distances along the rail are real 3D distances in blocks, 0 at A and {@link #length()} at B.
 */
public final class RailCurve {

    private static final int MIN_SAMPLES = 8;

    private final Vec3 a;
    private final Vec3 b;
    /** Horizontal unit directions: leaving A towards B, and travelling through B (A to B). */
    private final Vec3 dirA;
    private final Vec3 dirB;
    private final double p1x, p1z, p2x, p2z;
    private final double horizontal;
    private final double length;
    private final double[] sampleT;
    private final double[] sampleH;
    private final boolean straight;

    public RailCurve(Vec3 a, double yawA, Vec3 b, double yawB) {
        this.a = a;
        this.b = b;
        Vec3 chord = new Vec3(b.x() - a.x(), 0, b.z() - a.z());
        double chordLength = chord.length();
        Vec3 axisA = Vec3.ofYaw(yawA);
        Vec3 axisB = Vec3.ofYaw(yawB);
        this.dirA = axisA.dot(chord) >= 0 ? axisA : axisA.mul(-1);
        this.dirB = axisB.dot(chord) >= 0 ? axisB : axisB.mul(-1);

        Vec3 c = chordLength < 1e-9 ? dirA : chord.mul(1 / chordLength);
        this.straight = dirA.dot(c) > 0.99996 && dirB.dot(c) > 0.99996; // within ~0.5 degrees

        // Handle length so a turn of angle t comes out close to a circular arc (1/3 for no turn).
        double turn = Math.acos(Math.max(-1, Math.min(1, dirA.dot(dirB))));
        double k = turn < 1e-3 ? 1.0 / 3.0 : (4.0 / 3.0) * Math.tan(turn / 4) / (2 * Math.sin(turn / 2));
        double h = chordLength * k;
        p1x = a.x() + dirA.x() * h;
        p1z = a.z() + dirA.z() * h;
        p2x = b.x() - dirB.x() * h;
        p2z = b.z() - dirB.z() * h;

        int n = Math.max(MIN_SAMPLES, (int) Math.ceil(chordLength * (straight ? 0.25 : 2)));
        sampleT = new double[n + 1];
        sampleH = new double[n + 1];
        double px = a.x(), pz = a.z(), total = 0;
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            double x = bx(t), z = bz(t);
            if (i > 0) {
                total += Math.hypot(x - px, z - pz);
            }
            sampleT[i] = t;
            sampleH[i] = total;
            px = x;
            pz = z;
        }
        this.horizontal = total;
        double dy = b.y() - a.y();
        this.length = Math.sqrt(total * total + dy * dy);
    }

    private double bx(double t) {
        double u = 1 - t;
        return u * u * u * a.x() + 3 * u * u * t * p1x + 3 * u * t * t * p2x + t * t * t * b.x();
    }

    private double bz(double t) {
        double u = 1 - t;
        return u * u * u * a.z() + 3 * u * u * t * p1z + 3 * u * t * t * p2z + t * t * t * b.z();
    }

    private double dbx(double t) {
        double u = 1 - t;
        return 3 * u * u * (p1x - a.x()) + 6 * u * t * (p2x - p1x) + 3 * t * t * (b.x() - p2x);
    }

    private double dbz(double t) {
        double u = 1 - t;
        return 3 * u * u * (p1z - a.z()) + 6 * u * t * (p2z - p1z) + 3 * t * t * (b.z() - p2z);
    }

    /** Bezier parameter for a horizontal distance from A. */
    private double paramAt(double h) {
        if (h <= 0) {
            return 0;
        }
        if (h >= horizontal) {
            return 1;
        }
        int lo = 0, hi = sampleH.length - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (sampleH[mid] <= h) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double span = sampleH[hi] - sampleH[lo];
        double f = span < 1e-12 ? 0 : (h - sampleH[lo]) / span;
        return sampleT[lo] + (sampleT[hi] - sampleT[lo]) * f;
    }

    public double length() {
        return length;
    }

    public boolean isStraight() {
        return straight;
    }

    public Vec3 start() {
        return a;
    }

    public Vec3 end() {
        return b;
    }

    /** Horizontal direction leaving A towards B. */
    public Vec3 directionAtA() {
        return dirA;
    }

    /** Horizontal direction of travel through B (coming from A). */
    public Vec3 directionAtB() {
        return dirB;
    }

    /** The point at a distance from A, clamped to the rail. */
    public Vec3 pointAt(double d) {
        double f = length < 1e-9 ? 0 : Math.max(0, Math.min(1, d / length));
        if (straight) {
            return a.lerp(b, f);
        }
        double t = paramAt(f * horizontal);
        return new Vec3(bx(t), a.y() + (b.y() - a.y()) * f, bz(t));
    }

    /** Unit direction of travel (A to B) at a distance from A, including the slope. */
    public Vec3 tangentAt(double d) {
        double dy = horizontal < 1e-9 ? 0 : (b.y() - a.y()) / horizontal;
        double hx, hz;
        if (straight) {
            hx = dirA.x();
            hz = dirA.z();
        } else {
            double f = length < 1e-9 ? 0 : Math.max(0, Math.min(1, d / length));
            double t = paramAt(f * horizontal);
            hx = dbx(t);
            hz = dbz(t);
            double l = Math.hypot(hx, hz);
            if (l < 1e-9) {
                hx = dirA.x();
                hz = dirA.z();
            } else {
                hx /= l;
                hz /= l;
            }
        }
        return new Vec3(hx, dy, hz).normalize();
    }

    /** Tightest radius on this rail in blocks (Double.MAX_VALUE for a straight rail), sampled. */
    public double minimumRadius() {
        if (straight) {
            return Double.MAX_VALUE;
        }
        double min = Double.MAX_VALUE;
        int n = 24;
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            double u = 1 - t;
            double dx = dbx(t), dz = dbz(t);
            double ddx = 6 * u * (p2x - 2 * p1x + a.x()) + 6 * t * (b.x() - 2 * p2x + p1x);
            double ddz = 6 * u * (p2z - 2 * p1z + a.z()) + 6 * t * (b.z() - 2 * p2z + p1z);
            double cross = Math.abs(dx * ddz - dz * ddx);
            double speed = Math.hypot(dx, dz);
            if (cross > 1e-9) {
                min = Math.min(min, speed * speed * speed / cross);
            }
        }
        return min;
    }
}
