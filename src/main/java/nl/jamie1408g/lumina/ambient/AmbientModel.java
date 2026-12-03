package nl.jamie1408g.lumina.ambient;

import java.util.List;

/**
 * The Aero speaker: a glossy glass orb with a glowing core on a chrome stem and a white base with
 * an aqua glow ring. Boxes inside one block, drawn with block displays (no resource pack). Plain
 * Java (no Bukkit), so the shape and the volume maths can be tested on their own.
 */
public final class AmbientModel {

    private AmbientModel() {
    }

    /** One box of the speaker inside its block (0 to 1 on every axis). Glowing parts are drawn at full brightness. */
    public record Part(String material, boolean glow, double x0, double x1, double y0, double y1, double z0, double z1) {
    }

    /** The height of the orb's centre inside the block: where the sound comes from. */
    public static final double ORB_CENTER_Y = 0.56;

    // The orb is three glass boxes crossing each other, so it looks round from every side. Their
    // sides never sit in the same plane, so the glass doesn't flicker where they overlap.
    public static final List<Part> PARTS = List.of(
            new Part("smooth_quartz", false, 0.18, 0.82, 0.00, 0.08, 0.18, 0.82),             // white base
            new Part("light_blue_concrete", true, 0.22, 0.78, 0.08, 0.095, 0.22, 0.78),       // aqua glow ring
            new Part("lime_stained_glass", true, 0.30, 0.70, 0.095, 0.11, 0.30, 0.70),         // leaf-green inner ring
            new Part("iron_block", false, 0.45, 0.55, 0.11, 0.30, 0.45, 0.55),                // chrome stem
            new Part("light_blue_stained_glass", true, 0.26, 0.74, 0.40, 0.72, 0.32, 0.68),   // orb, wide along x
            new Part("light_blue_stained_glass", true, 0.32, 0.68, 0.405, 0.715, 0.26, 0.74), // orb, wide along z
            new Part("light_blue_stained_glass", true, 0.325, 0.675, 0.32, 0.80, 0.325, 0.675), // orb, tall
            new Part("sea_lantern", true, 0.42, 0.58, 0.48, 0.64, 0.42, 0.58),                // shimmering core
            new Part("white_concrete", true, 0.40, 0.50, 0.80, 0.815, 0.40, 0.50));           // glossy highlight on top

    /**
     * The volume to send with the sound. The resource pack lets the sound fade out over
     * {@code packRange} blocks; Minecraft stretches that by the volume when it is above 1 (and
     * can't play louder than 1). So a radius up to the pack's range keeps the chosen volume, and a
     * bigger radius plays at full volume, stretched to reach the radius.
     */
    public static float packetVolume(double radius, double volume, double packRange) {
        if (radius <= packRange) {
            return (float) Math.max(0.0, Math.min(1.0, volume));
        }
        return (float) (radius / packRange);
    }
}
