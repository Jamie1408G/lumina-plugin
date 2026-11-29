package nl.jamie1408g.lumina.build;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The geometry of Advanced Building: which blocks a shape covers, how the next point of a shape follows
 * where the player looks, and the array / mirror / radial transformers. Plain Java (no Bukkit), so
 * it can be tested on its own.
 */
public final class Shapes {

    private Shapes() {
    }

    /** A block position. */
    public record Pos(int x, int y, int z) {
        public Pos add(int dx, int dy, int dz) {
            return new Pos(x + dx, y + dy, z + dz);
        }

        int get(Axis a) {
            return a == Axis.X ? x : a == Axis.Y ? y : z;
        }

        Pos with(Axis a, int v) {
            return a == Axis.X ? new Pos(v, y, z) : a == Axis.Y ? new Pos(x, v, z) : new Pos(x, y, v);
        }

        double distance(Pos o) {
            return Math.sqrt(sq(x - o.x) + sq(y - o.y) + sq(z - o.z));
        }
    }

    public enum Axis { X, Y, Z }

    /** How a shape is filled. Skeleton: only the edges (cube) or rims. */
    public enum Fill { FILLED, HOLLOW, SKELETON }

    /** Where the player looks from and to (direction of length 1). */
    public record Ray(double ox, double oy, double oz, double dx, double dy, double dz) {
        double o(Axis a) {
            return a == Axis.X ? ox : a == Axis.Y ? oy : oz;
        }

        double d(Axis a) {
            return a == Axis.X ? dx : a == Axis.Y ? dy : dz;
        }
    }

    private static double sq(double v) {
        return v * v;
    }

    // ------------------------------------------------------------------ picking the next point

    /**
     * The block on the line through {@code p} along {@code axis} that comes closest to where the
     * player looks, or null (looking away from it). {@code gap}: how close the look ray came.
     */
    static Pos onAxis(Ray r, Pos p, Axis axis, double reach, double[] gap) {
        double ax = p.x + 0.5, ay = p.y + 0.5, az = p.z + 0.5;
        double ux = axis == Axis.X ? 1 : 0, uy = axis == Axis.Y ? 1 : 0, uz = axis == Axis.Z ? 1 : 0;
        double wx = ax - r.ox, wy = ay - r.oy, wz = az - r.oz;
        double b = ux * r.dx + uy * r.dy + uz * r.dz;
        double d = ux * wx + uy * wy + uz * wz;
        double e = r.dx * wx + r.dy * wy + r.dz * wz;
        double denom = 1 - b * b;
        if (denom < 1e-6) {
            return null; // looking along the line
        }
        double s = (b * e - d) / denom;
        double t = (e - b * d) / denom;
        if (t < 0) {
            return null;
        }
        s = Math.max(-reach, Math.min(reach, s));
        if (gap != null) {
            gap[0] = Math.sqrt(sq(ax + s * ux - (r.ox + t * r.dx)) + sq(ay + s * uy - (r.oy + t * r.dy))
                    + sq(az + s * uz - (r.oz + t * r.dz)));
        }
        return p.with(axis, p.get(axis) + (int) Math.round(s));
    }

    /** Where the look ray goes through the plane through {@code p} square to {@code normal}, or null. */
    static Pos onPlane(Ray r, Pos p, Axis normal, double reach) {
        double c = p.get(normal) + 0.5;
        double dn = r.d(normal);
        if (Math.abs(dn) < 1e-6) {
            return null;
        }
        double t = (c - r.o(normal)) / dn;
        if (t < 0) {
            return null;
        }
        double hx = r.ox + t * r.dx, hy = r.oy + t * r.dy, hz = r.oz + t * r.dz;
        Pos hit = new Pos((int) Math.floor(hx), (int) Math.floor(hy), (int) Math.floor(hz)).with(normal, p.get(normal));
        double dist = hit.distance(p);
        if (dist > reach) {
            double k = reach / dist;
            hit = new Pos(p.x + (int) Math.round((hit.x - p.x) * k), p.y + (int) Math.round((hit.y - p.y) * k),
                    p.z + (int) Math.round((hit.z - p.z) * k));
        }
        return hit;
    }

