package nl.jamie1408g.lumina.card;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The modern faregate, modelled on real metro flap gates (Singapore MRT TITAN / Thales style):
 *
 *  - brushed-steel cabinets about 0.95 m tall and 1.4 m long; each gate has half a cabinet on
 *    each side, so a row of gates shares 0.3 m cabinets between lanes, like a real gate line
 *  - a 0.7 m lane with two central flaps (frosted panel, red leading edge) that retract into the
 *    cabinets when someone may pass
 *  - a card reader at each end you can enter from (both ends of a two-way gate, only the entry end of
 *    a one-way gate), on the cabinet to the walker's right, with a yellow target that turns green or
 *    red, and an angled fare screen beside it
 *  - on the end face of that cabinet, a glowing green check mark where you can enter, and a red
 *    cross at the exit end of a one-way gate (no entry); these always stay that colour
 *  - an LED lane bar along the top inner edge of each cabinet
 *  - every light on the gate (readers, screens, lane bars) turns green when someone may pass and
 *    red when it's refused
 *
 * Coordinates are the gate's own: the middle of the lane's floor is (0, 0, 0), x runs across the lane,
 * y up, +z is one walking direction. Parts are boxes: corner offset, size, then an optional tilt
 * (degrees, around the x axis through the corner) or roll (degrees, around the z axis through it).
 */
public final class GateModel {

    /** Bump when the model changes; old gates are rebuilt by themselves once loaded (or /lumina gate rebuild). */
    public static final int VERSION = 3;

    public enum Kind { STATIC, LIGHT, FLAP, EDGE }

    public record Part(String name, Kind kind, String material, float tx, float ty, float tz,
                       float sx, float sy, float sz, float tiltDeg, boolean glow, float rollDeg) {
        public Part(String name, Kind kind, String material, float tx, float ty, float tz,
                    float sx, float sy, float sz, float tiltDeg, boolean glow) {
            this(name, kind, material, tx, ty, tz, sx, sy, sz, tiltDeg, glow, 0f);
        }
    }

    public static final String OK = "LIME_CONCRETE";
    public static final String NO = "RED_CONCRETE";

    // Real-world sizes, in blocks (1 block = 1 m)
    static final float INNER = 0.35f;          // cabinet inner faces at x = ±0.35 -> 0.7 m lane
    static final float HALF_LEN = 0.70f;       // cabinets run from z = -0.7 to +0.7 (1.4 m)
    static final float BODY_H = 0.92f, TOP_H = 0.03f;
    static final float FLAP_Y = 0.40f, FLAP_H = 0.48f, FLAP_T = 0.03f;
    static final float TIP = 0.015f;           // closed flaps stop 1.5 cm short of the middle
    static final float EDGE_W = 0.02f;
    static final float GONE = 0.001f;

    public static final List<Part> PARTS;
    static final float ICON_Y = 0.665f;          // middle of the check mark / cross on the end face
    static final float ICON_BAR = 0.016f;        // stroke thickness

