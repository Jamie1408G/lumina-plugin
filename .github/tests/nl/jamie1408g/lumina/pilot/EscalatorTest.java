package nl.jamie1408g.lumina.pilot;

import java.util.List;

/** Plain Java tests for the escalators' layout (no server): run with java, exits 1 when one fails. */
public final class EscalatorTest {

    private static int failed;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            failed++;
        }
    }

    /** A 2 wide staircase going north from z 0 (x 0 and 1): floor at y 63, `rise` up, 2 flat blocks at each end. */
    static EscalatorLayout.Solid staircase(int rise) {
        return (x, y, z) -> {
            if (x < 0 || x > 1) {
                return false;
            }
            int i = -z;
            if (i < 0 || i > rise + 3) {
                return false;
            }
            int level = Math.max(0, Math.min(rise, i - 1));
            return y >= 60 && y <= 63 + level;
        };
    }

    public static void main(String[] args) {
        EscalatorLayout up = EscalatorLayout.plan(staircase(5), 1.0, 64.0, 0.5, 1.0, 69.0, -7.5);
        check(up != null, "an escalator on a staircase going up (" + EscalatorLayout.problem + ")");
        if (up != null) {
            check(up.facing == 0 && up.up && up.x == 0 && up.y == 63 && up.z == 0, "it goes up to the north, left column x 0");
            check(up.levelsText().equals("0,0,1,2,3,4,5,5,5"), "levels along it: " + up.levelsText());
            int[] want = {EscalatorLayout.LANDING_BOTTOM, EscalatorLayout.TRANSITION_BOTTOM, EscalatorLayout.SLOPE, EscalatorLayout.SLOPE,
                    EscalatorLayout.SLOPE, EscalatorLayout.SLOPE, EscalatorLayout.TRANSITION_TOP, EscalatorLayout.FLAT, EscalatorLayout.LANDING_TOP};
            boolean same = true;
            for (int i = 0; i < want.length; i++) {
                same &= up.orientation(i) == want[i];
            }
            check(same, "landing, transition, slopes, transition, flat, landing (as MTR)");
            check(up.stairs(2) && up.stairs(6) && !up.stairs(1) && !up.stairs(7), "stairs under the slope, full blocks at the landings");
            int[] b = up.block(3, true);
            check(b[0] == 1 && b[1] == 65 && b[2] == -3, "the right column is east of the left one going north");
            List<EscalatorLayout.Piece> pieces = up.pieces();
            check(pieces.size() == 9 * 4, "a step and a side in each block of both columns (" + pieces.size() + ")");
            check(pieces.get(4 * 3).model().equals("lumina:escalator/step_slope_left_up"), "moving steps going up: " + pieces.get(12).model());
            check(up.on(0.5, 65.5, -2.5) && up.on(1.5, 64.0, -0.5) && !up.on(2.5, 64.0, -0.5) && !up.on(0.5, 68.0, -2.5),
                    "who stands on it");
            double[] p = up.push();
            check(p[0] == 0 && p[1] == -1, "it carries north");
            if (args.length > 0) {
                StringBuilder sb = new StringBuilder("[");
                for (EscalatorLayout.Piece pc : pieces) {
                    sb.append(sb.length() > 1 ? "," : "").append(String.format(java.util.Locale.ROOT, "[\"%s\",%.2f,%.2f,%.2f,%.1f]",
                            pc.model(), pc.x(), pc.y(), pc.z(), pc.yaw()));
                }
                System.err.println(sb.append("]"));
            }
        }
        // the same staircase from the top: an escalator going down, laid out the same way
        EscalatorLayout down = EscalatorLayout.plan(staircase(5), 1.0, 69.0, -7.5, 1.0, 64.0, 0.5);
        check(down != null && !down.up && down.facing == 0 && down.x == 0 && down.levelsText().equals(up == null ? "" : up.levelsText()),
                "from the top: the same escalator, going down");
        check(down != null && down.push()[1] == 1 && down.pieces().get(12).model().endsWith("_down"), "it carries south, steps going down");
        // standing in the middle of a column instead of on the seam still finds it
        check(EscalatorLayout.plan(staircase(5), 0.6, 64.0, 0.5, 0.6, 69.0, -7.5) != null, "standing a bit off the middle");
        // a flat moving walkway
        EscalatorLayout.Solid floor = (x, y, z) -> y == 63 && x >= 0 && x <= 1 && z <= 0 && z >= -10;
        EscalatorLayout walk = EscalatorLayout.plan(floor, 1.0, 64.0, 0.5, 1.0, 64.0, -9.5);
        check(walk != null && walk.rise() == 0 && walk.orientation(0) == EscalatorLayout.LANDING_BOTTOM
                && walk.orientation(5) == EscalatorLayout.FLAT && walk.orientation(10) == EscalatorLayout.LANDING_TOP, "a flat moving walkway");
        // going east: right is south
        EscalatorLayout.Solid east = (x, y, z) -> y == 63 && z >= 0 && z <= 1 && x >= 0 && x <= 6;
        EscalatorLayout e = EscalatorLayout.plan(east, 0.5, 64.0, 1.0, 6.5, 64.0, 1.0);
        check(e != null && e.facing == 1 && e.block(0, false)[2] == 0 && e.block(0, true)[2] == 1, "going east, the right column is to the south");
        // no staircase: no escalator, and why
        check(EscalatorLayout.plan((x, y, z) -> false, 1.0, 64.0, 0.5, 1.0, 69.0, -7.5) == null && "staircase".equals(EscalatorLayout.problem),
                "nothing built: no escalator");
        EscalatorLayout.Solid noLanding = (x, y, z) -> x >= 0 && x <= 1 && -z >= 0 && -z <= 5 && y >= 60 && y <= 63 + Math.min(5, -z);
        check(EscalatorLayout.plan(noLanding, 1.0, 64.0, 0.5, 1.0, 69.0, -4.5) == null && "ends".equals(EscalatorLayout.problem),
                "stairs right from the start: it needs a flat block at both ends");
        if (failed > 0) {
            System.out.println(failed + " escalator test(s) failed");
            System.exit(1);
        }
        System.out.println("all escalator tests passed");
    }
}
