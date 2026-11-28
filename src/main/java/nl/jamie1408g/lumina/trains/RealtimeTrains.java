package nl.jamie1408g.lumina.trains;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Keeps Lumina's trains at their real speed when the server lags.
 *
 * TrainCarts moves a train a bit every server tick, so at 10 TPS trains run at half speed. TrainCarts
 * has its own fix for that, "realtime physics" (/train realtime): it looks at how long the last tick
 * really took and moves the train that much further, in small steps so it still passes over every
 * sign and stops at the right spot. Its station waits already count real seconds. It's off by
 * default, per train, and trains are spawned and removed all the time, so Lumina switches it on
 * for every train inside the Lumina city border, once a second.
 *
 * Lumina only switches it on for trains that had it off, and remembers which ones. Those get it
 * switched off again when they leave the city, when this is turned off and when Lumina stops, so
 * other towns' trains are never left changed. Trains that already had it on are left alone.
 *
 * TrainCarts is reached by reflection, so Lumina still runs (and builds) without it.
 */
public final class RealtimeTrains {

    private static final String TRAINCARTS = "Train_Carts";

    private final LuminaPlugin plugin;
    /** Names of the trains Lumina switched realtime physics on for. */
    private final Set<String> switchedOn = new HashSet<>();

    private boolean enabled = true;
    private boolean allTrains;
    private BukkitTask task;

    // TrainCarts methods
    private Plugin trainCarts;
    private Method getGroups;
    private Method getProperties;
    private Method head;
    private Method getBlock;
    private Method hasRealtime;
    private Method setRealtime;
    private Method getTrainName;
    private String broken;

    // last round, for /lumina trains
    private int trains;
    private int inScope;
    private int realtime;

    public RealtimeTrains(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        FileConfiguration c = plugin.getConfig();
        enabled = c.getBoolean("trains.realtime", true);
        allTrains = c.getString("trains.scope", "city").trim().toLowerCase(Locale.ROOT).equals("all");
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (!enabled) {
            switchAllBack();
            return;
        }
        if (!allTrains) {
            update(); // trains outside the city that Lumina switched on before go back now
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::update, 40L, 20L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        switchAllBack();
    }

    /** Finds TrainCarts and its methods. False when it isn't there (yet) or doesn't fit. */
    private boolean resolve() {
        if (broken != null) {
            return false;
        }
        Plugin tc = Bukkit.getPluginManager().getPlugin(TRAINCARTS);
        if (tc == null || !tc.isEnabled()) {
            trainCarts = null;
            return false;
        }
        if (tc == trainCarts && getGroups != null) {
            return true;
        }
        try {
            ClassLoader loader = tc.getClass().getClassLoader();
            Class<?> store = Class.forName("com.bergerkiller.bukkit.tc.controller.MinecartGroupStore", true, loader);
            Class<?> group = Class.forName("com.bergerkiller.bukkit.tc.controller.MinecartGroup", true, loader);
            Class<?> member = Class.forName("com.bergerkiller.bukkit.tc.controller.MinecartMember", true, loader);
            Class<?> properties = Class.forName("com.bergerkiller.bukkit.tc.properties.TrainProperties", true, loader);
            getGroups = store.getMethod("getGroups");
            getProperties = group.getMethod("getProperties");
            head = group.getMethod("head");
            getBlock = member.getMethod("getBlock");
            hasRealtime = properties.getMethod("hasRealtimePhysics");
            setRealtime = properties.getMethod("setRealtimePhysics", boolean.class);
            getTrainName = properties.getMethod("getTrainName");
            trainCarts = tc;
            plugin.getLogger().info("TrainCarts " + tc.getDescription().getVersion() + " found: "
                    + (allTrains ? "all trains" : "trains inside the city border")
                    + " keep their real speed when the server lags (TrainCarts realtime physics).");
            return true;
        } catch (Throwable t) {
            giveUp(t);
            return false;
        }
    }

    private void giveUp(Throwable t) {
        if (t instanceof InvocationTargetException e && e.getCause() != null) {
            t = e.getCause();
        }
        broken = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
        plugin.getLogger().warning("Realtime trains don't work with this TrainCarts version (" + broken
                + "). Trains run as they normally do; the rest of Lumina is fine.");
    }

    /** Once a second: realtime on for trains in the city, back off for the ones Lumina switched on that left. */
    private void update() {
        if (!enabled || !resolve()) {
            return;
        }
        try {
            int all = 0;
            int scope = 0;
            int on = 0;
            for (Object group : groups()) {
                all++;
                Object properties = getProperties.invoke(group);
                if (properties == null) {
                    continue;
                }
                String name = (String) getTrainName.invoke(properties);
                boolean has = (Boolean) hasRealtime.invoke(properties);
                if (allTrains || inCity(group)) {
                    scope++;
                    if (!has) {
                        setRealtime.invoke(properties, true);
                        switchedOn.add(name);
                    }
                    on++;
                } else if (has && switchedOn.remove(name)) {
                    setRealtime.invoke(properties, false);
                }
            }
            trains = all;
            inScope = scope;
            realtime = on;
        } catch (Throwable t) {
            giveUp(t);
        }
    }

    /** Switches realtime off again for the loaded trains Lumina switched it on for. */
    private void switchAllBack() {
        if (switchedOn.isEmpty() || !resolve()) {
            switchedOn.clear();
            return;
        }
        try {
            for (Object group : groups()) {
                Object properties = getProperties.invoke(group);
                if (properties != null && switchedOn.contains((String) getTrainName.invoke(properties))
                        && (Boolean) hasRealtime.invoke(properties)) {
                    setRealtime.invoke(properties, false);
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not switch realtime physics back off for some trains: " + t);
        }
        switchedOn.clear();
    }

    private List<Object> groups() throws ReflectiveOperationException {
        Object set = getGroups.invoke(null);
        List<Object> list = new ArrayList<>();
        if (set instanceof Collection<?> c) {
            for (Object o : c.toArray()) {
                list.add(o);
            }
        } else if (set instanceof Iterable<?> it) {
            for (Object o : it) {
                list.add(o);
            }
        }
        return list;
    }

    /** Whether the front of the train is inside the Lumina city border. */
    private boolean inCity(Object group) {
        try {
            Object front = head.invoke(group);
            Object block = front == null ? null : getBlock.invoke(front);
            return block instanceof Block b && plugin.city().inCity(b.getLocation());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false; // e.g. a train without carts
        }
    }

    // ------------------------------------------------------------ for /lumina trains

    public boolean enabled() {
        return enabled;
    }

    public boolean allTrains() {
        return allTrains;
    }

    /** TrainCarts version, or null when it isn't installed. */
    public String trainCartsVersion() {
        Plugin tc = Bukkit.getPluginManager().getPlugin(TRAINCARTS);
        return tc == null ? null : tc.getDescription().getVersion();
    }

    /** Why it doesn't work with this TrainCarts, or null. */
    public String broken() {
        return broken;
    }

    public int trains() {
        return trains;
    }

    public int inScope() {
        return inScope;
    }

    public int realtime() {
        return realtime;
    }
}
