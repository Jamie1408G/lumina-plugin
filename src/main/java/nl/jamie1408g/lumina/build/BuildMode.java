package nl.jamie1408g.lumina.build;

/**
 * The build modes of Advanced Building (the same set as the Effortless Structure mod). {@code clicks}:
 * how many points a shape needs (each a right-click). Plain Java, so the shapes can be tested.
 */
public enum BuildMode {
    DISABLE(0, "Disable", "Places blocks the normal way"),
    SINGLE(1, "Single", "One block, from further away"),
    LINE(2, "Line", "A straight line along x, y or z"),
    WALL(2, "Wall", "A wall along x or z"),
    FLOOR(2, "Floor", "A floor (flat, at the height of the first block)"),
    DIAGONAL_LINE(2, "Diagonal Line", "A line at any angle"),
    DIAGONAL_WALL(3, "Diagonal Wall", "A wall at any angle: its base line, then its height"),
    SLOPE_FLOOR(2, "Slope Floor", "A sloped floor between two corners at different heights"),
    CUBE(3, "Cube", "Two corners of the floor, then the height"),
    CIRCLE(2, "Circle", "A circle on the x, y or z plane"),
    CYLINDER(3, "Cylinder", "A circle, then the height"),
    SPHERE(2, "Sphere", "A ball: centre, then radius (or two corners)"),
    PYRAMID(3, "Pyramid", "Two corners of the base, then the height"),
    CONE(3, "Cone", "A circle for the base, then the height");

    public final int clicks;
    public final String title;
    public final String description;

    BuildMode(int clicks, String title, String description) {
        this.clicks = clicks;
        this.title = title;
        this.description = description;
    }

    /** Modes whose shape can be filled, hollow or a skeleton (edges only). */
    public boolean hasFill() {
        return switch (this) {
            case WALL, FLOOR, DIAGONAL_WALL, SLOPE_FLOOR, CUBE, CIRCLE, CYLINDER, SPHERE, PYRAMID, CONE -> true;
            default -> false;
        };
    }

    /** Modes that start from a centre or from a corner. */
    public boolean hasCircleStart() {
        return this == CIRCLE || this == CYLINDER || this == SPHERE || this == CONE;
    }

    public static BuildMode parse(String s) {
        String k = s.toUpperCase(java.util.Locale.ROOT).replace('-', '_').replace(' ', '_');
        for (BuildMode m : values()) {
            if (m.name().equals(k) || m.name().replace("_", "").equals(k.replace("_", ""))) {
                return m;
            }
        }
        if (k.equals("OFF") || k.equals("NONE") || k.equals("NORMAL")) {
            return DISABLE;
        }
        return null;
    }
}
