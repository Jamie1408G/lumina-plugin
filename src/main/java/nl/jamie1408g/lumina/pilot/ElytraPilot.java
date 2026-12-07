package nl.jamie1408g.lumina.pilot;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.storage.PlayerData;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The elytra pilot: for a while (2 weeks unless changed), flying with an elytra in Lumina costs
 * LumiCoins (100 per flight unless changed) and the MRT is free, to see how many people take the
 * MRT instead.
 *
 * A flight is paid when it starts in Lumina, or when a player flies into Lumina (once per flight,
 * until they land). Taking off in Lumina without enough LumiCoins doesn't work (the elytra doesn't
 * open); someone who flies in from outside is never stopped in the air, they pay anyway, even if
 * that takes their LumiCoins below zero. Creative and spectator mode don't pay, nor does anyone with
 * lumina.elytra.free (no one has it unless given, not even ops).
 *
 * While it runs, every trip through the faregates (and on the LRT) is free and counted: trips per
 * day, how many different people rode, who rode for the first time ever, and who paid for a flight
 * and then took the MRT. Elytra flights are counted too. All of it is in pilot.yml and shown with
 * /lumina pilot. It starts by itself the first time this version runs, and ends by itself.
 */
public final class ElytraPilot implements Listener {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm");
    /** As the faregates write the trip history. */
    private static final DateTimeFormatter HISTORY_TIME = DateTimeFormatter.ofPattern("dd-MM HH:mm");
    private static final int DEFAULT_DAYS = 14;
    private static final long DEFAULT_PRICE = Money.fromDouble(100);

    private final LuminaPlugin plugin;
    private final File file;

    private boolean active;
    private long start, end;
    private long price = DEFAULT_PRICE;

    // what happened during the pilot
    private int trips, flights, refused;
    private long collected;
    private final Set<UUID> riders = new HashSet<>();
    private final Set<UUID> firstTimers = new HashSet<>();
    private final Set<UUID> pilots = new HashSet<>();
    private final Set<UUID> switched = new HashSet<>();
    /** Per day (yyyy-MM-dd): {MRT trips, elytra flights}. */
    private final Map<String, int[]> days = new TreeMap<>();

    /** Players whose current flight has been paid for (or is free): not charged again until they land. */
    private final Set<UUID> paidFlight = new HashSet<>();
    private BukkitTask task;
    private boolean dirty;

