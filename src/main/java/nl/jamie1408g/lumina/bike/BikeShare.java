package nl.jamie1408g.lumina.bike;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.card.GateModel;
import nl.jamie1408g.lumina.guide.JourneyGuide;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Bike share: E-Steps and E-Bikes standing in docks at hubs around the city.
 *
 * Right-click a bike in a dock to unlock it (you need some LumiCoins); you then ride it like a horse
 * (an invisible one, with the bike model under you). The meter runs from unlocking until the bike is
 * back in a dock: every started 10 seconds costs the type's price, paid when the ride ends. Get off
 * (sneak) at a hub with a free dock and the bike is parked there. Get off anywhere else and the bike
 * stays there with the meter running: right-click it to ride on. Left outside a hub for too long, it
 * is towed to the nearest hub with a free dock, with a parking fine. Hubs only have the bikes riders
 * bring back, so one can run empty or full. Quitting ends the ride (towed, fined if it wasn't at a
 * hub); a server stop ends every ride without a fine.
 *
 * Every entity is temporary (not saved with the world) and built again when its chunk is loaded, so
 * nothing is left behind. Hubs and bikes out on a ride are kept in bikes.yml.
 */
public final class BikeShare implements Listener {

    private static final String TAG = "lumina_bike";
    private static final String MOUNT_TAG = "lumina_bike_mount";
    private static final long UNIT_MILLIS = 10_000L;
    private static final int MAX_DOCKS = 24;

    /** A hub: a row of docks going to the right from x, y, z, the bikes facing yaw. */
    public static final class Hub {
        final String id;
        String name;
        final String world;
        final int x;
        final int y;
        final int z;
        final float yaw;
        BikeType[] slots;
        final List<List<UUID>> dockViews = new ArrayList<>();
        final List<UUID> hitboxes = new ArrayList<>();
        UUID label;

        Hub(String id, String name, String world, int x, int y, int z, float yaw, int docks) {
            this.id = id;
            this.name = name;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.slots = new BikeType[docks];
        }

        public String id() {
            return id;
        }

        public String name() {
            return name;
        }

        public int count(BikeType type) {
            int n = 0;
            for (BikeType t : slots) {
                if (t == type) {
                    n++;
                }
            }
            return n;
        }

        public int free() {
            return count(null);
        }

        double dockX(int i) {
            return x + 0.5 + GateModel.toWorld(-i, 0, yaw)[0];
        }

        double dockZ(int i) {
            return z + 0.5 + GateModel.toWorld(-i, 0, yaw)[1];
        }

        Location dock(World w, int i) {
            return new Location(w, dockX(i), y, dockZ(i), yaw, 0f);
        }
    }

    /** A bike out of its dock: being ridden (horse set) or left somewhere (leftAt set). */
    private static final class Ride {
        final UUID rider;
        final String riderName;
        final BikeType type;
        final long start;
        UUID horse;
        final List<UUID> model = new ArrayList<>();
        UUID hitbox;
        Location leftAt;
        long leftSince;
        boolean leftAtHub;
        boolean warnedTow;
        boolean slowed;
        float dy;
        float lastYaw;

        Ride(UUID rider, String riderName, BikeType type, long start) {
            this.rider = rider;
            this.riderName = riderName;
            this.type = type;
            this.start = start;
        }
    }

    private record DockRef(Hub hub, int dock) {
    }

    private final LuminaPlugin plugin;
    private final Map<String, Hub> hubs = new LinkedHashMap<>();
    private final Map<UUID, Ride> rides = new HashMap<>();
    /** Click boxes: a dock (DockRef) or a bike left outside a hub (Ride). */
    private final Map<UUID, Object> clickables = new HashMap<>();
    private final Map<UUID, Long> lastClick = new HashMap<>();
    private File file;
    private BukkitTask task;
    private boolean mounting;
    private int ticks;

    private boolean enabled = true;
    private final Map<BikeType, String> names = new EnumMap<>(BikeType.class);
    private final Map<BikeType, Long> prices = new EnumMap<>(BikeType.class);
    private final Map<BikeType, Double> speeds = new EnumMap<>(BikeType.class);
    private final Map<BikeType, String> colors = new EnumMap<>(BikeType.class);
    private long minToUnlock = 500;
    private long parkingFine = 2500;
    private long towMillis = 15 * 60_000L;
    private double parkRadius = 4;
    private double mountScale = 0.65;
    private int bikesPerHub = 6;

