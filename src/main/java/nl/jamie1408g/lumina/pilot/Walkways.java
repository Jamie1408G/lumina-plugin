package nl.jamie1408g.lumina.pilot;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Escalators and moving walkways: a straight strip from one point to another that carries the
 * players standing on it towards its end. Built with /lumina walkway from (where you stand) and
 * /lumina walkway to &lt;name&gt; [width] [speed] (where you stand then); an escalator is the same
 * with the end higher or lower (the push is sideways only: the stairs take you up).
 *
 * The push keeps what the player does themselves: each tick a player on the ground on a walkway
 * gets the speed they had (from how far they moved) plus the walkway's, so walking along is
 * faster and standing still rides along. Not in the air, not for spectators, flyers or train riders.
 */
public final class Walkways implements Listener {

    /** How far above or below the strip a player still counts as on it (blocks). */
    private static final double HEIGHT = 1.5;
    /** What's left of the speed after a tick on the ground (block friction 0.6 x 0.91). */
    private static final double GROUND_KEEP = 0.546;
    private static final double DEFAULT_WIDTH = 1.5, DEFAULT_SPEED = 1.5;

    /** One walkway: from a to b, this wide (blocks), this fast (blocks a second). */
    record Way(String name, String world, double ax, double ay, double az, double bx, double by, double bz,
               double width, double speed) {

        double length() {
            return Math.hypot(bx - ax, bz - az);
        }

        /** The direction along it (sideways, length 1). */
        Vector dir() {
            double l = length();
            return new Vector((bx - ax) / l, 0, (bz - az) / l);
        }

        /** Whether a player's feet at l are on it. */
        boolean on(Location l) {
            if (l.getWorld() == null || !l.getWorld().getName().equals(world)) {
                return false;
            }
            double dx = bx - ax, dz = bz - az, len2 = dx * dx + dz * dz;
            double px = l.getX() - ax, pz = l.getZ() - az;
            double t = (px * dx + pz * dz) / len2;
            if (t < 0 || t > 1) {
                return false;
            }
            double side = Math.abs(px * dz - pz * dx) / Math.sqrt(len2);
            double y = ay + (by - ay) * t;
            return side <= width / 2 && Math.abs(l.getY() - y) <= HEIGHT;
        }

        Way withSpeed(double s) {
            return new Way(name, world, ax, ay, az, bx, by, bz, width, s);
        }

        Way reversed() {
            return new Way(name, world, bx, by, bz, ax, ay, az, width, speed);
        }
    }

    private final LuminaPlugin plugin;
    private final File file;
    private final Map<String, Way> ways = new LinkedHashMap<>();
    /** Where each admin started a walkway (/lumina walkway from). */
    private final Map<UUID, Location> starts = new HashMap<>();
    /** Where each player on a walkway was last tick. */
    private final Map<UUID, Location> last = new HashMap<>();
    private BukkitTask task;

