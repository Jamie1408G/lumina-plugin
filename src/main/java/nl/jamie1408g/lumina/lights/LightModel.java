package nl.jamie1408g.lumina.lights;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The light fixtures Lumina can place, as boxes inside one block. Plain Java (no Bukkit), so the
 * shapes can be tested on their own.
 *
 * <p>Every fixture is drawn the same way: as if it hangs from a ceiling, with the ceiling at the
 * top of the block (local y = 1) and a strip running along local x. {@link #place} turns those
 * boxes for the side of the block the light is put on (ceiling, floor or wall) and, on ceilings and
 * floors, for which way the strip runs. All turns are quarter turns, so boxes stay boxes.
 */
public final class LightModel {

    private LightModel() {
    }

    /** One box of a fixture, in the hanging-from-the-ceiling frame. Glowing parts are drawn at full brightness. */
    public record Part(String material, boolean glow, double x0, double x1, double y0, double y1, double z0, double z1) {
    }

    public record Type(String name, String title, List<Part> parts) {
    }

    /** Where a part ends up inside the fixture's block: corner and size. */
    public record Box(double x, double y, double z, double sx, double sy, double sz) {
    }

    /** The side of the solid block the light is put on (DOWN = under a ceiling, UP = on a floor). */
    public enum Face { DOWN, UP, NORTH, SOUTH, EAST, WEST }

    private static Part p(String material, boolean glow, double x0, double x1, double y0, double y1, double z0, double z1) {
        return new Part(material, glow, x0, x1, y0, y1, z0, z1);
    }

    // Strips run the whole block (0 to 1) so a row of them is one unbroken line. Translucent lenses
    // stop just short of the ends so neighbours don't flicker where they touch.
    public static final Map<String, Type> TYPES = new LinkedHashMap<>();

    static {
        add("strip", "Sleek LED strip, cool white with an aqua glass lens (MRT platform style)", List.of(
                p("light_gray_concrete", false, 0, 1, 0.955, 1, 0.34, 0.66),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.37, 0.63),
                p("white_concrete", true, 0, 1, 0.93, 0.95, 0.42, 0.58)));
        add("strip-warm", "LED strip, warm white with a frosted lens", List.of(
                p("light_gray_concrete", false, 0, 1, 0.955, 1, 0.34, 0.66),
                p("white_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.37, 0.63),
                p("smooth_sandstone", true, 0, 1, 0.93, 0.95, 0.42, 0.58)));
        add("panel", "Square ceiling panel, cool white with an aqua glass edge", List.of(
                p("light_gray_concrete", false, 0.04, 0.96, 0.955, 1, 0.04, 0.96),
                p("light_blue_stained_glass", true, 0.07, 0.93, 0.925, 0.955, 0.07, 0.93),
                p("white_concrete", true, 0.12, 0.88, 0.93, 0.95, 0.12, 0.88)));
        add("downlight", "Small recessed downlight, cool white", List.of(
                p("light_gray_concrete", false, 0.30, 0.70, 0.95, 1, 0.30, 0.70),
                p("white_concrete", true, 0.36, 0.64, 0.94, 0.95, 0.36, 0.64)));
        add("napier", "Napier style: warm light line between two timber fins (botanical)", List.of(
                p("gray_concrete", false, 0, 1, 0.97, 1, 0.26, 0.74),
                p("stripped_oak_wood", false, 0, 1, 0.78, 1, 0.16, 0.26),
                p("stripped_oak_wood", false, 0, 1, 0.78, 1, 0.74, 0.84),
                p("smooth_sandstone", true, 0, 1, 0.945, 0.97, 0.38, 0.62)));
        add("lentor", "Lentor style: cool white line in a sage green housing (greenery)", List.of(
                p("lime_terracotta", false, 0, 1, 0.95, 1, 0.28, 0.72),
                p("white_concrete", true, 0, 1, 0.93, 0.95, 0.38, 0.62)));
        add("katong", "Katong Park style: warm yellow line in an earthy terracotta housing", List.of(
                p("terracotta", false, 0, 1, 0.95, 1, 0.30, 0.70),
                p("smooth_sandstone", true, 0, 1, 0.93, 0.95, 0.40, 0.60)));
    }

    private static void add(String name, String title, List<Part> parts) {
        TYPES.put(name, new Type(name, title, parts));
    }

    /**
     * Where a part goes inside the fixture's block. {@code alongZ}: on a ceiling or floor, the strip
     * runs north-south instead of east-west (walls always run along the wall).
     */
    public static Box place(Part part, Face face, boolean alongZ) {
        double[] a = map(part.x0(), part.y0(), part.z0(), face, alongZ);
        double[] b = map(part.x1(), part.y1(), part.z1(), face, alongZ);
        double x = Math.min(a[0], b[0]);
        double y = Math.min(a[1], b[1]);
        double z = Math.min(a[2], b[2]);
        return new Box(x, y, z, Math.max(a[0], b[0]) - x, Math.max(a[1], b[1]) - y, Math.max(a[2], b[2]) - z);
    }

    private static double[] map(double lx, double ly, double lz, Face face, boolean alongZ) {
        if (alongZ && (face == Face.DOWN || face == Face.UP)) {
            double t = lx;
            lx = lz;
            lz = t;
        }
        return switch (face) {
            case DOWN -> new double[]{lx, ly, lz};          // hangs from the block above: mount at the top
            case UP -> new double[]{lx, 1 - ly, lz};        // stands on the block below: mount at the bottom
            case NORTH -> new double[]{lx, lz, ly};         // on a wall to the south: mount at z = 1
            case SOUTH -> new double[]{lx, lz, 1 - ly};     // on a wall to the north: mount at z = 0
            case WEST -> new double[]{ly, lz, lx};          // on a wall to the east: mount at x = 1
            case EAST -> new double[]{1 - ly, lz, lx};      // on a wall to the west: mount at x = 0
        };
    }
}
