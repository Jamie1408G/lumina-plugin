package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.lag.LuminaTimings;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.RailNetwork;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Depot;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Node;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.RailNetwork.RailType;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Side;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Siding;
import nl.jamie1408g.lumina.rail.core.Simulator;
import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.rail.core.TrainSpec;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lumina Railway: Lumina's own trains, built like the MTR mod (rails between nodes, platforms,
 * sidings, depots and routes, trains that drive themselves) with extras like the Joban Client Mod
 * (PIDS, announcements, platform screen doors). Replaces TrainCarts for Lumina's lines.
 *
 * Files: railway.yml (settings and train types) and railway-data.yml (everything that is built).
 */
public final class RailService {

    private final LuminaPlugin plugin;
    private final File configFile;
    private final File dataFile;
    private YamlConfiguration config = new YamlConfiguration();
    private RailNetwork net = new RailNetwork();
    private Simulator sim;
    private final Map<String, TrainSpec> specs = new LinkedHashMap<>();
    private String defaultSpec = "placeholder";

    private TrainRenderer renderer;
    private RailRenderer track;
    private RideManager rides;
    private PsdManager psds;
    private PidsManager pids;
    private Announcer announcer;
    private MotorSound motorSound;
    private RailTool tool;
    private Dashboard dashboard;

    private BukkitTask task;
    private long lastNanos;
    private double tickSeconds = 0.05;
    /** Time that has passed but the trains haven't driven yet (seconds; normally about two ticks). */
    private double behind;
    /** The usual time between ticks, slowly followed. */
    private double usualTick = 0.05;
    private int ticks;
    private boolean dirty;
    private long savedVersion = -1;
    private boolean enabled = true;
    private int defaultSpeed = 80;
    private double nodeSnap = 22.5;
    private double viewDistance = 160;
    /** Trains further away than this (blocks) are drawn simply (their far look), 0 = always in full. */
    private double detailDistance = 32;
    /** Cars behind solid blocks (walls, tunnels, the ground) aren't drawn for a player (like the MTR mod). */
    private boolean hideUnseenTrains = true;
    /** Settings changed in the game (dashboard → Settings), on top of railway.yml; kept in railway-data.yml. */
    private final Map<String, Double> overrides = new LinkedHashMap<>();
    private boolean overridesLoaded;
    /** The settings that can be changed in the game: railway.yml key, default, smallest, largest. */
    public static final String[][] GAME_SETTINGS = {
            {"view-distance", "160", "16", "512"},
            {"rails.draw.view-distance", "96", "16", "512"},
            {"psd.view-distance", "96", "16", "512"},
            {"pids.view-distance", "48", "8", "256"},
            {"detail-distance", "32", "0", "256"},
    };

    public RailService(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.configFile = new File(plugin.getDataFolder(), "railway.yml");
        this.dataFile = new File(plugin.getDataFolder(), "railway-data.yml");
    }

    public LuminaPlugin plugin() {
        return plugin;
    }

    // ------------------------------------------------------------ loading and saving

