package nl.jamie1408g.lumina.pilot;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The transport update (from Wednesday 9 December 2026 20:00, Amsterdam time, unless changed with
 * /lumina transport from):
 * <ul>
 *     <li>In Lumina an elytra only opens at a launch spot: on an MRT station, or at an elytra hub
 *     in an area without the MRT. A flight from a launch spot may go anywhere until it lands (to a
 *     hub and back). Any other flight that comes into Lumina is stopped, with a few seconds of slow
 *     falling so nobody gets hurt.</li>
 *     <li>Speed powers don't work in Lumina: speed effects given by commands and datapacks (the
 *     powers), and speed boosts datapacks put on a player's movement speed. The powers themselves
 *     aren't touched, they only don't work inside Lumina; beacons and potions still do.</li>
 *     <li>The MRT (and the LRT) is free.</li>
 * </ul>
 * Until then the elytra pilot runs (100 LumiCoins per flight); at that moment it ends without a
 * word about fares coming back. Launch spots are placed with /lumina transport spot add. Creative,
 * spectator and lumina.elytra.free aren't held to the elytra rule.
 */
public final class TransportRules implements Listener {

    /** Wednesday 9 December 2026, 20:00 in Amsterdam (the time in the announcement). */
    static final long DEFAULT_FROM = 1796842800000L;
    private static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM yyyy HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter INPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    /** How far (blocks, sideways) from a launch spot's middle an elytra opens, unless set per spot. */
    private static final double DEFAULT_RADIUS = 4;
    /** How high above or below a launch spot it still counts. */
    private static final double SPOT_HEIGHT = 4;
    private static final int SLOW_FALL_TICKS = 200;

    /** A place where an elytra may open in Lumina. */
    public record Spot(String name, String world, double x, double y, double z, double radius) {
        boolean contains(Location l) {
            if (l.getWorld() == null || !l.getWorld().getName().equals(world)) {
                return false;
            }
            double dx = l.getX() - x, dz = l.getZ() - z;
            return dx * dx + dz * dz <= radius * radius && Math.abs(l.getY() - y) <= SPOT_HEIGHT;
        }

        double distance(Location l) {
            if (l.getWorld() == null || !l.getWorld().getName().equals(world)) {
                return Double.MAX_VALUE;
            }
            double dx = l.getX() - x, dy = l.getY() - y, dz = l.getZ() - z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    private final LuminaPlugin plugin;
    private final File file;
    private long from = DEFAULT_FROM;
    private boolean started;
    private final Map<String, Spot> spots = new LinkedHashMap<>();

    // trips since the rules started
    private int trips;
    private final Set<UUID> riders = new HashSet<>();
    private final Map<String, int[]> days = new TreeMap<>();

    /** Flights that started at a launch spot (or by someone the rule doesn't apply to). */
    private final Set<UUID> launched = new HashSet<>();
    /** Players with a speed effect given by a command or datapack (a power). */
    private final Set<UUID> commandSpeed = new HashSet<>();
    /** When each player was last told a speed power doesn't work here (a power may try every tick). */
    private final Map<UUID, Long> toldPower = new java.util.HashMap<>();
    private final Map<UUID, Long> toldFly = new java.util.HashMap<>();
    private BukkitTask task;
    private int ticks;
    private boolean dirty;

    public TransportRules(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "transport.yml");
    }

    // ------------------------------------------------------------ loading and saving