    /** The plane the player looks at most squarely (for circles and cylinders on any plane). */
    public static Axis facingPlane(Ray r) {
        double ax = Math.abs(r.dx), ay = Math.abs(r.dy), az = Math.abs(r.dz);
        // flat (on the y plane) unless you look almost straight ahead
        return ay >= 0.25 ? Axis.Y : ax >= az ? Axis.X : Axis.Z;
    }

    /** The best line along x, y or z through {@code p} for where the player looks. */
    static Pos lineTarget(Ray r, Pos p, Axis only, double reach) {
        Pos best = null;
        double bestGap = Double.MAX_VALUE;
        for (Axis a : Axis.values()) {
            if (only != null && a != only) {
                continue;
            }
            double[] gap = new double[1];
            Pos q = onAxis(r, p, a, reach, gap);
            if (q != null && gap[0] < bestGap) {
                best = q;
                bestGap = gap[0];
            }
        }
        return best;
    }

    /** A wall goes along x or z: the vertical plane the player looks at most squarely. */
    static Pos wallTarget(Ray r, Pos p, double reach) {
        Axis normal = Math.abs(r.dx) >= Math.abs(r.dz) ? Axis.X : Axis.Z;
        Pos q = onPlane(r, p, normal, reach);
        return q != null ? q : onPlane(r, p, normal == Axis.X ? Axis.Z : Axis.X, reach);
    }

    /**
     * The next point of a shape (index {@code n} = how many points there are already) for where the
     * player looks. {@code free}: the block the player points at (for diagonal shapes), may be null.
     */
    public static Pos nextPoint(BuildMode mode, List<Pos> pts, int n, Ray r, Pos free, boolean fromCenter,
                                Axis plane, double reach) {
        Pos last = pts.get(n - 1);
        return switch (mode) {
            case LINE -> lineTarget(r, last, null, reach);
            case WALL -> wallTarget(r, last, reach);
            case FLOOR, PYRAMID -> n == 1 ? onPlane(r, last, Axis.Y, reach) : lineTarget(r, last, Axis.Y, reach);
            case CUBE -> n == 1 ? onPlane(r, last, Axis.Y, reach) : lineTarget(r, last, Axis.Y, reach);
            case DIAGONAL_LINE, SLOPE_FLOOR -> free;
            case DIAGONAL_WALL -> n == 1 ? onPlane(r, last, Axis.Y, reach) : lineTarget(r, last, Axis.Y, reach);
            case CIRCLE -> onPlane(r, last, plane, reach);
            case CYLINDER, CONE -> n == 1 ? onPlane(r, last, plane, reach) : lineTarget(r, last, plane, reach);
            case SPHERE -> fromCenter ? onPlane(r, last, Axis.Y, reach) : free;
            default -> null;
        };
    }

    // ------------------------------------------------------------------ shapes

    /**
     * The blocks of a shape. Points that aren't picked yet take the last one (so the preview shows
     * what is there so far). Null when it would be more than {@code max} blocks.
     */
    public static List<Pos> shape(BuildMode mode, List<Pos> points, Fill fill, boolean fromCenter, Axis plane, int max) {
        if (points.isEmpty()) {
            return List.of();
        }
        List<Pos> p = new ArrayList<>(points);
        while (p.size() < Math.max(1, mode.clicks)) {
            p.add(p.get(p.size() - 1));
        }
        Out out = new Out(max);
        switch (mode) {
            case DISABLE, SINGLE -> out.add(p.get(0));
            case LINE, DIAGONAL_LINE -> line(p.get(0), p.get(1), out);
            case WALL, FLOOR -> box(p.get(0), p.get(1), fill, out);
            case CUBE -> box(p.get(0), new Pos(p.get(1).x, p.get(2).y, p.get(1).z), fill, out);
            case DIAGONAL_WALL -> diagonalWall(p.get(0), p.get(1), p.get(2).y, fill, out);
            case SLOPE_FLOOR -> slope(p.get(0), p.get(1), fill, out);
            case CIRCLE -> disk(p.get(0), p.get(1), plane, fromCenter, 1.0, fill != Fill.FILLED, out, 0);
            case CYLINDER -> cylinder(p.get(0), p.get(1), p.get(2), plane, fromCenter, fill, out);
            case SPHERE -> sphere(p.get(0), p.get(1), fromCenter, fill != Fill.FILLED, out);
            case PYRAMID -> pyramid(p.get(0), p.get(1), p.get(2).y, fill, out);
            case CONE -> cone(p.get(0), p.get(1), p.get(2), fromCenter, fill, out);
        }
        return out.full ? null : new ArrayList<>(out.set);
    }