    public Walkways(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "walkways.yml");
    }

    public void load() {
        ways.clear();
        if (file.exists()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            ConfigurationSection s = y.getConfigurationSection("walkways");
            if (s != null) {
                for (String key : s.getKeys(false)) {
                    ConfigurationSection c = s.getConfigurationSection(key);
                    if (c == null) {
                        continue;
                    }
                    List<Double> a = c.getDoubleList("from"), b = c.getDoubleList("to");
                    if (a.size() < 3 || b.size() < 3) {
                        continue;
                    }
                    ways.put(key.toLowerCase(Locale.ROOT), new Way(c.getString("name", key), c.getString("world", "world"),
                            a.get(0), a.get(1), a.get(2), b.get(0), b.get(1), b.get(2),
                            c.getDouble("width", DEFAULT_WIDTH), c.getDouble("speed", DEFAULT_SPEED)));
                }
            }
        }
        if (task != null) {
            task.cancel();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Escalators and moving walkways. Change them in the game with /lumina walkway, not here."));
        for (Map.Entry<String, Way> e : ways.entrySet()) {
            Way w = e.getValue();
            String k = "walkways." + e.getKey() + ".";
            y.set(k + "name", w.name());
            y.set(k + "world", w.world());
            y.set(k + "from", List.of(w.ax(), w.ay(), w.az()));
            y.set(k + "to", List.of(w.bx(), w.by(), w.bz()));
            y.set(k + "width", w.width());
            y.set(k + "speed", w.speed());
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save walkways.yml", e);
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    // ------------------------------------------------------------ every tick

    private void tick() {
        if (ways.isEmpty()) {
            last.clear();
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            Way way = null;
            for (Way w : ways.values()) {
                if (w.on(l)) {
                    way = w;
                    break;
                }
            }
            Location before = last.get(id);
            if (way == null || !carries(p)) {
                if (way == null) {
                    last.remove(id);
                } else {
                    last.put(id, l);
                }
                continue;
            }
            last.put(id, l);
            // what the player had themselves (how far they moved last tick, after the ground's
            // friction), plus the walkway: standing still they ride at its speed, walking faster
            double mx = 0, mz = 0;
            if (before != null && before.getWorld() == l.getWorld()) {
                mx = l.getX() - before.getX();
                mz = l.getZ() - before.getZ();
                if (mx * mx + mz * mz > 1) { // teleported
                    mx = mz = 0;
                }
            }
            Vector push = way.dir().multiply(way.speed() / 20.0 * (1 - GROUND_KEEP));
            p.setVelocity(new Vector(mx * GROUND_KEEP + push.getX(), p.getVelocity().getY(), mz * GROUND_KEEP + push.getZ()));
        }
    }

    @SuppressWarnings("deprecation")
    private boolean carries(Player p) {
        if (!p.isOnGround() || p.isFlying() || p.isGliding() || p.isInsideVehicle() || p.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        return plugin.rail() == null || plugin.rail().rides() == null || !plugin.rail().rides().isRiding(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        last.remove(event.getPlayer().getUniqueId());
        starts.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ /lumina walkway

    public void command(CommandSender sender, String[] args) {
        String action = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "list";
        String rest = args.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : "";
        switch (action) {
            case "from", "start" -> {
                if (!(sender instanceof Player p)) {
                    plugin.msg().send(sender, "general.players-only");
                    return;
                }
                starts.put(p.getUniqueId(), p.getLocation());
                plugin.msg().send(sender, "walkway.from-set");
            }
            case "to", "end" -> to(sender, args);
            case "remove", "delete" -> {
                Way w = ways.remove(rest.toLowerCase(Locale.ROOT));
                if (w == null) {
                    plugin.msg().send(sender, "walkway.unknown", "name", rest);
                    return;
                }
                save();
                plugin.msg().send(sender, "walkway.removed", "name", w.name());
            }
            case "speed" -> {
                if (args.length < 4) {
                    plugin.msg().send(sender, "walkway.usage");
                    return;
                }
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length - 1)).toLowerCase(Locale.ROOT);
                Way w = ways.get(name);
                double speed;
                try {
                    speed = Double.parseDouble(args[args.length - 1].replace(',', '.'));
                } catch (NumberFormatException e) {
                    plugin.msg().send(sender, "walkway.usage");
                    return;
                }
                if (w == null) {
                    plugin.msg().send(sender, "walkway.unknown", "name", name);
                    return;
                }
                speed = Math.max(0.1, Math.min(10, speed));
                ways.put(name, w.withSpeed(speed));
                save();
                plugin.msg().send(sender, "walkway.speed-set", "name", w.name(), "speed", fmt(speed));
            }
            case "reverse", "turn" -> {
                Way w = ways.get(rest.toLowerCase(Locale.ROOT));
                if (w == null) {
                    plugin.msg().send(sender, "walkway.unknown", "name", rest);
                    return;
                }
                ways.put(rest.toLowerCase(Locale.ROOT), w.reversed());
                save();
                plugin.msg().send(sender, "walkway.reversed", "name", w.name());
                if (sender instanceof Player p) {
                    show(p, w.reversed());
                }
            }
            case "show" -> {
                Way w = ways.get(rest.toLowerCase(Locale.ROOT));
                if (w == null || !(sender instanceof Player p)) {
                    plugin.msg().send(sender, "walkway.unknown", "name", rest);
                    return;
                }
                show(p, w);
            }
            case "list" -> {
                if (ways.isEmpty()) {
                    plugin.msg().send(sender, "walkway.none");
                    return;
                }
                StringBuilder sb = new StringBuilder();
                for (Way w : ways.values()) {
                    sb.append(plugin.msg().get("walkway.entry", "name", w.name(), "length", fmt(w.length()),
                            "rise", fmt(w.by() - w.ay()), "width", fmt(w.width()), "speed", fmt(w.speed())));
                }
                plugin.msg().line(sender, "walkway.list", "count", ways.size(), "walkways", sb.toString());
            }
            default -> plugin.msg().send(sender, "walkway.usage");
        }
    }

    /** /lumina walkway to &lt;name&gt; [width] [speed]: from the start to where the player stands. */
    private void to(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.msg().send(sender, "general.players-only");
            return;
        }
        Location a = starts.get(p.getUniqueId());
        if (a == null) {
            plugin.msg().send(sender, "walkway.no-from");
            return;
        }
        // the name, then up to two numbers: width and speed
        List<String> words = new ArrayList<>(List.of(args).subList(2, args.length));
        List<Double> numbers = new ArrayList<>();
        while (!words.isEmpty() && numbers.size() < 2) {
            try {
                numbers.add(0, Double.parseDouble(words.get(words.size() - 1).replace(',', '.')));
                words.remove(words.size() - 1);
            } catch (NumberFormatException e) {
                break;
            }
        }
        if (words.isEmpty()) {
            plugin.msg().send(sender, "walkway.usage");
            return;
        }
        String name = String.join(" ", words);
        double width = numbers.size() >= 1 ? Math.max(0.5, Math.min(8, numbers.get(0))) : DEFAULT_WIDTH;
        double speed = numbers.size() >= 2 ? Math.max(0.1, Math.min(10, numbers.get(1))) : DEFAULT_SPEED;
        Location b = p.getLocation();
        if (a.getWorld() != b.getWorld() || Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ()) < 1) {
            plugin.msg().send(sender, "walkway.too-short");
            return;
        }
        Way w = new Way(name, b.getWorld().getName(), a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ(), width, speed);
        ways.put(name.toLowerCase(Locale.ROOT), w);
        starts.remove(p.getUniqueId());
        save();
        plugin.msg().send(sender, "walkway.added", "name", name, "length", fmt(w.length()), "rise", fmt(w.by() - w.ay()),
                "width", fmt(width), "speed", fmt(speed));
        show(p, w);
    }

    /** Arrows of light along a walkway for a few seconds, pointing the way it carries. */
    private void show(Player p, Way w) {
        World world = Bukkit.getWorld(w.world());
        if (world == null || p.getWorld() != world) {
            return;
        }
        Vector d = w.dir();
        Vector side = new Vector(-d.getZ(), 0, d.getX()).multiply(w.width() / 2);
        int[] runs = {0};
        Bukkit.getScheduler().runTaskTimer(plugin, t -> {
            if (++runs[0] > 10 || !p.isOnline()) {
                t.cancel();
                return;
            }
            double len = w.length();
            for (double s = 0; s <= len; s += 0.5) {
                double f = s / len;
                double x = w.ax() + (w.bx() - w.ax()) * f, y = w.ay() + (w.by() - w.ay()) * f + 0.1, z = w.az() + (w.bz() - w.az()) * f;
                p.spawnParticle(Particle.END_ROD, x + side.getX(), y, z + side.getZ(), 1, 0, 0, 0, 0);
                p.spawnParticle(Particle.END_ROD, x - side.getX(), y, z - side.getZ(), 1, 0, 0, 0, 0);
            }
            // a chevron near the end, pointing the way
            double ex = w.bx() - d.getX() * 0.8, ez = w.bz() - d.getZ() * 0.8;
            for (double k = 0; k <= 1; k += 0.25) {
                p.spawnParticle(Particle.HAPPY_VILLAGER, ex - d.getX() * 0.6 * k + side.getX() * k, w.by() + 0.3, ez - d.getZ() * 0.6 * k + side.getZ() * k, 1, 0, 0, 0, 0);
                p.spawnParticle(Particle.HAPPY_VILLAGER, ex - d.getX() * 0.6 * k - side.getX() * k, w.by() + 0.3, ez - d.getZ() * 0.6 * k - side.getZ() * k, 1, 0, 0, 0, 0);
            }
        }, 0L, 10L);
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** For tab completion. */
    public List<String> names() {
        List<String> out = new ArrayList<>();
        for (Way w : ways.values()) {
            out.add(w.name());
        }
        return out;
    }
}