    static {
        List<Part> p = new ArrayList<>();
        float top = BODY_H + TOP_H;
        for (int side = -1; side <= 1; side += 2) {
            float outer = side < 0 ? -0.5f : INNER;      // x where this half-cabinet starts
            String s = side < 0 ? "left" : "right";
            p.add(new Part(s + " cabinet", Kind.STATIC, "LIGHT_GRAY_CONCRETE", outer, 0f, -HALF_LEN, 0.15f, BODY_H, 2 * HALF_LEN, 0, false));
            p.add(new Part(s + " top", Kind.STATIC, "GRAY_CONCRETE", outer, BODY_H, -HALF_LEN, 0.15f, TOP_H, 2 * HALF_LEN, 0, false));
            float barX = side < 0 ? -INNER : INNER - 0.004f;
            p.add(new Part(s + " lane bar", Kind.LIGHT, "LIGHT_BLUE_CONCRETE", barX, 0.84f, -HALF_LEN + 0.02f, 0.004f, 0.035f, 2 * HALF_LEN - 0.04f, 0, true));
        }
        // Direction icons on the end face of the cabinet to the walker's right (with the reader):
        // entry end (-z) on the left cabinet, exit end (+z) on the right cabinet.
        p.addAll(check("check (entry end)", -1));
        p.addAll(check("check (exit end)", 1));
        p.addAll(cross("cross (exit end)", 1));
        // Readers: entry end on the left cabinet (walker's right going +z), exit end on the right cabinet.
        p.add(new Part("entry reader", Kind.STATIC, "BLACK_CONCRETE", -0.49f, top, -0.66f, 0.13f, 0.012f, 0.18f, 0, false));
        p.add(new Part("entry reader light", Kind.LIGHT, "YELLOW_CONCRETE", -0.47f, top + 0.012f, -0.64f, 0.09f, 0.006f, 0.14f, 0, true));
        p.add(new Part("exit reader", Kind.STATIC, "BLACK_CONCRETE", INNER + 0.01f, top, HALF_LEN - 0.22f, 0.13f, 0.012f, 0.18f, 0, false));
        p.add(new Part("exit reader light", Kind.LIGHT, "YELLOW_CONCRETE", INNER + 0.03f, top + 0.012f, HALF_LEN - 0.20f, 0.09f, 0.006f, 0.14f, 0, true));
        // Angled fare screens, leaning back so they face the person tapping.
        p.add(screen("entry screen", -0.49f, top, -0.44f, -35f, false));
        p.add(screen("entry screen glass", -0.49f, top, -0.44f, -35f, true));
        float rise = (float) (0.10 * Math.sin(Math.toRadians(35)));
        p.add(screen("exit screen", INNER + 0.01f, top + rise, 0.34f, 35f, false));
        p.add(screen("exit screen glass", INNER + 0.01f, top + rise, 0.34f, 35f, true));
        // Central flaps and their red leading edges (these move).
        p.add(flapPart(-1, false));
        p.add(flapPart(1, false));
        p.add(edgePart(-1, false));
        p.add(edgePart(1, false));
        PARTS = Collections.unmodifiableList(p);
    }

    private GateModel() {}

    /**
     * Parts only a two-way gate has: the reader, fare screen and check mark at the exit end (a one-way
     * gate is only used from its entry end).
     */
    public static boolean twoWayOnly(Part p) {
        return p.name().startsWith("exit reader") || p.name().startsWith("exit screen")
                || p.name().startsWith("check (exit end)");
    }

    /** Parts only a one-way gate has: the red cross at its exit end. */
    public static boolean oneWayOnly(Part p) {
        return p.name().startsWith("cross (exit end)");
    }

    /**
     * A check mark (two strokes) on an end face: end -1 = the entry end (-z), +1 = the exit end (+z),
     * on the cabinet to the right of someone walking in there.
     */
    private static List<Part> check(String name, int end) {
        return List.of(
                iconBar(name + " short", "LIME_CONCRETE", end, -0.0235f, -0.0125f, 0.034f + ICON_BAR / 2, -47.4f),
                iconBar(name + " long", "LIME_CONCRETE", end, 0.013f, 0.0025f, 0.074f + ICON_BAR / 2, 47.7f));
    }

    /** A cross (two strokes) on an end face. */
    private static List<Part> cross(String name, int end) {
        return List.of(
                iconBar(name + " a", "RED_CONCRETE", end, 0f, 0f, 0.085f, 45f),
                iconBar(name + " b", "RED_CONCRETE", end, 0f, 0f, 0.085f, -45f));
    }

    /**
     * One glowing stroke of an icon, drawn as seen by someone facing that end face: (u, v) is its
     * middle (u to their right, v up, from the icon's middle), angle counter-clockwise from their
     * right. Seen from the -z end, their right is -x, so the stroke is mirrored into gate coordinates.
     */
    static Part iconBar(String name, String material, int end, float u, float v, float length, float angleDeg) {
        float uSign = end > 0 ? 1f : -1f;
        float iconX = end > 0 ? 0.425f : -0.425f;    // middle of the half-cabinet's end face
        float worldAngle = end > 0 ? angleDeg : 180f - angleDeg;
        double a = Math.toRadians(worldAngle);
        float cx = iconX + uSign * u, cy = ICON_Y + v;
        // Corner so that the rotated box is centred on (cx, cy).
        float rx = (float) (length / 2 * Math.cos(a) - ICON_BAR / 2 * Math.sin(a));
        float ry = (float) (length / 2 * Math.sin(a) + ICON_BAR / 2 * Math.cos(a));
        float tz = end > 0 ? HALF_LEN : -HALF_LEN - 0.004f;
        return new Part(name, Kind.STATIC, material, cx - rx, cy - ry, tz, length, ICON_BAR, 0.004f, 0, true, worldAngle);
    }

