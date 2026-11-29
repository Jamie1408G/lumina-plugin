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

    /**
     * A fixture. {@code group}: how /lumina light list sorts it. {@code where}: the surface it is
     * made for. {@code level}: its light level when none is given.
     */
    public record Type(String name, String title, List<Part> parts, Group group, Where where, int level) {
    }

    /** Station and building lighting, backlit wood accents, or decoration. */
    public enum Group { STATIONS, WOOD, DECO }

    /** The surface a fixture is made for. Station lights go anywhere; most decoration has one right way up. */
    public enum Where {
        ANY, CEILING, WALL, FLOOR, CEILING_WALL;

        public boolean fits(Face face) {
            return switch (this) {
                case ANY -> true;
                case CEILING -> face == Face.DOWN;
                case CEILING_WALL -> face != Face.UP;
                case FLOOR -> face == Face.UP;
                case WALL -> face != Face.DOWN && face != Face.UP;
            };
        }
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

        // ---------- Frutiger Aero: glossy glass, aqua and sky blue, white, chrome, a bit of lime ----------
        add("aero-wide", "Aero: wide white strip behind a big aqua glass lens", List.of(
                p("light_gray_concrete", false, 0, 1, 0.955, 1, 0.22, 0.78),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.25, 0.75),
                p("white_concrete", true, 0, 1, 0.93, 0.95, 0.30, 0.70)));
        add("aero-slim", "Aero: pencil-thin white line with an aqua sheen, in a white housing", List.of(
                p("smooth_quartz", false, 0, 1, 0.97, 1, 0.43, 0.57),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.955, 0.97, 0.45, 0.55),
                p("white_concrete", true, 0, 1, 0.958, 0.97, 0.47, 0.53)));
        add("aero-double", "Aero: two parallel white lines under one aqua glass lens", List.of(
                p("light_gray_concrete", false, 0, 1, 0.955, 1, 0.22, 0.78),
                p("white_concrete", true, 0, 1, 0.935, 0.955, 0.28, 0.40),
                p("white_concrete", true, 0, 1, 0.935, 0.955, 0.60, 0.72),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.93, 0.955, 0.25, 0.75)));
        add("aero-chrome", "Aero: chrome housing, white line, aqua glass lens", List.of(
                p("iron_block", false, 0, 1, 0.955, 1, 0.30, 0.70),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.34, 0.66),
                p("white_concrete", true, 0, 1, 0.93, 0.95, 0.42, 0.58)));
        add("aero-cyan", "Aero: white line behind a deep cyan glass lens", List.of(
                p("light_gray_concrete", false, 0, 1, 0.955, 1, 0.34, 0.66),
                p("cyan_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.37, 0.63),
                p("white_concrete", true, 0, 1, 0.93, 0.95, 0.42, 0.58)));
        add("aero-lime", "Aero: white line behind a lime glass lens, white housing (eco-tech)", List.of(
                p("smooth_quartz", false, 0, 1, 0.955, 1, 0.34, 0.66),
                p("lime_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.37, 0.63),
                p("white_concrete", true, 0, 1, 0.93, 0.95, 0.42, 0.58)));
        add("aero-sky", "Aero: sky gradient, white centre with sky blue bands either side", List.of(
                p("white_concrete", false, 0, 1, 0.955, 1, 0.20, 0.80),
                p("light_blue_concrete", true, 0, 1, 0.94, 0.955, 0.28, 0.40),
                p("light_blue_concrete", true, 0, 1, 0.94, 0.955, 0.60, 0.72),
                p("white_concrete", true, 0, 1, 0.935, 0.955, 0.40, 0.60)));
        add("aero-neon", "Aero night: dark housing with two glowing aqua neon edges", List.of(
                p("gray_concrete", false, 0, 1, 0.955, 1, 0.30, 0.70),
                p("light_blue_concrete", true, 0, 1, 0.945, 0.955, 0.32, 0.38),
                p("light_blue_concrete", true, 0, 1, 0.945, 0.955, 0.62, 0.68)));
        add("aero-ice", "Aero: glossy blue ice diffuser in a white housing", List.of(
                p("smooth_quartz", false, 0, 1, 0.955, 1, 0.32, 0.68),
                p("blue_ice", true, 0, 1, 0.925, 0.955, 0.35, 0.65)));
        add("aero-sea", "Aero: shimmering sea lantern line in chrome, aqua lens", List.of(
                p("iron_block", false, 0, 1, 0.955, 1, 0.32, 0.68),
                p("sea_lantern", true, 0, 1, 0.93, 0.955, 0.38, 0.62),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.35, 0.65)));
        add("aero-pearl", "Aero: pearly white glow behind frosted glass", List.of(
                p("smooth_quartz", false, 0, 1, 0.955, 1, 0.34, 0.66),
                p("pearlescent_froglight", true, 0, 1, 0.93, 0.955, 0.40, 0.60),
                p("white_stained_glass", true, 0.0005, 0.9995, 0.925, 0.955, 0.37, 0.63)));
        add("aero-gem", "Aero: glossy aqua gem line in chrome", List.of(
                p("iron_block", false, 0, 1, 0.955, 1, 0.34, 0.66),
                p("diamond_block", true, 0, 1, 0.93, 0.955, 0.38, 0.62)));
        add("aero-bubble", "Aero: thin white line with three glossy aqua bubbles per block", List.of(
                p("light_gray_concrete", false, 0, 1, 0.96, 1, 0.36, 0.64),
                p("white_concrete", true, 0, 1, 0.95, 0.96, 0.44, 0.56),
                p("light_blue_stained_glass", true, 0.08, 0.25, 0.90, 0.95, 0.39, 0.61),
                p("light_blue_stained_glass", true, 0.42, 0.58, 0.90, 0.95, 0.39, 0.61),
                p("light_blue_stained_glass", true, 0.75, 0.92, 0.90, 0.95, 0.39, 0.61)));
        add("aero-float", "Aero: strip floating under the ceiling on a chrome hanger, glowing up and down", List.of(
                p("iron_block", false, 0.47, 0.53, 0.84, 1, 0.47, 0.53),
                p("smooth_quartz", false, 0, 1, 0.80, 0.84, 0.38, 0.62),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.84, 0.85, 0.40, 0.60),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.775, 0.80, 0.40, 0.60),
                p("white_concrete", true, 0, 1, 0.78, 0.80, 0.43, 0.57)));
        add("aero-tube", "Aero: round-looking glass tube light hanging on a chrome rod", List.of(
                p("iron_block", false, 0.47, 0.53, 0.82, 1, 0.47, 0.53),
                p("white_concrete", true, 0, 1, 0.71, 0.79, 0.45, 0.55),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.68, 0.82, 0.44, 0.56),
                p("light_blue_stained_glass", true, 0.001, 0.999, 0.70, 0.80, 0.39, 0.61)));
        add("aero-tiles", "Aero: square panel of four aqua glass tiles with white light between", List.of(
                p("smooth_quartz", false, 0.04, 0.96, 0.96, 1, 0.04, 0.96),
                p("white_concrete", true, 0.10, 0.90, 0.945, 0.96, 0.10, 0.90),
                p("light_blue_stained_glass", true, 0.08, 0.48, 0.935, 0.96, 0.08, 0.48),
                p("light_blue_stained_glass", true, 0.52, 0.92, 0.935, 0.96, 0.08, 0.48),
                p("light_blue_stained_glass", true, 0.08, 0.48, 0.935, 0.96, 0.52, 0.92),
                p("light_blue_stained_glass", true, 0.52, 0.92, 0.935, 0.96, 0.52, 0.92)));
        add("aero-ice-panel", "Aero: square glossy blue ice panel in a white frame", List.of(
                p("smooth_quartz", false, 0.04, 0.96, 0.955, 1, 0.04, 0.96),
                p("blue_ice", true, 0.10, 0.90, 0.93, 0.955, 0.10, 0.90)));
        add("aero-ring", "Aero: square ring of white light around an aqua glass centre", List.of(
                p("light_gray_concrete", false, 0.10, 0.90, 0.96, 1, 0.10, 0.90),
                p("white_concrete", true, 0.15, 0.85, 0.945, 0.96, 0.15, 0.25),
                p("white_concrete", true, 0.15, 0.85, 0.945, 0.96, 0.75, 0.85),
                p("white_concrete", true, 0.15, 0.25, 0.945, 0.96, 0.25, 0.75),
                p("white_concrete", true, 0.75, 0.85, 0.945, 0.96, 0.25, 0.75),
                p("light_blue_stained_glass", true, 0.25, 0.75, 0.95, 0.96, 0.25, 0.75)));

        // ---------- From the Lumina station picture ----------
        add("aero-line", "Aero: very thin, very bright white line flush in a white ceiling", List.of(
                p("smooth_quartz", false, 0, 1, 0.985, 1, 0.44, 0.56),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.97, 0.985, 0.455, 0.545),
                p("white_concrete", true, 0, 1, 0.973, 0.985, 0.475, 0.525)));
        add("aero-downlight", "Aero: round recessed downlight in a white ceiling", List.of(
                p("smooth_quartz", false, 0.32, 0.68, 0.96, 1, 0.38, 0.62),
                p("smooth_quartz", false, 0.38, 0.62, 0.96, 1, 0.32, 0.68),
                p("white_concrete", true, 0.37, 0.63, 0.95, 0.96, 0.42, 0.58),
                p("white_concrete", true, 0.42, 0.58, 0.95, 0.96, 0.37, 0.63)));
        add("aero-cove", "Aero: cove edge, bright sky blue fading to a white line (ceiling channels)", List.of(
                p("smooth_quartz", false, 0, 1, 0.96, 1, 0.15, 0.85),
                p("light_blue_concrete", true, 0, 1, 0.945, 0.96, 0.18, 0.32),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.945, 0.96, 0.32, 0.46),
                p("white_concrete", true, 0, 1, 0.94, 0.96, 0.46, 0.56)));
        add("aero-green", "Aero: wide glowing lime green band with a white line beside it", List.of(
                p("smooth_quartz", false, 0, 1, 0.96, 1, 0.10, 0.90),
                p("lime_concrete", true, 0, 1, 0.945, 0.96, 0.18, 0.62),
                p("white_concrete", true, 0, 1, 0.94, 0.96, 0.66, 0.74)));
        add("aero-underglow", "Aero: blue-white glow along the bottom edge (put it on benches, planters, walls)", List.of(
                p("white_concrete", true, 0, 1, 0.95, 1, 0.02, 0.06),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.93, 1, 0, 0.09)));
        add("aero-topglow", "Aero: white-blue glow along the top edge (column tops, under the ceiling)", List.of(
                p("white_concrete", true, 0, 1, 0.95, 1, 0.94, 0.98),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.93, 1, 0.91, 1)));
        add("aero-pillar", "Aero: white band with an aqua glass lens, made for rings around pillars (/lumina light pillar)", List.of(
                p("smooth_quartz", false, 0, 1, 0.955, 1, 0.40, 0.60),
                p("light_blue_stained_glass", true, 0.0005, 0.9995, 0.93, 0.955, 0.42, 0.58),
                p("white_concrete", true, 0, 1, 0.935, 0.955, 0.46, 0.54)));
        add("aero-skypanel", "Aero: pale blue backlit ceiling tile (a row or grid makes one surface)", List.of(
                p("packed_ice", true, 0, 1, 0.97, 1, 0, 1)));

        // ---- Decoration: homes, gardens, shops, parks and the holidays ----
        // Same frame as above: local y = 1 is the surface. Under a ceiling lower y hangs further down,
        // on a floor lower y stands higher up, and on a wall lower y sticks out further while local z
        // is the height (0 = bottom).
        deco("pendant", "Pendant lamp: black shade on a cord with a warm bulb inside (kitchens, cafés, bars)", Where.CEILING, 13, List.of(
                p("black_concrete", false, 0.42, 0.58, 0.97, 1, 0.42, 0.58),
                p("black_concrete", false, 0.485, 0.515, 0.52, 0.97, 0.485, 0.515),
                p("black_concrete", false, 0.30, 0.70, 0.50, 0.52, 0.30, 0.70),
                p("black_concrete", false, 0.30, 0.70, 0.34, 0.50, 0.30, 0.32),
                p("black_concrete", false, 0.30, 0.70, 0.34, 0.50, 0.68, 0.70),
                p("black_concrete", false, 0.30, 0.32, 0.34, 0.50, 0.32, 0.68),
                p("black_concrete", false, 0.68, 0.70, 0.34, 0.50, 0.32, 0.68),
                p("smooth_sandstone", true, 0.32, 0.68, 0.49, 0.50, 0.32, 0.68),
                p("smooth_sandstone", true, 0.44, 0.56, 0.38, 0.49, 0.44, 0.56)));
        deco("globe-pendant", "Frosted glass globe on a brass rod (living rooms, hotels, lobbies)", Where.CEILING, 13, List.of(
                p("gold_block", false, 0.43, 0.57, 0.97, 1, 0.43, 0.57),
                p("gold_block", false, 0.485, 0.515, 0.66, 0.97, 0.485, 0.515),
                p("gold_block", false, 0.44, 0.56, 0.62, 0.66, 0.44, 0.56),
                p("white_stained_glass", true, 0.32, 0.68, 0.28, 0.62, 0.32, 0.68),
                p("smooth_sandstone", true, 0.40, 0.60, 0.35, 0.55, 0.40, 0.60)));
        deco("edison", "Bare Edison bulb with an amber glow on a black cord (lofts, cafés)", Where.CEILING, 11, List.of(
                p("black_concrete", false, 0.44, 0.56, 0.97, 1, 0.44, 0.56),
                p("black_concrete", false, 0.49, 0.51, 0.62, 0.97, 0.49, 0.51),
                p("gold_block", false, 0.46, 0.54, 0.55, 0.62, 0.46, 0.54),
                p("orange_stained_glass", true, 0.42, 0.58, 0.36, 0.55, 0.42, 0.58),
                p("yellow_concrete", true, 0.485, 0.515, 0.40, 0.52, 0.485, 0.515)));
        deco("chandelier", "Gold chandelier with four candles (halls, mansions, restaurants)", Where.CEILING, 14, List.of(
                p("gold_block", false, 0.42, 0.58, 0.97, 1, 0.42, 0.58),
                p("gold_block", false, 0.475, 0.525, 0.54, 0.97, 0.475, 0.525),
                p("gold_block", false, 0.42, 0.58, 0.46, 0.54, 0.42, 0.58),
                p("gold_block", false, 0.12, 0.88, 0.48, 0.52, 0.475, 0.525),
                p("gold_block", false, 0.475, 0.525, 0.48, 0.52, 0.12, 0.42),
                p("gold_block", false, 0.475, 0.525, 0.48, 0.52, 0.58, 0.88),
                p("white_concrete", false, 0.125, 0.175, 0.52, 0.66, 0.475, 0.525),
                p("white_concrete", false, 0.825, 0.875, 0.52, 0.66, 0.475, 0.525),
                p("white_concrete", false, 0.475, 0.525, 0.52, 0.66, 0.125, 0.175),
                p("white_concrete", false, 0.475, 0.525, 0.52, 0.66, 0.825, 0.875),
                p("yellow_concrete", true, 0.135, 0.165, 0.66, 0.73, 0.485, 0.515),
                p("yellow_concrete", true, 0.835, 0.865, 0.66, 0.73, 0.485, 0.515),
                p("yellow_concrete", true, 0.485, 0.515, 0.66, 0.73, 0.135, 0.165),
                p("yellow_concrete", true, 0.485, 0.515, 0.66, 0.73, 0.835, 0.865)));
        deco("dome-light", "Flush frosted ceiling dome (homes, offices, hallways)", Where.CEILING, 14, List.of(
                p("smooth_quartz", false, 0.24, 0.76, 0.98, 1, 0.24, 0.76),
                p("white_stained_glass", true, 0.26, 0.74, 0.90, 0.98, 0.26, 0.74),
                p("white_concrete", true, 0.30, 0.70, 0.92, 0.96, 0.30, 0.70),
                p("white_concrete", true, 0.34, 0.66, 0.87, 0.90, 0.34, 0.66)));
        deco("paper-lantern", "Red paper lantern with gold caps and a tassel (festivals, Chinatown, Chinese New Year)", Where.CEILING, 12, List.of(
                p("gold_block", false, 0.485, 0.515, 0.80, 1, 0.485, 0.515),
                p("gold_block", false, 0.38, 0.62, 0.74, 0.80, 0.38, 0.62),
                p("red_concrete", true, 0.30, 0.70, 0.40, 0.74, 0.30, 0.70),
                p("gold_block", false, 0.295, 0.705, 0.565, 0.575, 0.295, 0.705),
                p("gold_block", false, 0.38, 0.62, 0.34, 0.40, 0.38, 0.62),
                p("red_concrete", false, 0.475, 0.525, 0.16, 0.34, 0.475, 0.525)));
        deco("paper-lantern-white", "White paper lantern with black caps (Japanese style: izakayas, streets, gardens)", Where.CEILING, 12, List.of(
                p("black_concrete", false, 0.485, 0.515, 0.84, 1, 0.485, 0.515),
                p("black_concrete", false, 0.36, 0.64, 0.78, 0.84, 0.36, 0.64),
                p("white_concrete", true, 0.30, 0.70, 0.36, 0.78, 0.30, 0.70),
                p("black_concrete", false, 0.36, 0.64, 0.30, 0.36, 0.36, 0.64)));
        deco("cafe-lights", "Café string lights: warm globe bulbs hanging from a black cord (terraces, pergolas, markets)", Where.CEILING, 12, List.of(
                p("black_concrete", false, 0, 1, 0.975, 1, 0.485, 0.515),
                p("black_concrete", false, 0.238, 0.262, 0.86, 0.975, 0.488, 0.512),
                p("black_concrete", false, 0.21, 0.29, 0.82, 0.86, 0.46, 0.54),
                p("yellow_stained_glass", true, 0.17, 0.33, 0.66, 0.82, 0.42, 0.58),
                p("smooth_sandstone", true, 0.22, 0.28, 0.70, 0.78, 0.47, 0.53),
                p("black_concrete", false, 0.738, 0.762, 0.86, 0.975, 0.488, 0.512),
                p("black_concrete", false, 0.71, 0.79, 0.82, 0.86, 0.46, 0.54),
                p("yellow_stained_glass", true, 0.67, 0.83, 0.66, 0.82, 0.42, 0.58),
                p("smooth_sandstone", true, 0.72, 0.78, 0.70, 0.78, 0.47, 0.53)));
        deco("icicles", "Icicle lights: white and ice-blue drops of different lengths (under roof edges, balconies)", Where.CEILING, 10, List.of(
                p("white_concrete", false, 0, 1, 0.985, 1, 0.48, 0.52),
                p("white_concrete", true, 0.06, 0.11, 0.72, 0.985, 0.475, 0.525),
                p("light_blue_concrete", true, 0.31, 0.36, 0.84, 0.985, 0.475, 0.525),
                p("white_concrete", true, 0.56, 0.61, 0.64, 0.985, 0.475, 0.525),
                p("light_blue_concrete", true, 0.80, 0.85, 0.78, 0.985, 0.475, 0.525)));
        deco("fairy", "Fairy lights: thin black cord with tiny warm bulbs (rows on any surface: shelves, beds, trees)", Where.ANY, 9, List.of(
                p("black_concrete", false, 0, 1, 0.985, 1, 0.49, 0.51),
                p("smooth_sandstone", true, 0.08, 0.15, 0.945, 0.985, 0.465, 0.535),
                p("smooth_sandstone", true, 0.33, 0.40, 0.945, 0.985, 0.465, 0.535),
                p("smooth_sandstone", true, 0.58, 0.65, 0.945, 0.985, 0.465, 0.535),
                p("smooth_sandstone", true, 0.83, 0.90, 0.945, 0.985, 0.465, 0.535)));
        deco("party-lights", "Party lights: red, yellow, green and blue bulbs on a black cord (gardens, terraces, fairs)", Where.ANY, 10, List.of(
                p("black_concrete", false, 0, 1, 0.985, 1, 0.485, 0.515),
                p("red_concrete", true, 0.08, 0.17, 0.90, 0.985, 0.455, 0.545),
                p("yellow_concrete", true, 0.33, 0.42, 0.90, 0.985, 0.455, 0.545),
                p("lime_concrete", true, 0.58, 0.67, 0.90, 0.985, 0.455, 0.545),
                p("light_blue_concrete", true, 0.83, 0.92, 0.90, 0.985, 0.455, 0.545)));
        deco("xmas-lights", "Christmas lights: big red, green, blue and orange bulbs on a green cord (roofs, windows, trees)", Where.ANY, 10, List.of(
                p("green_concrete", false, 0, 1, 0.98, 1, 0.48, 0.52),
                p("red_concrete", true, 0.09, 0.16, 0.86, 0.98, 0.465, 0.535),
                p("lime_concrete", true, 0.34, 0.41, 0.86, 0.98, 0.465, 0.535),
                p("blue_concrete", true, 0.59, 0.66, 0.86, 0.98, 0.465, 0.535),
                p("orange_concrete", true, 0.84, 0.91, 0.86, 0.98, 0.465, 0.535)));
        deco("garland", "Christmas garland: green swag with red and gold lights (walls, railings, fireplaces, doors)", Where.ANY, 9, List.of(
                p("moss_block", false, 0, 1, 0.88, 1, 0.40, 0.60),
                p("moss_block", false, 0.25, 0.75, 0.88, 0.99, 0.32, 0.40),
                p("red_concrete", true, 0.10, 0.16, 0.86, 0.88, 0.50, 0.56),
                p("gold_block", true, 0.30, 0.36, 0.86, 0.88, 0.38, 0.44),
                p("red_concrete", true, 0.62, 0.68, 0.86, 0.88, 0.38, 0.44),
                p("gold_block", true, 0.84, 0.90, 0.86, 0.88, 0.50, 0.56)));
        deco("neon-pink", "Neon tube, pink (shop fronts, bars, arcades, bedrooms)", Where.ANY, 10, neon("pink"));
        deco("neon-purple", "Neon tube, purple (shop fronts, bars, arcades, bedrooms)", Where.ANY, 10, neon("purple"));
        deco("neon-red", "Neon tube, red (shop fronts, bars, diners)", Where.ANY, 10, neon("red"));
        deco("neon-orange", "Neon tube, warm orange (shop fronts, bars, diners)", Where.ANY, 10, neon("orange"));
        deco("sconce", "Modern wall sconce: black cylinder washing light up and down the wall (homes, hotels, corridors)", Where.WALL, 12, List.of(
                p("black_concrete", false, 0.44, 0.56, 0.975, 1, 0.30, 0.70),
                p("black_concrete", false, 0.40, 0.60, 0.80, 0.975, 0.40, 0.62),
                p("smooth_sandstone", true, 0.42, 0.58, 0.82, 0.955, 0.62, 0.63),
                p("smooth_sandstone", true, 0.42, 0.58, 0.82, 0.955, 0.39, 0.40),
                p("white_stained_glass", true, 0.43, 0.57, 0.993, 0.997, 0.70, 0.98),
                p("white_stained_glass", true, 0.43, 0.57, 0.993, 0.997, 0.02, 0.30)));
        deco("wall-lantern", "Classic black porch lantern on a wall bracket (front doors, old streets, courtyards)", Where.WALL, 12, List.of(
                p("black_concrete", false, 0.42, 0.58, 0.97, 1, 0.62, 0.92),
                p("black_concrete", false, 0.47, 0.53, 0.58, 0.97, 0.84, 0.88),
                p("black_concrete", false, 0.47, 0.53, 0.55, 0.61, 0.76, 0.84),
                p("black_concrete", false, 0.35, 0.65, 0.43, 0.73, 0.70, 0.76),
                p("yellow_stained_glass", true, 0.38, 0.62, 0.46, 0.70, 0.32, 0.70),
                p("smooth_sandstone", true, 0.46, 0.54, 0.54, 0.62, 0.40, 0.58),
                p("black_concrete", false, 0.37, 0.63, 0.45, 0.71, 0.28, 0.32),
                p("black_concrete", false, 0.37, 0.39, 0.45, 0.47, 0.32, 0.70),
                p("black_concrete", false, 0.61, 0.63, 0.45, 0.47, 0.32, 0.70),
                p("black_concrete", false, 0.37, 0.39, 0.69, 0.71, 0.32, 0.70),
                p("black_concrete", false, 0.61, 0.63, 0.69, 0.71, 0.32, 0.70)));
        deco("step-light", "Low step light: small black plate with light pointing down (stairs, paths, decks)", Where.WALL, 8, List.of(
                p("black_concrete", false, 0.34, 0.66, 0.965, 1, 0.14, 0.30),
                p("smooth_sandstone", true, 0.37, 0.63, 0.96, 0.965, 0.17, 0.21)));
        deco("table-lamp", "Table lamp: cream shade on a brass stem (put it on a table, desk or nightstand)", Where.FLOOR, 12, List.of(
                p("smooth_quartz", false, 0.40, 0.60, 0.94, 1, 0.40, 0.60),
                p("gold_block", false, 0.475, 0.525, 0.62, 0.94, 0.475, 0.525),
                p("smooth_sandstone", true, 0.30, 0.70, 0.34, 0.62, 0.30, 0.70),
                p("gold_block", false, 0.47, 0.53, 0.30, 0.34, 0.47, 0.53)));
        deco("floor-lamp", "Floor lamp: tall black pole with a cream shade (living rooms, bedrooms, lobbies)", Where.FLOOR, 13, List.of(
                p("black_concrete", false, 0.38, 0.62, 0.96, 1, 0.38, 0.62),
                p("black_concrete", false, 0.48, 0.52, 0.21, 0.96, 0.48, 0.52),
                p("smooth_sandstone", true, 0.32, 0.68, 0.01, 0.21, 0.32, 0.68)));
        deco("lava-lamp", "Lava lamp: purple glass with orange blobs (bedrooms, arcades, retro shops)", Where.FLOOR, 9, List.of(
                p("gray_concrete", false, 0.40, 0.60, 0.86, 1, 0.40, 0.60),
                p("purple_stained_glass", true, 0.42, 0.58, 0.36, 0.86, 0.42, 0.58),
                p("orange_concrete", true, 0.46, 0.54, 0.70, 0.80, 0.46, 0.54),
                p("orange_concrete", true, 0.45, 0.53, 0.48, 0.56, 0.47, 0.55),
                p("gray_concrete", false, 0.43, 0.57, 0.30, 0.36, 0.43, 0.57)));
        deco("bollard", "Garden bollard: dark post with a warm glowing band (paths, parks, driveways)", Where.FLOOR, 11, List.of(
                p("gray_concrete", false, 0.40, 0.60, 0.38, 1, 0.40, 0.60),
                p("smooth_sandstone", true, 0.405, 0.595, 0.28, 0.38, 0.405, 0.595),
                p("gray_concrete", false, 0.38, 0.62, 0.24, 0.28, 0.38, 0.62)));
        deco("post-lantern", "Park lantern for the top of a fence or wall post (parks, bridges, old towns)", Where.FLOOR, 13, List.of(
                p("black_concrete", false, 0.40, 0.60, 0.92, 1, 0.40, 0.60),
                p("yellow_stained_glass", true, 0.34, 0.66, 0.50, 0.92, 0.34, 0.66),
                p("smooth_sandstone", true, 0.44, 0.56, 0.58, 0.84, 0.44, 0.56),
                p("black_concrete", false, 0.33, 0.35, 0.50, 0.92, 0.33, 0.35),
                p("black_concrete", false, 0.65, 0.67, 0.50, 0.92, 0.33, 0.35),
                p("black_concrete", false, 0.33, 0.35, 0.50, 0.92, 0.65, 0.67),
                p("black_concrete", false, 0.65, 0.67, 0.50, 0.92, 0.65, 0.67),
                p("black_concrete", false, 0.30, 0.70, 0.44, 0.50, 0.30, 0.70),
                p("black_concrete", false, 0.40, 0.60, 0.38, 0.44, 0.40, 0.60),
                p("black_concrete", false, 0.47, 0.53, 0.30, 0.38, 0.47, 0.53)));
        deco("globe-post", "Round white globe lamp for the top of a post (promenades, plazas, parks)", Where.FLOOR, 13, List.of(
                p("black_concrete", false, 0.40, 0.60, 0.88, 1, 0.40, 0.60),
                p("white_stained_glass", true, 0.28, 0.72, 0.44, 0.88, 0.28, 0.72),
                p("white_concrete", true, 0.38, 0.62, 0.54, 0.78, 0.38, 0.62)));
        deco("uplight", "Ground spotlight: flush light shining up (facades, trees, statues, fountains)", Where.FLOOR, 12, List.of(
                p("gray_concrete", false, 0.32, 0.68, 0.975, 1, 0.32, 0.68),
                p("white_concrete", true, 0.36, 0.64, 0.97, 0.975, 0.36, 0.64)));
        deco("xmas-star", "Gold Christmas star for the top of a tree (put it on the top leaves)", Where.FLOOR, 12, List.of(
                p("gold_block", false, 0.47, 0.53, 0.70, 1, 0.47, 0.53),
                p("gold_block", true, 0.38, 0.62, 0.28, 0.52, 0.44, 0.56),
                p("gold_block", true, 0.45, 0.55, 0.08, 0.70, 0.46, 0.54),
                p("gold_block", true, 0.18, 0.82, 0.36, 0.44, 0.46, 0.54),
                p("gold_block", true, 0.46, 0.54, 0.36, 0.44, 0.18, 0.82),
                p("gold_block", true, 0.31, 0.39, 0.21, 0.29, 0.47, 0.53),
                p("gold_block", true, 0.61, 0.69, 0.21, 0.29, 0.47, 0.53),
                p("gold_block", true, 0.31, 0.39, 0.51, 0.59, 0.47, 0.53),
                p("gold_block", true, 0.61, 0.69, 0.51, 0.59, 0.47, 0.53)));
    }

    /** A neon tube in two clips: a coloured glass glow round a bright core. */
    private static List<Part> neon(String colour) {
        return List.of(
                p("gray_concrete", false, 0.18, 0.24, 0.955, 1, 0.46, 0.54),
                p("gray_concrete", false, 0.76, 0.82, 0.955, 1, 0.46, 0.54),
                p(colour + "_stained_glass", true, 0.0005, 0.9995, 0.89, 0.955, 0.45, 0.55),
                p(colour + "_concrete", true, 0, 1, 0.905, 0.94, 0.475, 0.525));
    }

    private static void add(String name, String title, List<Part> parts) {
        TYPES.put(name, new Type(name, title, parts, Group.STATIONS, Where.ANY, 15));
    }

    private static void deco(String name, String title, Where where, int level, List<Part> parts) {
        TYPES.put(name, new Type(name, title, parts, Group.DECO, where, level));
    }

    // ---- Wood accents: every kind of planks, with light glowing behind or between the wood ----
    // Each covers the whole face of its block, so a row or a grid makes one surface. Named
    // <wood>-<style>, e.g. oak-slats or dark-oak-coffer.

    /** The woods: name in the type, planks block. */
    public static final Map<String, String> WOODS = new LinkedHashMap<>();
    /** The styles: name in the type, what it looks like. */
    public static final Map<String, String> WOOD_STYLES = new LinkedHashMap<>();

    static {
        for (String wood : List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry",
                "pale_oak", "bamboo", "crimson", "warped")) {
            WOODS.put(wood.replace('_', '-'), wood + "_planks");
        }
        WOOD_STYLES.put("slats", "thin slats along the row with warm light between them (on walls: lying down)");
        WOOD_STYLES.put("slats-across", "thin slats across the row with warm light between them (on walls: standing up, like timber cladding)");
        WOOD_STYLES.put("baffles", "two deep fins with warm light behind them (Napier and Lentor style ceilings)");
        WOOD_STYLES.put("coffer", "wooden frame round a glowing panel (a grid makes a coffered ceiling)");
        WOOD_STYLES.put("line", "wood panel with a warm light line through the middle (a row makes one long line)");
        WOOD_STYLES.put("lattice", "Japanese style lattice with soft white light behind it, like a shoji screen");
        for (Map.Entry<String, String> wood : WOODS.entrySet()) {
            String w = wood.getValue();
            String name = wood.getKey();
            String title = Character.toUpperCase(name.charAt(0)) + name.substring(1).replace('-', ' ') + ": ";
            wood(name + "-slats", title + WOOD_STYLES.get("slats"), 12, slats(w, false));
            wood(name + "-slats-across", title + WOOD_STYLES.get("slats-across"), 12, slats(w, true));
            wood(name + "-baffles", title + WOOD_STYLES.get("baffles"), 12, List.of(
                    p("smooth_sandstone", true, 0, 1, 0.985, 1, 0, 1),
                    p(w, false, 0, 1, 0.70, 0.985, 0.17, 0.33),
                    p(w, false, 0, 1, 0.70, 0.985, 0.67, 0.83)));
            wood(name + "-coffer", title + WOOD_STYLES.get("coffer"), 14, List.of(
                    p(w, false, 0, 1, 0.88, 1, 0, 0.08),
                    p(w, false, 0, 1, 0.88, 1, 0.92, 1),
                    p(w, false, 0, 0.08, 0.88, 1, 0.08, 0.92),
                    p(w, false, 0.92, 1, 0.88, 1, 0.08, 0.92),
                    p("smooth_sandstone", true, 0.08, 0.92, 0.985, 1, 0.08, 0.92)));
            wood(name + "-line", title + WOOD_STYLES.get("line"), 13, List.of(
                    p(w, false, 0, 1, 0.95, 1, 0, 0.44),
                    p(w, false, 0, 1, 0.95, 1, 0.56, 1),
                    p("smooth_sandstone", true, 0, 1, 0.975, 1, 0.44, 0.56)));
            wood(name + "-lattice", title + WOOD_STYLES.get("lattice"), 11, lattice(w));
        }
    }

    /** Four slats in front of a glowing back, along the row or across it. */
    private static List<Part> slats(String wood, boolean across) {
        List<Part> parts = new java.util.ArrayList<>();
        parts.add(p("smooth_sandstone", true, 0, 1, 0.985, 1, 0, 1));
        for (double c : new double[]{0.125, 0.375, 0.625, 0.875}) {
            parts.add(across ? p(wood, false, c - 0.08, c + 0.08, 0.93, 0.985, 0, 1)
                    : p(wood, false, 0, 1, 0.93, 0.985, c - 0.08, c + 0.08));
        }
        return List.copyOf(parts);
    }

    /** A 2 by 2 lattice in front of a white glowing back. Bars don't overlap, so nothing flickers where they cross. */
    private static List<Part> lattice(String wood) {
        List<Part> parts = new java.util.ArrayList<>();
        parts.add(p("white_concrete", true, 0, 1, 0.985, 1, 0, 1));
        double[][] bars = {{0, 0.025}, {0.475, 0.525}, {0.975, 1}};
        for (double[] b : bars) {
            parts.add(p(wood, false, 0, 1, 0.94, 0.985, b[0], b[1]));
        }
        for (double[] b : bars) {
            parts.add(p(wood, false, b[0], b[1], 0.94, 0.985, 0.025, 0.475));
            parts.add(p(wood, false, b[0], b[1], 0.94, 0.985, 0.525, 0.975));
        }
        return List.copyOf(parts);
    }

    // ---- White versions of every soft (warm) light ----
    // Same shape, the warm glow swapped for white. Named <name>-white (strip-warm becomes
    // strip-white). Coloured lights (party, Christmas, neon, lava lamp, star) keep their colours.
    private static final Map<String, String> WARM_TO_WHITE = Map.of(
            "smooth_sandstone", "white_concrete",
            "yellow_concrete", "white_concrete",
            "yellow_stained_glass", "white_stained_glass",
            "orange_stained_glass", "white_stained_glass");
    private static final List<String> COLOURED = List.of("party-lights", "xmas-lights", "garland", "neon-", "lava-lamp", "xmas-star");
    /** Names of the generated white versions (the list shows them on their warm light's line). */
    public static final java.util.Set<String> WHITE_VERSIONS = new java.util.HashSet<>();

    static {
        for (Type t : List.copyOf(TYPES.values())) {
            if (COLOURED.stream().anyMatch(c -> t.name().startsWith(c))) {
                continue;
            }
            boolean warm = false;
            List<Part> parts = new java.util.ArrayList<>();
            for (Part part : t.parts()) {
                String white = part.glow() ? WARM_TO_WHITE.get(part.material()) : null;
                warm |= white != null;
                parts.add(white == null ? part : new Part(white, true, part.x0(), part.x1(), part.y0(), part.y1(), part.z0(), part.z1()));
            }
            String name = t.name().endsWith("-warm") ? t.name().substring(0, t.name().length() - 5) + "-white" : t.name() + "-white";
            if (!warm || TYPES.containsKey(name)) {
                continue;
            }
            String title = t.title().replace("warm white", "white").replace("warm yellow", "white").replace("Warm ", "White ")
                    .replace("warm ", "white ").replace("an amber", "a white").replace("amber", "white").replace("cream", "white");
            if (title.equals(t.title())) {
                title += " (white light)";
            }
            TYPES.put(name, new Type(name, title, List.copyOf(parts), t.group(), t.where(), t.level()));
            WHITE_VERSIONS.add(name);
        }
    }

    /** The white version of a light, if it has one. */
    public static String whiteOf(String name) {
        String white = name.endsWith("-warm") ? name.substring(0, name.length() - 5) + "-white" : name + "-white";
        return WHITE_VERSIONS.contains(white) ? white : null;
    }

    private static void wood(String name, String title, int level, List<Part> parts) {
        TYPES.put(name, new Type(name, title, parts, Group.WOOD, Where.CEILING_WALL, level));
    }

    /**
     * Where a part goes inside the fixture's block. {@code alongZ}: on a ceiling or floor, the strip
     * runs north-south instead of east-west (walls always run along the wall).
     */
    public static Box place(Part part, Face face, boolean alongZ) {
        return place(part, face, alongZ, Wrap.NONE, Wrap.NONE, 0);
    }

    /** How far the type's deepest part stands off the wall. */
    public static double depth(Type type) {
        double depth = 0;
        for (Part part : type.parts()) {
            depth = Math.max(depth, 1 - part.y0());
        }
        return depth;
    }

    /**
     * How a part runs on past the start or end of its block at an outer corner of a pillar ring.
     * OUTER: as far as the part's front (on the piece that covers the corner). INNER: as far as the
     * part's back, for parts that float off the wall (on the piece that meets it). Together they
     * close the corner without a gap or an overlap. TRIM: stops short of an inside corner by the
     * deepest part of the type, so it meets the light on the other wall without poking through it.
     */
    public enum Wrap { NONE, INNER, OUTER, TRIM }

    /** Like {@link #place(Part, Face, boolean)}, but a part that reaches the start (local x = 0) or end (x = 1) can wrap a corner. */
    public static Box place(Part part, Face face, boolean alongZ, Wrap start, Wrap end, double typeDepth) {
        double x0 = start == Wrap.TRIM ? Math.max(part.x0(), typeDepth)
                : start != Wrap.NONE && part.x0() <= 0.001 ? -wrap(part, start) : part.x0();
        double x1 = end == Wrap.TRIM ? Math.min(part.x1(), 1 - typeDepth)
                : end != Wrap.NONE && part.x1() >= 0.999 ? 1 + wrap(part, end) : part.x1();
        double[] a = map(x0, part.y0(), part.z0(), face, alongZ);
        double[] b = map(x1, part.y1(), part.z1(), face, alongZ);
        double x = Math.min(a[0], b[0]);
        double y = Math.min(a[1], b[1]);
        double z = Math.min(a[2], b[2]);
        return new Box(x, y, z, Math.max(a[0], b[0]) - x, Math.max(a[1], b[1]) - y, Math.max(a[2], b[2]) - z);
    }

    private static double wrap(Part part, Wrap wrap) {
        return switch (wrap) {
            case INNER -> 1 - part.y1();
            case OUTER -> 1 - part.y0();
            default -> 0;
        };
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
