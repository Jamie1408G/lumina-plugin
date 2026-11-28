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

        // exits (platform level: to places and lines) and entrances (ground level: from places),
        // per station: A / B / ... with a spot.
        loadDoors(fresh, "exits");
        loadDoors(fresh, "entrances");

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
        // Exits and entrances that were linked to it aren't any more.
        for (String section : List.of("exits", "entrances")) {
            ConfigurationSection doors = yaml.getConfigurationSection(section);
            if (doors == null) {
                continue;
            }
            for (String stationKey : doors.getKeys(false)) {
                ConfigurationSection ofStation = doors.getConfigurationSection(stationKey);
                if (ofStation == null) {
                    continue;
                }
                for (String doorKey : ofStation.getKeys(false)) {
                    removeFrom(section + "." + stationKey + "." + doorKey + ".places", Station.keyOf(name), Station::keyOf);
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

    // ------------------------------------------------------------ exits and entrances

    private void loadDoors(Network fresh, String section) {
        boolean exits = section.equals("exits");
        ConfigurationSection all = yaml.getConfigurationSection(section);
        if (all == null) {
            return;
        }
        for (String stationName : all.getKeys(false)) {
            Station station = fresh.findStation(stationName);
            ConfigurationSection ofStation = all.getConfigurationSection(stationName);
            if (station == null || ofStation == null) {
                plugin.getLogger().warning("network.yml: " + section + ": unknown station '" + stationName + "'.");
                continue;
            }
            for (String doorName : ofStation.getKeys(false)) {
                ConfigurationSection e = ofStation.getConfigurationSection(doorName);
                String clean = cleanDoorName(section, doorName);
                if (e == null || clean == null) {
                    continue;
                }
                String label = (exits ? "exit " : "entrance ") + clean + " of " + station.name();
                StationLocation spot = e.contains("x") ? new StationLocation(e.getString("world", "world"),
                        e.getDouble("x"), e.getDouble("y"), e.getDouble("z")) : null;
                List<String> placeKeys = new ArrayList<>();
                for (String placeName : e.getStringList("places")) {
                    Place place = fresh.findPlace(placeName);
                    if (place == null) {
                        plugin.getLogger().warning("network.yml: " + label + ": unknown place '" + placeName + "'.");
                    } else if (!placeKeys.contains(place.key())) {
                        placeKeys.add(place.key());
                    }
                }
                List<String> lineCodes = new ArrayList<>();
                if (exits) {
                    for (String code : e.getStringList("lines")) {
                        Line line = fresh.line(code.trim().toUpperCase(java.util.Locale.ROOT));
                        if (line == null || station.codeOn(line.code()) == null) {
                            plugin.getLogger().warning("network.yml: " + label + ": line '" + code + "' doesn't stop there.");
                        } else if (!lineCodes.contains(line.code())) {
                            lineCodes.add(line.code());
                        }
                    }
                }
                Exit door = new Exit(clean, spot, placeKeys, lineCodes);
                if (exits) {
                    station.setExit(door);
                } else {
                    station.setEntrance(door);
                }
            }
        }
    }

    /** "Exit A" / "Entrance A" / "a" become "A"; null if unusable (empty or with a dot). */
    private static String cleanDoorName(String section, String name) {
        String clean = Exit.cleanName(section.equals("entrances") ? Exit.withoutWord(name, "entrance") : name);
        return clean == null || clean.contains(".") ? null : clean;
    }

    /** Puts an exit (platform level) at a spot; see {@link #setDoor}. */
    public String setExit(Station station, String name, String world, double x, double y, double z) {
        return setDoor("exits", station, name, world, x, y, z);
    }

    /** Puts an entrance (ground level) at a spot; see {@link #setDoor}. */
    public String setEntrance(Station station, String name, String world, double x, double y, double z) {
        return setDoor("entrances", station, name, world, x, y, z);
    }

    public boolean removeExit(Station station, String name) {
        return removeDoor("exits", station, name);
    }

    public boolean removeEntrance(Station station, String name) {
        return removeDoor("entrances", station, name);
    }

    /** Travellers to this place take this exit (one exit per place per station). */
    public boolean linkExit(Station station, String exitName, Place place) {
        return link("exits", "places", station, exitName, place.key(), place.name(), Station::keyOf);
    }

    /** Trips starting from this place start at this entrance (one entrance per place per station). */
    public boolean linkEntrance(Station station, String name, Place place) {
        return link("entrances", "places", station, name, place.key(), place.name(), Station::keyOf);
    }

    /** People changing to this line here take this exit (one exit per line per station). */
    public boolean linkExitLine(Station station, String exitName, Line line) {
        return link("exits", "lines", station, exitName, line.code(), line.code(), c -> c.trim().toUpperCase(java.util.Locale.ROOT));
    }

    public boolean unlinkExit(Station station, String exitName, Place place) {
        return unlink("exits", "places", station, exitName, place.key(), Station::keyOf);
    }

    public boolean unlinkEntrance(Station station, String name, Place place) {
        return unlink("entrances", "places", station, name, place.key(), Station::keyOf);
    }

    public boolean unlinkExitLine(Station station, String exitName, Line line) {
        return unlink("exits", "lines", station, exitName, line.code(), c -> c.trim().toUpperCase(java.util.Locale.ROOT));
    }

    /**
     * Puts an exit or entrance of this station at a spot (a new one, or moves an existing one and
     * keeps its links), saves network.yml and reloads the network. Returns its clean name, or null
     * if the name can't be used (empty or with a dot).
     */
    private String setDoor(String section, Station station, String name, String world, double x, double y, double z) {
        String clean = cleanDoorName(section, name);
        if (clean == null) {
            return null;
        }
        String base = doorPath(section, station, clean) + ".";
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

    private boolean removeDoor(String section, Station station, String name) {
        String path = existingDoorPath(section, station, name);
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
     * Adds a place or line (list: "places" or "lines"; key: how it's compared, written: how it's
     * written) to one exit or entrance, and takes it off the station's others of that kind.
     */
    private boolean link(String section, String list, Station station, String doorName, String key, String written,
                         java.util.function.Function<String, String> keyOf) {
        String path = existingDoorPath(section, station, doorName);
        if (path == null) {
            return false;
        }
        String stationPath = path.substring(0, path.lastIndexOf('.'));
        ConfigurationSection ofStation = yaml.getConfigurationSection(stationPath);
        if (ofStation != null) {
            for (String other : ofStation.getKeys(false)) {
                String otherPath = stationPath + "." + other;
                if (!otherPath.equals(path)) {
                    removeFrom(otherPath + "." + list, key, keyOf);
                }
            }
        }
        List<String> items = new ArrayList<>(yaml.getStringList(path + "." + list));
        if (items.stream().noneMatch(i -> keyOf.apply(i).equals(key))) {
            items.add(written);
        }
        yaml.set(path + "." + list, items);
        save();
        load();
        return true;
    }

    private boolean unlink(String section, String list, Station station, String doorName, String key,
                           java.util.function.Function<String, String> keyOf) {
        String path = existingDoorPath(section, station, doorName);
        if (path == null || !removeFrom(path + "." + list, key, keyOf)) {
            return false;
        }
        save();
        load();
        return true;
    }

    private boolean removeFrom(String listPath, String key, java.util.function.Function<String, String> keyOf) {
        List<String> items = new ArrayList<>(yaml.getStringList(listPath));
        boolean removed = items.removeIf(i -> keyOf.apply(i).equals(key));
        if (removed) {
            yaml.set(listPath, items);
        }
        return removed;
    }

    /** "<section>.<station>.<name>" for one that's already in network.yml (any spelling), or null. */
    private String existingDoorPath(String section, Station station, String name) {
        String stationKey = doorStationKey(section, station);
        ConfigurationSection doors = stationKey == null ? null : yaml.getConfigurationSection(section + "." + stationKey);
        if (doors == null) {
            return null;
        }
        String wanted = cleanDoorName(section, name);
        if (wanted == null) {
            return null;
        }
        for (String key : doors.getKeys(false)) {
            String clean = cleanDoorName(section, key);
            if (clean != null && clean.equalsIgnoreCase(wanted)) {
                return section + "." + stationKey + "." + key;
            }
        }
        return null;
    }

    private String doorPath(String section, Station station, String cleanName) {
        String existing = existingDoorPath(section, station, cleanName);
        if (existing != null) {
            return existing;
        }
        String stationKey = doorStationKey(section, station);
        return section + "." + (stationKey == null ? station.name() : stationKey) + "." + cleanName;
    }

    /** The key under exits: / entrances: in network.yml for this station (name or code), or null. */
    private String doorStationKey(String section, Station station) {
        ConfigurationSection all = yaml.getConfigurationSection(section);
        if (all == null) {
            return null;
        }
        for (String key : all.getKeys(false)) {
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
