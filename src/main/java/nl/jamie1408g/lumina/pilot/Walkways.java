package nl.jamie1408g.lumina.pilot;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.rail.Fake;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Stairs;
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
 * Escalators and moving walkways with the MTR mod's models: moving steps, balustrades, handrails
 * and landing plates (pack v24.14, lumina:escalator/...), drawn as displays that only exist on the
 * screens of players nearby.
 *
 * Built on a staircase that's already there (or a flat floor for a moving walkway), two blocks
 * wide: stand on it at one end (/lumina walkway from), then at the other end
 * (/lumina walkway to &lt;name&gt; [speed]); it carries from the first towards the second. The
 * stairs under it become invisible stairs (waxed oxidized cut copper stairs, which the pack draws
 * as nothing) and the floor blocks at the ends barriers, so you walk on what the models show;
 * /lumina walkway remove puts the blocks back as they were.
 *
 * The push keeps what the player does themselves: each tick a player on the ground on one gets
 * the speed they had (from how far they moved) plus the walkway's, so walking along is faster and
 * standing still rides along. On an escalator the player glides along a smooth ride height (flat at
 * the landings, an even slope, rounded bends, never touching a step edge), set every tick from where
 * their feet will be next, so there are no bumps up or drops down at any speed; and a fall on or
 * just after one never hurts. Not for spectators, flyers or train riders.
 */
public final class Walkways implements Listener {

    /** What's left of the speed after a tick on the ground (block friction 0.6 x 0.91). */
    private static final double GROUND_KEEP = 0.546;
    private static final double DEFAULT_SPEED = 1.5;
    /** How close (blocks) a player must be to see the models. */
    private static final double SHOW = 64;
    private static final BlockFace[] FACES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    /** One escalator or moving walkway. */
    static final class Way {
        final String name;
        final String world;
        final EscalatorLayout layout;
        double speed;
        /** The blocks that were there (block data), left and right column per block along it. */
        final List<String> originals;
        final List<Fake> models = new ArrayList<>();

        Way(String name, String world, EscalatorLayout layout, double speed, List<String> originals) {
            this.name = name;
            this.world = world;
            this.layout = layout;
            this.speed = speed;
            this.originals = originals;
        }

        boolean escalator() {
            return layout.rise() != 0;
        }
    }

    private final LuminaPlugin plugin;
    private final File file;
    private final Map<String, Way> ways = new LinkedHashMap<>();
    /** Where each admin started one (/lumina walkway from). */
    private final Map<UUID, Location> starts = new HashMap<>();
    /** Where each player on one was last tick. */
    private final Map<UUID, Location> last = new HashMap<>();
    /** When each player was last on or right above one (tick), for no fall damage. */
    private final Map<UUID, Integer> lastOn = new HashMap<>();
    /** How long after leaving one a fall doesn't hurt (ticks). */
    private static final int SAFE_TICKS = 60;
    private BukkitTask task;
    private int ticks;

