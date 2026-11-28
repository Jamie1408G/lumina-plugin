package nl.jamie1408g.lumina.network;

import nl.jamie1408g.lumina.card.FareCalculator;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

/** Loads network.yml, keeps the planner and fares, and saves station locations and places. */
public final class NetworkService {

    private final JavaPlugin plugin;
    private final File file;
    private YamlConfiguration yaml = new YamlConfiguration();
    private Network network = new Network();
    private RoutePlanner planner = new RoutePlanner(network);
    private FareCalculator fares = new FareCalculator(160, 100, 150, 160, 600);

    public NetworkService(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "network.yml");
    }

    public void load() {
        if (!file.exists()) {
            plugin.saveResource("network.yml", false);
        }
        yaml = YamlConfiguration.loadConfiguration(file);
        FileConfiguration config = plugin.getConfig();

        Network fresh = new Network();
        fresh.setSettings(new Network.Settings(
                Math.max(1, config.getInt("planner.default-hop-distance", 400)),
                Math.max(0.1, config.getDouble("planner.distance-factor", 1.15)),
                Math.max(0, config.getInt("planner.transfer-penalty", 600))));

        ConfigurationSection lines = yaml.getConfigurationSection("lines");
        if (lines != null) {
            for (String code : lines.getKeys(false)) {
                ConfigurationSection line = lines.getConfigurationSection(code);
                if (line == null) {
                    continue;
                }
                List<String> stations = line.getStringList("stations");
                String type = line.getString("type", "mrt").trim();
                if (!type.equalsIgnoreCase("mrt") && !type.equalsIgnoreCase("lrt")) {
                    plugin.getLogger().warning("network.yml: line " + code + " has type '" + type + "'; use mrt or lrt. Treating it as MRT.");
                }
                fresh.addLine(code, line.getString("name", code), line.getString("color", "&f"),
                        line.getBoolean("loop", false), type.equalsIgnoreCase("lrt"), stations);
            }
        }

        ConfigurationSection info = yaml.getConfigurationSection("station-info");
        if (info != null) {
            for (String name : info.getKeys(false)) {
                fresh.setStationInfo(name, info.getString(name, ""));
            }
        }

        // places: "Awards Center": "Bukit Simei", or a list of stations for a place near several.
        ConfigurationSection places = yaml.getConfigurationSection("places");
        if (places != null) {
            for (String name : places.getKeys(false)) {
                List<String> stations = places.isList(name) ? places.getStringList(name) : List.of(places.getString(name, ""));
                fresh.addPlace(name, stations);
            }
        }
        ConfigurationSection placeLocations = yaml.getConfigurationSection("place-locations");
        if (placeLocations != null) {
            for (String name : placeLocations.getKeys(false)) {
                ConfigurationSection loc = placeLocations.getConfigurationSection(name);
                if (loc != null) {
                    fresh.setPlaceLocation(name, new StationLocation(loc.getString("world", "world"),
                            loc.getDouble("x"), loc.getDouble("y"), loc.getDouble("z")));
                }
            }
        }

        ConfigurationSection locations = yaml.getConfigurationSection("locations");
        if (locations != null) {
            for (String name : locations.getKeys(false)) {
                ConfigurationSection loc = locations.getConfigurationSection(name);
                Station station = fresh.byKey(name);
                if (loc == null || station == null) {
                    continue;
                }
                station.setLocation(new StationLocation(loc.getString("world", "world"),
                        loc.getDouble("x"), loc.getDouble("y"), loc.getDouble("z")));
            }
        }

        // platforms: one spot per line at an interchange, by station code (LM2, CT2, ...).
        ConfigurationSection platforms = yaml.getConfigurationSection("platforms");
        if (platforms != null) {
            for (String code : platforms.getKeys(false)) {
                ConfigurationSection loc = platforms.getConfigurationSection(code);
                String line = fresh.lineOfCode(code);
                Station station = line == null ? null : fresh.findStation(code);
                if (loc == null || station == null) {
                    plugin.getLogger().warning("network.yml: platforms: unknown station code '" + code + "'.");
                    continue;
                }
                station.setPlatform(line, new StationLocation(loc.getString("world", "world"),
                        loc.getDouble("x"), loc.getDouble("y"), loc.getDouble("z")));
            }
        }

        // exits: per station, Exit A / B / ... with a spot and the places they lead to.
        ConfigurationSection exits = yaml.getConfigurationSection("exits");
        if (exits != null) {
            for (String stationName : exits.getKeys(false)) {
                Station station = fresh.findStation(stationName);
                ConfigurationSection ofStation = exits.getConfigurationSection(stationName);
                if (station == null || ofStation == null) {
                    plugin.getLogger().warning("network.yml: exits: unknown station '" + stationName + "'.");
                    continue;
                }
                for (String exitName : ofStation.getKeys(false)) {
                    ConfigurationSection e = ofStation.getConfigurationSection(exitName);
                    String clean = Exit.cleanName(exitName);
                    if (e == null || clean == null) {
                        continue;
                    }
                    StationLocation spot = e.contains("x") ? new StationLocation(e.getString("world", "world"),
                            e.getDouble("x"), e.getDouble("y"), e.getDouble("z")) : null;
                    List<String> placeKeys = new ArrayList<>();
                    for (String placeName : e.getStringList("places")) {
                        Place place = fresh.findPlace(placeName);
                        if (place == null) {
                            plugin.getLogger().warning("network.yml: exit " + clean + " of " + station.name()
                                    + ": unknown place '" + placeName + "'.");
                        } else if (!placeKeys.contains(place.key())) {
                            placeKeys.add(place.key());
                        }
                    }
                    station.setExit(new Exit(clean, spot, placeKeys));
                }
            }
        }

        for (String warning : fresh.warnings()) {
            plugin.getLogger().warning("network.yml: " + warning);
        }
        plugin.getLogger().info("Loaded " + fresh.lines().size() + " lines and " + fresh.stations().size() + " stations.");

        network = fresh;
        planner = new RoutePlanner(network);
        fares = new FareCalculator(
                Money.fromDouble(config.getDouble("fares.base", 1.60)),
                Money.fromDouble(config.getDouble("fares.per-step", 1.00)),
                config.getInt("fares.step-blocks", 150),
                Money.fromDouble(config.getDouble("fares.min", 1.60)),
                Money.fromDouble(config.getDouble("fares.max", 6.00)));
    }

    public Network network() {
        return network;
    }

    public RoutePlanner planner() {
        return planner;
    }

    public FareCalculator fares() {
        return fares;
    }

    /** Fare between two stations, or the max fare if they are not connected. */
    public long fareBetween(Station from, Station to) {
        int distance = planner.shortestDistance(from, to);
        return distance < 0 ? fares.max() : fares.fare(distance);
    }

    /**
     * Adds a place you alight at this station for (or adds the station to an existing place),
     * saves network.yml and reloads the network. False if the name is taken by a station.
     */
    public boolean addPlace(String name, Station station) {
        String clean = name.trim().replaceAll("\\s+", " ");
        if (network.byKey(clean) != null) {
            return false;
        }
        Place existing = network.findPlace(clean);
        String key = existing != null && existing.key().equals(Station.keyOf(clean)) ? yamlKey(existing.name()) : null;
        List<String> stations = new ArrayList<>();
        if (key != null) {
            stations.addAll(yaml.isList("places." + key) ? yaml.getStringList("places." + key)
                    : List.of(yaml.getString("places." + key, "")));
        } else {
            key = clean;
        }
        if (stations.stream().noneMatch(s -> network.findStation(s) == station)) {
            stations.add(station.name());
        }
        stations.removeIf(String::isBlank);
        yaml.set("places." + key, stations.size() == 1 ? stations.get(0) : stations);
        save();
        load();
        return true;
    }

    /** Removes a place by its exact name. False if there's no such place. */
    public boolean removePlace(String name) {
        String key = yamlKey(name);
        if (key == null) {
            return false;
        }
        yaml.set("places." + key, null);
        String locationKey = yamlKey("place-locations", name);
        if (locationKey != null) {
            yaml.set("place-locations." + locationKey, null);
        }
        // Exits that led there don't any more.
        ConfigurationSection exits = yaml.getConfigurationSection("exits");
        if (exits != null) {
            for (String stationKey : exits.getKeys(false)) {
                ConfigurationSection ofStation = exits.getConfigurationSection(stationKey);
                if (ofStation == null) {
                    continue;
                }
                for (String exitKey : ofStation.getKeys(false)) {
                    String path = "exits." + stationKey + "." + exitKey + ".places";
                    List<String> places = new ArrayList<>(yaml.getStringList(path));
                    if (places.removeIf(p -> Station.keyOf(p).equals(Station.keyOf(name)))) {
                        yaml.set(path, places);
                    }
                }
            }
        }
        save();
        load();
        return true;
    }

    /** Saves where a place is (players are guided there after alighting) and reloads the network. */
    public void setPlaceLocation(Place place, Location location) {
        if (location.getWorld() == null) {
            return;
        }
        String old = yamlKey("place-locations", place.name());
        if (old != null) {
            yaml.set("place-locations." + old, null);
        }
        String base = "place-locations." + place.name() + ".";
        yaml.set(base + "world", location.getWorld().getName());
        yaml.set(base + "x", Math.round(location.getX() * 10) / 10.0);
        yaml.set(base + "y", Math.round(location.getY() * 10) / 10.0);
        yaml.set(base + "z", Math.round(location.getZ() * 10) / 10.0);
        save();
        load();
    }

    // ------------------------------------------------------------ exits

    /**
     * Puts an exit of this station at a spot (a new exit, or moves an existing one and keeps its
     * places), saves network.yml and reloads the network. Returns the exit's clean name, or null if
     * the name can't be used (empty or with a dot).
     */
    public String setExit(Station station, String name, String world, double x, double y, double z) {
        String clean = Exit.cleanName(name);
        if (clean == null || clean.contains(".")) {
            return null;
        }
        String base = exitPath(station, clean) + ".";
        yaml.set(base + "world", world);
        yaml.set(base + "x", Math.round(x * 10) / 10.0);
        yaml.set(base + "y", Math.round(y * 10) / 10.0);
        yaml.set(base + "z", Math.round(z * 10) / 10.0);
        if (!yaml.isList(base + "places")) {
            yaml.set(base + "places", new ArrayList<String>());
        }
        save();
        load();
        return clean;
    }

    /** Removes an exit of this station. False if there's no such exit. */
    public boolean removeExit(Station station, String name) {
        String path = existingExitPath(station, name);
        if (path == null) {
            return false;
        }
        yaml.set(path, null);
        String stationPath = path.substring(0, path.lastIndexOf('.'));
        ConfigurationSection rest = yaml.getConfigurationSection(stationPath);
        if (rest != null && rest.getKeys(false).isEmpty()) {
            yaml.set(stationPath, null);
        }
        save();
        load();
        return true;
    }

    /**
     * Players going to this place take this exit (at this station). A place has one exit per
     * station, so it's taken off the station's other exits. False if there's no such exit.
     */
    public boolean linkExit(Station station, String exitName, Place place) {
        String path = existingExitPath(station, exitName);
        if (path == null) {
            return false;
        }
        for (Exit other : station.exits()) {
            String otherPath = existingExitPath(station, other.name());
            if (otherPath != null && !otherPath.equals(path)) {
                removePlaceFrom(otherPath, place);
            }
        }
        List<String> places = new ArrayList<>(yaml.getStringList(path + ".places"));
        if (places.stream().noneMatch(p -> Station.keyOf(p).equals(place.key()))) {
            places.add(place.name());
        }
        yaml.set(path + ".places", places);
        save();
        load();
        return true;
    }

    /** Takes a place off an exit. False if the exit doesn't exist or didn't lead there. */
    public boolean unlinkExit(Station station, String exitName, Place place) {
        String path = existingExitPath(station, exitName);
        if (path == null || !removePlaceFrom(path, place)) {
            return false;
        }
        save();
        load();
        return true;
    }

    private boolean removePlaceFrom(String exitPath, Place place) {
        List<String> places = new ArrayList<>(yaml.getStringList(exitPath + ".places"));
        boolean removed = places.removeIf(p -> Station.keyOf(p).equals(place.key()));
        if (removed) {
            yaml.set(exitPath + ".places", places);
        }
        return removed;
    }

    /** "exits.<station>.<exit>" for an exit that's already in network.yml (any spelling), or null. */
    private String existingExitPath(Station station, String exitName) {
        String stationKey = exitStationKey(station);
        ConfigurationSection exits = stationKey == null ? null : yaml.getConfigurationSection("exits." + stationKey);
        if (exits == null) {
            return null;
        }
        String wanted = Exit.keyOf(exitName);
        for (String key : exits.getKeys(false)) {
            if (Exit.keyOf(key).equals(wanted)) {
                return "exits." + stationKey + "." + key;
            }
        }
        return null;
    }

    /** Path for an exit: the existing one, or a new one under the station's name. */
    private String exitPath(Station station, String cleanName) {
        String existing = existingExitPath(station, cleanName);
        if (existing != null) {
            return existing;
        }
        String stationKey = exitStationKey(station);
        return "exits." + (stationKey == null ? station.name() : stationKey) + "." + cleanName;
    }

    /** The key under exits: in network.yml for this station (name or code), or null. */
    private String exitStationKey(Station station) {
        ConfigurationSection exits = yaml.getConfigurationSection("exits");
        if (exits == null) {
            return null;
        }
        for (String key : exits.getKeys(false)) {
            if (network.findStation(key) == station) {
                return key;
            }
        }
        return null;
    }

    /** The key under places: in network.yml that is this place name (any spelling), or null. */
    private String yamlKey(String name) {
        return yamlKey("places", name);
    }

    private String yamlKey(String section, String name) {
        ConfigurationSection places = yaml.getConfigurationSection(section);
        if (places == null) {
            return null;
        }
        for (String key : places.getKeys(false)) {
            if (Station.keyOf(key).equals(Station.keyOf(name))) {
                return key;
            }
        }
        return null;
    }

    private void save() {
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save network.yml", e);
        }
    }

    /**
     * Sets the platform of one line at a station (lineCode, from a code like CT2), so interchanges
     * can have a spot per line. The station's own location is set too when it has none yet, and
     * always for a station with just one line.
     */
    public void setPlatform(Station station, String lineCode, Location location) {
        if (location.getWorld() == null) {
            return;
        }
        String code = station.codeOn(lineCode);
        if (code == null) {
            setLocation(station, location);
            return;
        }
        station.setPlatform(lineCode, new StationLocation(location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ()));
        String base = "platforms." + code + ".";
        yaml.set(base + "world", location.getWorld().getName());
        yaml.set(base + "x", Math.round(location.getX() * 10) / 10.0);
        yaml.set(base + "y", Math.round(location.getY() * 10) / 10.0);
        yaml.set(base + "z", Math.round(location.getZ() * 10) / 10.0);
        if (station.location() == null || !station.isInterchange()) {
            setLocation(station, location); // also saves
        } else {
            save();
        }
    }

    public void setLocation(Station station, Location location) {
        if (location.getWorld() == null) {
            return;
        }
        station.setLocation(new StationLocation(location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ()));
        String base = "locations." + station.name() + ".";
        yaml.set(base + "world", location.getWorld().getName());
        yaml.set(base + "x", Math.round(location.getX() * 10) / 10.0);
        yaml.set(base + "y", Math.round(location.getY() * 10) / 10.0);
        yaml.set(base + "z", Math.round(location.getZ() * 10) / 10.0);
        save();
    }
}
