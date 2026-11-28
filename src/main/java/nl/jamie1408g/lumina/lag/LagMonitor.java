package nl.jamie1408g.lumina.lag;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds where on the server lag comes from. It measures every tick itself (and reads Paper's
 * MSPT when the server is Paper) and counts, per chunk in every world, what's going on: redstone
 * changes, pistons, flowing water and lava, mobs spawning, dropped items, explosions, new chunks
 * being generated, and every so many seconds the mobs, items, minecarts and other entities in it.
 * Each window (10 s by default) the chunks get a score from that; when the TPS drops below the
 * alert level or a single tick takes too long, the busiest chunks are written down as a lag report
 * (with their hoppers and other block entities counted too), staff are told, and it goes into
 * lag.log.
 *
 * The plugin API can't time each chunk, so the score points at the most likely cause rather than
 * measuring it. To profile exactly what the server spends its time on, use spark (/spark profiler).
 *
 * It deliberately doesn't listen to block physics or hopper item moves: Paper skips those events
 * when no plugin listens, and listening would itself cause lag. Hoppers are counted instead.
 */
public final class LagMonitor implements Listener {

    /** What gets counted per chunk. */
    public enum Cause {
        REDSTONE("redstone", 1.0), PISTONS("pistons", 4.0), FLUIDS("water/lava flow", 0.3),
        SPAWNS("mob spawns", 2.0), ITEM_DROPS("item drops", 1.0), EXPLOSIONS("explosions", 40.0),
        NEW_CHUNKS("new chunks", 20.0),
        MOBS("mobs", 3.0), ITEMS("items on the ground", 1.0), VEHICLES("minecarts/boats", 5.0),
        DISPLAYS("display entities", 0.2), OTHER_ENTITIES("other entities", 1.0),
        HOPPERS("hoppers", 4.0), BLOCK_ENTITIES("other block entities", 0.5);

        final String label;
        final double weight;

        Cause(String label, double weight) {
            this.label = label;
            this.weight = weight;
        }

        public String label() {
            return label;
        }
    }

    /** One chunk with what's going on in it. */
    public static final class Suspect {
        public final String world;
        public final int cx;
        public final int cz;
        public final EnumMap<Cause, Integer> counts = new EnumMap<>(Cause.class);
        public double score;
        public String nearPlayer;

        Suspect(String world, int cx, int cz) {
            this.world = world;
            this.cx = cx;
            this.cz = cz;
        }

        void add(Cause cause, int n) {
            counts.merge(cause, n, Integer::sum);
        }

        void score() {
            score = 0;
            for (Map.Entry<Cause, Integer> e : counts.entrySet()) {
                score += e.getKey().weight * e.getValue();
            }
        }

        public int blockX() {
            return cx * 16 + 8;
        }

        public int blockZ() {
            return cz * 16 + 8;
        }

        /** "redstone 4,210, hoppers 180, mobs 95" — the biggest causes first. */
        public String reasons(int max) {
            List<Map.Entry<Cause, Integer>> list = new ArrayList<>(counts.entrySet());
            list.removeIf(e -> e.getValue() <= 0);
            list.sort((a, b) -> Double.compare(b.getKey().weight * b.getValue(), a.getKey().weight * a.getValue()));
            List<String> out = new ArrayList<>();
            for (int i = 0; i < list.size() && i < max; i++) {
                out.add(list.get(i).getKey().label + " " + String.format("%,d", list.get(i).getValue()));
            }
            return String.join(", ", out);
        }
    }

    /** A moment the TPS dropped, with the busiest chunks at the time. */
    public record LagEvent(String time, double tps, long worstTickMs, List<Suspect> suspects) {}

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int HISTORY = 50;

    private final LuminaPlugin plugin;
    private final File logFile;

    // Activity counted since the start of the window: world -> chunk -> counts
    private Map<String, Map<Long, Suspect>> activity = new HashMap<>();

