package nl.jamie1408g.lumina.bike;

import java.util.Locale;

/** The two kinds of shared bikes. Prices, speeds and colours are in config.yml (bikeshare.types). */
public enum BikeType {
    ESTEP("estep", "E-Step", 0.20, "LIME_CONCRETE"),
    EBIKE("ebike", "E-Bike", 0.26, "LIGHT_BLUE_CONCRETE");

    private final String key;
    private final String defaultName;
    private final double defaultSpeed;
    private final String defaultColor;

    BikeType(String key, String defaultName, double defaultSpeed, String defaultColor) {
        this.key = key;
        this.defaultName = defaultName;
        this.defaultSpeed = defaultSpeed;
        this.defaultColor = defaultColor;
    }

    /** Key in config.yml and bikes.yml. */
    public String key() {
        return key;
    }

    public String defaultName() {
        return defaultName;
    }

    public double defaultSpeed() {
        return defaultSpeed;
    }

    public String defaultColor() {
        return defaultColor;
    }

    /** "estep", "e-step", "step", "ebike", "e-bike", "bike"; null if neither. */
    public static BikeType parse(String text) {
        if (text == null) {
            return null;
        }
        String t = text.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        return switch (t) {
            case "estep", "step", "scooter", "escooter" -> ESTEP;
            case "ebike", "bike" -> EBIKE;
            default -> null;
        };
    }
}
