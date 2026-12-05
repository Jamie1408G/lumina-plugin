package nl.jamie1408g.lumina.build;
import nl.jamie1408g.lumina.build.Shapes.Pos;
import java.util.*;
public class PasteTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    static Pos add(Pos a, Pos b) { return new Pos(a.x() + b.x(), a.y() + b.y(), a.z() + b.z()); }
    public static void main(String[] args) {
        check(PasteMath.side('N', true) == 'W' && PasteMath.side('N', false) == 'E', "facing north: left is west, right is east");
        check(PasteMath.side('E', true) == 'N' && PasteMath.side('S', true) == 'E' && PasteMath.side('W', false) == 'N', "left and right for the other directions");
        // A copied area x 10..12, y 64..66, z 20..23; first corner clicked: the top far corner (12, 66, 23).
        Pos min = new Pos(10, 64, 20), max = new Pos(12, 66, 23), from = new Pos(12, 66, 23);
        Map<Pos, Pos> world = new HashMap<>(); // key (relative to from) -> where it was
        for (int x = 10; x <= 12; x++) for (int y = 64; y <= 66; y++) for (int z = 20; z <= 23; z++)
            world.put(new Pos(x - from.x(), y - from.y(), z - from.z()), new Pos(x, y, z));
        for (char side : "WENS".toCharArray()) {
            Pos o = PasteMath.mirrorOrigin(side, from, min, max);
            boolean fx = PasteMath.flipsX(side);
            boolean ok = true;
            Set<Pos> placed = new HashSet<>();
            for (Map.Entry<Pos, Pos> e : world.entrySet()) {
                Pos q = add(o, PasteMath.place(e.getKey(), 0, fx, !fx));
                Pos w = e.getValue();
                placed.add(q);
                // a mirror image: same height, and as far from the side as the original, on the other side of it
                Pos want = switch (side) {
                    case 'W' -> new Pos(2 * min.x() - 1 - w.x(), w.y(), w.z());
                    case 'E' -> new Pos(2 * max.x() + 1 - w.x(), w.y(), w.z());
                    case 'N' -> new Pos(w.x(), w.y(), 2 * min.z() - 1 - w.z());
                    default -> new Pos(w.x(), w.y(), 2 * max.z() + 1 - w.z());
                };
                ok &= q.equals(want);
            }
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (Pos q : placed) { int v = fx ? q.x() : q.z(); lo = Math.min(lo, v); hi = Math.max(hi, v); }
            boolean flush = switch (side) { case 'W' -> hi == min.x() - 1; case 'E' -> lo == max.x() + 1; case 'N' -> hi == min.z() - 1; default -> lo == max.z() + 1; };
            boolean noOverlap = placed.stream().noneMatch(q -> q.x() >= 10 && q.x() <= 12 && q.z() >= 20 && q.z() <= 23);
            check(ok && flush && noOverlap && placed.size() == world.size(), "mirror onto side " + side + ": mirrored, right against it, no overlap");
        }
        // Pasting where you look: the bottom centre sits on the target, also turned and flipped.
        Pos target = new Pos(100, 70, -50);
        for (int turns = 0; turns < 4; turns++) for (int f = 0; f < 4; f++) {
            boolean fx = (f & 1) != 0, fz = (f & 2) != 0;
            Pos o = PasteMath.originFor(target, world.keySet(), turns, fx, fz);
            int minY = Integer.MAX_VALUE; int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
            for (Pos k : world.keySet()) { Pos q = add(o, PasteMath.place(k, turns, fx, fz)); minY = Math.min(minY, q.y()); x0 = Math.min(x0, q.x()); x1 = Math.max(x1, q.x()); z0 = Math.min(z0, q.z()); z1 = Math.max(z1, q.z()); }
            boolean ok = minY == 70 && Math.floorDiv(x0 + x1, 2) == 100 && Math.floorDiv(z0 + z1, 2) == -50
                    && (turns % 2 == 0 ? (x1 - x0 == 2 && z1 - z0 == 3) : (x1 - x0 == 3 && z1 - z0 == 2));
            if (!ok) check(false, "centred paste turns=" + turns + " flip=" + f);
        }
        check(true, "pasting where you look: sits on the target, centred, turned and flipped");
        // A quarter turn, then flipping east-west: same as flipping first and turning the other way
        Pos k = new Pos(3, 1, 1);
        check(PasteMath.place(k, 1, true, false).equals(PasteMath.place(new Pos(-3, 1, 1), 3, false, false)), "turn then flip = flip then turn back");
        System.out.println("Paste tests passed");
    }
}
