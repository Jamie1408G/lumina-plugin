package nl.jamie1408g.lumina.pilot;

import java.util.ArrayList;
import java.util.List;

/**
 * Where an escalator's (or moving walkway's) pieces go, MTR-style: two blocks wide, one step
 * block per block along it at its level, and the side (balustrade, handrail, landing plate) in
 * the block above. Worked out from a staircase that's already built: from the lower end, each
 * block along it is as high as the one before or one higher. Plain Java (no server), so it can be
 * tested on its own.
 *
 * Coordinates: x east, z south, facings 0 north, 1 east, 2 south, 3 west (as MTR's tables).
 */
public final class EscalatorLayout {

    /** Whether a block is solid (something you stand on). */
    public interface Solid {
        boolean at(int x, int y, int z);
    }

    public static final int LANDING_BOTTOM = 0, LANDING_TOP = 1, FLAT = 2, SLOPE = 3, TRANSITION_BOTTOM = 4, TRANSITION_TOP = 5;
    static final int[][] DIR = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};

    /** Uphill (for a flat one: the way it goes). */
    public final int facing;
    /** The left column's block at the lower end, at level 0. */
    public final int x, y, z;
    /** The level (blocks up) of each block along it, from the lower end. */
    public final int[] levels;
    /** Whether it carries towards {@link #facing} (up), or away from it (down). */
    public boolean up;

    public EscalatorLayout(int facing, int x, int y, int z, int[] levels, boolean up) {
        this.facing = facing;
        this.x = x;
        this.y = y;
        this.z = z;
        this.levels = levels;
        this.up = up;
    }

    public int length() {
        return levels.length;
    }

    public int rise() {
        return levels[levels.length - 1];
    }

    /** The block of the step at position i (0 at the lower end), left or right column. */
    public int[] block(int i, boolean right) {
        int[] f = DIR[facing], r = DIR[(facing + 1) % 4];
        int c = right ? 1 : 0;
        return new int[]{x + f[0] * i + r[0] * c, y + levels[i], z + f[1] * i + r[1] * c};
    }

    /** MTR's orientation of the piece at position i, from its neighbours' levels. */
    public int orientation(int i) {
        int lv = levels[i];
        boolean ahead = i + 1 < levels.length && levels[i + 1] == lv;
        boolean aheadUp = i + 1 < levels.length && levels[i + 1] == lv + 1;
        boolean behind = i > 0 && levels[i - 1] == lv;
        boolean behindDown = i > 0 && levels[i - 1] == lv - 1;
        if (ahead && behind) {
            return FLAT;
        } else if (aheadUp && behindDown) {
            return SLOPE;
        } else if (aheadUp && behind) {
            return TRANSITION_BOTTOM;
        } else if (ahead && behindDown) {
            return TRANSITION_TOP;
        } else if (behind) {
            return LANDING_TOP;
        }
        return LANDING_BOTTOM;
    }

    /** Whether the block at position i is walked on as stairs (invisible stairs) or as a full block (barrier). */
    public boolean stairs(int i) {
        int o = orientation(i);
        return o == SLOPE || o == TRANSITION_TOP;
    }

    /** One model to show: its name (lumina:escalator/...), where its middle is, how it's turned (clockwise from above). */
    public record Piece(String model, double x, double y, double z, double yaw) {
    }

    /**
     * Every model of it: the step in each block, the side in the block above. Displays draw item
     * models turned round (180 degrees), so that's added to MTR's turn.
     */
    public List<Piece> pieces() {
        List<Piece> out = new ArrayList<>();
        for (int i = 0; i < levels.length; i++) {
            int o = orientation(i);
            for (boolean right : new boolean[]{false, true}) {
                int[] b = block(i, right);
                String[] step = EscalatorModels.step(facing, o, right, up).split(":");
                out.add(new Piece(EscalatorModels.NS + step[0], b[0] + 0.5, b[1] + 0.5, b[2] + 0.5, (Integer.parseInt(step[1]) + 180) % 360));
                String[] side = EscalatorModels.side(facing, o, right).split(":");
                out.add(new Piece(EscalatorModels.NS + side[0], b[0] + 0.5, b[1] + 1.5, b[2] + 0.5, (Integer.parseInt(side[1]) + 180) % 360));
            }
        }
        return out;
    }

    /** The way it carries (sideways, length 1): {x, z}. */
    public double[] push() {
        int[] f = DIR[facing];
        return up ? new double[]{f[0], f[1]} : new double[]{-f[0], -f[1]};
    }

    /** Whether feet at (px, py, pz) stand on it. */
    public boolean on(double px, double py, double pz) {
        int[] f = DIR[facing], r = DIR[(facing + 1) % 4];
        double dx = px - x, dz = pz - z;
        // along: blocks from the lower end's block; across: columns from the left one
        double along = f[0] != 0 ? (f[0] > 0 ? dx : 1 - dx) : (f[1] > 0 ? dz : 1 - dz);
        double across = r[0] != 0 ? (r[0] > 0 ? dx : 1 - dx) : (r[1] > 0 ? dz : 1 - dz);
        int i = (int) Math.floor(along);
        if (i < 0 || i >= levels.length || across < 0 || across >= 2) {
            return false;
        }
        double floor = y + levels[i];
        return py >= floor + 0.4 && py <= floor + 1.6;
    }

    /** Middle of it (for who's near). */
    public double[] middle() {
        int[] a = block(0, false), b = block(levels.length - 1, true);
        return new double[]{(a[0] + b[0] + 1) / 2.0, (a[1] + b[1] + 1) / 2.0, (a[2] + b[2] + 1) / 2.0};
    }

    // ------------------------------------------------------------ from a built staircase

    /** Why a layout couldn't be made (for the message), or null. */
    public static String problem;

    /**
     * The escalator from where a player stood at one end (fx, fy, fz: feet) to the other end, on a
     * staircase (or flat floor) that's two blocks wide, standing in its middle. Null if it doesn't
     * work out ({@link #problem} says why: "short", "staircase", "ends").
     */
    public static EscalatorLayout plan(Solid solid, double fx, double fy, double fz, double tx, double ty, double tz) {
        problem = null;
        double dx = tx - fx, dz = tz - fz;
        if (Math.max(Math.abs(dx), Math.abs(dz)) < 1) {
            problem = "short";
            return null;
        }
        int travel = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? 1 : 3) : (dz > 0 ? 2 : 0);
        boolean alongX = travel == 1 || travel == 3;
        int yFrom = (int) Math.floor(fy - 0.5), yTo = (int) Math.floor(ty - 0.5);
        int rise = yTo - yFrom;
        int aFrom = (int) Math.floor(alongX ? fx : fz), aTo = (int) Math.floor(alongX ? tx : tz);
        int n = Math.abs(aTo - aFrom) + 1;
        boolean up = rise >= 0;
        int facing = up ? travel : (travel + 2) % 4;
        int aLow = up ? aFrom : aTo, yLow = up ? yFrom : yTo;
        double perp = alongX ? fz : fx;
        int[] r = DIR[(facing + 1) % 4];
        int rPerp = alongX ? r[1] : r[0];
        String why = "staircase";
        // the seam between the two columns: where they stood, or a block either side of it
        for (long seam : new long[]{Math.round(perp), (long) Math.floor(perp), (long) Math.ceil(perp)}) {
            int left = (int) (rPerp > 0 ? seam - 1 : seam);
            int lx = alongX ? aLow : left, lz = alongX ? left : aLow;
            int[] levels = trace(solid, facing, lx, yLow, lz, n);
            if (levels == null || levels[n - 1] != Math.abs(rise)) {
                continue;
            }
            if (rise != 0 && (n < 4 || levels[1] != 0 || levels[n - 2] != levels[n - 1])) {
                why = "ends";
                continue;
            }
            return new EscalatorLayout(facing, lx, yLow, lz, levels, up);
        }
        problem = why;
        return null;
    }

    /** The levels along it from the lower end, the same in both columns, or null. */
    static int[] trace(Solid solid, int facing, int x, int y, int z, int n) {
        int[] f = DIR[facing], r = DIR[(facing + 1) % 4];
        int[] levels = new int[n];
        for (int c = 0; c < 2; c++) {
            int lv = 0;
            for (int i = 0; i < n; i++) {
                int bx = x + f[0] * i + r[0] * c, bz = z + f[1] * i + r[1] * c;
                if (i > 0 && solid.at(bx, y + lv + 1, bz)) {
                    lv++;
                }
                if (!solid.at(bx, y + lv, bz) || solid.at(bx, y + lv + 1, bz) || (c == 1 && levels[i] != lv)) {
                    return null;
                }
                levels[i] = lv;
            }
        }
        return levels;
    }

    // ------------------------------------------------------------ stored

    public String levelsText() {
        StringBuilder sb = new StringBuilder();
        for (int lv : levels) {
            sb.append(sb.length() == 0 ? "" : ",").append(lv);
        }
        return sb.toString();
    }

    public static int[] parseLevels(String s) {
        String[] parts = s.split(",");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Integer.parseInt(parts[i].trim());
        }
        return out;
    }
}
