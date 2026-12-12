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

    /** Why a layout couldn't be made (for the message), or null; and the block where it went wrong. */
    public static String problem;
    public static int[] problemAt;

    /**
     * The escalator from where a player stood at one end (fx, fy, fz: feet) to the other end, on a
     * staircase (or flat floor) that's two blocks wide. Forgiving: the two columns are found next to
     * where they stood (no need to stand exactly in the middle), the height of each block is found
     * (standing on the floor or on a step both work), and flat floor just past the ends is taken in
     * for the landings. Null if it doesn't work out ({@link #problem} says why: "short", "staircase",
     * "ends"; {@link #problemAt} where).
     */
    public static EscalatorLayout plan(Solid solid, double fx, double fy, double fz, double tx, double ty, double tz) {
        problem = null;
        problemAt = null;
        double dx = tx - fx, dz = tz - fz;
        if (Math.max(Math.abs(dx), Math.abs(dz)) < 1) {
            problem = "short";
            return null;
        }
        boolean alongX = Math.abs(dx) >= Math.abs(dz);
        int aFrom = (int) Math.floor(alongX ? fx : fz), aTo = (int) Math.floor(alongX ? tx : tz);
        int step = aTo >= aFrom ? 1 : -1;
        int n = Math.abs(aTo - aFrom) + 1;
        int yStart = (int) Math.floor(fy - 0.01);
        int pBase = (int) Math.floor(alongX ? fz : fx);
        String why = "staircase";
        // the two columns: where they stand and the one beside it (either side), or one further out
        double pp = alongX ? fz : fx;
        Integer[] bases = {pBase - 1, pBase, pBase - 2, pBase + 1};
        // closest pair first (its middle nearest to where they stood)
        java.util.Arrays.sort(bases, java.util.Comparator.comparingDouble(b -> Math.abs(b + 1 - pp)));
        for (int base : bases) {
            int[] h0 = heights(solid, alongX, aFrom, step, n, base, yStart);
            int[] h1 = h0 == null ? null : heights(solid, alongX, aFrom, step, n, base + 1, yStart);
            if (h0 == null || h1 == null) {
                continue;
            }
            boolean same = true;
            for (int i = 0; i < n; i++) {
                if (h0[i] != h1[i]) {
                    same = false;
                    problemAt = alongX ? new int[]{aFrom + step * i, h0[i], base + 1} : new int[]{base + 1, h0[i], aFrom + step * i};
                    break;
                }
            }
            if (!same) {
                continue;
            }
            // all the way up, or all the way down (or flat)
            int dir = Integer.signum(h0[n - 1] - h0[0]);
            boolean mono = true;
            for (int i = 1; i < n; i++) {
                int d = h0[i] - h0[i - 1];
                if (d != 0 && d != dir) {
                    mono = false;
                    problemAt = alongX ? new int[]{aFrom + step * i, h0[i], base} : new int[]{base, h0[i], aFrom + step * i};
                    break;
                }
            }
            if (!mono) {
                continue;
            }
            // past the ends: more steps (if they stood on a step) and flat floor for the landings,
            // until each end has two flat blocks (at most four blocks more each end)
            int from = aFrom, count = n;
            int[] hs = h0;
            for (int end = 0; end < 2; end++) {
                for (int k = 0; k < 4; k++) {
                    int edge = end == 0 ? from : from + step * (count - 1);
                    int edgeH = end == 0 ? hs[0] : hs[count - 1];
                    int inner = count > 1 ? (end == 0 ? hs[1] : hs[count - 2]) : Integer.MIN_VALUE;
                    if (edgeH == inner) {
                        break;   // two flat blocks here
                    }
                    int next = edge + (end == 0 ? -step : step);
                    // going outwards the stairs keep going the same way: down at the start of an up one
                    int away = end == 0 ? -dir : dir;
                    int nextH = Integer.MIN_VALUE;
                    for (int h : new int[]{edgeH, edgeH + away}) {
                        if (flatAt(solid, alongX, next, base, h) && flatAt(solid, alongX, next, base + 1, h)) {
                            nextH = h;
                            break;
                        }
                    }
                    if (nextH == Integer.MIN_VALUE) {
                        break;
                    }
                    int[] grown = new int[count + 1];
                    if (end == 0) {
                        grown[0] = nextH;
                        System.arraycopy(hs, 0, grown, 1, count);
                        from = next;
                    } else {
                        System.arraycopy(hs, 0, grown, 0, count);
                        grown[count] = nextH;
                    }
                    hs = grown;
                    count++;
                }
            }
            boolean upward = hs[count - 1] >= hs[0];
            int lowA = upward ? from : from + step * (count - 1);
            int travel = alongX ? (step > 0 ? 1 : 3) : (step > 0 ? 2 : 0);
            int facing = upward ? travel : (travel + 2) % 4;   // uphill (for a flat one: the way it goes)
            int yLow = Math.min(hs[0], hs[count - 1]);
            int[] levels = new int[count];
            for (int i = 0; i < count; i++) {
                levels[i] = (upward ? hs[i] : hs[count - 1 - i]) - yLow;
            }
            int rise = levels[count - 1];
            if (rise != 0 && (count < 4 || levels[1] != 0 || levels[count - 2] != rise)) {
                why = "ends";
                problemAt = null;
                continue;
            }
            int[] r = DIR[(facing + 1) % 4];
            int rPerp = alongX ? r[1] : r[0];
            int left = rPerp > 0 ? base : base + 1;
            int lx = alongX ? lowA : left, lz = alongX ? left : lowA;
            problemAt = null;
            return new EscalatorLayout(facing, lx, yLow, lz, levels, upward);
        }
        problem = why;
        return null;
    }

    /** Solid block at height h with room above it (where you'd stand). */
    private static boolean flatAt(Solid solid, boolean alongX, int a, int p, int h) {
        int x = alongX ? a : p, z = alongX ? p : a;
        return solid.at(x, h, z) && !solid.at(x, h + 1, z);
    }

    /** The height of the block you'd stand on in one column, block by block along it (each within one of the last), or null. */
    private static int[] heights(Solid solid, boolean alongX, int a0, int step, int n, int p, int yStart) {
        int[] out = new int[n];
        int prev = yStart;
        for (int i = 0; i < n; i++) {
            int a = a0 + step * i;
            int found = Integer.MIN_VALUE;
            int[] tries = i == 0 ? new int[]{prev, prev - 1, prev + 1} : new int[]{prev, prev + 1, prev - 1};
            for (int h : tries) {
                if (flatAt(solid, alongX, a, p, h)) {
                    found = h;
                    break;
                }
            }
            if (found == Integer.MIN_VALUE) {
                problemAt = alongX ? new int[]{a, prev, p} : new int[]{p, prev, a};
                return null;
            }
            out[i] = found;
            prev = found;
        }
        return out;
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