    /** Screen housing (black) or its glowing glass, tilted around the x axis at the given corner. */
    private static Part screen(String name, float x, float y, float z, float tilt, boolean glass) {
        if (!glass) return new Part(name, Kind.STATIC, "BLACK_CONCRETE", x, y, z, 0.12f, 0.012f, 0.10f, tilt, false);
        // Sit the glass just above the housing's surface: offset (0.01, 0.013, 0.01) in the tilted frame.
        double a = Math.toRadians(tilt);
        float oy = (float) (0.013 * Math.cos(a) - 0.01 * Math.sin(a));
        float oz = (float) (0.013 * Math.sin(a) + 0.01 * Math.cos(a));
        return new Part(name, Kind.LIGHT, "LIGHT_BLUE_CONCRETE", x + 0.01f, y + oy, z + oz, 0.10f, 0.002f, 0.08f, tilt, true);
    }

    /** A flap panel, attached to its own cabinet. side -1 = left, +1 = right. */
    static Part flapPart(int side, boolean open) {
        float w = open ? GONE : INNER - TIP;
        float tx = side < 0 ? -INNER : INNER - w;
        return new Part(side < 0 ? "left flap" : "right flap", Kind.FLAP, "WHITE_STAINED_GLASS",
                tx, FLAP_Y, -FLAP_T / 2, w, FLAP_H, FLAP_T, 0, false);
    }

    /** The red edge on a flap's tip; when open it hides inside the cabinet. */
    static Part edgePart(int side, boolean open) {
        float tip = open ? INNER + EDGE_W : TIP;                  // distance of the tip from the middle
        float tx = side < 0 ? -tip - EDGE_W : tip;
        return new Part(side < 0 ? "left flap edge" : "right flap edge", Kind.EDGE, "RED_CONCRETE",
                tx, FLAP_Y, -FLAP_T / 2 - 0.003f, EDGE_W, FLAP_H, FLAP_T + 0.006f, 0, false);
    }

    /** The open or closed shape of a moving part (FLAP or EDGE); other parts don't change. */
    public static Part moved(int index, boolean open) {
        Part p = PARTS.get(index);
        int side = p.name().startsWith("left") ? -1 : 1;
        return switch (p.kind()) {
            case FLAP -> flapPart(side, open);
            case EDGE -> edgePart(side, open);
            default -> p;
        };
    }

    /** Snap a player's yaw to the nearest of the four directions (0 south, 90 west, 180 north, 270 east). */
    public static float snapYaw(float yaw) {
        int q = Math.floorMod(Math.round(yaw / 90f), 4);
        return q * 90f;
    }

    /** One block forward from (x, z) when facing this snapped yaw: {dx, dz}. */
    public static int[] forward(float snappedYaw) {
        return switch (Math.round(snappedYaw) % 360) {
            case 90 -> new int[] {-1, 0};
            case 180 -> new int[] {0, -1};
            case 270 -> new int[] {1, 0};
            default -> new int[] {0, 1};
        };
    }

    /** A world offset {dx, dz} from the gate's middle to gate coordinates {x, z} (the reverse of toWorld). */
    public static double[] toLocal(double dx, double dz, float snappedYaw) {
        double a = Math.toRadians(snappedYaw);
        double c = Math.round(Math.cos(a)), s = Math.round(Math.sin(a));
        return new double[] {dx * c + dz * s, -dx * s + dz * c};
    }

    /** Gate coordinates (x, z) to a world offset {dx, dz}, turned the way the gate faces. */
    public static double[] toWorld(double lx, double lz, float snappedYaw) {
        double a = Math.toRadians(snappedYaw);
        double c = Math.round(Math.cos(a)), s = Math.round(Math.sin(a));
        return new double[] {lx * c - lz * s, lx * s + lz * c};
    }
}
