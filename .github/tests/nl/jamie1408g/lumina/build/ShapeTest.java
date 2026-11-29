package nl.jamie1408g.lumina.build;
import nl.jamie1408g.lumina.build.Shapes.*;
import java.util.*;
public class ShapeTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    static List<Pos> s(BuildMode m, Fill f, boolean c, Axis pl, Pos... p) { return Shapes.shape(m, List.of(p), f, c, pl, 100000); }
    public static void main(String[] a) {
        Pos o = new Pos(0, 64, 0);
        check(s(BuildMode.SINGLE, Fill.FILLED, true, Axis.Y, o).size() == 1, "single");
        check(s(BuildMode.LINE, Fill.FILLED, true, Axis.Y, o, new Pos(9, 64, 0)).size() == 10, "line of 10");
        check(s(BuildMode.WALL, Fill.FILLED, true, Axis.Y, o, new Pos(3, 69, 0)).size() == 24, "wall 4x6 = 24");
        check(s(BuildMode.WALL, Fill.HOLLOW, true, Axis.Y, o, new Pos(3, 69, 0)).size() == 16, "hollow wall 4x6 = 16");
        check(s(BuildMode.FLOOR, Fill.FILLED, true, Axis.Y, o, new Pos(4, 64, 5)).size() == 30, "floor 5x6");
        check(s(BuildMode.CUBE, Fill.FILLED, true, Axis.Y, o, new Pos(2, 64, 2), new Pos(2, 66, 2)).size() == 27, "cube 3^3");
        check(s(BuildMode.CUBE, Fill.HOLLOW, true, Axis.Y, o, new Pos(2, 64, 2), new Pos(2, 66, 2)).size() == 26, "hollow cube");
        check(s(BuildMode.CUBE, Fill.SKELETON, true, Axis.Y, o, new Pos(4, 64, 4), new Pos(4, 68, 4)).size() == 4*5 + 4*3 + 4*3 + 0, "skeleton cube 5^3 edges=" + s(BuildMode.CUBE, Fill.SKELETON, true, Axis.Y, o, new Pos(4, 64, 4), new Pos(4, 68, 4)).size());
        check(s(BuildMode.CUBE, Fill.FILLED, true, Axis.Y, o).size() == 1, "cube preview after 1 click");
        List<Pos> circle = s(BuildMode.CIRCLE, Fill.FILLED, true, Axis.Y, o, new Pos(5, 64, 0));
        check(circle.size() > 70 && circle.size() < 100 && circle.stream().allMatch(p -> p.y() == 64), "circle r5 filled flat: " + circle.size());
        List<Pos> ring = s(BuildMode.CIRCLE, Fill.HOLLOW, true, Axis.Y, o, new Pos(5, 64, 0));
        check(ring.size() < circle.size() && ring.size() > 20, "ring: " + ring.size());
        List<Pos> vcircle = s(BuildMode.CIRCLE, Fill.FILLED, true, Axis.X, o, new Pos(0, 69, 0));
        check(vcircle.stream().allMatch(p -> p.x() == 0), "circle on the x plane is upright");
        List<Pos> ell = s(BuildMode.CIRCLE, Fill.FILLED, false, Axis.Y, o, new Pos(6, 64, 2));
        check(ell.stream().allMatch(p -> p.x() >= 0 && p.x() <= 6 && p.z() >= 0 && p.z() <= 2), "ellipse from corner stays in its box " + ell.size());
        List<Pos> sph = s(BuildMode.SPHERE, Fill.FILLED, true, Axis.Y, o, new Pos(4, 64, 0));
        List<Pos> shell = s(BuildMode.SPHERE, Fill.HOLLOW, true, Axis.Y, o, new Pos(4, 64, 0));
        check(sph.size() > 300 && shell.size() < sph.size(), "sphere " + sph.size() + " shell " + shell.size());
        List<Pos> cyl = s(BuildMode.CYLINDER, Fill.FILLED, true, Axis.Y, o, new Pos(3, 64, 0), new Pos(3, 68, 0));
        check(cyl.size() == 5 * s(BuildMode.CIRCLE, Fill.FILLED, true, Axis.Y, o, new Pos(3, 64, 0)).size(), "cylinder = 5 disks");
        List<Pos> pyr = s(BuildMode.PYRAMID, Fill.FILLED, true, Axis.Y, o, new Pos(4, 64, 4), new Pos(4, 66, 4));
        check(pyr.size() == 25 + 9 + 1, "pyramid 5x5 h3 = 35: " + pyr.size());
        List<Pos> cone = s(BuildMode.CONE, Fill.FILLED, true, Axis.Y, o, new Pos(4, 64, 0), new Pos(4, 68, 0));
        check(cone.stream().filter(p -> p.y() == 68).count() < cone.stream().filter(p -> p.y() == 64).count(), "cone narrows");
        List<Pos> slope = s(BuildMode.SLOPE_FLOOR, Fill.FILLED, true, Axis.Y, o, new Pos(6, 67, 2));
        check(slope.stream().anyMatch(p -> p.y() == 67) && slope.stream().anyMatch(p -> p.y() == 64), "slope rises " + slope.size());
        List<Pos> dw = s(BuildMode.DIAGONAL_WALL, Fill.FILLED, true, Axis.Y, o, new Pos(5, 64, 3), new Pos(5, 67, 3));
        check(dw.size() == 6 * 4, "diagonal wall 6 long 4 high: " + dw.size());
        check(Shapes.shape(BuildMode.FLOOR, List.of(o, new Pos(200, 64, 200)), Fill.FILLED, true, Axis.Y, 1000) == null, "too big = null");
        // transformers
        List<Pos> one = List.of(new Pos(2, 64, 0));
        var m = Shapes.transform(one, null, new Mirror(true, false, false, new Pos(0, 64, 0), false), null, 1000);
        check(m.size() == 2 && m.get(1).pos().x() == -2 && m.get(1).mx(), "mirror x through block 0: -2");
        var me = Shapes.transform(one, null, new Mirror(true, false, false, new Pos(0, 64, 0), true), null, 1000);
        check(me.get(1).pos().x() == -1, "even mirror x: -1");
        var m3 = Shapes.transform(one, null, new Mirror(true, true, true, new Pos(0, 60, 5), false), null, 1000);
        check(m3.size() == 8, "mirror xyz = 8 copies");
        var arr = Shapes.transform(one, new Array(true, 0, 2, 0, 5), null, null, 1000);
        check(arr.size() == 5 && arr.get(4).pos().y() == 72, "array 5 copies up by 2");
        var rad = Shapes.transform(List.of(new Pos(3, 64, 0)), null, null, new Radial(true, new Pos(0, 64, 0), 4, false), 1000);
        check(rad.size() == 4 && rad.stream().anyMatch(p -> p.pos().equals(new Pos(0, 64, 3)) && p.turns() == 1), "radial 4: turned a quarter");
        var rad8 = Shapes.transform(List.of(new Pos(5, 64, 0)), null, null, new Radial(true, new Pos(0, 64, 0), 8, true), 1000);
        check(rad8.size() == 8, "radial 8 alternate");
        // picking points
        Ray down = new Ray(0.5, 70.5, -5.5, 0, -0.6, 0.8);
        Pos fl = Shapes.nextPoint(BuildMode.FLOOR, List.of(o), 1, down, null, true, Axis.Y, 64);
        check(fl != null && fl.y() == 64, "floor point stays at y 64: " + fl);
        Ray flat = new Ray(-10.5, 65.5, 0.5, 1, 0, 0);
        Pos ln = Shapes.nextPoint(BuildMode.LINE, List.of(o), 1, new Ray(-0.5, 66, 5.5, 0.6, -0.2, -0.77), null, true, Axis.Y, 64);
        check(ln != null && ln.y() == 64 && ln.z() == 0, "line picks the x axis: " + ln);
        Pos h = Shapes.nextPoint(BuildMode.CUBE, List.of(o, new Pos(3, 64, 3)), 2, new Ray(3.5, 66.5, -4.5, 0, 0.45, 0.89), null, true, Axis.Y, 64);
        check(h != null && h.x() == 3 && h.z() == 3 && h.y() > 64, "cube height on the vertical line: " + h);
        Pos w = Shapes.nextPoint(BuildMode.WALL, List.of(o), 1, new Ray(2.5, 66.5, -6.5, 0.1, -0.1, 0.99), null, true, Axis.Y, 64);
        check(w != null && w.z() == 0, "wall along x (looking north-south at it): " + w);
        System.out.println("all shapes ok");
    }
}
