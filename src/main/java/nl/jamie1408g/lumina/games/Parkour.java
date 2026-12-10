package nl.jamie1408g.lumina.games;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Parkour courses, a mini-game. Staff stand on a pressure plate and use
 * /lumina parkour start|checkpoint|finish <course>. Stepping on the start plate starts the clock
 * (shown in the action bar); checkpoints are taken in order; falling far below the last one, or
 * sneaking twice quickly, puts you back on it. The finish plate stops the clock: personal best,
 * the top 10, and LumiCoins for the first finish of the day (parkour.daily-reward, 10). Flying or
 * gliding ends the run. A [Parkour] sign with the course name shows the leaderboard.
 */
public final class Parkour implements Listener {

    static final class Course {
        final String name;
        String start;
        final List<String> checkpoints = new ArrayList<>();
        String finish;
        final Map<UUID, Long> best = new HashMap<>();
        final Map<UUID, String> names = new HashMap<>();
        /** Who got the daily reward on which day. */
        final Map<UUID, String> rewarded = new HashMap<>();

        Course(String name) {
            this.name = name;
        }
    }

    private static final class Run {
        final Course course;
        final long started = System.currentTimeMillis();
        int next; // next checkpoint index
        Location back;

        Run(Course c, Location back) {
            course = c;
            this.back = back;
        }
    }

    private static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");
    private final LuminaPlugin plugin;
    private final File file;
    private final Map<String, Course> courses = new LinkedHashMap<>();
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Map<UUID, Long> lastSneak = new HashMap<>();
    private final java.util.Set<UUID> ownTeleport = new java.util.HashSet<>();