    /** Collects blocks (no doubles, in order) and stops at the maximum. */
    private static final class Out {
        final Set<Pos> set = new java.util.LinkedHashSet<>();
        final int max;
        boolean full;

        Out(int max) {
            this.max = max;
        }

        void add(Pos p) {
            if (full) {
                return;
            }
            set.add(p);
            if (set.size() > max) {
                full = true;
            }
        }

        void add(int x, int y, int z) {
            add(new Pos(x, y, z));
        }
    }

    /** A straight line between two blocks at any angle (3D Bresenham). */
    static void line(Pos a, Pos b, Out out) {
        int dx = Math.abs(b.x - a.x), dy = Math.abs(b.y - a.y), dz = Math.abs(b.z - a.z);
        int sx = Integer.signum(b.x - a.x), sy = Integer.signum(b.y - a.y), sz = Integer.signum(b.z - a.z);
        int n = Math.max(dx, Math.max(dy, dz));
        for (int i = 0; i <= n && !out.full; i++) {
            double t = n == 0 ? 0 : (double) i / n;
            out.add(a.x + (int) Math.round(t * dx) * sx, a.y + (int) Math.round(t * dy) * sy, a.z + (int) Math.round(t * dz) * sz);
        }
    }

    /** A box between two corners; flat on an axis = a wall or floor. Hollow: the outside; skeleton: the edges. */
    static void box(Pos a, Pos b, Fill fill, Out out) {
        int x0 = Math.min(a.x, b.x), x1 = Math.max(a.x, b.x);
        int y0 = Math.min(a.y, b.y), y1 = Math.max(a.y, b.y);
        int z0 = Math.min(a.z, b.z), z1 = Math.max(a.z, b.z);
        int round = (x1 > x0 ? 1 : 0) + (y1 > y0 ? 1 : 0) + (z1 > z0 ? 1 : 0);
        int needed = fill == Fill.FILLED ? 0 : fill == Fill.HOLLOW ? 1 : Math.max(1, round - 1);
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    if (needed > 0) {
                        int edges = (x1 > x0 && (x == x0 || x == x1) ? 1 : 0) + (y1 > y0 && (y == y0 || y == y1) ? 1 : 0)
                                + (z1 > z0 && (z == z0 || z == z1) ? 1 : 0);
                        if (round > 0 && edges < needed) {
                            continue;
                        }
                    }
                    out.add(x, y, z);
                    if (out.full) {
                        return;
                    }
                }
            }
        }
    }

    static void diagonalWall(Pos a, Pos b, int top, Fill fill, Out out) {
        List<Pos> base = new ArrayList<>();
        Out tmp = new Out(Integer.MAX_VALUE);
        line(new Pos(a.x, a.y, a.z), new Pos(b.x, a.y, b.z), tmp);
        base.addAll(tmp.set);
        int y0 = Math.min(a.y, top), y1 = Math.max(a.y, top);
        for (int y = y0; y <= y1; y++) {
            for (int i = 0; i < base.size(); i++) {
                boolean edge = y == y0 || y == y1 || i == 0 || i == base.size() - 1;
                if (fill == Fill.FILLED || edge) {
                    out.add(base.get(i).x, y, base.get(i).z);
                }
            }
        }
    }

    /** A sloped floor from corner a up (or down) to corner b, rising along its longer side. */
    static void slope(Pos a, Pos b, Fill fill, Out out) {
        boolean alongX = Math.abs(b.x - a.x) >= Math.abs(b.z - a.z);
        int len = alongX ? Math.abs(b.x - a.x) : Math.abs(b.z - a.z);
        int sAlong = Integer.signum(alongX ? b.x - a.x : b.z - a.z);
        int width = alongX ? Math.abs(b.z - a.z) : Math.abs(b.x - a.x);
        int sWide = Integer.signum(alongX ? b.z - a.z : b.x - a.x);
        int prev = a.y;
        for (int i = 0; i <= len; i++) {
            int y = len == 0 ? a.y : a.y + (int) Math.round((double) i * (b.y - a.y) / len);
            int from = i == 0 ? y : prev + Integer.signum(y - prev);
            for (int yy = Math.min(from, y); yy <= Math.max(from, y); yy++) {
                for (int w = 0; w <= width; w++) {
                    boolean edge = i == 0 || i == len || w == 0 || w == width;
                    if (fill != Fill.FILLED && !edge) {
                        continue;
                    }
                    int x = alongX ? a.x + i * sAlong : a.x + w * sWide;
                    int z = alongX ? a.z + w * sWide : a.z + i * sAlong;
                    out.add(x, yy, z);
                }
            }
            prev = y;
        }
    }

    private static Axis[] inPlane(Axis normal) {
        return normal == Axis.X ? new Axis[]{Axis.Y, Axis.Z} : normal == Axis.Y ? new Axis[]{Axis.X, Axis.Z} : new Axis[]{Axis.X, Axis.Y};
    }

    /**
     * A disk (or ring) in the plane square to {@code normal} at {@code a}'s height on that axis.
     * From the centre: radius from a to b. From a corner: the ellipse fitting between a and b.
     * {@code scale}: shrinks the radius (for cones). {@code shift}: moves it along the normal.
     */
    static void disk(Pos a, Pos b, Axis normal, boolean fromCenter, double scale, boolean ring, Out out, int shift) {
        Axis[] uv = inPlane(normal);
        double cu, cv, ru, rv;
        if (fromCenter) {
            cu = a.get(uv[0]);
            cv = a.get(uv[1]);
            double r = Math.sqrt(sq(b.get(uv[0]) - a.get(uv[0])) + sq(b.get(uv[1]) - a.get(uv[1])));
            ru = rv = (r + 0.5) * scale;
        } else {
            cu = (a.get(uv[0]) + b.get(uv[0])) / 2.0;
            cv = (a.get(uv[1]) + b.get(uv[1])) / 2.0;
            ru = (Math.abs(b.get(uv[0]) - a.get(uv[0])) / 2.0 + 0.5) * scale;
            rv = (Math.abs(b.get(uv[1]) - a.get(uv[1])) / 2.0 + 0.5) * scale;
        }
        if (ru < 0.5 || rv < 0.5) {
            ru = Math.max(ru, 0.5);
            rv = Math.max(rv, 0.5);
        }
        int u0 = (int) Math.floor(cu - ru), u1 = (int) Math.ceil(cu + ru);
        int v0 = (int) Math.floor(cv - rv), v1 = (int) Math.ceil(cv + rv);
        int n = a.get(normal) + shift;
        for (int u = u0; u <= u1; u++) {
            for (int v = v0; v <= v1; v++) {
                if (!inEllipse(u, v, cu, cv, ru, rv)) {
                    continue;
                }
                if (ring && inEllipse(u + 1, v, cu, cv, ru, rv) && inEllipse(u - 1, v, cu, cv, ru, rv)
                        && inEllipse(u, v + 1, cu, cv, ru, rv) && inEllipse(u, v - 1, cu, cv, ru, rv)) {
                    continue;
                }
                Pos p = new Pos(0, 0, 0).with(normal, n).with(uv[0], u).with(uv[1], v);
                out.add(p);
                if (out.full) {
                    return;
                }
            }
        }
    }

    private static boolean inEllipse(int u, int v, double cu, double cv, double ru, double rv) {
        return sq((u - cu) / ru) + sq((v - cv) / rv) < 1.0;
    }

    static void cylinder(Pos a, Pos b, Pos h, Axis normal, boolean fromCenter, Fill fill, Out out) {
        int from = a.get(normal), to = h.get(normal);
        int s = Integer.signum(to - from);
        for (int i = 0; i <= Math.abs(to - from) && !out.full; i++) {
            boolean cap = i == 0 || i == Math.abs(to - from);
            if (fill == Fill.SKELETON && !cap) {
                // only the two rims
                continue;
            }
            disk(a, b, normal, fromCenter, 1.0, fill != Fill.FILLED, out, i * s);
        }
    }

    static void sphere(Pos a, Pos b, boolean fromCenter, boolean shell, Out out) {
        double cx, cy, cz, rx, ry, rz;
        if (fromCenter) {
            double r = a.distance(b) + 0.5;
            cx = a.x;
            cy = a.y;
            cz = a.z;
            rx = ry = rz = r;
        } else {
            cx = (a.x + b.x) / 2.0;
            cy = (a.y + b.y) / 2.0;
            cz = (a.z + b.z) / 2.0;
            rx = Math.abs(b.x - a.x) / 2.0 + 0.5;
            rz = Math.abs(b.z - a.z) / 2.0 + 0.5;
            ry = a.y == b.y ? Math.min(rx, rz) : Math.abs(b.y - a.y) / 2.0 + 0.5;
        }
        for (int x = (int) Math.floor(cx - rx); x <= (int) Math.ceil(cx + rx); x++) {
            for (int y = (int) Math.floor(cy - ry); y <= (int) Math.ceil(cy + ry); y++) {
                for (int z = (int) Math.floor(cz - rz); z <= (int) Math.ceil(cz + rz); z++) {
                    if (!inBall(x, y, z, cx, cy, cz, rx, ry, rz)) {
                        continue;
                    }
                    if (shell && inBall(x + 1, y, z, cx, cy, cz, rx, ry, rz) && inBall(x - 1, y, z, cx, cy, cz, rx, ry, rz)
                            && inBall(x, y + 1, z, cx, cy, cz, rx, ry, rz) && inBall(x, y - 1, z, cx, cy, cz, rx, ry, rz)
                            && inBall(x, y, z + 1, cx, cy, cz, rx, ry, rz) && inBall(x, y, z - 1, cx, cy, cz, rx, ry, rz)) {
                        continue;
                    }
                    out.add(x, y, z);
                    if (out.full) {
                        return;
                    }
                }
            }
        }
    }

    private static boolean inBall(int x, int y, int z, double cx, double cy, double cz, double rx, double ry, double rz) {
        return sq((x - cx) / rx) + sq((y - cy) / ry) + sq((z - cz) / rz) < 1.0;
    }

    /** A stepped pyramid on the base a..b, its top at height {@code top} (below the base: upside down). */
    static void pyramid(Pos a, Pos b, int top, Fill fill, Out out) {
        int x0 = Math.min(a.x, b.x), x1 = Math.max(a.x, b.x), z0 = Math.min(a.z, b.z), z1 = Math.max(a.z, b.z);
        int h = Math.abs(top - a.y), s = Integer.signum(top - a.y);
        int maxShrink = Math.min(x1 - x0, z1 - z0) / 2;
        for (int i = 0; i <= h && !out.full; i++) {
            int k = h == 0 ? 0 : (int) Math.floor((double) i * maxShrink / h + 1e-9);
            int y = a.y + i * s;
            boolean topLayer = i == h;
            box(new Pos(x0 + k, y, z0 + k), new Pos(x1 - k, y, z1 - k), fill == Fill.FILLED || topLayer ? Fill.FILLED : Fill.HOLLOW, out);
        }
    }

    static void cone(Pos a, Pos b, Pos h, boolean fromCenter, Fill fill, Out out) {
        int height = Math.abs(h.y - a.y), s = Integer.signum(h.y - a.y);
        for (int i = 0; i <= height && !out.full; i++) {
            double scale = height == 0 ? 1 : 1 - (double) i / (height + 1);
            boolean topLayer = i == height;
            disk(a, b, Axis.Y, fromCenter, scale, fill != Fill.FILLED && !topLayer, out, i * s);
        }
    }

    // ------------------------------------------------------------------ transformers

    /**
     * One block to place: where, which block of the shape it copies ({@code src}, an index), and how
     * its block (stairs, logs...) has to be turned: mirrored first, then turned clockwise.
     */
    public record Placement(Pos pos, int src, int turns, boolean mx, boolean my, boolean mz) {
    }

    /** Array: copies of the shape, each {@code dx dy dz} further on; {@code count} in all (the original included). */
    public record Array(boolean on, int dx, int dy, int dz, int count) {
    }

    /** Mirror in x, y and/or z around a block. Even: the mirror runs along the block's edge (+x, +y, +z side). */
    public record Mirror(boolean x, boolean y, boolean z, Pos center, boolean even) {
        public boolean on() {
            return center != null && (x || y || z);
        }
    }

    /** Radial: copies turned around a block (on the y axis), {@code slices} in all; alternate: every other mirrored. */
    public record Radial(boolean on, Pos center, int slices, boolean alternate) {
    }

    /** The shape with the transformers applied (array, then mirror, then radial). Null when more than {@code max}. */
    public static List<Placement> transform(List<Pos> shape, Array array, Mirror mirror, Radial radial, int max) {
        Map<Pos, Placement> out = new LinkedHashMap<>();
        List<Placement> list = new ArrayList<>();
        for (int i = 0; i < shape.size(); i++) {
            list.add(new Placement(shape.get(i), i, 0, false, false, false));
        }
        if (array != null && array.on() && array.count() > 1 && (array.dx() != 0 || array.dy() != 0 || array.dz() != 0)) {
            List<Placement> next = new ArrayList<>();
            for (int k = 0; k < array.count(); k++) {
                for (Placement pl : list) {
                    next.add(new Placement(pl.pos().add(k * array.dx(), k * array.dy(), k * array.dz()), pl.src(), 0, false, false, false));
                }
                if (next.size() > max) {
                    return null;
                }
            }
            list = next;
        }
        if (mirror != null && mirror.on()) {
            int e = mirror.even() ? 1 : 0;
            Pos c = mirror.center();
            List<Placement> next = new ArrayList<>(list);
            for (int mask = 1; mask < 8; mask++) {
                boolean fx = (mask & 1) != 0, fy = (mask & 2) != 0, fz = (mask & 4) != 0;
                if ((fx && !mirror.x()) || (fy && !mirror.y()) || (fz && !mirror.z())) {
                    continue;
                }
                for (Placement pl : list) {
                    Pos p = pl.pos();
                    next.add(new Placement(new Pos(fx ? 2 * c.x + e - p.x : p.x, fy ? 2 * c.y + e - p.y : p.y,
                            fz ? 2 * c.z + e - p.z : p.z), pl.src(), 0, fx, fy, fz));
                }
                if (next.size() > max * 2) {
                    return null;
                }
            }
            list = next;
        }
        if (radial != null && radial.on() && radial.center() != null && radial.slices() > 1) {
            Pos c = radial.center();
            List<Placement> next = new ArrayList<>(list);
            for (int i = 1; i < radial.slices(); i++) {
                double angle = 2 * Math.PI * i / radial.slices();
                double cos = Math.cos(angle), sin = Math.sin(angle);
                int turns = (int) Math.round(i * 4.0 / radial.slices()) % 4;
                boolean flip = radial.alternate() && i % 2 == 1;
                for (Placement pl : list) {
                    int dx = pl.pos().x - c.x;
                    int dz = flip ? c.z - pl.pos().z : pl.pos().z - c.z;
                    Pos p = new Pos(c.x + (int) Math.round(dx * cos - dz * sin), pl.pos().y,
                            c.z + (int) Math.round(dx * sin + dz * cos));
                    next.add(new Placement(p, pl.src(), turns, pl.mx(), pl.my(), flip != pl.mz()));
                }
                if (next.size() > max * 2) {
                    return null;
                }
            }
            list = next;
        }
        for (Placement pl : list) {
            out.putIfAbsent(pl.pos(), pl);
            if (out.size() > max) {
                return null;
            }
        }
        return new ArrayList<>(out.values());
    }

    /** All the blocks of a box (for copying). */
    public static List<Pos> region(Pos a, Pos b, int max) {
        Out out = new Out(max);
        box(a, b, Fill.FILLED, out);
        return out.full ? null : new ArrayList<>(out.set);
    }

    /** Used by tests: the blocks of a shape as a set. */
    static Set<Pos> set(List<Pos> list) {
        return new HashSet<>(list);
    }
}
