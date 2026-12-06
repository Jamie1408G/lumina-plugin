package nl.jamie1408g.lumina.rail.core;

/**
 * Lines of sight through a world of blocks: whether a straight line between two points passes a
 * solid block. Walks the blocks the line goes through one by one, in order (the same way a ray is
 * traced through a voxel grid). No Bukkit in here, so it can be tested on its own.
 */
public final class Sight {

    /** Whether the block at x, y, z blocks the view. */
    public interface Blocks {
        boolean solid(int x, int y, int z);
    }

    /** The most blocks a line is followed for (further is never hidden). */
    static final int MAX_STEPS = 600;

    private Sight() {
    }

    /** Whether the line from a to b passes no solid block (the blocks a and b are in don't count). */
    public static boolean clear(Vec3 a, Vec3 b, Blocks blocks) {
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        int x = floor(a.x()), y = floor(a.y()), z = floor(a.z());
        int ex = floor(b.x()), ey = floor(b.y()), ez = floor(b.z());
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        // how far along the line (0 = a, 1 = b) the next block boundary is on each axis, and the step per block
        double tx = next(a.x(), dx), ty = next(a.y(), dy), tz = next(a.z(), dz);
        double stepX = dx == 0 ? Double.MAX_VALUE : Math.abs(1 / dx);
        double stepY = dy == 0 ? Double.MAX_VALUE : Math.abs(1 / dy);
        double stepZ = dz == 0 ? Double.MAX_VALUE : Math.abs(1 / dz);
        for (int i = 0; i < MAX_STEPS; i++) {
            if (x == ex && y == ey && z == ez) {
                return true;
            }
            if (Math.min(tx, Math.min(ty, tz)) > 1) {
                return true; // reached b
            }
            if (tx <= ty && tx <= tz) {
                x += sx;
                tx += stepX;
            } else if (ty <= tz) {
                y += sy;
                ty += stepY;
            } else {
                z += sz;
                tz += stepZ;
            }
            if (x == ex && y == ey && z == ez) {
                return true;
            }
            if (blocks.solid(x, y, z)) {
                return false;
            }
        }
        return true;
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }

    /** How far along the line (as a fraction of it) the first block boundary is. */
    private static double next(double from, double d) {
        if (d == 0) {
            return Double.MAX_VALUE;
        }
        double f = Math.floor(from);
        double boundary = d > 0 ? f + 1 : f;
        return (boundary - from) / d;
    }
}