    public void load() {
        if (file.exists()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            from = y.getLong("from", DEFAULT_FROM);
            started = y.getBoolean("started", false);
            trips = y.getInt("stats.trips", 0);
            riders.clear();
            for (String s : y.getStringList("stats.riders")) {
                try {
                    riders.add(UUID.fromString(s));
                } catch (IllegalArgumentException ignored) {
                    // not a player id
                }
            }
            ConfigurationSection d = y.getConfigurationSection("stats.days");
            if (d != null) {
                for (String day : d.getKeys(false)) {
                    days.put(day, new int[]{d.getInt(day)});
                }
            }
            spots.clear();
            ConfigurationSection s = y.getConfigurationSection("spots");
            if (s != null) {
                for (String key : s.getKeys(false)) {
                    ConfigurationSection c = s.getConfigurationSection(key);
                    if (c != null) {
                        spots.put(key.toLowerCase(Locale.ROOT), new Spot(c.getString("name", key), c.getString("world", "world"),
                                c.getDouble("x"), c.getDouble("y"), c.getDouble("z"), c.getDouble("radius", DEFAULT_RADIUS)));
                    }
                }
            }
        } else {
            save();
        }
        if (task != null) {
            task.cancel();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 5L);
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "The transport update: in Lumina an elytra only opens at a launch spot (MRT stations, elytra",
                "hubs), speed powers don't work in Lumina, and the MRT is free. Change it in the game with",
                "/lumina transport, not here."));
        y.set("from", from);
        y.set("from-text", text(from));
        y.set("started", started);
        y.set("stats.trips", trips);
        List<String> ids = new ArrayList<>();
        for (UUID u : riders) {
            ids.add(u.toString());
        }
        y.set("stats.riders", ids);
        for (Map.Entry<String, int[]> e : days.entrySet()) {
            y.set("stats.days." + e.getKey(), e.getValue()[0]);
        }
        for (Map.Entry<String, Spot> e : spots.entrySet()) {
            Spot s = e.getValue();
            String k = "spots." + e.getKey() + ".";
            y.set(k + "name", s.name());
            y.set(k + "world", s.world());
            y.set(k + "x", s.x());
            y.set(k + "y", s.y());
            y.set(k + "z", s.z());
            y.set(k + "radius", s.radius());
        }
        try {
            y.save(file);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save transport.yml", e);
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        save();
    }

    // ------------------------------------------------------------ when

    /** Whether the transport rules apply now. */
    public boolean active() {
        return System.currentTimeMillis() >= from;
    }

    /** Whether MRT and LRT trips are free (from the transport update on). */
    public boolean freeTransit() {
        return active();
    }

    public long from() {
        return from;
    }

    static String text(long millis) {
        return WHEN.format(Instant.ofEpochMilli(millis).atZone(ZONE));
    }

