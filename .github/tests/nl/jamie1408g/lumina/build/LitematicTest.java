package nl.jamie1408g.lumina.build;

import java.io.FileInputStream;

/** Reads a small .litematic (two regions, one with a negative size, values spanning two longs). */
public class LitematicTest {
    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            System.exit(1);
        }
    }

    public static void main(String[] a) throws Exception {
        Litematic l;
        try (FileInputStream in = new FileInputStream(a[0])) {
            l = Litematic.read(in, 100000);
        }
        check(l.name.equals("Test house"), "name: " + l.name);
        check(l.count == 55, "55 blocks (no air): " + l.count);
        check(l.palette.contains("minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]"), "stairs with their properties");
        boolean torch = false, glassB = true;
        int b = 0;
        for (int i = 0; i < l.count; i++) {
            String st = l.palette.get(l.states[i]);
            if (st.equals("minecraft:torch")) {
                torch = l.xs[i] == 2 && l.ys[i] == 1 && l.zs[i] == 1;
            }
            if (l.xs[i] >= 9) {
                b++;
                glassB &= st.equals("minecraft:glass") && l.xs[i] <= 10 && l.zs[i] >= 9 && l.zs[i] <= 10 && l.ys[i] <= 1;
            }
            if (l.ys[i] == 0 && l.xs[i] < 5) {
                check(st.equals("minecraft:stone"), "floor is stone at " + l.xs[i] + " " + l.zs[i]);
            }
        }
        check(torch, "torch at 2 1 1");
        check(b == 8 && glassB, "region with a negative size: 8 glass at x 9-10, z 9-10");
        check(l.minX == 0 && l.maxX == 10 && l.maxY == 2, "bounds");
        try {
            try (FileInputStream in = new FileInputStream(a[0])) {
                Litematic.read(in, 10);
            }
            check(false, "too big refused");
        } catch (java.io.IOException e) {
            check(true, "too big refused");
        }
        System.out.println("litematic ok");
    }
}