    public void load() {
        if (!configFile.exists()) {
            plugin.saveResource("railway.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);
        // A newer railway.yml in the jar (config-version went up): the old one is put aside as
        // railway-old.yml, so new train settings and models aren't missed.
        java.io.InputStream stream = plugin.getResource("railway.yml");
        if (stream != null) {
            YamlConfiguration inJar = YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
            int newest = inJar.getInt("config-version", 1);
            if (config.getInt("config-version", 1) < newest) {
                File old = new File(plugin.getDataFolder(), "railway-old.yml");
                if (old.exists()) {
                    old.delete();
                }
                if (configFile.renameTo(old)) {
                    plugin.saveResource("railway.yml", true);
                    config = YamlConfiguration.loadConfiguration(configFile);
                    plugin.getLogger().info("railway.yml updated to version " + newest
                            + "; your old one is railway-old.yml if you had changed anything.");
                }
            }
        }
        if (!overridesLoaded && dataFile.exists()) {
            ConfigurationSection set = YamlConfiguration.loadConfiguration(dataFile).getConfigurationSection("settings");
            if (set != null) {
                for (String k : set.getKeys(true)) {
                    if (!set.isConfigurationSection(k)) {
                        overrides.put(k, set.getDouble(k));
                    }
                }
            }
        }
        overridesLoaded = true;
        overrides.forEach(config::set);
        enabled = config.getBoolean("enabled", true);
        defaultSpeed = config.getInt("rails.default-speed", 80);
        nodeSnap = config.getDouble("rails.node-angle-step", 22.5);
        viewDistance = config.getDouble("view-distance", 160);
        detailDistance = config.getDouble("detail-distance", 32);
        hideUnseenTrains = flag("hide-unseen-trains", true);
        loadSpecs();

        if (sim == null) {
            loadData();
            sim = new Simulator(net, this::spec);
            renderer = new TrainRenderer(this);
            track = new RailRenderer(this);
            rides = new RideManager(this);
            psds = new PsdManager(this);
            pids = new PidsManager(this);
            announcer = new Announcer(this);
            motorSound = new MotorSound(this);
            tool = new RailTool(this);
            dashboard = new Dashboard(this);
            sim.setListener(new Events());
            Bukkit.getPluginManager().registerEvents(rides, plugin);
            Bukkit.getPluginManager().registerEvents(tool, plugin);
            Bukkit.getPluginManager().registerEvents(dashboard, plugin);
            Bukkit.getPluginManager().registerEvents(renderer, plugin);
            Bukkit.getPluginManager().registerEvents(track, plugin);
            Bukkit.getPluginManager().registerEvents(psds, plugin);
            Bukkit.getPluginManager().registerEvents(pids, plugin);
            pids.load();
            psds.load();
            long now = System.currentTimeMillis();
            for (Depot depot : net.depots()) {
                if (depot.enabled) {
                    sim.deploy(depot, now);
                }
            }
        }
        rides.load(config);
        announcer.load(config);
        pids.loadSettings(config);
        psds.loadSettings(config);
        renderer.load(config);
        track.load(config);
        startTask();
    }

    private void loadSpecs() {
        specs.clear();
        TrainSpec placeholder = TrainSpec.placeholder();
        specs.put(placeholder.id, placeholder);
        ConfigurationSection trains = config.getConfigurationSection("trains");
        if (trains != null) {
            for (String id : trains.getKeys(false)) {
                ConfigurationSection c = trains.getConfigurationSection(id);
                if (c == null) {
                    continue;
                }
                TrainSpec s = new TrainSpec(id.toLowerCase(Locale.ROOT));
                s.name = c.getString("name", id);
                s.cars = Math.max(1, c.getInt("cars", 4));
                s.carLength = c.getDouble("car-length", 18);
                s.gap = c.getDouble("gap", 0.4);
                s.width = c.getDouble("width", 3);
                s.height = c.getDouble("height", 3.6);
                s.floorHeight = c.getDouble("floor-height", 1.0);
                s.wheelHeight = c.getDouble("wheel-height", 0);
                s.interiorLight = Math.max(0, Math.min(15, c.getInt("interior-light", 12)));
                s.bogieInset = c.getDouble("bogie-inset", 3);
                s.maxSpeedKmh = c.getDouble("max-speed", 90);
                s.acceleration = Math.max(0.1, c.getDouble("acceleration", 1.0));
                s.deceleration = Math.max(0.1, c.getDouble("deceleration", 1.0));
                s.jerk = Math.max(0.05, c.getDouble("brake-blending", 0.8));
                s.flareSpeedKmh = Math.max(0, c.getDouble("flare-speed", 9));
                s.flareBrake = Math.max(0.05, c.getDouble("flare-brake", 0.3));
                ConfigurationSection ms = c.getConfigurationSection("motor-sound");
                if (ms != null && ms.getBoolean("enabled", true) && ms.getString("sound") != null) {
                    TrainSpec.Motor m = new TrainSpec.Motor();
                    m.sound = ms.getString("sound");
                    m.rampGrains = Math.max(1, ms.getInt("ramp-grains", 96));
                    m.loopGrains = Math.max(1, ms.getInt("loop-grains", 5));
                    m.loopSpeed = Math.max(1, ms.getDouble("loop-speed", 50));
                    m.topSpeed = Math.max(m.loopSpeed, ms.getDouble("top-speed", 80));
                    m.topPitch = Math.max(0.5, Math.min(2.0, ms.getDouble("top-pitch", 1.6)));
                    m.volume = Math.max(0, ms.getDouble("volume", 1.0));
                    m.insideVolume = Math.max(0, ms.getDouble("inside-volume", 0.8));
                    m.distance = Math.max(4, ms.getDouble("hearing-distance", 40));
                    m.brake = ms.getBoolean("braking", true);
                    m.brakeVolume = Math.max(0, ms.getDouble("braking-volume", 0.8));
                    m.brakeEnd = Math.max(0, ms.getDouble("braking-end-speed", 8));
                    s.motor = m;
                }
                ConfigurationSection as = c.getConfigurationSection("aircon-sound");
                if (as != null && as.getBoolean("enabled", true) && as.getString("sound") != null) {
                    TrainSpec.Aircon ac = new TrainSpec.Aircon();
                    ac.sound = as.getString("sound");
                    ac.everyTicks = Math.max(10, as.getInt("every-ticks", 90));
                    ac.volume = Math.max(0, as.getDouble("volume", 0.25));
                    ac.insideVolume = Math.max(0, as.getDouble("inside-volume", 1.4));
                    ac.distance = Math.max(2, as.getDouble("hearing-distance", 12));
                    s.aircon = ac;
                }
                s.doorWidth = c.getDouble("door-width", 1.6);
                s.doorSlide = c.getDouble("door-slide", s.doorWidth / 2);
                s.doorPlug = Math.max(0, c.getDouble("door-plug", 0));
                s.doorPlugAt = Math.max(0.001, Math.min(1, c.getDouble("door-plug-at", 0.08)));
                s.doorMoveSeconds = Math.max(0.5, c.getDouble("door-move-seconds", 3));
                s.doorWarnSeconds = Math.max(0, c.getDouble("door-warn-seconds", 3));
                s.gangways = c.getBoolean("gangways", true);
                for (Object o : c.getList("doors", List.of())) {
                    if (o instanceof Number n) {
                        s.doors.add(n.doubleValue());
                    }
                }
                List<?> lengths = c.getList("car-lengths");
                if (lengths != null && !lengths.isEmpty()) {
                    s.carLengths = new double[lengths.size()];
                    for (int i = 0; i < lengths.size(); i++) {
                        s.carLengths[i] = lengths.get(i) instanceof Number n ? n.doubleValue() : s.carLength;
                    }
                    s.cars = Math.max(s.cars, s.carLengths.length);
                }
                List<?> cd = c.getList("car-doors");
                if (cd != null && !cd.isEmpty()) {
                    s.carDoors = new ArrayList<>();
                    for (Object o : cd) {
                        List<Double> list = new ArrayList<>();
                        if (o instanceof List<?> l) {
                            for (Object v : l) {
                                if (v instanceof Number n) {
                                    list.add(n.doubleValue());
                                }
                            }
                        }
                        s.carDoors.add(list);
                    }
                }
                for (Map<?, ?> m : c.getMapList("parts")) {
                    TrainSpec.Part p = part(m);
                    if (p != null) {
                        s.parts.add(p);
                    }
                }
                ConfigurationSection screens = c.getConfigurationSection("screens");
                if (screens != null) {
                    s.screenRunning = screens.getString("running", "");
                    s.screenArriving = screens.getString("arriving", s.screenRunning);
                    s.screenOpen = screens.getString("open", s.screenRunning);
                    s.screenClosing = screens.getString("closing", s.screenOpen);
                    s.screenOff = screens.getString("idle", "");
                    s.screenClosingFrames = Math.max(1, screens.getInt("closing-frames", 6));
                    s.screenProgressSteps = Math.max(1, screens.getInt("progress-steps", 10));
                    ConfigurationSection live = screens.getConfigurationSection("live");
                    if (live != null) {
                        s.liveScreens = live.getBoolean("enabled", true);
                        s.liveScreenWidth = live.getDouble("width", 1.4);
                        s.liveScreenDistance = live.getDouble("distance", 8);
                        for (Map<?, ?> m : live.getMapList("screens")) {
                            double[] v = new double[9];
                            String[] keys = {"center", "right", "up"};
                            boolean ok = true;
                            for (int i = 0; i < 3; i++) {
                                Object o = m.get(keys[i]);
                                if (!(o instanceof List<?> l) || l.size() != 3) {
                                    ok = false;
                                    break;
                                }
                                for (int j = 0; j < 3; j++) {
                                    v[i * 3 + j] = num(l.get(j), 0);
                                }
                            }
                            if (ok) {
                                s.liveScreenPlaces.add(v);
                            }
                        }
                        ConfigurationSection colors = live.getConfigurationSection("line-colors");
                        if (colors != null) {
                            for (String k : colors.getKeys(false)) {
                                s.lineColors.put(k.toUpperCase(Locale.ROOT), colors.getString(k, ""));
                            }
                        }
                        if (s.liveScreenPlaces.isEmpty()) {
                            s.liveScreens = false;
                        }
                    }
                    ConfigurationSection anim = screens.getConfigurationSection("closing-animation");
                    if (anim != null) {
                        s.closingTravel = anim.getDouble("travel", 0);
                        s.closingRepeat = Math.max(1, Math.min(10, anim.getInt("repeat", 1)));
                        s.closingPause = Math.max(0, anim.getDouble("pause", 0));
                        s.closingWarningRuns = Math.max(0, anim.getInt("warning-runs", 0));
                        s.closingFlashTicks = Math.max(1, anim.getInt("flash-ticks", 7));
                        List<Double> curve = anim.getDoubleList("curve");
                        if (curve.size() >= 2) {
                            s.closingCurve = curve.stream().mapToDouble(Double::doubleValue).toArray();
                        }
                        for (Map<?, ?> m : anim.getMapList("parts")) {
                            TrainSpec.Overlay o = new TrainSpec.Overlay();
                            o.model = m.get("model") == null ? "" : String.valueOf(m.get("model"));
                            o.flashModel = m.get("flash") == null ? "" : String.valueOf(m.get("flash"));
                            o.move = num(m.get("move"), 0);
                            o.pivot = num(m.get("pivot"), Double.NaN);
                            o.width = Math.max(1e-4, num(m.get("width"), 1));
                            if (!o.model.isEmpty()) {
                                s.closingOverlays.add(o);
                            }
                        }
                    }
                    ConfigurationSection codes = screens.getConfigurationSection("codes");
                    if (codes != null) {
                        for (String k : codes.getKeys(false)) {
                            s.screenCodes.put(k.toUpperCase(Locale.ROOT), codes.getString(k, ""));
                        }
                    }
                }
                specs.put(s.id, s);
            }
        }
        defaultSpec = config.getString("default-train", "placeholder").toLowerCase(Locale.ROOT);
        if (!specs.containsKey(defaultSpec)) {
            defaultSpec = "placeholder";
        }
    }

    private static TrainSpec.Part part(Map<?, ?> m) {
        TrainSpec.Part p = new TrainSpec.Part();
        if (m.get("block") != null) {
            p.kind = "block";
            p.value = String.valueOf(m.get("block"));
        } else if (m.get("item") != null) {
            p.kind = "item";
            p.value = String.valueOf(m.get("item"));
        } else {
            return null;
        }
        Object scale = m.get("scale");
        if (scale instanceof List<?> l && l.size() == 3) {
            p.sx = num(l.get(0), 1);
            p.sy = num(l.get(1), 1);
            p.sz = num(l.get(2), 1);
        } else if (scale instanceof Number n) {
            p.sx = p.sy = p.sz = n.doubleValue();
        }
        p.model = m.get("model") == null ? "" : String.valueOf(m.get("model"));
        p.customModelData = (int) num(m.get("cmd"), -1);
        p.display = m.get("display") == null ? "head" : String.valueOf(m.get("display"));
        p.x = num(m.get("x"), 0);
        p.y = num(m.get("y"), 0);
        p.z = num(m.get("z"), 0);
        p.yaw = num(m.get("yaw"), 0);
        p.pitch = num(m.get("pitch"), 0);
        p.roll = num(m.get("roll"), 0);
        p.cars = m.get("cars") == null ? "all" : String.valueOf(m.get("cars")).toLowerCase(Locale.ROOT);
        p.role = m.get("role") == null ? "" : String.valueOf(m.get("role")).toLowerCase(Locale.ROOT);
        p.brightness = (int) num(m.get("brightness"), -1);
        p.anchor = m.get("anchor") == null ? "" : String.valueOf(m.get("anchor")).toLowerCase(Locale.ROOT);
        return p;
    }

    private static double num(Object o, double def) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return o == null ? def : Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public TrainSpec spec(String id) {
        TrainSpec s = id == null || id.isEmpty() ? null : specs.get(id.toLowerCase(Locale.ROOT));
        return s != null ? s : specs.get(defaultSpec);
    }

    public Map<String, TrainSpec> specs() {
        return specs;
    }

    public String defaultSpecId() {
        return defaultSpec;
    }

    private void loadData() {
        net = new RailNetwork();
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection nodes = y.getConfigurationSection("nodes");
        if (nodes != null) {
            for (String k : nodes.getKeys(false)) {
                ConfigurationSection c = nodes.getConfigurationSection(k);
                if (c != null) {
                    net.putNode(Long.parseLong(k), c.getString("world", "world"),
                            new Vec3(c.getDouble("x"), c.getDouble("y"), c.getDouble("z")), c.getDouble("yaw"));
                }
            }
        }
        ConfigurationSection rails = y.getConfigurationSection("rails");
        if (rails != null) {
            for (String k : rails.getKeys(false)) {
                ConfigurationSection c = rails.getConfigurationSection(k);
                if (c == null) {
                    continue;
                }
                Node a = net.node(c.getLong("a")), b = net.node(c.getLong("b"));
                if (a == null || b == null) {
                    continue;
                }
                RailType type;
                try {
                    type = RailType.valueOf(c.getString("type", "NORMAL"));
                } catch (IllegalArgumentException e) {
                    type = RailType.NORMAL;
                }
                net.putRail(Long.parseLong(k), a, b, type, c.getInt("speed", defaultSpeed));
            }
        }
        ConfigurationSection platforms = y.getConfigurationSection("platforms");
        if (platforms != null) {
            for (String k : platforms.getKeys(false)) {
                ConfigurationSection c = platforms.getConfigurationSection(k);
                Platform p = net.platform(Long.parseLong(k));
                if (c == null || p == null) {
                    continue;
                }
                p.station = c.getString("station", "");
                p.name = c.getString("name", "");
                p.dwellSeconds = c.getInt("dwell", 25);
                try {
                    p.side = Side.valueOf(c.getString("side", "BOTH"));
                } catch (IllegalArgumentException e) {
                    p.side = Side.BOTH;
                }
                p.psd = c.getBoolean("psd", false);
                p.psdType = c.getString("psd-type", "psd");
                p.psdOffset = c.getDouble("psd-offset", 2.0);
            }
        }
        ConfigurationSection sidings = y.getConfigurationSection("sidings");
        if (sidings != null) {
            for (String k : sidings.getKeys(false)) {
                Siding s = net.siding(Long.parseLong(k));
                if (s != null) {
                    s.depotId = sidings.getLong(k + ".depot");
                }
            }
        }
        ConfigurationSection routes = y.getConfigurationSection("routes");
        if (routes != null) {
            for (String k : routes.getKeys(false)) {
                ConfigurationSection c = routes.getConfigurationSection(k);
                if (c == null) {
                    continue;
                }
                Route r = new Route(Long.parseLong(k));
                r.name = c.getString("name", "");
                r.line = c.getString("line", "");
                r.destination = c.getString("destination", "");
                for (long id : c.getLongList("platforms")) {
                    if (net.platform(id) != null) {
                        r.platforms.add(id);
                    }
                }
                net.putRoute(r);
            }
        }
        ConfigurationSection depots = y.getConfigurationSection("depots");
        if (depots != null) {
            for (String k : depots.getKeys(false)) {
                ConfigurationSection c = depots.getConfigurationSection(k);
                if (c == null) {
                    continue;
                }
                Depot d = new Depot(Long.parseLong(k));
                d.name = c.getString("name", "Depot");
                d.headwaySeconds = Math.max(10, c.getInt("headway", 180));
                d.trainType = c.getString("train", "");
                d.enabled = c.getBoolean("enabled", true);
                d.repeat = c.getBoolean("repeat", true);
                d.spawn = c.getBoolean("new-trains", false);
                for (long id : c.getLongList("routes")) {
                    if (net.route(id) != null) {
                        d.routes.add(id);
                    }
                }
                net.putDepot(d);
            }
        }
        net.setNextId(y.getLong("next-id", 1));
        net.changed();
        savedVersion = net.version();
    }

    /** Writes railway-data.yml now. */
    public void save() {
        save(false);
    }

    /** Saves what's built; in the background (writing the file off the main thread) while running. */
    public void save(boolean inBackground) {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Lumina Railway: everything that is built. Use the dashboard (/railway) instead of editing this."));
        y.set("next-id", net.nextId());
        for (Node n : net.nodes()) {
            String k = "nodes." + n.id + ".";
            y.set(k + "world", n.world);
            y.set(k + "x", round(n.pos.x()));
            y.set(k + "y", round(n.pos.y()));
            y.set(k + "z", round(n.pos.z()));
            y.set(k + "yaw", round(n.yaw));
        }
        for (Rail r : net.rails()) {
            String k = "rails." + r.id + ".";
            y.set(k + "a", r.a.id);
            y.set(k + "b", r.b.id);
            y.set(k + "type", r.type.name());
            y.set(k + "speed", r.speed);
        }
        for (Platform p : net.platforms()) {
            String k = "platforms." + p.railId + ".";
            y.set(k + "station", p.station);
            y.set(k + "name", p.name);
            y.set(k + "dwell", p.dwellSeconds);
            y.set(k + "side", p.side.name());
            y.set(k + "psd", p.psd);
            y.set(k + "psd-type", p.psdType);
            y.set(k + "psd-offset", p.psdOffset);
        }
        for (Siding s : net.sidings()) {
            y.set("sidings." + s.railId + ".depot", s.depotId);
        }
        for (Route r : net.routes()) {
            String k = "routes." + r.id + ".";
            y.set(k + "name", r.name);
            y.set(k + "line", r.line);
            y.set(k + "destination", r.destination);
            y.set(k + "platforms", new ArrayList<>(r.platforms));
        }
        for (Depot d : net.depots()) {
            String k = "depots." + d.id + ".";
            y.set(k + "name", d.name);
            y.set(k + "headway", d.headwaySeconds);
            y.set(k + "train", d.trainType);
            y.set(k + "enabled", d.enabled);
            y.set(k + "repeat", d.repeat);
            y.set(k + "new-trains", d.spawn);
            y.set(k + "routes", new ArrayList<>(d.routes));
        }
        for (Map.Entry<String, Double> e : overrides.entrySet()) {
            y.set("settings." + e.getKey(), e.getValue());
        }
        long version = net.version();
        if (inBackground && plugin.isEnabled()) {
            // the list is made here; turning it into text and writing it happens off the main thread
            savedVersion = version;
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(y));
        } else {
            write(y);
            savedVersion = version;
        }
        pids.save();
        psds.save();
    }

    /** Writes railway-data.yml (one write at a time, in the order they were made). */
    private synchronized void write(YamlConfiguration y) {
        try {
            String text = y.saveToString();
            java.nio.file.Path tmp = dataFile.toPath().resolveSibling(dataFile.getName() + ".tmp");
            java.nio.file.Files.writeString(tmp, text, java.nio.charset.StandardCharsets.UTF_8);
            try {
                java.nio.file.Files.move(tmp, dataFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                java.nio.file.Files.move(tmp, dataFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save railway-data.yml: " + e.getMessage());
        }
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    /** Marks the network as changed: saved within a few seconds, PSDs and caches are rebuilt. */
    public void changed() {
        net.changed();
        dirty = true;
    }

    // ------------------------------------------------------------ running

    private void startTask() {
        if (task != null) {
            task.cancel();
        }
        lastNanos = System.nanoTime();
        behind = 0;
        usualTick = 0.05;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
    }

    private void tick() {
        long nanos = System.nanoTime();
        double dt = (nanos - lastNanos) / 1e9;
        lastNanos = nanos;
        tickSeconds = tickSeconds * 0.9 + Math.min(1, dt) * 0.1;
        double step = evenStep(dt);
        // each part is timed, for /lumina lag (Lumina's own share of every tick)
        long t = LuminaTimings.start();
        if (enabled) {
            sim.tick(step, System.currentTimeMillis());
        }
        t = lap("railway: trains running", t);
        int interp = interpolationTicks();
        renderer.update(interp);
        t = lap("railway: trains drawn", t);
        rides.update(step, interp);
        t = lap("railway: riding", t);
        psds.update(interp);
        t = lap("railway: platform doors", t);
        announcer.update();
        t = lap("railway: announcements", t);
        motorSound.update();
        t = lap("railway: motor sound", t);
        if (++ticks % 20 == 0) {
            pids.update();
            t = lap("railway: PIDS", t);
        }
        if (ticks % 5 == 0) {
            tool.preview();
            t = lap("railway: rail tool", t);
        }
        if (ticks % 10 == 0) {
            track.update();
            t = lap("railway: track drawn", t);
        }
        if ((dirty || net.version() != savedVersion) && ticks % 100 == 0) {
            dirty = false;
            save(true);
            lap("railway: saving", t);
        }
    }

    /**
     * How far to move the trains on this tick: about the same every tick. Players' games show one
     * step per tick, so when the server's ticks come unevenly (a slow tick, then a quick one) trains
     * moved by the real time between ticks lurch forward and hold back on screen. A late tick is
     * made up over the next ticks instead; the trains run about two ticks behind the clock.
     */
    private double evenStep(double dt) {
        dt = Math.max(0, dt);
        usualTick = usualTick * 0.95 + Math.min(1, dt) * 0.05;
        behind += dt;
        if (behind > 2) {
            behind = usualTick; // the server stood still for a while: don't race to catch up
        }
        double step = usualTick + 0.1 * (behind - usualTick - 0.1);
        step = Math.max(0, Math.min(behind, step));
        behind -= step;
        return step;
    }

    private static long lap(String name, long started) {
        LuminaTimings.stop(name, started);
        return LuminaTimings.start();
    }

    /**
     * How many client ticks a move takes to play out. Matches the time between our updates, so
     * trains glide smoothly even when the server runs slow.
     */
    public int interpolationTicks() {
        return (int) Math.max(2, Math.min(8, Math.round(tickSeconds / 0.05) + 1));
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (rides != null) {
            rides.stopAll();
        }
        if (renderer != null) {
            renderer.clear();
        }
        if (track != null) {
            track.clear();
        }
        if (psds != null) {
            psds.clear();
        }
        if (pids != null) {
            pids.clear();
        }
        if (announcer != null) {
            announcer.clear();
        }
        if (net != null && sim != null) {
            save();
        }
    }

    // ------------------------------------------------------------ access

    public RailNetwork network() {
        return net;
    }

    public Simulator simulator() {
        return sim;
    }

    public TrainRenderer renderer() {
        return renderer;
    }

    public RideManager rides() {
        return rides;
    }

    public PsdManager psds() {
        return psds;
    }

    public PidsManager pids() {
        return pids;
    }

    public Announcer announcer() {
        return announcer;
    }

    public RailTool tool() {
        return tool;
    }

    public Dashboard dashboard() {
        return dashboard;
    }

    public YamlConfiguration config() {
        return config;
    }

    public boolean enabled() {
        return enabled;
    }

    public int defaultSpeed() {
        return defaultSpeed;
    }

    public double nodeSnap() {
        return nodeSnap;
    }

    /** A setting as it is now (railway.yml, or what was set in the game). */
    public double setting(String key, double def) {
        return config.getDouble(key, def);
    }

    /** Whether a setting was changed in the game. */
    public boolean settingChanged(String key) {
        return overrides.containsKey(key);
    }

    /** Changes a setting from the game: used straight away and kept (railway.yml stays as it is). */
    public void changeSetting(String key, double value) {
        overrides.put(key, value);
        config.set(key, value);
        applySettings();
        dirty = true;
    }

    /** Back to the values in railway.yml. */
    public void resetSettings() {
        YamlConfiguration file = YamlConfiguration.loadConfiguration(configFile);
        for (String key : overrides.keySet()) {
            config.set(key, file.get(key));
        }
        overrides.clear();
        applySettings();
        dirty = true;
    }

    private void applySettings() {
        viewDistance = config.getDouble("view-distance", 160);
        detailDistance = config.getDouble("detail-distance", 32);
        hideUnseenTrains = flag("hide-unseen-trains", true);
        // how the trains drive: the same train types the running trains use, changed in place
        for (TrainSpec s : specs.values()) {
            String k = "trains." + s.id + ".";
            if (config.isConfigurationSection("trains." + s.id)) {
                s.acceleration = Math.max(0.1, config.getDouble(k + "acceleration", s.acceleration));
                s.deceleration = Math.max(0.1, config.getDouble(k + "deceleration", s.deceleration));
                s.maxSpeedKmh = config.getDouble(k + "max-speed", s.maxSpeedKmh);
                s.jerk = Math.max(0.05, config.getDouble(k + "brake-blending", s.jerk));
                s.flareSpeedKmh = Math.max(0, config.getDouble(k + "flare-speed", s.flareSpeedKmh));
                s.liveScreenDistance = Math.max(0, config.getDouble(k + "screens.live.distance", s.liveScreenDistance));
            }
        }
        if (sim != null) {
            sim.speedsChanged();
        }
        track.load(config);
        psds.loadSettings(config);
        pids.loadSettings(config);
    }

    /** Within this many blocks trains are drawn in full; further away their far look (0: always in full). */
    public double detailDistance() {
        return detailDistance;
    }

    public boolean hideUnseenTrains() {
        return hideUnseenTrains;
    }

    /** An on/off setting: true/false in railway.yml, or 1/0 when changed in the game. */
    public boolean flag(String key, boolean def) {
        Object o = config.get(key);
        if (o instanceof Boolean b) {
            return b;
        }
        if (o instanceof Number n) {
            return n.doubleValue() > 0;
        }
        return def;
    }

    public double viewDistance() {
        return viewDistance;
    }

    /** The railway's own drawn track. */
    public RailRenderer track() {
        return track;
    }

    /** Text from messages.yml under rail. */
    public String t(String key, Object... placeholders) {
        return plugin.msg().get("rail." + key, placeholders);
    }

    // ------------------------------------------------------------ names for people

    /** Station name for a station code from network.yml ("LM2" to "Civic Skyline"), or the code. */
    public String stationName(String code) {
        if (code == null || code.isEmpty()) {
            return "";
        }
        for (nl.jamie1408g.lumina.network.Station s : plugin.network().network().stations()) {
            for (String c : s.codes()) {
                if (c.equalsIgnoreCase(code)) {
                    return s.name();
                }
            }
        }
        return code;
    }

    /** The station with a code from network.yml ("LM2"), or null. */
    public nl.jamie1408g.lumina.network.Station station(String code) {
        if (code == null || code.isEmpty()) {
            return null;
        }
        for (nl.jamie1408g.lumina.network.Station s : plugin.network().network().stations()) {
            for (String c : s.codes()) {
                if (c.equalsIgnoreCase(code)) {
                    return s;
                }
            }
        }
        return null;
    }

    /** A line from network.yml by its code, or null. */
    public nl.jamie1408g.lumina.network.Line line(String code) {
        return code == null || code.isEmpty() ? null : plugin.network().network().line(code);
    }

    /** The platform whose track passes nearest to a point (within max blocks, same world), or null. */
    public Platform nearestPlatform(String world, nl.jamie1408g.lumina.rail.core.Vec3 at, double max) {
        Platform best = null;
        double bestD = max;
        for (Platform p : net.platforms()) {
            Rail r = net.rail(p.railId);
            if (r == null || !r.world().equals(world)
                    || r.curve.pointAt(r.length() / 2).distance(at) > r.length() / 2 + max) {
                continue;
            }
            double d = net.nearestOn(r, at).distance();
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    /** "LM2 Civic Skyline" or "#12" for a platform without a station. */
    public String platformLabel(Platform p) {
        if (p == null) {
            return "?";
        }
        if (p.station.isEmpty()) {
            return "#" + p.railId;
        }
        String name = stationName(p.station);
        return p.station.toUpperCase(Locale.ROOT) + (name.equalsIgnoreCase(p.station) ? "" : " " + name)
                + (p.name.isEmpty() ? "" : " (" + p.name + ")");
    }

    /** The line of a route from network.yml, or null. */
    public nl.jamie1408g.lumina.network.Line line(Route route) {
        return route == null || route.line.isEmpty() ? null : plugin.network().network().line(route.line);
    }

    /** Chat colour of a route's line ("&b"), or white. */
    public String lineColor(Route route) {
        nl.jamie1408g.lumina.network.Line l = line(route);
        return l == null || l.color().isEmpty() ? "&f" : l.color();
    }

    /** Where a route goes: its destination text, or the station of its last platform. */
    public String destination(Route route) {
        if (route == null) {
            return "";
        }
        if (!route.destination.isEmpty()) {
            return route.destination;
        }
        if (route.platforms.isEmpty()) {
            return route.name;
        }
        Platform last = net.platform(route.platforms.get(route.platforms.size() - 1));
        return last == null ? route.name : stationName(last.station);
    }

    /** A name for a route made from its line and destination ("LML to Bukit Simei"). */
    public String autoName(Route route) {
        String dest = destination(route);
        return (route.line.isEmpty() ? "" : route.line.toUpperCase(Locale.ROOT) + " ") + "to " + (dest.isEmpty() ? "?" : dest);
    }

    /** The route a train shows: the one of the stop it drives to (or the one it carries on as). */
    public Route shownRoute(Train t) {
        Stop s = t.stop();
        if (s == null) {
            return null;
        }
        if (t.state() == Train.State.STOPPED && s.departsAs != null && s.terminus) {
            return s.departsAs;
        }
        return s.route;
    }

    // ------------------------------------------------------------ live times for the journey planner

    /**
     * Seconds until the next train of a line leaves a station towards another station, or -1 when
     * none is running. Uses the routes of that line that stop at both, in that order.
     */
    public double nextTrain(String lineCode, String fromCode, String towardsCode) {
        if (sim == null) {
            return -1;
        }
        double best = -1;
        for (Route route : net.routes()) {
            if (!route.line.equalsIgnoreCase(lineCode)) {
                continue;
            }
            int from = -1, to = -1;
            for (int i = 0; i < route.platforms.size(); i++) {
                Platform p = net.platform(route.platforms.get(i));
                if (p == null) {
                    continue;
                }
                if (from < 0 && p.station.equalsIgnoreCase(fromCode)) {
                    from = i;
                } else if (from >= 0 && p.station.equalsIgnoreCase(towardsCode)) {
                    to = i;
                    break;
                }
            }
            if (from < 0 || to < 0) {
                continue;
            }
            double s = sim.nextDepartureSeconds(route.platforms.get(from), route.id, 3600);
            if (s >= 0 && (best < 0 || s < best)) {
                best = s;
            }
        }
        return best;
    }

    // ------------------------------------------------------------ events from the simulator

    private final class Events implements Simulator.Listener {
        @Override
        public void departed(Train train, Stop from) {
            announcer.departed(train, from);
        }

        @Override
        public void approaching(Train train, Stop stop) {
            announcer.approaching(train, stop);
        }

        @Override
        public void arrived(Train train, Stop stop) {
            announcer.arrived(train, stop);
        }

        @Override
        public void doorsOpening(Train train, Stop stop) {
            announcer.doorsOpening(train, stop);
        }

        @Override
        public void doorsClosing(Train train, Stop stop) {
            announcer.doorsClosing(train, stop);
        }

        @Override
        public void removed(Train train) {
            rides.trainRemoved(train);
            renderer.remove(train);
        }
    }
}
