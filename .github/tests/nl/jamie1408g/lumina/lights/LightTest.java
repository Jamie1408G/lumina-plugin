package nl.jamie1408g.lumina.lights;
import nl.jamie1408g.lumina.lights.LightModel.*;
public class LightTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    static boolean inside(Box b) { double e = 1e-9; return b.x() >= -e && b.y() >= -e && b.z() >= -e && b.x()+b.sx() <= 1+e && b.y()+b.sy() <= 1+e && b.z()+b.sz() <= 1+e && b.sx() > 0 && b.sy() > 0 && b.sz() > 0; }
    public static void main(String[] a) {
        for (Type t : LightModel.TYPES.values()) for (Part p : t.parts()) for (Face f : Face.values()) for (boolean z : new boolean[]{false, true}) {
            Box b = LightModel.place(p, f, z);
            if (!inside(b)) check(false, t.name() + " " + p.material() + " " + f + " inside the block");
        }
        check(true, "every part of every light stays inside its block on all 6 sides");
        Part housing = LightModel.TYPES.get("strip").parts().get(0);
        Box c = LightModel.place(housing, Face.DOWN, false);
        check(c.y() + c.sy() == 1 && c.sx() == 1 && Math.abs(c.sz() - 0.32) < 1e-9, "ceiling strip touches the ceiling, runs along x");
        Box cz = LightModel.place(housing, Face.DOWN, true);
        check(cz.sz() == 1 && Math.abs(cz.sx() - 0.32) < 1e-9, "ceiling strip along z when asked");
        Box fl = LightModel.place(housing, Face.UP, false);
        check(fl.y() == 0, "floor light sits on the floor");
        Box n = LightModel.place(housing, Face.NORTH, false);
        check(n.z() + n.sz() == 1 && n.sx() == 1 && Math.abs(n.sy() - 0.32) < 1e-9, "light on a wall to the south: against z=1, runs along x");
        Box s = LightModel.place(housing, Face.SOUTH, false);
        check(s.z() == 0, "light on a wall to the north: against z=0");
        Box w = LightModel.place(housing, Face.WEST, false);
        check(w.x() + w.sx() == 1 && w.sz() == 1, "light on a wall to the east: against x=1, runs along z");
        Box e = LightModel.place(housing, Face.EAST, false);
        check(e.x() == 0 && e.sz() == 1, "light on a wall to the west: against x=0, runs along z");
        System.out.println(LightModel.TYPES.keySet());
    }
}
