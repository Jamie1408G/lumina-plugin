package nl.jamie1408g.lumina.rail.core;

/** A rotation (unit quaternion), for turning models with the train. */
public record Quat(double x, double y, double z, double w) {

    public static final Quat IDENTITY = new Quat(0, 0, 0, 1);

    /**
     * The rotation entities use for a yaw, pitch and roll in degrees: about Y by -yaw, then X by
     * pitch, then Z by roll. Yaw 0 keeps +z pointing south; positive pitch tips the front down.
     */
    public static Quat euler(double yaw, double pitch, double roll) {
        if (yaw == 0 && pitch == 0 && roll == 0) {
            return IDENTITY;
        }
        double hy = Math.toRadians(-yaw) / 2, hx = Math.toRadians(pitch) / 2, hz = Math.toRadians(roll) / 2;
        Quat qy = new Quat(0, Math.sin(hy), 0, Math.cos(hy));
        Quat qx = new Quat(Math.sin(hx), 0, 0, Math.cos(hx));
        Quat qz = new Quat(0, 0, Math.sin(hz), Math.cos(hz));
        return qy.mul(qx).mul(qz);
    }

    /** This rotation after {@code o} (o is applied first). */
    public Quat mul(Quat o) {
        return new Quat(
                w * o.x + x * o.w + y * o.z - z * o.y,
                w * o.y - x * o.z + y * o.w + z * o.x,
                w * o.z + x * o.y - y * o.x + z * o.w,
                w * o.w - x * o.x - y * o.y - z * o.z);
    }

    public Vec3 rotate(Vec3 v) {
        // v' = q v q*
        double ix = w * v.x() + y * v.z() - z * v.y();
        double iy = w * v.y() + z * v.x() - x * v.z();
        double iz = w * v.z() + x * v.y() - y * v.x();
        double iw = -x * v.x() - y * v.y() - z * v.z();
        return new Vec3(
                ix * w + iw * -x + iy * -z - iz * -y,
                iy * w + iw * -y + iz * -x - ix * -z,
                iz * w + iw * -z + ix * -y - iy * -x);
    }

    public boolean near(Quat o, double eps) {
        // q and -q are the same rotation
        double d = Math.abs(x * o.x + y * o.y + z * o.z + w * o.w);
        return d > 1 - eps;
    }
}