    public ElytraPilot(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "pilot.yml");
    }

    // ------------------------------------------------------------ loading and saving

    public void load() {
        if (!file.exists()) {
            // the first time this version runs: the pilot starts now (not once the transport update has started)
            if (!plugin.transport().active()) {
                begin(DEFAULT_DAYS);
            }
        } else {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            active = y.getBoolean("active", false);
            start = y.getLong("start", 0);
            end = y.getLong("end", 0);
            price = Money.fromDouble(y.getDouble("price", 100));
            trips = y.getInt("stats.trips", 0);
            flights = y.getInt("stats.flights", 0);
            refused = y.getInt("stats.refused", 0);
            collected = Money.fromDouble(y.getDouble("stats.collected", 0));
            readSet(y, "stats.riders", riders);
            readSet(y, "stats.first-time-riders", firstTimers);
            readSet(y, "stats.elytra-users", pilots);
            readSet(y, "stats.flew-then-took-mrt", switched);
            var d = y.getConfigurationSection("stats.days");
            if (d != null) {
                for (String day : d.getKeys(false)) {
                    days.put(day, new int[]{d.getInt(day + ".trips"), d.getInt(day + ".flights")});
                }
            }
        }
        if (task != null) {
            task.cancel();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 10L);
    }

    private static void readSet(YamlConfiguration y, String key, Set<UUID> into) {
        into.clear();
        for (String s : y.getStringList(key)) {
            try {
                into.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
                // not a player id
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "The elytra pilot: flying with an elytra in Lumina costs LumiCoins, the MRT is free.",
                "Change it in the game with /lumina pilot, not here."));
        y.set("active", active);
        y.set("start", start);
        y.set("end", end);
        y.set("start-text", text(start));
        y.set("end-text", text(end));
        y.set("price", price / 100.0);
        y.set("stats.trips", trips);
        y.set("stats.flights", flights);
        y.set("stats.refused", refused);
        y.set("stats.collected", collected / 100.0);
        y.set("stats.riders", ids(riders));
        y.set("stats.first-time-riders", ids(firstTimers));
        y.set("stats.elytra-users", ids(pilots));
        y.set("stats.flew-then-took-mrt", ids(switched));
        for (Map.Entry<String, int[]> e : days.entrySet()) {
            y.set("stats.days." + e.getKey() + ".trips", e.getValue()[0]);
            y.set("stats.days." + e.getKey() + ".flights", e.getValue()[1]);
        }
        try {
            y.save(file);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save pilot.yml", e);
        }
    }

    private static List<String> ids(Set<UUID> set) {
        List<String> out = new ArrayList<>();
        for (UUID u : set) {
            out.add(u.toString());
        }
        return out;
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        save();
    }

    // ------------------------------------------------------------ the pilot itself

    /** Whether the pilot runs now (the MRT is free and elytra flights in Lumina cost LumiCoins). */
    public boolean running() {
        return active && System.currentTimeMillis() < end;
    }

    /** Whether trips are free now: during the pilot, and for good from the transport update on. */
    public boolean mrtFree() {
        return running() || plugin.transport().freeTransit();
    }

    /** The message for a free trip: the pilot's while it runs, else the transport update's. */
    public String freeMsg(String key) {
        return (running() ? "pilot." : "transport.") + key;
    }

    /**
     * The transport update has started: the pilot ends without a word (no "fares are back"), the
     * counts are kept. Elytra flights in Lumina are then up to the transport rules.
     */
    public void endForTransportRules() {
        if (!active) {
            return;
        }
        active = false;
        end = Math.min(end, System.currentTimeMillis());
        paidFlight.clear();
        save();
        plugin.getLogger().info("Elytra pilot ended by the transport update: " + trips + " MRT trips by " + riders.size()
                + " players, " + flights + " elytra flights by " + pilots.size() + " players.");
    }

    public long price() {
        return price;
    }

    /** Starts a new pilot from now for this many days (the counts start again from zero). */
    public void begin(int daysLong) {
        active = true;
        start = System.currentTimeMillis();
        end = start + daysLong * 86_400_000L;
        trips = flights = refused = 0;
        collected = 0;
        riders.clear();
        firstTimers.clear();
        pilots.clear();
        switched.clear();
        days.clear();
        paidFlight.clear();
        save();
        announce();
        plugin.getLogger().info("Elytra pilot started: until " + text(end) + ", " + Money.plain(price) + " per flight.");
    }

    /** Moves the end (days from now); the counts carry on. */
    public void extend(int daysFromNow) {
        end = System.currentTimeMillis() + daysFromNow * 86_400_000L;
        active = true;
        save();
    }

    /** Ends the pilot now (the counts are kept). */
    public void finish() {
        if (!active) {
            return;
        }
        active = false;
        end = Math.min(end, System.currentTimeMillis());
        save();
        plugin.getLogger().info("Elytra pilot ended: " + trips + " MRT trips by " + riders.size() + " players ("
                + firstTimers.size() + " for the first time), " + flights + " elytra flights by " + pilots.size()
                + " players, " + switched.size() + " flew and then took the MRT.");
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.msg().send(p, "pilot.ended");
            if (p.hasPermission("lumina.admin")) {
                plugin.msg().send(p, "pilot.ended-admin");
            }
        }
    }

    public void setPrice(long cents) {
        price = Math.max(0, cents);
        save();
    }

    private void announce() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            notice(p);
        }
    }

    private void notice(Player p) {
        plugin.msg().send(p, "pilot.notice", "price", Money.format(price), "end", text(end), "days", daysLeft());
    }

    private long daysLeft() {
        return Math.max(0, (long) Math.ceil((end - System.currentTimeMillis()) / 86_400_000.0));
    }

    private static String text(long millis) {
        return millis <= 0 ? "-" : WHEN.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    private int[] today() {
        return days.computeIfAbsent(LocalDate.now().format(DAY), k -> new int[2]);
    }

    // ------------------------------------------------------------ the MRT

    /**
     * A trip that ended at another station (faregates or the LRT) while the pilot runs.
     * {@code firstEver}: the player had never finished a trip before.
     */
    public void recordTrip(Player player, boolean firstEver) {
        plugin.transport().recordTrip(player);
        if (!running()) {
            return;
        }
        UUID id = player.getUniqueId();
        trips++;
        today()[0]++;
        riders.add(id);
        if (firstEver) {
            firstTimers.add(id);
        }
        if (pilots.contains(id)) {
            switched.add(id);
        }
        dirty = true;
    }

    // ------------------------------------------------------------ the elytra

    private boolean exempt(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR
                || p.hasPermission("lumina.elytra.free");
    }

    private boolean inLumina(Player p) {
        return plugin.city().inCity(p.getLocation());
    }

    /** Taking off: in Lumina it costs the price, and without enough LumiCoins the elytra stays shut. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (!(event.getEntity() instanceof Player p)) {
            return;
        }
        UUID id = p.getUniqueId();
        if (!event.isGliding()) {
            paidFlight.remove(id); // landed
            return;
        }
        if (!running() || paidFlight.contains(id) || !inLumina(p)) {
            return;
        }
        if (exempt(p)) {
            paidFlight.add(id);
            return;
        }
        PlayerData data = plugin.data(p);
        if (!plugin.economy().withdraw(id, price, "elytra flight in Lumina (pilot)")) {
            event.setCancelled(true);
            refused++;
            dirty = true;
            plugin.msg().send(p, "pilot.elytra-refused", "price", Money.format(price), "balance", Money.format(data.balance()));
            return;
        }
        paid(p, data, false);
    }

    private void paid(Player p, PlayerData data, boolean flewIn) {
        UUID id = p.getUniqueId();
        paidFlight.add(id);
        flights++;
        today()[1]++;
        collected += price;
        pilots.add(id);
        dirty = true;
        data.addHistory(java.time.LocalDateTime.now().format(HISTORY_TIME) + " | elytra flight in Lumina | -" + Money.plain(price));
        plugin.storage().markDirty();
        plugin.msg().actionBar(p, flewIn ? "pilot.elytra-flew-in-bar" : "pilot.elytra-paid-bar",
                "price", Money.format(price), "balance", Money.format(data.balance()));
    }

    /** Twice a second: flights that come into Lumina from outside pay too; the pilot ends on time. */
    private void tick() {
        if (active && plugin.transport().active()) {
            endForTransportRules();
        }
        if (active && System.currentTimeMillis() >= end) {
            finish();
        }
        if (!running()) {
            if (dirty) {
                save();
            }
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (!p.isGliding()) {
                paidFlight.remove(id);
                continue;
            }
            if (paidFlight.contains(id) || !inLumina(p)) {
                continue;
            }
            if (exempt(p)) {
                paidFlight.add(id);
                continue;
            }
            // flew in from outside: never stopped in the air, so it's charged even below zero
            PlayerData data = plugin.data(p);
            plugin.economy().charge(id, price, "elytra flight into Lumina (pilot)");
            paid(p, data, true);
        }
        if (dirty && System.currentTimeMillis() % 60_000 < 500) {
            save(); // about once a minute when something changed
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (running()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (event.getPlayer().isOnline() && running()) {
                    notice(event.getPlayer());
                }
            }, 60L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        paidFlight.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ /lumina pilot

    /** The pilot's state and what it has shown so far. */
    public void show(CommandSender to) {
        String state = running() ? plugin.msg().get("pilot.state-running", "days", daysLeft())
                : start == 0 ? plugin.msg().get("pilot.state-never") : plugin.msg().get("pilot.state-ended");
        long elapsedDays = Math.max(1, (long) Math.ceil((Math.min(System.currentTimeMillis(), end) - start) / 86_400_000.0));
        plugin.msg().line(to, "pilot.status", "state", state, "start", text(start), "end", text(end),
                "price", Money.format(price),
                "trips", trips, "perday", String.format(java.util.Locale.ROOT, "%.1f", trips / (double) elapsedDays),
                "riders", riders.size(), "first", firstTimers.size(),
                "flights", flights, "pilots", pilots.size(), "refused", refused, "collected", Money.format(collected),
                "switched", switched.size());
        if (!days.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, int[]> e : days.entrySet()) {
                sb.append(plugin.msg().get("pilot.day", "day", e.getKey().substring(5), "trips", e.getValue()[0],
                        "flights", e.getValue()[1]));
            }
            plugin.msg().line(to, "pilot.days", "days", sb.toString());
        }
    }
}
