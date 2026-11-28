package nl.jamie1408g.lumina.bike;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The block models of the shared E-Steps and E-Bikes and of a dock, made of scaled blocks (block
 * displays). Bike coordinates: the origin is the middle of the bike on the ground, +z is the front,
 * +x is the left, y is up. Every part is a box given by its centre and size, tilted around the x
 * axis (a positive tilt leans the top forwards). "BODY" parts get the colour of the bike type.
 */
public final class BikeModel {

    public static final String BODY = "BODY";

    public record Part(String material, float cx, float cy, float cz, float sx, float sy, float sz,
                       float tiltDeg, boolean glow) {
    }

    private static final List<Part> ESTEP;
    private static final List<Part> EBIKE;

    static {
        List<Part> s = new ArrayList<>();
        s.add(new Part(BODY, 0f, 0.14f, -0.05f, 0.20f, 0.06f, 0.80f, 0f, false));            // deck
        s.add(new Part("BLACK_CONCRETE", 0f, 0.175f, -0.07f, 0.16f, 0.015f, 0.62f, 0f, false)); // grip tape
        wheel(s, 0.11f, -0.45f, 0.22f);                                                       // rear wheel
        wheel(s, 0.11f, 0.42f, 0.22f);                                                        // front wheel
        s.add(new Part(BODY, 0f, 0.25f, -0.47f, 0.08f, 0.03f, 0.22f, 0f, false));             // rear mudguard
        s.add(new Part(BODY, 0f, 0.60f, 0.39f, 0.07f, 0.90f, 0.07f, -4f, false));             // stem
        s.add(new Part("BLACK_CONCRETE", 0f, 1.06f, 0.36f, 0.50f, 0.05f, 0.05f, 0f, false));  // handlebar
        s.add(new Part("WHITE_CONCRETE", 0f, 0.86f, 0.43f, 0.09f, 0.07f, 0.05f, 0f, true));   // front light
        ESTEP = Collections.unmodifiableList(s);

        List<Part> b = new ArrayList<>();
        wheel(b, 0.32f, -0.50f, 0.60f);                                                        // rear wheel
        wheel(b, 0.32f, 0.50f, 0.60f);                                                         // front wheel
        b.add(new Part(BODY, 0f, 0.85f, 0.04f, 0.07f, 0.07f, 0.68f, 0f, false));               // top tube
        b.add(new Part(BODY, 0f, 0.575f, 0.14f, 0.09f, 0.66f, 0.09f, 47f, false));             // down tube
        b.add(new Part("WHITE_CONCRETE", 0f, 0.60f, 0.10f, 0.14f, 0.42f, 0.14f, 47f, false));  // battery
        b.add(new Part(BODY, 0f, 0.60f, -0.22f, 0.08f, 0.56f, 0.08f, -15f, false));            // seat tube
        b.add(new Part(BODY, 0f, 0.33f, -0.30f, 0.06f, 0.06f, 0.42f, 0f, false));              // chain stay
        b.add(new Part(BODY, 0f, 0.57f, -0.39f, 0.06f, 0.55f, 0.06f, 24f, false));             // seat stay
        b.add(new Part(BODY, 0f, 0.585f, 0.44f, 0.07f, 0.55f, 0.07f, -13f, false));            // fork
        b.add(new Part("GRAY_CONCRETE", 0f, 0.97f, 0.36f, 0.07f, 0.22f, 0.07f, 0f, false));    // stem
        b.add(new Part("BLACK_CONCRETE", 0f, 1.08f, 0.34f, 0.60f, 0.05f, 0.05f, 0f, false));   // handlebar
        b.add(new Part("BLACK_CONCRETE", 0f, 0.99f, -0.33f, 0.16f, 0.06f, 0.28f, 0f, false));  // seat
        b.add(new Part("WHITE_CONCRETE", 0f, 0.92f, 0.45f, 0.10f, 0.08f, 0.06f, 0f, true));    // front light
        b.add(new Part("RED_CONCRETE", 0f, 0.72f, -0.53f, 0.08f, 0.06f, 0.04f, 0f, true));     // rear light
        EBIKE = Collections.unmodifiableList(b);
    }

    /** A round-ish wheel: two squares, one turned 45 degrees. */
    private static void wheel(List<Part> parts, float cy, float cz, float size) {
        parts.add(new Part("BLACK_CONCRETE", 0f, cy, cz, 0.07f, size, size, 0f, false));
        parts.add(new Part("BLACK_CONCRETE", 0f, cy, cz, 0.07f, size, size, 45f, false));
    }

    public static List<Part> parts(BikeType type) {
        return type == BikeType.ESTEP ? ESTEP : EBIKE;
    }

    /** The dock post in front of a bike; the light on top is green with a bike in it, red without. */
    public static final Part POST = new Part("GRAY_CONCRETE", 0f, 0.45f, 0.95f, 0.14f, 0.90f, 0.14f, 0f, false);
    public static final Part LIGHT = new Part("LIME_CONCRETE", 0f, 0.93f, 0.95f, 0.12f, 0.06f, 0.12f, 0f, true);

    private BikeModel() {
    }
}