    public BikeShare(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------ loading and saving

    public void load() {
        file = new File(plugin.getDataFolder(), "bikes.yml");
        loadSettings();
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        hubs.clear();
        ConfigurationSection hs = yml.getConfigurationSection("hubs");
        if (hs != null) {
            for (String id : hs.getKeys(false)) {
                ConfigurationSection h = hs.getConfigurationSection(id);
                if (h == null) {
                    continue;
                }
                List<String> docks = h.getStringList("docks");
                Hub hub = new Hub(id, h.getString("name", id), h.getString("world", "world"), h.getInt("x"),
                        h.getInt("y"), h.getInt("z"), (float) h.getDouble("yaw"), Math.max(1, docks.size()));
                for (int i = 0; i < docks.size(); i++) {
                    hub.slots[i] = BikeType.parse(docks.get(i));
                }
                hubs.put(id, hub);
            }
        }
        // Bikes still out after a crash: back to a hub, nobody pays.
        ConfigurationSection out = yml.getConfigurationSection("out");
        int back = 0;
        if (out != null) {
            for (String key : out.getKeys(false)) {
                BikeType type = BikeType.parse(out.getString(key + ".type"));
                World w = Bukkit.getWorld(out.getString(key + ".world", ""));
                Location at = w == null ? null : new Location(w, out.getDouble(key + ".x"), out.getDouble(key + ".y"), out.getDouble(key + ".z"));
                if (type != null && returnToHub(type, at) != null) {
                    back++;
                }
            }
        }
        if (back > 0) {
            plugin.getLogger().info("Bike share: " + back + " bikes that were out when the server stopped are back in a hub.");
        }
        save();
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 1L);
        }
    }

    /** config.yml, also on /lumina reload (the hubs are built again with the new colours and texts). */
    public void loadSettings() {
        FileConfiguration c = plugin.getConfig();
        enabled = c.getBoolean("bikeshare.enabled", true);
        minToUnlock = Money.fromDouble(c.getDouble("bikeshare.min-to-unlock", 5));
        parkingFine = Money.fromDouble(c.getDouble("bikeshare.parking-fine", 25));
        towMillis = Math.max(1, c.getLong("bikeshare.tow-after-minutes", 15)) * 60_000L;
        parkRadius = Math.max(1, c.getDouble("bikeshare.park-radius", 4));
        mountScale = Math.max(0.3, Math.min(1.0, c.getDouble("bikeshare.mount-scale", 0.65)));
        bikesPerHub = Math.max(1, c.getInt("bikeshare.bikes-per-hub", 6));
        for (BikeType type : BikeType.values()) {
            String p = "bikeshare.types." + type.key() + ".";
            names.put(type, c.getString(p + "name", type.defaultName()));
            prices.put(type, Money.fromDouble(c.getDouble(p + "price-per-10-seconds", 1)));
            speeds.put(type, Math.max(0.05, Math.min(1.0, c.getDouble(p + "speed", type.defaultSpeed()))));
            colors.put(type, c.getString(p + "color", type.defaultColor()));
        }
    }

    public void reloadViews() {
        for (Hub hub : hubs.values()) {
            clearViews(hub);
        }
        // Built again within a second by tick() (where the chunks are loaded).
    }

    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Hub hub : hubs.values()) {
            String p = "hubs." + hub.id + ".";
            yml.set(p + "name", hub.name);
            yml.set(p + "world", hub.world);
            yml.set(p + "x", hub.x);
            yml.set(p + "y", hub.y);
            yml.set(p + "z", hub.z);
            yml.set(p + "yaw", (double) hub.yaw);
            List<String> docks = new ArrayList<>();
            for (BikeType t : hub.slots) {
                docks.add(t == null ? "-" : t.key());
            }
            yml.set(p + "docks", docks);
        }
        for (Ride r : rides.values()) {
            Location at = where(r);
            String p = "out." + r.rider + ".";
            yml.set(p + "type", r.type.key());
            yml.set(p + "player", r.riderName);
            if (at != null && at.getWorld() != null) {
                yml.set(p + "world", at.getWorld().getName());
                yml.set(p + "x", at.getX());
                yml.set(p + "y", at.getY());
                yml.set(p + "z", at.getZ());
            }
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save bikes.yml: " + e.getMessage());
        }
    }

    /** Server stop: every ride ends without a fine (parked if at a hub, otherwise taken back to one). */
    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Ride r : new ArrayList<>(rides.values())) {
            Location at = where(r);
            Hub hub = at == null ? null : hubNear(at);
            if (hub != null && hub.free() > 0) {
                park(r, hub, at);
            } else {
                tow(r, false);
            }
        }
        for (Hub hub : hubs.values()) {
            clearViews(hub);
        }
        save();
    }

    // ------------------------------------------------------------ every tick

    private void tick() {
        ticks++;
        turnModels();
        if (ticks % 20 == 0) {
            second();
        }
    }

    /** Keeps the bike model under a rider turned the way they ride, and at the height of the ground. */
    private void turnModels() {
        for (Ride r : rides.values()) {
            if (r.horse == null || r.model.isEmpty()) {
                continue;
            }
            Entity horse = Bukkit.getEntity(r.horse);
            Entity first = Bukkit.getEntity(r.model.get(0));
            if (horse == null || first == null) {
                continue;
            }
            float dy = (float) (horse.getLocation().getY() - first.getLocation().getY());
            boolean lower = Math.abs(dy - r.dy) > 0.03f && Math.abs(dy) < 6;
            float yaw = horse.getLocation().getYaw();
            boolean turn = Math.abs(wrap(yaw - r.lastYaw)) > 1f;
            if (!lower && !turn) {
                continue;
            }
            if (lower) {
                r.dy = dy;
            }
            if (turn) {
                r.lastYaw = yaw;
            }
            List<BikeModel.Part> parts = BikeModel.parts(r.type);
            for (int i = 0; i < r.model.size() && i < parts.size(); i++) {
                if (Bukkit.getEntity(r.model.get(i)) instanceof BlockDisplay d) {
                    if (lower) {
                        d.setInterpolationDuration(0);
                        d.setTransformation(transform(parts.get(i), r.dy));
                    }
                    if (turn) {
                        d.setRotation(yaw, 0f);
                    }
                }
            }
        }
    }

    /** Meter, bars, towing, and building hubs and parked bikes where the chunks are loaded. */
    private void second() {
        long now = System.currentTimeMillis();
        for (Ride r : new ArrayList<>(rides.values())) {
            Player p = Bukkit.getPlayer(r.rider);
            long cost = cost(r, now);
            if (r.horse != null) {
                Entity horse = Bukkit.getEntity(r.horse);
                if (p == null || horse == null || !horse.isValid() || !horse.getPassengers().contains(p)) {
                    // Off the bike without us noticing (the horse got removed, a teleport): left there.
                    Location at = horse != null && horse.isValid() ? horse.getLocation() : p != null ? p.getLocation() : null;
                    if (at == null) {
                        tow(r, false);
                    } else {
                        gotOff(r, at, p);
                    }
                    continue;
                }
                Hub near = nearestWithFree(p.getLocation());
                if (near == null) {
                    plugin.msg().actionBar(p, "bike.bar-riding-nohub", "type", name(r.type), "time", time(now - r.start),
                            "cost", Money.format(cost));
                } else {
                    double dx = near.dockX(0) - p.getLocation().getX(), dz = near.dockZ(0) - p.getLocation().getZ();
                    plugin.msg().actionBar(p, "bike.bar-riding", "type", name(r.type), "time", time(now - r.start),
                            "cost", Money.format(cost), "hub", near.name, "distance", Math.round(Math.hypot(dx, dz)),
                            "arrow", JourneyGuide.arrow(p.getLocation().getYaw(), dx, dz));
                }
                if (!r.slowed && plugin.economy().balance(r.rider) - cost <= 0 && horse instanceof LivingEntity living) {
                    r.slowed = true;
                    attribute(living, 0.08, "movement_speed", "generic.movement_speed");
                    plugin.msg().send(p, "bike.out-of-money", "type", name(r.type));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
                }
            } else if (r.leftAt != null) {
                long remaining = towMillis - (now - r.leftSince);
                if (remaining <= 0) {
                    tow(r, !r.leftAtHub);
                    continue;
                }
                if (p != null && p.getWorld().equals(r.leftAt.getWorld())) {
                    double dx = r.leftAt.getX() - p.getLocation().getX(), dz = r.leftAt.getZ() - p.getLocation().getZ();
                    plugin.msg().actionBar(p, "bike.bar-parked", "type", name(r.type), "cost", Money.format(cost),
                            "tow", time(remaining), "distance", Math.round(Math.hypot(dx, dz)),
                            "arrow", JourneyGuide.arrow(p.getLocation().getYaw(), dx, dz));
                }
                if (p != null && !r.warnedTow && remaining <= 60_000L) {
                    r.warnedTow = true;
                    plugin.msg().send(p, r.leftAtHub ? "bike.tow-warning-hub" : "bike.tow-warning", "type", name(r.type),
                            "fine", Money.format(parkingFine));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 0.8f);
                }
            }
        }
        // Build what's missing where the chunks are loaded (everything is gone when a chunk unloads).
        for (Hub hub : hubs.values()) {
            World w = Bukkit.getWorld(hub.world);
            if (w != null && loaded(hub, w) && !valid(hub)) {
                build(hub, w);
            }
        }
        for (Ride r : rides.values()) {
            if (r.horse == null && r.leftAt != null && r.leftAt.getWorld() != null
                    && r.leftAt.getWorld().isChunkLoaded(r.leftAt.getBlockX() >> 4, r.leftAt.getBlockZ() >> 4)
                    && !valid(r.hitbox)) {
                buildLeft(r);
            }
        }
    }

    // ------------------------------------------------------------ riding

    private void unlock(Player p, Hub hub, int dock) {
        if (!enabled) {
            plugin.msg().send(p, "bike.disabled");
            return;
        }
        BikeType type = hub.slots[dock];
        if (type == null) {
            plugin.msg().send(p, "bike.empty-dock", "estep", hub.count(BikeType.ESTEP), "ebike", hub.count(BikeType.EBIKE),
                    "estep-name", name(BikeType.ESTEP), "ebike-name", name(BikeType.EBIKE));
            return;
        }
        Ride out = rides.get(p.getUniqueId());
        if (out != null) {
            plugin.msg().send(p, "bike.already-out", "type", name(out.type));
            return;
        }
        if (p.isInsideVehicle()) {
            plugin.msg().send(p, "bike.get-off-first");
            return;
        }
        long balance = plugin.economy().balance(p.getUniqueId());
        if (balance < minToUnlock) {
            plugin.msg().send(p, "bike.need-money", "min", Money.format(minToUnlock), "balance", Money.format(balance));
            return;
        }
        World w = Bukkit.getWorld(hub.world);
        if (w == null) {
            return;
        }
        Ride r = new Ride(p.getUniqueId(), p.getName(), type, System.currentTimeMillis());
        hub.slots[dock] = null;
        if (!mount(p, r, hub.dock(w, dock))) {
            hub.slots[dock] = type; // something (another plugin) stopped the getting on
            return;
        }
        rides.put(p.getUniqueId(), r);
        buildDock(hub, dock, w);
        updateLabel(hub);
        save();
        p.sendTitle(plugin.msg().get("bike.unlocked-title", "type", name(type)),
                plugin.msg().get("bike.unlocked-subtitle", "price", Money.format(prices.get(type))), 5, 50, 10);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.6f);
        plugin.msg().send(p, "bike.unlocked", "type", name(type), "price", Money.format(prices.get(type)),
                "minutes", towMillis / 60_000L, "fine", Money.format(parkingFine));
    }

    /** Puts the player on the bike at a spot: an invisible horse, with the bike model under them. */
    private boolean mount(Player p, Ride r, Location at) {
        Horse horse = spawnMount(at, r.type, r.slowed);
        boolean on;
        mounting = true;
        try {
            on = horse.addPassenger(p);
        } finally {
            mounting = false;
        }
        if (!on) {
            horse.remove();
            plugin.msg().send(p, "bike.cant-get-on");
            return false;
        }
        r.horse = horse.getUniqueId();
        r.dy = -(float) (p.getHeight() + 0.6);
        attachModel(p, r);
        return true;
    }

    private Horse spawnMount(Location at, BikeType type, boolean slow) {
        Location spot = at.clone();
        spot.setPitch(0f);
        double speed = slow ? 0.08 : speeds.get(type);
        return spot.getWorld().spawn(spot, Horse.class, h -> {
            h.setAdult();
            h.setTamed(true);
            ItemStack saddle = new ItemStack(Material.SADDLE);
            h.getInventory().setSaddle(saddle);
            try {
                EquipmentSlot slot = EquipmentSlot.valueOf("SADDLE"); // 1.21.5+: saddles are equipment
                if (h.getEquipment() != null) {
                    h.getEquipment().setItem(slot, saddle);
                }
            } catch (IllegalArgumentException ignored) {
                // older server: the inventory saddle is enough
            }
            h.setInvisible(true);
            h.setInvulnerable(true);
            h.setSilent(true);
            h.setPersistent(false);
            h.setRemoveWhenFarAway(false);
            h.setCollidable(false);
            h.setCanPickupItems(false);
            h.addScoreboardTag(TAG);
            h.addScoreboardTag(MOUNT_TAG);
            attribute(h, speed, "movement_speed", "generic.movement_speed");
            attribute(h, 0.0, "jump_strength", "horse.jump_strength");
            attribute(h, mountScale, "scale", "generic.scale");
            attribute(h, 1.0, "step_height", "generic.step_height");
        });
    }

    /** The bike model rides along on the player: a chain of block displays, each on the one before. */
    private void attachModel(Player p, Ride r) {
        removeModel(r);
        Location at = p.getLocation();
        at.setPitch(0f);
        Entity vehicle = p;
        for (BikeModel.Part part : BikeModel.parts(r.type)) {
            BlockDisplay d = spawnPart(at, part, colors.get(r.type), r.dy);
            vehicle.addPassenger(d);
            vehicle = d;
            r.model.add(d.getUniqueId());
        }
        r.lastYaw = at.getYaw();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGetOff(VehicleExitEvent event) {
        if (!(event.getExited() instanceof Player p)) {
            return;
        }
        Ride r = rides.get(p.getUniqueId());
        if (r != null && r.horse != null && r.horse.equals(event.getVehicle().getUniqueId())) {
            gotOff(r, event.getVehicle().getLocation(), p);
        }
    }

    /** Off the bike: parked if at a hub with a free dock, otherwise left there with the meter running. */
    private void gotOff(Ride r, Location at, Player p) {
        if (r.horse == null || rides.get(r.rider) != r) {
            return;
        }
        Entity horse = Bukkit.getEntity(r.horse);
        r.horse = null;
        removeModel(r);
        if (horse != null) {
            Bukkit.getScheduler().runTask(plugin, horse::remove); // once getting off has finished
        }
        Hub hub = hubNear(at);
        if (hub != null && hub.free() > 0) {
            park(r, hub, at);
            return;
        }
        r.leftAt = at.clone();
        r.leftAt.setPitch(0f);
        r.leftSince = System.currentTimeMillis();
        r.leftAtHub = hub != null;
        r.warnedTow = false;
        buildLeft(r);
        save();
        if (p == null) {
            return;
        }
        if (hub != null) {
            Hub other = nearestWithFree(at);
            String nearest = other == null ? "" : plugin.msg().get("bike.nearest-free", "hub", other.name,
                    "distance", Math.round(Math.hypot(other.dockX(0) - at.getX(), other.dockZ(0) - at.getZ())),
                    "direction", direction(other.dockX(0) - at.getX(), other.dockZ(0) - at.getZ()));
            plugin.msg().send(p, "bike.hub-full", "hub", hub.name, "type", name(r.type), "nearest", nearest,
                    "minutes", towMillis / 60_000L);
        } else {
            plugin.msg().send(p, "bike.left-outside", "type", name(r.type), "price", Money.format(prices.get(r.type)),
                    "minutes", towMillis / 60_000L, "fine", Money.format(parkingFine));
        }
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 1f);
    }

    /** Back on a bike you left outside a hub. */
    private void remount(Player p, Ride r) {
        if (p.isInsideVehicle()) {
            plugin.msg().send(p, "bike.get-off-first");
            return;
        }
        Location at = r.leftAt;
        removeLeft(r);
        r.leftAt = null;
        if (!mount(p, r, at)) {
            r.leftAt = at;
            buildLeft(r);
            return;
        }
        save();
        plugin.msg().send(p, "bike.back-on", "type", name(r.type), "cost", Money.format(cost(r, System.currentTimeMillis())));
    }

    /** Puts the bike in the dock nearest to where it was left, and the rider pays. */
    private void park(Ride r, Hub hub, Location at) {
        rides.remove(r.rider);
        removeAll(r);
        int dock = nearestFreeDock(hub, at.getX(), at.getZ());
        hub.slots[dock] = r.type;
        World w = Bukkit.getWorld(hub.world);
        if (w != null && valid(hub)) {
            buildDock(hub, dock, w);
            updateLabel(hub);
        }
        long now = System.currentTimeMillis();
        long cost = cost(r, now);
        plugin.economy().charge(r.rider, cost, name(r.type) + " ride");
        save();
        Player p = Bukkit.getPlayer(r.rider);
        if (p != null) {
            p.sendTitle(plugin.msg().get("bike.ended-title"),
                    plugin.msg().get("bike.ended-subtitle", "time", time(now - r.start), "cost", Money.format(cost)), 5, 50, 10);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.6f);
            plugin.msg().send(p, "bike.ended", "type", name(r.type), "hub", hub.name, "time", time(now - r.start),
                    "cost", Money.format(cost), "balance", Money.format(plugin.economy().balance(r.rider)));
        }
    }

    /** Takes the bike back to the nearest hub with a free dock; with the parking fine if fine. */
    private void tow(Ride r, boolean fine) {
        Location from = where(r);
        rides.remove(r.rider);
        removeAll(r);
        Hub hub = returnToHub(r.type, from);
        long now = System.currentTimeMillis();
        long cost = cost(r, now);
        plugin.economy().charge(r.rider, cost, name(r.type) + " ride");
        if (fine) {
            plugin.economy().charge(r.rider, parkingFine, name(r.type) + " parking fine");
        }
        save();
        Player p = Bukkit.getPlayer(r.rider);
        if (p != null) {
            plugin.msg().send(p, fine ? "bike.towed" : "bike.taken-back", "type", name(r.type),
                    "hub", hub == null ? "?" : hub.name, "time", time(now - r.start), "cost", Money.format(cost),
                    "fine", Money.format(parkingFine));
        }
    }

    /** Puts a bike in the free dock nearest to a spot (any hub if there's no spot). The hub, or null if all are full. */
    private Hub returnToHub(BikeType type, Location from) {
        Hub hub = from == null ? null : nearestWithFree(from);
        if (hub == null) {
            for (Hub h : hubs.values()) {
                if (h.free() > 0) {
                    hub = h;
                    break;
                }
            }
        }
        if (hub == null) {
            plugin.getLogger().warning("Bike share: no free dock anywhere, a " + name(type) + " is gone.");
            return null;
        }
        int dock = from == null ? firstFree(hub) : nearestFreeDock(hub, from.getX(), from.getZ());
        hub.slots[dock] = type;
        World w = Bukkit.getWorld(hub.world);
        if (w != null && valid(hub)) {
            buildDock(hub, dock, w);
            updateLabel(hub);
        }
        return hub;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastClick.remove(event.getPlayer().getUniqueId());
        Ride r = rides.get(event.getPlayer().getUniqueId());
        if (r == null) {
            return;
        }
        // The ride ends: parked if at a hub, otherwise towed with the fine (a server stop is handled
        // by shutdown(), before anyone is kicked, without a fine).
        Location at = where(r);
        Hub hub = at == null ? null : hubNear(at);
        if (hub != null && hub.free() > 0) {
            park(r, hub, at);
        } else {
            tow(r, hub == null);
        }
    }

    // ------------------------------------------------------------ clicking and protecting

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(PlayerInteractEntityEvent event) {
        Entity clicked = event.getRightClicked();
        if (clicked.getScoreboardTags().contains(MOUNT_TAG)) {
            event.setCancelled(true); // nobody feeds, leads, saddles or opens our horses
            return;
        }
        Object target = clickables.get(clicked.getUniqueId());
        if (target == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player p = event.getPlayer();
        long now = System.currentTimeMillis();
        Long last = lastClick.put(p.getUniqueId(), now);
        if (last != null && now - last < 400) {
            return;
        }
        if (target instanceof DockRef ref) {
            unlock(p, ref.hub(), ref.dock());
        } else if (target instanceof Ride r) {
            if (r.rider.equals(p.getUniqueId())) {
                remount(p, r);
            } else {
                plugin.msg().send(p, "bike.in-use", "type", name(r.type));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEnter(VehicleEnterEvent event) {
        if (!mounting && event.getVehicle().getScoreboardTags().contains(MOUNT_TAG)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory().getHolder() instanceof Entity e && e.getScoreboardTags().contains(MOUNT_TAG)) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------ building the models

    private void build(Hub hub, World w) {
        clearViews(hub);
        for (int i = 0; i < hub.slots.length; i++) {
            hub.dockViews.add(new ArrayList<>());
            buildDock(hub, i, w);
            Location at = hub.dock(w, i);
            Interaction hit = w.spawn(at, Interaction.class, e -> {
                e.setInteractionWidth(1.0f);
                e.setInteractionHeight(1.2f);
                e.setResponsive(true);
                e.setPersistent(false);
                e.addScoreboardTag(TAG);
            });
            hub.hitboxes.add(hit.getUniqueId());
            clickables.put(hit.getUniqueId(), new DockRef(hub, i));
        }
        double[] off = GateModel.toWorld(-(hub.slots.length - 1) / 2.0, 0.95, hub.yaw);
        Location top = new Location(w, hub.x + 0.5 + off[0], hub.y + 1.9, hub.z + 0.5 + off[1]);
        TextDisplay label = w.spawn(top, TextDisplay.class, e -> {
            e.setText(labelText(hub));
            e.setBillboard(Display.Billboard.CENTER);
            e.setPersistent(false);
            e.addScoreboardTag(TAG);
        });
        hub.label = label.getUniqueId();
    }

    /** One dock: the post with its light, and the bike if there is one. */
    private void buildDock(Hub hub, int i, World w) {
        if (i >= hub.dockViews.size()) {
            return;
        }
        List<UUID> views = hub.dockViews.get(i);
        for (UUID id : views) {
            kill(id);
        }
        views.clear();
        Location at = hub.dock(w, i);
        BikeType type = hub.slots[i];
        views.add(spawnPart(at, BikeModel.POST, null, 0f).getUniqueId());
        views.add(spawnPart(at, type == null ? recolor(BikeModel.LIGHT, "RED_CONCRETE") : BikeModel.LIGHT, null, 0f).getUniqueId());
        if (type != null) {
            for (BikeModel.Part part : BikeModel.parts(type)) {
                views.add(spawnPart(at, part, colors.get(type), 0f).getUniqueId());
            }
        }
    }

    private void updateLabel(Hub hub) {
        if (hub.label != null && Bukkit.getEntity(hub.label) instanceof TextDisplay t) {
            t.setText(labelText(hub));
        }
    }

    private String labelText(Hub hub) {
        return plugin.msg().get("bike.label", "hub", hub.name, "estep", hub.count(BikeType.ESTEP),
                "ebike", hub.count(BikeType.EBIKE), "free", hub.free(), "estep-name", name(BikeType.ESTEP),
                "ebike-name", name(BikeType.EBIKE), "price", priceText());
    }

    /** A bike left outside a hub: the model and a click box to get back on. */
    private void buildLeft(Ride r) {
        removeLeft(r);
        Location at = r.leftAt;
        if (at == null || at.getWorld() == null) {
            return;
        }
        for (BikeModel.Part part : BikeModel.parts(r.type)) {
            r.model.add(spawnPart(at, part, colors.get(r.type), 0f).getUniqueId());
        }
        Interaction hit = at.getWorld().spawn(at, Interaction.class, e -> {
            e.setInteractionWidth(1.0f);
            e.setInteractionHeight(1.2f);
            e.setResponsive(true);
            e.setPersistent(false);
            e.addScoreboardTag(TAG);
        });
        r.hitbox = hit.getUniqueId();
        clickables.put(r.hitbox, r);
    }

    private BlockDisplay spawnPart(Location at, BikeModel.Part part, String body, float dy) {
        String name = BikeModel.BODY.equals(part.material()) ? body : part.material();
        Material m = name == null ? null : Material.matchMaterial(name);
        Material block = m == null || !m.isBlock() ? Material.WHITE_CONCRETE : m;
        return at.getWorld().spawn(at, BlockDisplay.class, e -> {
            e.setBlock(block.createBlockData());
            e.setTransformation(transform(part, dy));
            if (part.glow()) {
                e.setBrightness(new Display.Brightness(15, 15));
            }
            e.setTeleportDuration(2);
            e.setPersistent(false);
            e.addScoreboardTag(TAG);
        });
    }

    /** A part as a display transformation: a block scaled to its size, tilted around its own centre. */
    static Transformation transform(BikeModel.Part p, float dy) {
        AxisAngle4f tilt = p.tiltDeg() == 0 ? new AxisAngle4f()
                : new AxisAngle4f((float) Math.toRadians(p.tiltDeg()), 1f, 0f, 0f);
        Vector3f half = new Quaternionf(tilt).transform(new Vector3f(p.sx() / 2f, p.sy() / 2f, p.sz() / 2f));
        Vector3f corner = new Vector3f(p.cx(), p.cy() + dy, p.cz()).sub(half);
        return new Transformation(corner, tilt, new Vector3f(p.sx(), p.sy(), p.sz()), new AxisAngle4f());
    }

    private static BikeModel.Part recolor(BikeModel.Part p, String material) {
        return new BikeModel.Part(material, p.cx(), p.cy(), p.cz(), p.sx(), p.sy(), p.sz(), p.tiltDeg(), p.glow());
    }

    private void clearViews(Hub hub) {
        for (List<UUID> views : hub.dockViews) {
            for (UUID id : views) {
                kill(id);
            }
        }
        hub.dockViews.clear();
        for (UUID id : hub.hitboxes) {
            clickables.remove(id);
            kill(id);
        }
        hub.hitboxes.clear();
        if (hub.label != null) {
            kill(hub.label);
            hub.label = null;
        }
    }

    private void removeModel(Ride r) {
        // From the top of the chain down, so nothing is left sitting on the player.
        for (int i = r.model.size() - 1; i >= 0; i--) {
            kill(r.model.get(i));
        }
        r.model.clear();
    }

    private void removeLeft(Ride r) {
        removeModel(r);
        if (r.hitbox != null) {
            clickables.remove(r.hitbox);
            kill(r.hitbox);
            r.hitbox = null;
        }
    }

    private void removeAll(Ride r) {
        removeLeft(r);
        if (r.horse != null) {
            UUID horse = r.horse;
            r.horse = null;
            kill(horse);
        }
    }

    private static void kill(UUID id) {
        Entity e = Bukkit.getEntity(id);
        if (e != null) {
            e.remove();
        }
    }

    private static boolean valid(UUID id) {
        if (id == null) {
            return false;
        }
        Entity e = Bukkit.getEntity(id);
        return e != null && e.isValid();
    }

    /** Everything of a hub still there (checks one entity per dock). */
    private static boolean valid(Hub hub) {
        if (!valid(hub.label) || hub.dockViews.size() != hub.slots.length || hub.hitboxes.size() != hub.slots.length) {
            return false;
        }
        for (int i = 0; i < hub.slots.length; i++) {
            if (hub.dockViews.get(i).isEmpty() || !valid(hub.dockViews.get(i).get(0)) || !valid(hub.hitboxes.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean loaded(Hub hub, World w) {
        for (int i = 0; i < hub.slots.length; i++) {
            if (!w.isChunkLoaded((int) Math.floor(hub.dockX(i)) >> 4, (int) Math.floor(hub.dockZ(i)) >> 4)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------ finding hubs

    /** The hub with a dock within park-radius of a spot, or null. */
    private Hub hubNear(Location at) {
        if (at.getWorld() == null) {
            return null;
        }
        Hub best = null;
        double bestDistance = parkRadius;
        for (Hub hub : hubs.values()) {
            if (!hub.world.equals(at.getWorld().getName()) || Math.abs(at.getY() - hub.y) > 4) {
                continue;
            }
            for (int i = 0; i < hub.slots.length; i++) {
                double d = Math.hypot(hub.dockX(i) - at.getX(), hub.dockZ(i) - at.getZ());
                if (d <= bestDistance) {
                    bestDistance = d;
                    best = hub;
                }
            }
        }
        return best;
    }

    /** The nearest hub in the same world with a free dock, or null. */
    private Hub nearestWithFree(Location at) {
        if (at == null || at.getWorld() == null) {
            return null;
        }
        Hub best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Hub hub : hubs.values()) {
            if (hub.free() == 0 || !hub.world.equals(at.getWorld().getName())) {
                continue;
            }
            double d = Math.hypot(hub.dockX(0) - at.getX(), hub.dockZ(0) - at.getZ());
            if (d < bestDistance) {
                bestDistance = d;
                best = hub;
            }
        }
        return best;
    }

    private static int nearestFreeDock(Hub hub, double x, double z) {
        int best = firstFree(hub);
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < hub.slots.length; i++) {
            if (hub.slots[i] != null) {
                continue;
            }
            double d = Math.hypot(hub.dockX(i) - x, hub.dockZ(i) - z);
            if (d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }

    private static int firstFree(Hub hub) {
        for (int i = 0; i < hub.slots.length; i++) {
            if (hub.slots[i] == null) {
                return i;
            }
        }
        return 0;
    }

    /** Where a bike out on a ride is now. */
    private Location where(Ride r) {
        if (r.horse != null) {
            Entity horse = Bukkit.getEntity(r.horse);
            if (horse != null) {
                return horse.getLocation();
            }
            Player p = Bukkit.getPlayer(r.rider);
            return p == null ? null : p.getLocation();
        }
        return r.leftAt;
    }

    public Hub hub(String query) {
        if (query == null) {
            return null;
        }
        String q = query.trim();
        Hub hub = hubs.get(slug(q));
        if (hub != null) {
            return hub;
        }
        for (Hub h : hubs.values()) {
            if (h.name.equalsIgnoreCase(q)) {
                return h;
            }
        }
        return null;
    }

    public List<String> hubIds() {
        return new ArrayList<>(hubs.keySet());
    }

    // ------------------------------------------------------------ /bike

    /** /bike: your ride, or the nearest hubs. /bike hubs: all hubs. */
    public void info(CommandSender sender, String[] args) {
        Player p = sender instanceof Player player ? player : null;
        boolean all = args.length > 0 && (args[0].equalsIgnoreCase("hubs") || args[0].equalsIgnoreCase("list"));
        if (p != null && !all) {
            Ride r = rides.get(p.getUniqueId());
            long now = System.currentTimeMillis();
            if (r != null && r.horse != null) {
                plugin.msg().send(p, "bike.status-riding", "type", name(r.type), "time", time(now - r.start),
                        "cost", Money.format(cost(r, now)));
                return;
            }
            if (r != null && r.leftAt != null) {
                double dx = r.leftAt.getX() - p.getLocation().getX(), dz = r.leftAt.getZ() - p.getLocation().getZ();
                plugin.msg().send(p, "bike.status-parked", "type", name(r.type), "cost", Money.format(cost(r, now)),
                        "tow", time(towMillis - (now - r.leftSince)), "distance", Math.round(Math.hypot(dx, dz)),
                        "direction", direction(dx, dz));
                return;
            }
        }
        if (hubs.isEmpty()) {
            plugin.msg().send(sender, "bike.no-hubs");
            return;
        }
        List<Hub> list = new ArrayList<>(hubs.values());
        if (p != null) {
            Location l = p.getLocation();
            list.sort((a, b) -> Double.compare(distance(a, l), distance(b, l)));
        }
        plugin.msg().line(sender, "bike.hubs-header", "price", priceText(), "min", Money.format(minToUnlock));
        int shown = 0;
        for (Hub hub : list) {
            if (!all && shown >= 5) {
                break;
            }
            double d = p == null ? -1 : distance(hub, p.getLocation());
            if (d > 1e12) {
                d = -1; // another world
            }
            plugin.msg().line(sender, "bike.hubs-entry", "hub", hub.name, "estep", hub.count(BikeType.ESTEP),
                    "ebike", hub.count(BikeType.EBIKE), "free", hub.free(), "estep-name", name(BikeType.ESTEP),
                    "ebike-name", name(BikeType.EBIKE),
                    "distance", d < 0 ? "" : plugin.msg().get("bike.hubs-distance", "distance", Math.round(d),
                            "direction", direction(hub.dockX(0) - p.getLocation().getX(), hub.dockZ(0) - p.getLocation().getZ())));
            shown++;
        }
    }

    private static double distance(Hub hub, Location l) {
        if (l.getWorld() == null || !hub.world.equals(l.getWorld().getName())) {
            return Double.MAX_VALUE / 2;
        }
        return Math.hypot(hub.dockX(0) - l.getX(), hub.dockZ(0) - l.getZ());
    }

    // ------------------------------------------------------------ /lumina bikehub

    public void admin(CommandSender sender, String[] args) {
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "add", "create" -> {
                if (!(sender instanceof Player p)) {
                    plugin.msg().send(sender, "general.players-only");
                    return;
                }
                if (args.length < 3) {
                    plugin.msg().send(sender, "bike.admin-usage");
                    return;
                }
                int end = args.length;
                int docks = 10;
                if (args.length >= 4 && args[args.length - 1].matches("\\d{1,3}")) {
                    docks = Integer.parseInt(args[args.length - 1]);
                    end--;
                }
                docks = Math.max(1, Math.min(MAX_DOCKS, docks));
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, end)).trim();
                String id = slug(name);
                if (id.isEmpty()) {
                    plugin.msg().send(sender, "bike.admin-usage");
                    return;
                }
                if (hubs.containsKey(id)) {
                    plugin.msg().send(sender, "bike.hub-exists", "hub", name);
                    return;
                }
                Location l = p.getLocation();
                float yaw = (float) (((Math.round(l.getYaw() / 90.0) * 90) % 360 + 360) % 360);
                Hub hub = new Hub(id, name, l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), yaw, docks);
                // New hubs start with bikes-per-hub bikes (E-Steps and E-Bikes taking turns), and
                // always at least 2 free docks, so there's room to park.
                int start = Math.min(bikesPerHub, Math.max(0, docks - 2));
                for (int i = 0; i < start; i++) {
                    hub.slots[i] = i % 2 == 0 ? BikeType.ESTEP : BikeType.EBIKE;
                }
                hubs.put(id, hub);
                build(hub, l.getWorld());
                save();
                plugin.msg().send(sender, "bike.hub-added", "hub", name, "id", id, "docks", docks,
                        "estep", hub.count(BikeType.ESTEP), "ebike", hub.count(BikeType.EBIKE), "free", hub.free());
            }
            case "remove", "delete" -> {
                Hub hub = args.length < 3 ? null : hub(String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                if (hub == null) {
                    plugin.msg().send(sender, "bike.unknown-hub", "hub", args.length < 3 ? "" : args[2]);
                    return;
                }
                clearViews(hub);
                hubs.remove(hub.id);
                save();
                plugin.msg().send(sender, "bike.hub-removed", "hub", hub.name);
            }
            case "stock", "fill" -> {
                if (args.length < 5 || !args[args.length - 1].matches("\\d{1,3}") || !args[args.length - 2].matches("\\d{1,3}")) {
                    plugin.msg().send(sender, "bike.admin-usage");
                    return;
                }
                Hub hub = hub(String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length - 2)));
                if (hub == null) {
                    plugin.msg().send(sender, "bike.unknown-hub", "hub", args[2]);
                    return;
                }
                int steps = Integer.parseInt(args[args.length - 2]);
                int bikes = Integer.parseInt(args[args.length - 1]);
                if (steps + bikes > hub.slots.length) {
                    plugin.msg().send(sender, "bike.too-many", "hub", hub.name, "docks", hub.slots.length);
                    return;
                }
                if (steps + bikes > bikesPerHub) {
                    plugin.msg().send(sender, "bike.too-many-bikes", "max", bikesPerHub);
                    return;
                }
                for (int i = 0; i < hub.slots.length; i++) {
                    hub.slots[i] = i < steps ? BikeType.ESTEP : i < steps + bikes ? BikeType.EBIKE : null;
                }
                clearViews(hub); // built again within a second
                save();
                plugin.msg().send(sender, "bike.stocked", "hub", hub.name, "estep", steps, "ebike", bikes, "free", hub.free(),
                        "estep-name", name(BikeType.ESTEP), "ebike-name", name(BikeType.EBIKE));
            }
            case "rebuild" -> {
                reloadViews();
                plugin.msg().send(sender, "bike.rebuilt", "count", hubs.size());
            }
            case "list" -> {
                plugin.msg().line(sender, "bike.list-header", "count", hubs.size(), "out", rides.size());
                for (Hub hub : hubs.values()) {
                    plugin.msg().line(sender, "bike.list-entry", "id", hub.id, "hub", hub.name, "estep", hub.count(BikeType.ESTEP),
                            "ebike", hub.count(BikeType.EBIKE), "free", hub.free(), "world", hub.world,
                            "x", hub.x, "y", hub.y, "z", hub.z);
                }
                long now = System.currentTimeMillis();
                for (Ride r : rides.values()) {
                    plugin.msg().line(sender, "bike.list-ride", "player", r.riderName, "type", name(r.type),
                            "state", plugin.msg().get(r.horse != null ? "bike.state-riding" : "bike.state-parked"),
                            "time", time(now - r.start), "cost", Money.format(cost(r, now)));
                }
            }
            default -> plugin.msg().send(sender, "bike.admin-usage");
        }
    }

    // ------------------------------------------------------------ small things

    /** Every started 10 seconds costs the price, from unlocking until the bike is back. */
    private long cost(Ride r, long now) {
        long units = Math.max(0, now - r.start) / UNIT_MILLIS + 1;
        return units * prices.get(r.type);
    }

    private String name(BikeType type) {
        return names.getOrDefault(type, type.defaultName());
    }

    private String priceText() {
        long a = prices.get(BikeType.ESTEP), b = prices.get(BikeType.EBIKE);
        return a == b ? Money.format(a) : name(BikeType.ESTEP) + " " + Money.format(a) + ", " + name(BikeType.EBIKE) + " " + Money.format(b);
    }

    static String time(long millis) {
        long s = Math.max(0, millis) / 1000;
        return (s / 60) + ":" + String.format(Locale.ROOT, "%02d", s % 60);
    }

    static String slug(String name) {
        return name.toLowerCase(Locale.ROOT).trim().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
    }

    private static float wrap(float degrees) {
        float d = degrees % 360f;
        if (d >= 180f) {
            d -= 360f;
        }
        if (d < -180f) {
            d += 360f;
        }
        return d;
    }

    /** "north", "south-east", ... for a direction. */
    static String direction(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dx, -dz));
        if (angle < 0) {
            angle += 360;
        }
        String[] names = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        return names[(int) Math.round(angle / 45) % 8];
    }

    private static void attribute(LivingEntity e, double value, String... keys) {
        for (String key : keys) {
            Attribute a = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(key));
            AttributeInstance instance = a == null ? null : e.getAttribute(a);
            if (instance != null) {
                instance.setBaseValue(value);
                return;
            }
        }
    }
}
