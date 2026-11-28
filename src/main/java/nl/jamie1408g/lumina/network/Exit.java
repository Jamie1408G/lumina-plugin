package nl.jamie1408g.lumina.network;

import java.util.List;
import java.util.Locale;

/**
 * A way in or out of an MRT station. Stations have two kinds, each with its own spot:
 *
 *  - exits (/lumina exit add), at platform level, like Exit A of Bukit Simei: leading to places
 *    (someone travelling there is guided to this exit after getting off, and to the place once
 *    they've tapped out) and to lines (someone changing to that line here is guided through it);
 *  - entrances (/lumina entrance add), at ground level: someone starting a trip from outside the
 *    station is guided to one first (the one linked to the place they start from, or the nearest).
 *
 * Contains no Bukkit code.
 *
 * @param name      as shown after "Exit" or "Entrance": "A", "B", "2"
 * @param location  where it is, or null when it has no spot yet
 * @param placeKeys {@link Place#key()} of the places it leads to (or, for an entrance, comes from)
 * @param lineCodes for an exit: the lines to change to through it (like CTL)
 */
public record Exit(String name, StationLocation location, List<String> placeKeys, List<String> lineCodes) {

    public Exit {
        placeKeys = List.copyOf(placeKeys);
        lineCodes = List.copyOf(lineCodes);
    }

    public Exit(String name, StationLocation location, List<String> placeKeys) {
        this(name, location, placeKeys, List.of());
    }

    /** "Exit A", "exit a", "A" and " a " all become "A"; null if nothing is left. */
    public static String cleanName(String name) {
        if (name == null) {
            return null;
        }
        String clean = name.trim().replaceAll("\\s+", " ");
        if (clean.toLowerCase(Locale.ROOT).startsWith("exit ")) {
            clean = clean.substring(5).trim();
        }
        if (clean.isEmpty() || clean.equalsIgnoreCase("exit")) {
            return null;
        }
        // Single letters read best in capitals, like the signs: Exit A.
        return clean.length() <= 2 ? clean.toUpperCase(Locale.ROOT) : clean;
    }

    /** "Entrance A" without the word: "A" (for entrance names; exit names lose "Exit" in cleanName). */
    public static String withoutWord(String name, String word) {
        if (name == null) {
            return null;
        }
        String trimmed = name.trim();
        String prefix = word + " ";
        return trimmed.toLowerCase(Locale.ROOT).startsWith(prefix) ? trimmed.substring(prefix.length()) : trimmed;
    }

    /** Key to find an exit by: "Exit A", "a" and "A" are the same exit. */
    public static String keyOf(String name) {
        String clean = cleanName(name);
        return clean == null ? "" : clean.toLowerCase(Locale.ROOT);
    }

    public String key() {
        return keyOf(name);
    }

    public boolean leadsTo(Place place) {
        return place != null && placeKeys.contains(place.key());
    }

    /** Whether people changing to this line take this exit. */
    public boolean leadsToLine(String lineCode) {
        return lineCode != null && lineCodes.contains(lineCode);
    }

    public Exit withLocation(StationLocation newLocation) {
        return new Exit(name, newLocation, placeKeys, lineCodes);
    }
}