    // Tick lengths of the last 60 seconds (ms), newest last.
    private final long[] ticks = new long[1200];
    private int tickCount;
    private int tickPos;
    private long lastTickNanos;
    private long worstInWindow;

    private List<Suspect> lastSuspects = new ArrayList<>();
    private final Deque<LagEvent> history = new ArrayDeque<>();
    private final Map<java.util.UUID, List<Suspect>> shown = new HashMap<>();
    private final java.util.Set<java.util.UUID> alertsOff = new java.util.HashSet<>();
    private long lastAlert;
    private long startedAt;

    private boolean enabled = true;
    private double alertTps = 18.0;
    private long spikeMs = 250;
    private int windowSeconds = 10;
    private long alertCooldownMillis = 60_000;
    private BukkitTask tickTask;
    private BukkitTask windowTask;

    private Method paperTickTime;

    public LagMonitor(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.logFile = new File(plugin.getDataFolder(), "lag.log");
        try {
            paperTickTime = Bukkit.getServer().getClass().getMethod("getAverageTickTime");
        } catch (NoSuchMethodException e) {
            paperTickTime = null; // not Paper: we measure ticks ourselves
        }
    }

    public void load() {
        FileConfiguration c = plugin.getConfig();
        enabled = c.getBoolean("lag.enabled", true);
        alertTps = c.getDouble("lag.alert-below-tps", 18.0);
        spikeMs = Math.max(60, c.getLong("lag.spike-ms", 250));
        windowSeconds = Math.max(5, c.getInt("lag.window-seconds", 10));
        alertCooldownMillis = Math.max(10, c.getLong("lag.alert-cooldown-seconds", 60)) * 1000L;
        if (tickTask != null) {
            tickTask.cancel();
            windowTask.cancel();
            tickTask = null;
        }
        if (!enabled) {
            return;
        }
        lastTickNanos = System.nanoTime();
        startedAt = System.currentTimeMillis();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        windowTask = Bukkit.getScheduler().runTaskTimer(plugin, this::endWindow, windowSeconds * 20L, windowSeconds * 20L);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            windowTask.cancel();
            tickTask = null;
        }
    }

    public boolean enabled() {
        return enabled;
    }

    // ------------------------------------------------------------ measuring ticks

    private void tick() {
        long now = System.nanoTime();
        long ms = (now - lastTickNanos) / 1_000_000L;
        lastTickNanos = now;
        ticks[tickPos] = ms;
        tickPos = (tickPos + 1) % ticks.length;
        tickCount = Math.min(ticks.length, tickCount + 1);
        worstInWindow = Math.max(worstInWindow, ms);
    }

    /** TPS over the last seconds (at most 20). */
    public double tps(int seconds) {
        int n = Math.min(tickCount, seconds * 20);
        if (n == 0) {
            return 20.0;
        }
        long total = 0;
        for (int i = 1; i <= n; i++) {
            total += ticks[Math.floorMod(tickPos - i, ticks.length)];
        }
        // n ticks took `total` ms; 20 TPS means 50 ms each.
        return Math.min(20.0, n * 1000.0 / Math.max(1, total));
    }

    /** Longest tick of the last seconds, in ms. */
    public long worstTick(int seconds) {
        int n = Math.min(tickCount, seconds * 20);
        long worst = 0;
        for (int i = 1; i <= n; i++) {
            worst = Math.max(worst, ticks[Math.floorMod(tickPos - i, ticks.length)]);
        }
        return worst;
    }

    /** Paper's average milliseconds per tick, or -1 on Spigot. */
    public double mspt() {
        if (paperTickTime == null) {
            return -1;
        }
        try {
            return ((Number) paperTickTime.invoke(Bukkit.getServer())).doubleValue();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------ counting what happens where

    private Suspect at(World world, int cx, int cz) {
        Map<Long, Suspect> chunks = activity.computeIfAbsent(world.getName(), w -> new HashMap<>());
        long key = ((long) cx << 32) | (cz & 0xffffffffL);
        Suspect s = chunks.get(key);
        if (s == null) {
            s = new Suspect(world.getName(), cx, cz);
            chunks.put(key, s);
        }
        return s;
    }

    private void count(Block block, Cause cause) {
        if (enabled) {
            at(block.getWorld(), block.getX() >> 4, block.getZ() >> 4).add(cause, 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRedstone(BlockRedstoneEvent event) {
        count(event.getBlock(), Cause.REDSTONE);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonOut(BlockPistonExtendEvent event) {
        count(event.getBlock(), Cause.PISTONS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonIn(BlockPistonRetractEvent event) {
        count(event.getBlock(), Cause.PISTONS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        count(event.getBlock(), Cause.FLUIDS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) {
        if (!enabled) {
            return;
        }
        Location l = event.getLocation();
        if (l.getWorld() != null) {
            at(l.getWorld(), l.getBlockX() >> 4, l.getBlockZ() >> 4)
                    .add(event.getEntity() instanceof Item ? Cause.ITEM_DROPS : Cause.SPAWNS, 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        if (!enabled) {
            return;
        }
        Location l = event.getLocation();
        if (l.getWorld() != null) {
            at(l.getWorld(), l.getBlockX() >> 4, l.getBlockZ() >> 4).add(Cause.EXPLOSIONS, 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (enabled && event.isNewChunk()) {
            at(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ()).add(Cause.NEW_CHUNKS, 1);
        }
    }

    // ------------------------------------------------------------ every window

    private void endWindow() {
        Map<String, Map<Long, Suspect>> counted = activity;
        activity = new HashMap<>();
        long worst = worstInWindow;
        worstInWindow = 0;
        double tps = tps(windowSeconds);

        addEntities(counted);
        List<Suspect> top = top(counted, 10);
        lastSuspects = top;

        // The first minute after starting is always slow (worlds loading), so it doesn't count.
        boolean warmingUp = System.currentTimeMillis() - startedAt < 60_000L;
        if (!warmingUp && (tps < alertTps || worst >= spikeMs)) {
            List<Suspect> report = new ArrayList<>(top.subList(0, Math.min(5, top.size())));
            for (Suspect s : report) {
                addBlockEntities(s);
                s.score();
                s.nearPlayer = nearestPlayer(s);
            }
            report.sort((a, b) -> Double.compare(b.score, a.score));
            LagEvent event = new LagEvent(LocalDateTime.now().format(TIME), tps, worst, report);
            history.addFirst(event);
            while (history.size() > HISTORY) {
                history.removeLast();
            }
            log(event);
            alert(event);
        }
    }

    /** Counts entities per chunk, in every world, into these suspects. */
    private void addEntities(Map<String, Map<Long, Suspect>> into) {
        Map<String, Map<Long, Suspect>> saved = activity;
        activity = into; // so at() fills the counted map
        try {
            for (World world : Bukkit.getWorlds()) {
                for (Entity e : world.getEntities()) {
                    if (e instanceof Player) {
                        continue;
                    }
                    Location l = e.getLocation();
                    Cause cause = e instanceof Display ? Cause.DISPLAYS
                            : e instanceof Item ? Cause.ITEMS
                            : e instanceof Vehicle && !(e instanceof LivingEntity) ? Cause.VEHICLES
                            : e instanceof LivingEntity ? Cause.MOBS : Cause.OTHER_ENTITIES;
                    at(world, l.getBlockX() >> 4, l.getBlockZ() >> 4).add(cause, 1);
                }
            }
        } finally {
            activity = saved;
        }
    }

    /** Hoppers and other block entities in this (loaded) chunk. */
    private static void addBlockEntities(Suspect s) {
        World world = Bukkit.getWorld(s.world);
        if (world == null || !world.isChunkLoaded(s.cx, s.cz)) {
            return;
        }
        s.counts.remove(Cause.HOPPERS);
        s.counts.remove(Cause.BLOCK_ENTITIES);
        for (BlockState state : world.getChunkAt(s.cx, s.cz).getTileEntities()) {
            Material type = state.getType();
            s.add(type == Material.HOPPER ? Cause.HOPPERS : Cause.BLOCK_ENTITIES, 1);
        }
    }

    private static List<Suspect> top(Map<String, Map<Long, Suspect>> counted, int max) {
        List<Suspect> all = new ArrayList<>();
        for (Map<Long, Suspect> chunks : counted.values()) {
            for (Suspect s : chunks.values()) {
                s.score();
                all.add(s);
            }
        }
        all.sort((a, b) -> Double.compare(b.score, a.score));
        return new ArrayList<>(all.subList(0, Math.min(max, all.size())));
    }

    private static String nearestPlayer(Suspect s) {
        World world = Bukkit.getWorld(s.world);
        if (world == null) {
            return null;
        }
        Player best = null;
        double bestD = 128 * 128;
        for (Player p : world.getPlayers()) {
            double dx = p.getLocation().getX() - s.blockX(), dz = p.getLocation().getZ() - s.blockZ();
            double d = dx * dx + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best == null ? null : best.getName();
    }

    // ------------------------------------------------------------ for /lumina lag

    /** The busiest chunks of the last window. */
    public List<Suspect> lastSuspects() {
        return lastSuspects;
    }

    public List<LagEvent> history() {
        return new ArrayList<>(history);
    }

    /**
     * Full scan right now: entities and block entities in every loaded chunk on the server, plus the
     * activity counted so far in this window. Heavier than the normal counting, so only on command.
     */
    public List<Suspect> scan(int max) {
        Map<String, Map<Long, Suspect>> counted = new HashMap<>();
        // copy this window's activity so far
        for (Map.Entry<String, Map<Long, Suspect>> w : activity.entrySet()) {
            Map<Long, Suspect> copy = new HashMap<>();
            for (Map.Entry<Long, Suspect> e : w.getValue().entrySet()) {
                Suspect s = new Suspect(e.getValue().world, e.getValue().cx, e.getValue().cz);
                s.counts.putAll(e.getValue().counts);
                copy.put(e.getKey(), s);
            }
            counted.put(w.getKey(), copy);
        }
        addEntities(counted);
        Map<String, Map<Long, Suspect>> saved = activity;
        activity = counted;
        try {
            for (World world : Bukkit.getWorlds()) {
                for (Chunk chunk : world.getLoadedChunks()) {
                    int hoppers = 0, others = 0;
                    for (BlockState state : chunk.getTileEntities()) {
                        if (state.getType() == Material.HOPPER) {
                            hoppers++;
                        } else {
                            others++;
                        }
                    }
                    if (hoppers + others > 0) {
                        Suspect s = at(world, chunk.getX(), chunk.getZ());
                        s.add(Cause.HOPPERS, hoppers);
                        s.add(Cause.BLOCK_ENTITIES, others);
                    }
                }
            }
        } finally {
            activity = saved;
        }
        List<Suspect> top = top(counted, max);
        for (Suspect s : top) {
            s.nearPlayer = nearestPlayer(s);
        }
        return top;
    }

    /** Totals for the status line: {loaded chunks, entities}. */
    public int[] totals() {
        int chunks = 0, entities = 0;
        for (World world : Bukkit.getWorlds()) {
            chunks += world.getLoadedChunks().length;
            entities += world.getEntities().size();
        }
        return new int[] {chunks, entities};
    }

    /** Remembers the list a player was shown, so /lumina lag tp <n> knows what n is. */
    public void remember(Player player, List<Suspect> list) {
        shown.put(player.getUniqueId(), list);
    }

    public Suspect shownTo(Player player, int rank) {
        List<Suspect> list = shown.getOrDefault(player.getUniqueId(), lastSuspects);
        return rank >= 1 && rank <= list.size() ? list.get(rank - 1) : null;
    }

    public boolean alertsOn(Player player) {
        return !alertsOff.contains(player.getUniqueId());
    }

    public void setAlerts(Player player, boolean on) {
        if (on) {
            alertsOff.remove(player.getUniqueId());
        } else {
            alertsOff.add(player.getUniqueId());
        }
    }

    // ------------------------------------------------------------ telling staff

    private void alert(LagEvent event) {
        long now = System.currentTimeMillis();
        if (now - lastAlert < alertCooldownMillis) {
            return;
        }
        lastAlert = now;
        Suspect s = event.suspects().isEmpty() ? null : event.suspects().get(0);
        DatapackTimer.Pack topPack = datapacksMostOfTick();
        String text = topPack != null
                ? plugin.msg().get("lag.alert-datapacks", "tps", fmt(event.tps()), "worst", event.worstTickMs(),
                "ms", DatapackGuard.ms(plugin.datapacks().totalMs()), "name", plugin.datapacks().label(topPack))
                : s == null
                ? plugin.msg().get("lag.alert-unknown", "tps", fmt(event.tps()), "worst", event.worstTickMs())
                : plugin.msg().get("lag.alert", "tps", fmt(event.tps()), "worst", event.worstTickMs(),
                "world", s.world, "x", s.blockX(), "z", s.blockZ(), "reasons", s.reasons(3));
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission("lumina.admin.lag") && alertsOn(p)) {
                p.sendMessage(text);
                remember(p, event.suspects());
            }
        }
        plugin.getLogger().warning(org.bukkit.ChatColor.stripColor(text));
    }

    /**
     * The datapack that costs the most, if datapack tick functions take at least 40% of the tick
     * (then they, not a chunk, are the main cause); otherwise null.
     */
    private DatapackTimer.Pack datapacksMostOfTick() {
        DatapackGuard dp = plugin.datapacks();
        double total = dp == null ? -1 : dp.totalMs();
        double mspt = mspt();
        if (total < 0 || mspt <= 0 || total < 0.4 * mspt) {
            return null;
        }
        List<DatapackTimer.Pack> ranked = dp.ranked();
        return ranked.isEmpty() ? null : ranked.get(0);
    }

    private void log(LagEvent event) {
        try (PrintWriter out = new PrintWriter(new FileWriter(logFile, true))) {
            out.println(event.time() + "  TPS " + fmt(event.tps()) + ", worst tick " + event.worstTickMs() + " ms");
            DatapackGuard dp = plugin.datapacks();
            if (dp != null && dp.totalMs() >= 0) {
                StringBuilder top = new StringBuilder();
                int n = 0;
                for (DatapackTimer.Pack p : dp.ranked()) {
                    if (n++ >= 3) {
                        break;
                    }
                    top.append(n == 1 ? "" : ", ").append(dp.label(p)).append(' ')
                            .append(DatapackGuard.ms(p.perTickMs())).append(" ms")
                            .append(p.interval() > 1 ? " (every " + p.interval() + " ticks)" : "");
                }
                out.println("   datapack tick functions: " + DatapackGuard.ms(dp.totalMs()) + " ms per tick"
                        + (top.length() == 0 ? "" : " (" + top + ")"));
            }
            int i = 1;
            for (Suspect s : event.suspects()) {
                out.println("   " + i++ + ") " + s.world + " x " + s.blockX() + " z " + s.blockZ()
                        + " (chunk " + s.cx + ", " + s.cz + ")  score " + Math.round(s.score) + ": " + s.reasons(6)
                        + (s.nearPlayer == null ? "" : "  [near " + s.nearPlayer + "]"));
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write lag.log: " + e.getMessage());
        }
    }

    public static String fmt(double tps) {
        return String.format(java.util.Locale.ROOT, "%.1f", tps);
    }

    /** For the status: ticks of the last minute that took longer than the spike limit. */
    public int spikes(int seconds) {
        int n = Math.min(tickCount, seconds * 20);
        int spikes = 0;
        for (int i = 1; i <= n; i++) {
            if (ticks[Math.floorMod(tickPos - i, ticks.length)] >= spikeMs) {
                spikes++;
            }
        }
        return spikes;
    }

    public long spikeMs() {
        return spikeMs;
    }
}