    /** "now", or "yyyy-MM-dd HH:mm" (Amsterdam time) -> millis, or -1. */
    static long parseWhen(String text) {
        if (text.equalsIgnoreCase("now")) {
            return System.currentTimeMillis();
        }
        try {
            return LocalDateTime.parse(text.trim(), INPUT).atZone(ZONE).toInstant().toEpochMilli();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------ trips

    /** A finished MRT or LRT trip (counted from the transport update on). */
    public void recordTrip(Player player) {
        if (!active()) {
            return;
        }
        trips++;
        riders.add(player.getUniqueId());
        days.computeIfAbsent(LocalDate.now(ZONE).format(DAY), k -> new int[1])[0]++;
        dirty = true;
    }

    // ------------------------------------------------------------ the elytra

    private boolean exempt(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR
                || p.hasPermission("lumina.elytra.free");
    }

    private boolean inLumina(Location l) {
        return plugin.city().inCity(l);
    }

    private Spot spotAt(Location l) {
        for (Spot s : spots.values()) {
            if (s.contains(l)) {
                return s;
            }
        }
        return null;
    }

    private Spot nearest(Location l) {
        Spot best = null;
        double d = Double.MAX_VALUE;
        for (Spot s : spots.values()) {
            double sd = s.distance(l);
            if (sd < d) {
                d = sd;
                best = s;
            }
        }
        return best;
    }

    /** Opening an elytra: at a launch spot it's a flight that may go anywhere; elsewhere in Lumina it doesn't open. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (!(event.getEntity() instanceof Player p)) {
            return;
        }
        UUID id = p.getUniqueId();
        if (!event.isGliding()) {
            launched.remove(id);
            return;
        }
        if (!active()) {
            return;
        }
        Spot at = spotAt(p.getLocation());
        if (at != null || exempt(p)) {
            launched.add(id);
            if (at != null) {
                plugin.msg().actionBar(p, "transport.launched", "spot", at.name());
            }
            return;
        }
        if (inLumina(p.getLocation())) {
            event.setCancelled(true);
            tellNoFlying(p, "transport.elytra-blocked");
        }
    }

    private void tellNoFlying(Player p, String key) {
        long now = System.currentTimeMillis();
        Long before = toldFly.get(p.getUniqueId());
        if (before != null && now - before < 4000) {
            return; // trying again and again: once is enough
        }
        toldFly.put(p.getUniqueId(), now);
        Spot near = nearest(p.getLocation());
        if (near != null) {
            plugin.msg().send(p, key, "spot", near.name(), "distance", Math.round(near.distance(p.getLocation())));
        } else {
            plugin.msg().send(p, key + "-nospot");
        }
    }

    // ------------------------------------------------------------ speed powers

    /** A speed effect from a command or datapack (a power) doesn't start in Lumina. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent event) {
        if (!(event.getEntity() instanceof Player p) || !PotionEffectType.SPEED.equals(event.getModifiedType())) {
            return;
        }
        EntityPotionEffectEvent.Action action = event.getAction();
        if (action == EntityPotionEffectEvent.Action.REMOVED || action == EntityPotionEffectEvent.Action.CLEARED) {
            commandSpeed.remove(p.getUniqueId());
            return;
        }
        if (event.getCause() != EntityPotionEffectEvent.Cause.COMMAND) {
            return; // beacons, potions, ... are fine
        }
        if (active() && inLumina(p.getLocation()) && !exempt(p)) {
            event.setCancelled(true);
            tellPower(p);
        } else {
            commandSpeed.add(p.getUniqueId());
        }
    }

    /** Takes away speed powers a player brought into Lumina. Returns whether it took something. */
    private boolean stripSpeedPowers(Player p) {
        boolean took = false;
        if (commandSpeed.remove(p.getUniqueId()) && p.hasPotionEffect(PotionEffectType.SPEED)) {
            p.removePotionEffect(PotionEffectType.SPEED);
            took = true;
        }
        AttributeInstance speed = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) {
            for (AttributeModifier m : new ArrayList<>(speed.getModifiers())) {
                NamespacedKey key = m.getKey();
                // boosts put on by datapacks (their own namespace); the game's own (sprinting, ...) stay
                if (m.getAmount() > 0 && !NamespacedKey.MINECRAFT.equals(key.getNamespace()) && !"lumina".equals(key.getNamespace())) {
                    speed.removeModifier(m);
                    took = true;
                }
            }
        }
        return took;
    }

    private void tellPower(Player p) {
        long now = System.currentTimeMillis();
        Long before = toldPower.get(p.getUniqueId());
        if (before == null || now - before > 3000) {
            toldPower.put(p.getUniqueId(), now);
            plugin.msg().actionBar(p, "transport.power-blocked");
        }
    }

    // ------------------------------------------------------------ every 5 ticks

    private void tick() {
        ticks++;
        if (active() && !started) {
            begin();
        }
        if (!active()) {
            return;
        }
        boolean showSpots = ticks % 4 == 0 && !spots.isEmpty();
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            boolean inLumina = inLumina(l);
            if (!inLumina) {
                continue;
            }
            if (exempt(p)) {
                continue;
            }
            if (p.isGliding()) {
                if (!launched.contains(id)) {
                    // came into Lumina on an elytra that didn't open at a launch spot: down, gently
                    p.setGliding(false);
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, SLOW_FALL_TICKS, 0, false, false, true));
                    tellNoFlying(p, "transport.elytra-stopped");
                }
            } else {
                launched.remove(id);
            }
            if (stripSpeedPowers(p)) {
                tellPower(p);
            }
            if (showSpots && wearsElytra(p)) {
                showSpotsTo(p);
            }
        }
        if (dirty && ticks % 240 == 0) {
            save(); // about once a minute when something changed
        }
    }

    private static boolean wearsElytra(Player p) {
        ItemStack chest = p.getInventory().getChestplate();
        if (chest == null) {
            return false;
        }
        return chest.getType() == Material.ELYTRA || (chest.hasItemMeta() && chest.getItemMeta().isGlider());
    }

    /** A ring of light at the launch spots within 48 blocks, for someone wearing an elytra. */
    private void showSpotsTo(Player p) {
        Location l = p.getLocation();
        World w = l.getWorld();
        for (Spot s : spots.values()) {
            if (w == null || !w.getName().equals(s.world()) || s.distance(l) > 48) {
                continue;
            }
            int n = (int) Math.max(12, s.radius() * 6);
            for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * i / n + ticks * 0.05;
                p.spawnParticle(Particle.END_ROD, s.x() + Math.cos(a) * s.radius(), s.y() + 0.2, s.z() + Math.sin(a) * s.radius(), 1, 0, 0, 0, 0);
            }
        }
    }

    /** The moment the rules start: the elytra pilot ends (no word about fares), everyone is told. */
    private void begin() {
        started = true;
        save();
        plugin.pilot().endForTransportRules();
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.msg().send(p, "transport.notice");
        }
        plugin.getLogger().info("Transport update started: elytras in Lumina only at launch spots, speed powers off in Lumina, the MRT is free.");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // told on joining for the first week
        if (active() && System.currentTimeMillis() < from + 7 * 86_400_000L) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (event.getPlayer().isOnline()) {
                    plugin.msg().send(event.getPlayer(), "transport.notice");
                }
            }, 60L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        launched.remove(event.getPlayer().getUniqueId());
        toldPower.remove(event.getPlayer().getUniqueId());
        toldFly.remove(event.getPlayer().getUniqueId());
        commandSpeed.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ /lumina transport

    public void command(CommandSender sender, String[] args) {
        String action = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "", "status" -> status(sender);
            case "from" -> {
                long when = args.length >= 3 ? parseWhen(String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length))) : -1;
                if (when < 0) {
                    plugin.msg().send(sender, "transport.usage");
                    return;
                }
                from = when;
                started = started && active();
                save();
                plugin.msg().send(sender, "transport.from-set", "when", text(from));
            }
            case "spot", "spots" -> spotCommand(sender, args);
            default -> plugin.msg().send(sender, "transport.usage");
        }
    }

    private void spotCommand(CommandSender sender, String[] args) {
        String what = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : "list";
        switch (what) {
            case "add" -> {
                if (!(sender instanceof Player p)) {
                    plugin.msg().send(sender, "general.players-only");
                    return;
                }
                if (args.length < 4) {
                    plugin.msg().send(sender, "transport.usage");
                    return;
                }
                double radius = DEFAULT_RADIUS;
                int nameEnd = args.length;
                try {
                    radius = Math.max(1, Math.min(32, Double.parseDouble(args[args.length - 1])));
                    nameEnd = args.length - 1;
                } catch (NumberFormatException ignored) {
                    // no radius given: the last word is part of the name
                }
                if (nameEnd <= 3) {
                    plugin.msg().send(sender, "transport.usage");
                    return;
                }
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 3, nameEnd));
                Location l = p.getLocation();
                spots.put(name.toLowerCase(Locale.ROOT), new Spot(name, l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), radius));
                save();
                plugin.msg().send(sender, "transport.spot-added", "spot", name, "radius", (int) radius);
            }
            case "remove", "delete" -> {
                String name = args.length >= 4 ? String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)) : "";
                if (spots.remove(name.toLowerCase(Locale.ROOT)) != null) {
                    save();
                    plugin.msg().send(sender, "transport.spot-removed", "spot", name);
                } else {
                    plugin.msg().send(sender, "transport.spot-unknown", "spot", name);
                }
            }
            default -> {
                if (spots.isEmpty()) {
                    plugin.msg().send(sender, "transport.spots-none");
                    return;
                }
                StringBuilder sb = new StringBuilder();
                for (Spot s : spots.values()) {
                    sb.append(plugin.msg().get("transport.spot-entry", "spot", s.name(), "x", Math.round(s.x()), "y", Math.round(s.y()),
                            "z", Math.round(s.z()), "radius", (int) s.radius()));
                }
                plugin.msg().line(sender, "transport.spots", "count", spots.size(), "spots", sb.toString());
            }
        }
    }

    private void status(CommandSender to) {
        String state = active() ? plugin.msg().get("transport.state-on") : plugin.msg().get("transport.state-waiting", "when", text(from));
        StringBuilder perDay = new StringBuilder();
        for (Map.Entry<String, int[]> e : days.entrySet()) {
            perDay.append(plugin.msg().get("transport.day", "day", e.getKey().substring(5), "trips", e.getValue()[0]));
        }
        plugin.msg().line(to, "transport.status", "state", state, "when", text(from), "spots", spots.size(),
                "trips", trips, "riders", riders.size(), "days", perDay.length() == 0 ? "-" : perDay.toString());
    }

    /** For tab completion: the launch spots' names. */
    public List<String> spotNames() {
        List<String> out = new ArrayList<>();
        for (Spot s : spots.values()) {
            out.add(s.name());
        }
        return out;
    }
}