    public Walkways(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "walkways.yml");
    }

    // ------------------------------------------------------------ loading and saving

    public void load() {
        hideAll();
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
                    try {
                        EscalatorLayout layout = new EscalatorLayout(c.getInt("facing"), c.getInt("x"), c.getInt("y"), c.getInt("z"),
                                EscalatorLayout.parseLevels(c.getString("levels", "0,0")), c.getBoolean("up", true));
                        Way w = new Way(c.getString("name", key), c.getString("world", "world"), layout,
                                c.getDouble("speed", DEFAULT_SPEED), new ArrayList<>(c.getStringList("blocks-before")));
                        makeModels(w);
                        ways.put(key.toLowerCase(Locale.ROOT), w);
                    } catch (RuntimeException e) {
                        plugin.getLogger().warning("walkways.yml: skipped " + key + " (" + e.getMessage() + ")");
                    }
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
        y.options().setHeader(List.of("Escalators and moving walkways. Change them in the game with /lumina walkway, not here.",
                "blocks-before: the blocks that were there, put back when one is removed."));
        for (Map.Entry<String, Way> e : ways.entrySet()) {
            Way w = e.getValue();
            String k = "walkways." + e.getKey() + ".";
            y.set(k + "name", w.name);
            y.set(k + "world", w.world);
            y.set(k + "facing", w.layout.facing);
            y.set(k + "x", w.layout.x);
            y.set(k + "y", w.layout.y);
            y.set(k + "z", w.layout.z);
            y.set(k + "levels", w.layout.levelsText());
            y.set(k + "up", w.layout.up);
            y.set(k + "speed", w.speed);
            y.set(k + "blocks-before", w.originals);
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
        hideAll();
    }

    // ------------------------------------------------------------ the models

    private void makeModels(Way w) {
        w.models.clear();
        for (EscalatorLayout.Piece p : w.layout.pieces()) {
            Fake f = Fake.item(Fake.modelItem(Material.STRUCTURE_VOID, p.model()), (byte) 0);
            f.spawnAt(new Vec3(p.x(), p.y(), p.z()));
            f.setTransform(Vec3.ZERO, p.yaw(), 0, 0, new Vec3(1, 1, 1));
            f.setViewRange(1f);
            w.models.add(f);
        }
    }

    private void hide(Way w) {
        for (Fake f : w.models) {
            f.destroy(Bukkit.getOnlinePlayers());
        }
    }

    private void hideAll() {
        for (Way w : ways.values()) {
            hide(w);
        }
    }

    /** Who sees which models: players within 64 blocks. */
    private void views() {
        for (Way w : ways.values()) {
            double[] m = w.layout.middle();
            for (Player p : Bukkit.getOnlinePlayers()) {
                Location l = p.getLocation();
                boolean near = l.getWorld() != null && l.getWorld().getName().equals(w.world)
                        && Math.hypot(l.getX() - m[0], l.getZ() - m[2]) < SHOW && Math.abs(l.getY() - m[1]) < SHOW;
                for (Fake f : w.models) {
                    if (near) {
                        f.show(p);
                    } else {
                        f.hide(p);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ every tick

    private void tick() {
        ++ticks;
        if (ways.isEmpty()) {
            last.clear();
            return;
        }
        if (ticks % 20 == 0) {
            views();
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            Way way = null;
            double s = 0;
            for (Way w : ways.values()) {
                if (l.getWorld() == null || !l.getWorld().getName().equals(w.world)) {
                    continue;
                }
                EscalatorLayout lay = w.layout;
                double a = lay.along(l.getX(), l.getZ()), c = lay.across(l.getX(), l.getZ());
                if (c < -0.1 || c > 2.1 || a < -0.3 || a > lay.length() + 0.3) {
                    continue;
                }
                if (w.escalator()) {
                    double dy = l.getY() - lay.rideY(a);
                    if (dy < -0.7 || dy > 2.5) {
                        continue;
                    }
                } else if (!lay.on(l.getX(), l.getY(), l.getZ())) {
                    continue;
                }
                way = w;
                s = a;
                break;
            }
            Location before = last.get(id);
            if (way == null) {
                last.remove(id);
                continue;
            }
            last.put(id, l);
            lastOn.put(id, ticks);
            p.setFallDistance(0);
            if (!carries(p)) {
                continue;
            }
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
            double[] d = way.layout.push();
            double push = way.speed / 20.0 * (1 - GROUND_KEEP);
            double vx = mx * GROUND_KEEP + d[0] * push, vz = mz * GROUND_KEEP + d[1] * push;
            if (!way.escalator()) {
                if (p.isOnGround()) {
                    p.setVelocity(new Vector(vx, p.getVelocity().getY(), vz));
                }
                continue;
            }
            // an escalator: glide along the smooth ride height, at any speed. Where the feet will be
            // next tick decides how far up or down to go, so there are no bumps and no drops.
            double dy = l.getY() - way.layout.rideY(s);
            if (dy > 0.35 && !p.isOnGround()) {
                continue;   // jumped: let them come back down (it doesn't hurt)
            }
            int[] f = EscalatorLayout.DIR[way.layout.facing];
            double next = s + vx * f[0] + vz * f[1];
            double vy = Math.max(-1.0, Math.min(1.0, way.layout.rideY(next) - l.getY()));
            p.setVelocity(new Vector(vx, vy, vz));
        }
    }

    /** No fall damage on an escalator or walkway, or just after leaving one. */
    @EventHandler(ignoreCancelled = true)
    public void onFall(org.bukkit.event.entity.EntityDamageEvent event) {
        if (event.getCause() != org.bukkit.event.entity.EntityDamageEvent.DamageCause.FALL || !(event.getEntity() instanceof Player p)) {
            return;
        }
        Integer at = lastOn.get(p.getUniqueId());
        if (at != null && ticks - at <= SAFE_TICKS) {
            event.setCancelled(true);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean carries(Player p) {
        if (p.isFlying() || p.isGliding() || p.isInsideVehicle() || p.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        return plugin.rail() == null || plugin.rail().rides() == null || !plugin.rail().rides().isRiding(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        last.remove(id);
        lastOn.remove(id);
        starts.remove(id);
        for (Way w : ways.values()) {
            for (Fake f : w.models) {
                f.forget(id);
            }
        }
    }

    // ------------------------------------------------------------ the blocks under it

    /** Puts the invisible stairs and barriers under it, keeping what was there. */
    private List<String> placeBlocks(World world, EscalatorLayout layout) {
        List<String> before = new ArrayList<>();
        for (int i = 0; i < layout.length(); i++) {
            for (boolean right : new boolean[]{false, true}) {
                int[] b = layout.block(i, right);
                Block block = world.getBlockAt(b[0], b[1], b[2]);
                before.add(block.getBlockData().getAsString());
                BlockData data;
                if (layout.stairs(i)) {
                    Stairs stairs = (Stairs) Material.WAXED_OXIDIZED_CUT_COPPER_STAIRS.createBlockData();
                    stairs.setFacing(FACES[layout.facing]);
                    stairs.setHalf(Bisected.Half.BOTTOM);
                    stairs.setShape(Stairs.Shape.STRAIGHT);
                    data = stairs;
                } else {
                    data = Material.BARRIER.createBlockData();
                }
                block.setBlockData(data, false);
            }
        }
        return before;
    }

    /** Puts back the blocks that were there before. */
    private void restoreBlocks(Way w) {
        World world = Bukkit.getWorld(w.world);
        if (world == null) {
            return;
        }
        int k = 0;
        for (int i = 0; i < w.layout.length(); i++) {
            for (boolean right : new boolean[]{false, true}) {
                if (k >= w.originals.size()) {
                    return;
                }
                int[] b = w.layout.block(i, right);
                try {
                    world.getBlockAt(b[0], b[1], b[2]).setBlockData(Bukkit.createBlockData(w.originals.get(k)), false);
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning("walkway " + w.name + ": could not put back " + w.originals.get(k));
                }
                k++;
            }
        }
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
                hide(w);
                restoreBlocks(w);
                save();
                plugin.msg().send(sender, "walkway.removed", "name", w.name);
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
                w.speed = Math.max(0.1, Math.min(10, speed));
                save();
                plugin.msg().send(sender, "walkway.speed-set", "name", w.name, "speed", fmt(w.speed));
            }
            case "reverse", "turn" -> {
                Way w = ways.get(rest.toLowerCase(Locale.ROOT));
                if (w == null) {
                    plugin.msg().send(sender, "walkway.unknown", "name", rest);
                    return;
                }
                hide(w);
                w.layout.up = !w.layout.up;
                makeModels(w);
                views();
                save();
                plugin.msg().send(sender, "walkway.reversed", "name", w.name);
            }
            case "list" -> {
                if (ways.isEmpty()) {
                    plugin.msg().send(sender, "walkway.none");
                    return;
                }
                StringBuilder sb = new StringBuilder();
                for (Way w : ways.values()) {
                    sb.append(plugin.msg().get("walkway.entry", "name", w.name, "kind", kind(w), "length", w.layout.length(),
                            "rise", w.layout.rise(), "speed", fmt(w.speed)));
                }
                plugin.msg().line(sender, "walkway.list", "count", ways.size(), "walkways", sb.toString());
            }
            default -> plugin.msg().send(sender, "walkway.usage");
        }
    }

    private String kind(Way w) {
        return plugin.msg().get(!w.escalator() ? "walkway.kind-walkway" : w.layout.up ? "walkway.kind-up" : "walkway.kind-down");
    }

    /** /lumina walkway to &lt;name&gt; [speed]: from the start to where the player stands. */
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
        List<String> words = new ArrayList<>(List.of(args).subList(2, args.length));
        double speed = DEFAULT_SPEED;
        if (words.size() >= 2) {
            try {
                speed = Math.max(0.1, Math.min(10, Double.parseDouble(words.get(words.size() - 1).replace(',', '.'))));
                words.remove(words.size() - 1);
            } catch (NumberFormatException ignored) {
                // no speed given: the last word is part of the name
            }
        }
        if (words.isEmpty()) {
            plugin.msg().send(sender, "walkway.usage");
            return;
        }
        String name = String.join(" ", words);
        Location b = p.getLocation();
        World world = b.getWorld();
        if (world == null || a.getWorld() != world) {
            plugin.msg().send(sender, "walkway.no-from");
            return;
        }
        if (ways.containsKey(name.toLowerCase(Locale.ROOT))) {
            plugin.msg().send(sender, "walkway.exists", "name", name);
            return;
        }
        EscalatorLayout layout = EscalatorLayout.plan((x, y, z) -> !world.getBlockAt(x, y, z).isPassable(),
                a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ());
        if (layout == null) {
            int[] at = EscalatorLayout.problemAt;
            if (at != null) {
                plugin.msg().send(sender, "walkway.no-layout-" + EscalatorLayout.problem + "-at", "x", at[0], "y", at[1], "z", at[2]);
            } else {
                plugin.msg().send(sender, "walkway.no-layout-" + EscalatorLayout.problem);
            }
            return;
        }
        List<String> before = placeBlocks(world, layout);
        Way w = new Way(name, world.getName(), layout, speed, before);
        makeModels(w);
        ways.put(name.toLowerCase(Locale.ROOT), w);
        starts.remove(p.getUniqueId());
        save();
        views();
        plugin.msg().send(sender, "walkway.added", "name", name, "kind", kind(w), "length", layout.length(), "rise", layout.rise(),
                "speed", fmt(speed));
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** For tab completion. */
    public List<String> names() {
        List<String> out = new ArrayList<>();
        for (Way w : ways.values()) {
            out.add(w.name);
        }
        return out;
    }
}
