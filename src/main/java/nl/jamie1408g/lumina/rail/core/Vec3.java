package nl.jamie1408g.lumina.rail.core;

/** A point or direction in the world. Plain Java so the railway can be tested without a server. */
public record Vec3(double x, double y, double z) {

    public static final Vec3 ZERO = new Vec3(0, 0, 0);

    public Vec3 add(Vec3 o) {
        return new Vec3(x + o.x, y + o.y, z + o.z);
    }

    public Vec3 sub(Vec3 o) {
        return new Vec3(x - o.x, y - o.y, z - o.z);
    }

    public Vec3 mul(double f) {
        return new Vec3(x * f, y * f, z * f);
    }

    public double dot(Vec3 o) {
        return x * o.x + y * o.y + z * o.z;
    }

    public double length() {
        return Math.sqrt(x * x + y * y + z * z);
    }

    public double horizontalLength() {
        return Math.sqrt(x * x + z * z);
    }

    public double distance(Vec3 o) {
        return sub(o).length();
    }

    public Vec3 normalize() {
        double l = length();
        return l < 1e-12 ? ZERO : mul(1 / l);
    }

    public Vec3 lerp(Vec3 o, double t) {
        return new Vec3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t);
    }

    /** Minecraft yaw of this direction (0 = south/+z, 90 = west/-x). */
    public double yaw() {
        return Math.toDegrees(Math.atan2(-x, z));
    }

    /** Minecraft pitch of this direction (negative = up). */
    public double pitch() {
        return -Math.toDegrees(Math.atan2(y, horizontalLength()));
    }

    /** Horizontal unit direction for a Minecraft yaw. */
    public static Vec3 ofYaw(double yaw) {
        double r = Math.toRadians(yaw);
        return new Vec3(-Math.sin(r), 0, Math.cos(r));
    }

    /** The horizontal direction 90 degrees to the right of this one (as seen from above, facing it). */
    public Vec3 cross(Vec3 o) {
        return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
    }

    public Vec3 right() {
        return new Vec3(-z, 0, x).normalize();
    }
}