    public Parkour(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "parkour.yml");
    }

    public void load() {
        courses.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("courses");
        if (s == null) {
            return;
        }
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            if (c == null) {
                continue;
            }
            Course co = new Course(c.getString("name", k));
            co.start = c.getString("start");
            co.finish = c.getString("finish");
            co.checkpoints.addAll(c.getStringList("checkpoints"));
            ConfigurationSection b = c.getConfigurationSection("best");
            if (b != null) {
                for (String u : b.getKeys(false)) {
                    try {
                        UUID id = UUID.fromString(u);
                        co.best.put(id, b.getLong(u + ".ms"));
                        co.names.put(id, b.getString(u + ".name", "?"));
                        String day = b.getString(u + ".rewarded");
                        if (day != null) {
                            co.rewarded.put(id, day);
                        }
                    } catch (IllegalArgumentException ignored) {
                        // bad entry
                    }
                }
            }
            courses.put(k, co);
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, Course> e : courses.entrySet()) {
            Course c = e.getValue();
            String k = "courses." + e.getKey() + ".";
            y.set(k + "name", c.name);
            y.set(k + "start", c.start);
            y.set(k + "finish", c.finish);
            y.set(k + "checkpoints", c.checkpoints);
            for (Map.Entry<UUID, Long> b : c.best.entrySet()) {
                String bk = k + "best." + b.getKey() + ".";
                y.set(bk + "ms", b.getValue());
                y.set(bk + "name", c.names.get(b.getKey()));
                y.set(bk + "rewarded", c.rewarded.get(b.getKey()));
            }
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Couldn't save parkour.yml", ex);
        }
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 4L);
    }

    private static String id(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    private static Location loc(String key) {
        String[] p = key.split(";");
        World w = Bukkit.getWorld(p[0]);
        return w == null ? null : new Location(w, Integer.parseInt(p[1]) + 0.5, Integer.parseInt(p[2]), Integer.parseInt(p[3]) + 0.5);
    }

    public static String time(long ms) {
        long m = ms / 60000, s = ms / 1000 % 60, c = ms / 10 % 100;
        return m > 0 ? String.format(Locale.ROOT, "%d:%02d.%02d", m, s, c) : String.format(Locale.ROOT, "%d.%02d s", s, c);
    }

    // ------------------------------------------------------------ staff

    /** /lumina parkour start|checkpoint|finish|remove|list [course] */
    public boolean exists(String name) {
        return courses.containsKey(id(name));
    }

    /** Sets a course's start, a checkpoint (in order) or its finish on this pressure plate. Used by prebuilts. */
    public boolean setPoint(String name, Block plate, String what) {
        if (!Tag.PRESSURE_PLATES.isTagged(plate.getType())) {
            return false;
        }
        Course c = courses.computeIfAbsent(id(name), k -> new Course(name));
        String k = key(plate);
        switch (what.toLowerCase(Locale.ROOT)) {
            case "start" -> c.start = k;
            case "checkpoint", "cp" -> {
                if (!c.checkpoints.contains(k)) {
                    c.checkpoints.add(k);
                }
            }
            case "finish", "end" -> c.finish = k;
            default -> {
                return false;
            }
        }
        save();
        return true;
    }

    public void command(Player staff, String[] args) {
        if (args.length < 2 || args[1].equalsIgnoreCase("list")) {
            plugin.msg().send(staff, "parkour.list-header", "count", courses.size());
            for (Course c : courses.values()) {
                plugin.msg().line(staff, "parkour.list-entry", "course", c.name, "checkpoints", c.checkpoints.size(),
                        "ready", plugin.msg().get(c.start != null && c.finish != null ? "parkour.ready" : "parkour.not-ready"),
                        "players", c.best.size());
            }
            plugin.msg().send(staff, "parkour.usage");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        if (args.length < 3) {
            plugin.msg().send(staff, "parkour.usage");
            return;
        }
        String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
        String id = id(name);
        if (action.equals("remove")) {
            if (courses.remove(id) != null) {
                save();
                plugin.msg().send(staff, "parkour.removed", "course", name);
            } else {
                plugin.msg().send(staff, "parkour.unknown", "course", name);
            }
            return;
        }
        Block plate = staff.getLocation().getBlock();
        if (!Tag.PRESSURE_PLATES.isTagged(plate.getType())) {
            plugin.msg().send(staff, "parkour.stand-on-plate");
            return;
        }
        Course c = courses.computeIfAbsent(id, k -> new Course(name));
        String k = key(plate);
        switch (action) {
            case "start" -> c.start = k;
            case "checkpoint", "cp" -> {
                if (!c.checkpoints.contains(k)) {
                    c.checkpoints.add(k);
                }
            }
            case "finish", "end" -> c.finish = k;
            default -> {
                plugin.msg().send(staff, "parkour.usage");
                return;
            }
        }
        save();
        plugin.msg().send(staff, "parkour.set", "what", action, "course", c.name, "checkpoints", c.checkpoints.size());
    }

    // ------------------------------------------------------------ playing

    private boolean flying(Player p) {
        return p.isFlying() || p.isGliding() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlate(PlayerInteractEvent event) {
        if (event.getAction() != Action.PHYSICAL || event.getClickedBlock() == null
                || !Tag.PRESSURE_PLATES.isTagged(event.getClickedBlock().getType())) {
            return;
        }
        Player p = event.getPlayer();
        String k = key(event.getClickedBlock());
        Run run = runs.get(p.getUniqueId());
        if (run != null) {
            Course c = run.course;
            if (k.equals(c.finish)) {
                if (run.next < c.checkpoints.size()) {
                    plugin.msg().actionBar(p, "parkour.missed-checkpoint", "next", run.next + 1);
                    return;
                }
                finish(p, run);
                return;
            }
            int i = c.checkpoints.indexOf(k);
            if (i >= 0 && i == run.next) {
                run.next++;
                run.back = event.getClickedBlock().getLocation().add(0.5, 0.1, 0.5);
                run.back.setYaw(p.getLocation().getYaw());
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.4f);
                plugin.msg().actionBar(p, "parkour.checkpoint", "n", run.next, "of", c.checkpoints.size(),
                        "time", time(System.currentTimeMillis() - run.started));
                return;
            }
            if (!k.equals(c.start)) {
                return;
            }
        }
        for (Course c : courses.values()) {
            if (k.equals(c.start) && c.finish != null) {
                if (flying(p)) {
                    plugin.msg().actionBar(p, "parkour.no-flying");
                    return;
                }
                Location back = event.getClickedBlock().getLocation().add(0.5, 0.1, 0.5);
                back.setYaw(p.getLocation().getYaw());
                boolean restart = run != null && run.course == c;
                runs.put(p.getUniqueId(), new Run(c, back));
                if (!restart) {
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.2f);
                    plugin.msg().send(p, "parkour.started", "course", c.name, "checkpoints", c.checkpoints.size());
                }
                return;
            }
        }
    }

    private void finish(Player p, Run run) {
        runs.remove(p.getUniqueId());
        Course c = run.course;
        long ms = System.currentTimeMillis() - run.started;
        UUID id = p.getUniqueId();
        Long best = c.best.get(id);
        boolean pb = best == null || ms < best;
        if (pb) {
            c.best.put(id, ms);
            c.names.put(id, p.getName());
        }
        int rank = rank(c, id);
        long reward = Money.fromDouble(plugin.getConfig().getDouble("parkour.daily-reward", 10));
        String today = LocalDate.now(ZONE).toString();
        boolean paid = false;
        if (reward > 0 && !today.equals(c.rewarded.get(id))) {
            c.rewarded.put(id, today);
            plugin.economy().deposit(id, reward, "parkour " + c.name);
            plugin.storage().markDirty();
            paid = true;
        }
        save();
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.0f);
        plugin.msg().send(p, pb ? "parkour.finished-best" : "parkour.finished", "course", c.name, "time", time(ms),
                "best", time(c.best.get(id)), "rank", rank);
        if (paid) {
            plugin.msg().send(p, "parkour.reward", "reward", Money.format(reward));
        }
        if (rank == 1 && pb) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o != p) {
                    plugin.msg().send(o, "parkour.record", "player", p.getName(), "course", c.name, "time", time(ms));
                }
            }
        }
    }

    private int rank(Course c, UUID id) {
        long mine = c.best.getOrDefault(id, Long.MAX_VALUE);
        int r = 1;
        for (long t : c.best.values()) {
            if (t < mine) {
                r++;
            }
        }
        return r;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Run> e : new ArrayList<>(runs.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            Run run = e.getValue();
            if (p == null) {
                runs.remove(e.getKey());
                continue;
            }
            if (flying(p)) {
                runs.remove(e.getKey());
                plugin.msg().actionBar(p, "parkour.stopped-flying");
                continue;
            }
            if (now - run.started > 30 * 60_000L) {
                runs.remove(e.getKey());
                plugin.msg().actionBar(p, "parkour.stopped-time");
                continue;
            }
            if (p.getWorld().equals(run.back.getWorld()) && p.getLocation().getY() < run.back.getY() - 12) {
                back(p, run);
            }
            plugin.msg().actionBar(p, "parkour.timer", "course", run.course.name, "time", time(now - run.started),
                    "n", run.next, "of", run.course.checkpoints.size());
        }
    }

    private void back(Player p, Run run) {
        p.setFallDistance(0);
        ownTeleport.add(p.getUniqueId());
        try {
            p.teleport(run.back, PlayerTeleportEvent.TeleportCause.PLUGIN);
        } finally {
            ownTeleport.remove(p.getUniqueId());
        }
    }

    /** Sneaking twice within half a second during a run: back to the last checkpoint. */
    @EventHandler
    public void onSneak(org.bukkit.event.player.PlayerToggleSneakEvent event) {
        if (!event.isSneaking()) {
            return;
        }
        Run run = runs.get(event.getPlayer().getUniqueId());
        if (run == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long before = lastSneak.put(event.getPlayer().getUniqueId(), now);
        if (before != null && now - before < 500) {
            back(event.getPlayer(), run);
            lastSneak.remove(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (event.isGliding() && event.getEntity() instanceof Player p && runs.remove(p.getUniqueId()) != null) {
            plugin.msg().actionBar(p, "parkour.stopped-flying");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFly(PlayerToggleFlightEvent event) {
        if (event.isFlying() && runs.remove(event.getPlayer().getUniqueId()) != null) {
            plugin.msg().actionBar(event.getPlayer(), "parkour.stopped-flying");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (ownTeleport.contains(event.getPlayer().getUniqueId()) || event.getTo() == null
                || !runs.containsKey(event.getPlayer().getUniqueId())) {
            return;
        }
        if (event.getFrom().getWorld() != event.getTo().getWorld() || event.getFrom().distanceSquared(event.getTo()) > 25) {
            runs.remove(event.getPlayer().getUniqueId()); // /home, an ender pearl...: no shortcuts
            plugin.msg().actionBar(event.getPlayer(), "parkour.stopped-teleport");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        runs.remove(event.getPlayer().getUniqueId());
        lastSneak.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ the leaderboard sign

    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        if (!Msg.strip(event.getLine(0)).trim().equalsIgnoreCase("[parkour]")) {
            return;
        }
        if (!event.getPlayer().hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().send(event.getPlayer(), "signs.no-permission");
            return;
        }
        Course c = courses.get(id(Msg.strip(event.getLine(1))));
        if (c == null) {
            event.setCancelled(true);
            plugin.msg().send(event.getPlayer(), "parkour.unknown", "course", Msg.strip(event.getLine(1)));
            return;
        }
        event.setLine(0, Msg.color("&6&l[Parkour]"));
        event.setLine(1, Msg.color("&0&l" + c.name));
        event.setLine(2, Msg.color("&0" + plugin.msg().get("parkour.sign-2")));
        event.setLine(3, Msg.color("&8" + plugin.msg().get("parkour.sign-3")));
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSignClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block b = event.getClickedBlock();
        if (b == null || !Tag.ALL_SIGNS.isTagged(b.getType()) || !(b.getState() instanceof Sign sign)) {
            return;
        }
        String[] lines = sign.getSide(Side.FRONT).getLines();
        if (!Msg.strip(lines[0]).trim().equalsIgnoreCase("[parkour]")) {
            return;
        }
        event.setCancelled(true);
        Course c = courses.get(id(Msg.strip(lines[1])));
        if (c == null) {
            return;
        }
        Player p = event.getPlayer();
        plugin.msg().line(p, "parkour.top-header", "course", c.name);
        List<Map.Entry<UUID, Long>> top = new ArrayList<>(c.best.entrySet());
        top.sort(Map.Entry.comparingByValue());
        for (int i = 0; i < Math.min(10, top.size()); i++) {
            plugin.msg().line(p, "parkour.top-entry", "rank", i + 1, "player", c.names.getOrDefault(top.get(i).getKey(), "?"),
                    "time", time(top.get(i).getValue()));
        }
        if (top.isEmpty()) {
            plugin.msg().line(p, "parkour.top-empty");
        }
        Long mine = c.best.get(p.getUniqueId());
        if (mine != null) {
            plugin.msg().line(p, "parkour.top-you", "time", time(mine), "rank", rank(c, p.getUniqueId()));
        }
        Location start = c.start == null ? null : loc(c.start);
        if (start != null && start.getWorld() == p.getWorld()) {
            plugin.msg().line(p, "parkour.top-start", "x", start.getBlockX(), "y", start.getBlockY(), "z", start.getBlockZ());
        }
    }
}
