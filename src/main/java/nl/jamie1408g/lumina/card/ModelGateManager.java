package nl.jamie1408g.lumina.card;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.network.Station;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Modern faregates: a 3D gate built from display entities (see {@link GateModel}), no resource
 * pack needed. While shut, two invisible barrier blocks fill the lane. The gate opens by itself when
 * someone walks up to it (steps onto the block in front of it, facing it); clicking it works too.
 * The same tap-in/tap-out rules as the sign gates apply, paid from LumiCoins. Accepted: every light
 * turns green and the flaps retract. Refused: everything turns red.
 *
 * One-way gates (in or out) are only used from their entry end: only that end has a card reader, the
 * signs at the other end show red, and tapping from the other side is refused. Nobody gets through a
 * lane the wrong way: crossing it is undone unless the gate is open for that direction (so not while
 * it's shut, not against the person it opened for), and an ender pearl or chorus fruit across a lane
 * is cancelled. Spectators and players with lumina.gate.bypass are let through.
 */
public final class ModelGateManager implements Listener {

    /** A placed gate. parts are in GateModel.PARTS order. */
    public record Gate(String world, int x, int y, int z, float yaw, String stationKey, FaregateListener.Mode mode,
                       List<UUID> parts, List<UUID> hitboxes, int model) {
        public String id() {
            return world + ":" + x + ":" + y + ":" + z;
        }

        boolean occupies(String w, int bx, int by, int bz) {
            return world.equals(w) && bx == x && bz == z && (by == y || by == y + 1);
        }
    }

    /** Every gate entity carries this tag, so staff can find strays: /kill @e[tag=lumina_gate] */
    public static final String TAG = "lumina_gate";
    private static final int FLAP_TICKS = 6;
    private static final long RED_TICKS = 30;
    /** Stands in for a part a gate doesn't have (the exit-end reader of a one-way gate). */
    static final UUID NONE = new UUID(0L, 0L);
    public static final String BYPASS = "lumina.gate.bypass";

    private final LuminaPlugin plugin;
    private final File file;
    private final List<Gate> gates = new ArrayList<>();
    private final Map<String, Long> openUntil = new HashMap<>();
    private final Map<String, Long> redUntil = new HashMap<>();
    /** Which side an open gate was opened from (-1: its -z end, +1: its +z end): the only way through. */
    private final Map<String, Integer> openSide = new HashMap<>();
    /** When each player was last told "no entry this way" (not every move). */
    private final Map<UUID, Long> toldWrongWay = new HashMap<>();

    /** Walking up: the block in front of each end of a gate, to that gate and which end (-1 or +1). */
    private record Approach(Gate gate, int side) {}
    private final Map<String, List<Approach>> approaches = new HashMap<>();
    /** The gate each player last walked up to, and when: so standing in front of it doesn't tap again. */
    private final Map<UUID, String> lastGate = new HashMap<>();
    private final Map<UUID, Long> lastGateTime = new HashMap<>();
    private boolean walkUp = true;
    private BukkitTask tidyTask;

    public ModelGateManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "gates.yml");
    }

    public List<Gate> all() {
        return Collections.unmodifiableList(gates);
    }

    // ------------------------------------------------------------ storage

    public void load() {
        gates.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yml.getConfigurationSection("gates");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            ConfigurationSection g = section.getConfigurationSection(key);
            if (g == null) {
                continue;
            }
            try {
                FaregateListener.Mode mode = FaregateListener.Mode.valueOf(g.getString("mode", "BOTH").toUpperCase(Locale.ROOT));
                gates.add(new Gate(g.getString("world", "world"), g.getInt("x"), g.getInt("y"), g.getInt("z"),
                        (float) g.getDouble("yaw"), g.getString("station", ""), mode,
                        uuids(g.getStringList("parts")), uuids(g.getStringList("hitboxes")), g.getInt("model", 1)));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Skipping a damaged faregate in gates.yml (" + key + ")");
            }
        }
        walkUp = plugin.getConfig().getBoolean("faregates.open-when-walking-up", true);
        reindex();
        if (tidyTask == null) {
            tidyTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tidyOneWayGates, 100L, 100L);
        }
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (int i = 0; i < gates.size(); i++) {
            Gate g = gates.get(i);
            String p = "gates." + i + ".";
            yml.set(p + "world", g.world());
            yml.set(p + "x", g.x());
            yml.set(p + "y", g.y());
            yml.set(p + "z", g.z());
            yml.set(p + "yaw", (double) g.yaw());
            yml.set(p + "station", g.stationKey());
            yml.set(p + "mode", g.mode().name());
            yml.set(p + "model", g.model());
            yml.set(p + "parts", strings(g.parts()));
            yml.set(p + "hitboxes", strings(g.hitboxes()));
        }
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save gates.yml: " + e.getMessage());
        }
    }

    private static List<UUID> uuids(List<String> list) {
        List<UUID> out = new ArrayList<>();
        for (String s : list) {
            out.add(UUID.fromString(s.trim()));
        }
        return out;
    }

    private static List<String> strings(List<UUID> list) {
        List<String> out = new ArrayList<>();
        for (UUID u : list) {
            out.add(u.toString());
        }
        return out;
    }

    // ------------------------------------------------------------ placing and removing

    /** Places a gate in the block the player is facing. Returns null, or a messages.yml key for what's wrong. */
    public String place(Player player, Station station, FaregateListener.Mode mode) {
        Location l = player.getLocation();
        World w = l.getWorld();
        if (w == null) {
            return "modelgate.no-world";
        }
        float yaw = GateModel.snapYaw(l.getYaw());
        int[] f = GateModel.forward(yaw);
        int x = l.getBlockX() + f[0], y = l.getBlockY(), z = l.getBlockZ() + f[1];
        if (at(w.getName(), x, y, z) != null || at(w.getName(), x, y - 1, z) != null) {
            return "modelgate.already-there";
        }
        Block low = w.getBlockAt(x, y, z);
        Block high = w.getBlockAt(x, y + 1, z);
        if (low.getType() != Material.AIR || high.getType() != Material.AIR) {
            return "modelgate.not-empty";
        }
        Gate gate = build(w, x, y, z, yaw, station.key(), mode);
        lights(gate, null);
        low.setType(Material.BARRIER, false);
        high.setType(Material.BARRIER, false);
        gates.add(gate);
        reindex();
        save();
        return null;
    }

    private Gate build(World w, int x, int y, int z, float yaw, String stationKey, FaregateListener.Mode mode) {
        Location base = new Location(w, x + 0.5, y, z + 0.5, yaw, 0f);
        boolean oneWay = mode != FaregateListener.Mode.BOTH;
        List<UUID> ids = new ArrayList<>();
        for (GateModel.Part part : GateModel.PARTS) {
            if (oneWay && GateModel.twoWayOnly(part)) {
                ids.add(NONE); // no reader at the end it isn't used from
                continue;
            }
            String material = oneWay && GateModel.exitEndSign(part) ? GateModel.NO : part.material();
            BlockDisplay d = w.spawn(base, BlockDisplay.class, e -> {
                e.setBlock(Material.valueOf(material).createBlockData());
                e.setTransformation(transform(part));
                if (part.glow()) {
                    e.setBrightness(new Display.Brightness(15, 15));
                }
                e.addScoreboardTag(TAG);
            });
            ids.add(d.getUniqueId());
        }
        List<UUID> hits = new ArrayList<>();
        for (int hi = 0; hi < GateModel.HITBOXES.size(); hi++) {
            GateModel.Hitbox h = GateModel.HITBOXES.get(hi);
            if (oneWay && hi == GateModel.EXIT_READER_HITBOX) {
                continue;
            }
            double[] off = GateModel.toWorld(h.x(), h.z(), yaw);
            Location at = new Location(w, x + 0.5 + off[0], y + h.y(), z + 0.5 + off[1]);
            Interaction hit = w.spawn(at, Interaction.class, i -> {
                i.setInteractionWidth(h.width());
                i.setInteractionHeight(h.height());
                i.setResponsive(true);
                i.addScoreboardTag(TAG);
            });
            hits.add(hit.getUniqueId());
        }
        return new Gate(w.getName(), x, y, z, yaw, stationKey, mode, ids, hits, GateModel.VERSION);
    }

    /**
     * Gates placed before one-way gates lost their exit-end reader: takes it off (and turns the signs
     * at that end red) once the gate's entities are loaded. Every few seconds; nothing else changes.
     */
    public void tidyOneWayGates() {
        boolean changed = false;
        for (int gi = 0; gi < gates.size(); gi++) {
            Gate g = gates.get(gi);
            if (g.mode() == FaregateListener.Mode.BOTH || g.model() != GateModel.VERSION) {
                continue;
            }
            List<UUID> parts = new ArrayList<>(g.parts());
            List<UUID> hits = new ArrayList<>(g.hitboxes());
            boolean tidied = false;
            for (int i = 0; i < GateModel.PARTS.size() && i < parts.size(); i++) {
                if (GateModel.twoWayOnly(GateModel.PARTS.get(i)) && !NONE.equals(parts.get(i))) {
                    Entity e = Bukkit.getEntity(parts.get(i));
                    if (e != null) {
                        e.remove();
                        parts.set(i, NONE);
                        tidied = true;
                    }
                }
            }
            if (hits.size() > GateModel.EXIT_READER_HITBOX) {
                Entity e = Bukkit.getEntity(hits.get(GateModel.EXIT_READER_HITBOX));
                if (e != null) {
                    e.remove();
                    hits.remove(GateModel.EXIT_READER_HITBOX);
                    tidied = true;
                }
            }
            if (tidied) {
                Gate fresh = new Gate(g.world(), g.x(), g.y(), g.z(), g.yaw(), g.stationKey(), g.mode(), parts, hits, g.model());
                gates.set(gi, fresh);
                if (!openUntil.containsKey(g.id()) && !redUntil.containsKey(g.id())) {
                    lights(fresh, null);
                }
                changed = true;
            }
        }
        if (changed) {
            reindex();
            save();
        }
    }

    /** Removes a gate: its entities and barrier blocks. */
    public void remove(Gate g) {
        openUntil.remove(g.id());
        openSide.remove(g.id());
        redUntil.remove(g.id());
        for (UUID u : g.parts()) {
            kill(u);
        }
        for (UUID u : g.hitboxes()) {
            kill(u);
        }
        World w = Bukkit.getWorld(g.world());
        if (w != null) {
            for (int dy = 0; dy <= 1; dy++) {
                Block b = w.getBlockAt(g.x(), g.y() + dy, g.z());
                if (b.getType() == Material.BARRIER) {
                    b.setType(Material.AIR, false);
                }
            }
        }
        gates.remove(g);
        reindex();
        save();
    }

    /**
     * Rebuilds gates with the current model (after an update). Only gates whose entities are loaded
     * can be rebuilt. Returns {rebuilt, skipped}.
     */
    public int[] rebuildAll() {
        int done = 0, skipped = 0;
        for (Gate g : new ArrayList<>(gates)) {
            World w = Bukkit.getWorld(g.world());
            if (w == null || !loaded(g)) {
                skipped++;
                continue;
            }
            openUntil.remove(g.id());
            openSide.remove(g.id());
            for (UUID u : g.parts()) {
                kill(u);
            }
            for (UUID u : g.hitboxes()) {
                kill(u);
            }
            Gate fresh = build(w, g.x(), g.y(), g.z(), g.yaw(), g.stationKey(), g.mode());
            barrier(w, fresh, true);
            lights(fresh, null);
            gates.set(gates.indexOf(g), fresh);
            reindex();
            done++;
        }
        save();
        return new int[] {done, skipped};
    }

    private static boolean loaded(Gate g) {
        for (UUID u : g.parts()) {
            if (!NONE.equals(u) && Bukkit.getEntity(u) != null) {
                return true;
            }
        }
        for (UUID u : g.hitboxes()) {
            if (Bukkit.getEntity(u) != null) {
                return true;
            }
        }
        return g.parts().isEmpty() && g.hitboxes().isEmpty();
    }

    public Gate at(String world, int x, int y, int z) {
        for (Gate g : gates) {
            if (g.occupies(world, x, y, z)) {
                return g;
            }
        }
        return null;
    }

    /** Closest gate within radius blocks, or null. */
    public Gate near(Location l, int radius) {
        if (l.getWorld() == null) {
            return null;
        }
        Gate best = null;
        double bestD = Double.MAX_VALUE;
        for (Gate g : gates) {
            if (!g.world().equals(l.getWorld().getName())) {
                continue;
            }
            double dx = g.x() + 0.5 - l.getX(), dy = g.y() - l.getY(), dz = g.z() + 0.5 - l.getZ();
            if (Math.abs(dx) > radius || Math.abs(dy) > radius || Math.abs(dz) > radius) {
                continue;
            }
            double d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = g;
            }
        }
        return best;
    }

    /** The blocks in front of both ends of every gate, for walking up to them. */
    private void reindex() {
        approaches.clear();
        for (Gate g : gates) {
            int[] f = GateModel.forward(g.yaw());
            for (int side : new int[] {-1, 1}) {
                // One-way gates (in or out) are walked through towards +z, so only from the -z end.
                if (side == 1 && g.mode() != FaregateListener.Mode.BOTH) {
                    continue;
                }
                approaches.computeIfAbsent(blockKey(g.world(), g.x() + f[0] * side, g.y(), g.z() + f[1] * side),
                        k -> new ArrayList<>()).add(new Approach(g, side));
            }
        }
    }

    private static String blockKey(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }

    private Gate byHitbox(UUID id) {
        for (Gate g : gates) {
            if (g.hitboxes().contains(id)) {
                return g;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ tapping

    @EventHandler(priority = EventPriority.LOW)
    public void onEntityClick(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Gate g = byHitbox(event.getRightClicked().getUniqueId());
        if (g == null) {
            return;
        }
        event.setCancelled(true);
        tap(event.getPlayer(), g);
    }

    /** Clicking the invisible barrier in the lane counts too. */
    @EventHandler(priority = EventPriority.LOW)
    public void onBlockClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block b = event.getClickedBlock();
        if (b == null || b.getType() != Material.BARRIER) {
            return;
        }
        Gate g = at(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        if (g == null) {
            return;
        }
        event.setCancelled(true);
        tap(event.getPlayer(), g);
    }

    /**
     * Walking up to a gate: stepping onto the block in front of one of its ends while facing it opens
     * it (or turns it red when the gate says no). Not while sneaking, flying, riding or spectating,
     * and not again for the same gate for a few seconds, so hesitating in front of it is fine.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWalkUp(PlayerMoveEvent event) {
        if (!walkUp || approaches.isEmpty()) {
            return;
        }
        Location to = event.getTo();
        if (to == null || to.getWorld() == null) {
            return;
        }
        List<Approach> near = approaches.get(blockKey(to.getWorld().getName(), to.getBlockX(), to.getBlockY(), to.getBlockZ()));
        if (near == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player.isSneaking() || player.isFlying() || player.isInsideVehicle() || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        long now = System.currentTimeMillis();
        long quiet = plugin.gates().openTicks() * 50L + 4000L;
        for (Approach a : near) {
            Gate g = a.gate();
            Long last = lastGateTime.get(player.getUniqueId());
            if (g.id().equals(lastGate.get(player.getUniqueId())) && last != null && now - last < quiet) {
                continue; // just used this gate: standing in front of it doesn't tap again
            }
            if (!facing(to, g)) {
                continue;
            }
            lastGate.put(player.getUniqueId(), g.id());
            lastGateTime.put(player.getUniqueId(), now);
            tap(player, g);
            return;
        }
    }

    /** Whether the player looks roughly towards the middle of the gate. */
    private static boolean facing(Location l, Gate g) {
        double dx = g.x() + 0.5 - l.getX(), dz = g.z() + 0.5 - l.getZ();
        double length = Math.hypot(dx, dz);
        if (length < 0.01) {
            return true;
        }
        org.bukkit.util.Vector look = l.getDirection();
        double lookLength = Math.hypot(look.getX(), look.getZ());
        if (lookLength < 0.01) {
            return false; // looking straight up or down
        }
        return (dx * look.getX() + dz * look.getZ()) / (length * lookLength) > 0.4;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastGate.remove(event.getPlayer().getUniqueId());
        lastGateTime.remove(event.getPlayer().getUniqueId());
        toldWrongWay.remove(event.getPlayer().getUniqueId());
    }

    private void tap(Player player, Gate g) {
        Station station = plugin.network().network().byKey(g.stationKey());
        if (station == null) {
            plugin.msg().send(player, "gate.out-of-service");
            plugin.gates().playDeny(player);
            refuse(g);
            return;
        }
        int side = sideOf(g, player.getLocation());
        if (g.mode() != FaregateListener.Mode.BOTH && side > 0) {
            // A one-way gate, tapped from the end it isn't used from.
            plugin.msg().actionBar(player, "gate.wrong-side-bar");
            plugin.gates().playDeny(player);
            refuse(g);
            return;
        }
        Integer from = openSide.get(g.id());
        if (from != null && from != side && openUntil.containsKey(g.id())) {
            // Open for someone coming the other way: wait (nothing is charged).
            plugin.msg().actionBar(player, "gate.busy-bar");
            plugin.gates().playDeny(player);
            return;
        }
        plugin.gates().useGate(player, station, g.mode(), new FaregateListener.GateHandle() {
            @Override
            public void open() {
                ModelGateManager.this.open(g, side);
            }

            @Override
            public void refuse() {
                ModelGateManager.this.refuse(g);
            }
        });
    }

    // ------------------------------------------------------------ animation

    /**
     * Which end of the gate a spot is at: -1 (its -z end, where one-way gates are used from) or +1.
     * In the middle of the lane: the end they're looking away from.
     */
    static int sideOf(Gate g, Location l) {
        double[] local = GateModel.toLocal(l.getX() - (g.x() + 0.5), l.getZ() - (g.z() + 0.5), g.yaw());
        if (Math.abs(local[1]) >= 0.2) {
            return local[1] < 0 ? -1 : 1;
        }
        org.bukkit.util.Vector look = l.getDirection();
        double[] lookLocal = GateModel.toLocal(look.getX(), look.getZ(), g.yaw());
        return lookLocal[1] >= 0 ? -1 : 1;
    }

    /** Retracts the flaps, clears the lane, turns the lights green; shuts once the lane is clear. */
    public void open(Gate g, int fromSide) {
        long ticks = plugin.gates().openTicks();
        openSide.put(g.id(), fromSide);
        openUntil.put(g.id(), System.currentTimeMillis() + ticks * 50L);
        redUntil.remove(g.id());
        World w = Bukkit.getWorld(g.world());
        if (w == null) {
            return;
        }
        barrier(w, g, false);
        move(g, true);
        lights(g, GateModel.OK);
        Bukkit.getScheduler().runTaskLater(plugin, () -> tryClose(g), ticks + 1L);
    }

    /** Every light red for a moment; the gate stays shut. */
    public void refuse(Gate g) {
        lights(g, GateModel.NO);
        redUntil.put(g.id(), System.currentTimeMillis() + RED_TICKS * 50L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Long until = redUntil.get(g.id());
            if (until == null || System.currentTimeMillis() + 25 < until) {
                return; // refused again since
            }
            redUntil.remove(g.id());
            if (!openUntil.containsKey(g.id())) {
                lights(g, null);
            }
        }, RED_TICKS);
    }

    private void tryClose(Gate g) {
        Long until = openUntil.get(g.id());
        if (until == null) {
            return;
        }
        if (System.currentTimeMillis() + 25 < until) {
            return; // tapped again; a later check will close it
        }
        if (someoneInside(g)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> tryClose(g), 10L);
            return;
        }
        shut(g);
    }

    private void shut(Gate g) {
        openUntil.remove(g.id());
        openSide.remove(g.id());
        World w = Bukkit.getWorld(g.world());
        if (w != null) {
            barrier(w, g, true);
        }
        move(g, false);
        lights(g, null);
    }

    /** On shutdown: shut every open gate. */
    public void shutAll() {
        for (Gate g : gates) {
            if (openUntil.containsKey(g.id())) {
                shut(g);
            }
        }
    }

    /** Anyone whose body overlaps the lane (a barrier there would trap them). */
    private static boolean someoneInside(Gate g) {
        double cx = g.x() + 0.5, cz = g.z() + 0.5;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            if (l.getWorld() == null || !l.getWorld().getName().equals(g.world())) {
                continue;
            }
            if (Math.abs(l.getX() - cx) < 0.8 && Math.abs(l.getZ() - cz) < 0.8 && l.getY() > g.y() - 1.8 && l.getY() < g.y() + 2) {
                return true;
            }
        }
        return false;
    }

    private static void barrier(World w, Gate g, boolean shut) {
        for (int dy = 0; dy <= 1; dy++) {
            Block b = w.getBlockAt(g.x(), g.y() + dy, g.z());
            if (shut && b.getType() == Material.AIR) {
                b.setType(Material.BARRIER, false);
            } else if (!shut && b.getType() == Material.BARRIER) {
                b.setType(Material.AIR, false);
            }
        }
    }

    private static void move(Gate g, boolean open) {
        if (g.model() != GateModel.VERSION) {
            return; // old gate: /lumina gate rebuild
        }
        for (int i = 0; i < GateModel.PARTS.size() && i < g.parts().size(); i++) {
            GateModel.Kind k = GateModel.PARTS.get(i).kind();
            if (k != GateModel.Kind.FLAP && k != GateModel.Kind.EDGE) {
                continue;
            }
            if (Bukkit.getEntity(g.parts().get(i)) instanceof BlockDisplay d) {
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(FLAP_TICKS);
                d.setTransformation(transform(GateModel.moved(i, open)));
            }
        }
    }

    /**
     * Sets every light to a colour, or back to its own colour (null). The exit-end signs of a one-way
     * gate always stay red: no entry from that end.
     */
    private static void lights(Gate g, String material) {
        if (g.model() != GateModel.VERSION) {
            return;
        }
        boolean oneWay = g.mode() != FaregateListener.Mode.BOTH;
        for (int i = 0; i < GateModel.PARTS.size() && i < g.parts().size(); i++) {
            GateModel.Part part = GateModel.PARTS.get(i);
            if (part.kind() != GateModel.Kind.LIGHT || NONE.equals(g.parts().get(i))) {
                continue;
            }
            String colour = oneWay && GateModel.exitEndSign(part) ? GateModel.NO
                    : material == null ? part.material() : material;
            if (Bukkit.getEntity(g.parts().get(i)) instanceof BlockDisplay d) {
                d.setBlock(Material.valueOf(colour).createBlockData());
            }
        }
    }

    // ------------------------------------------------------------ nobody through the wrong way

    /**
     * Walking (or being pushed, or lagging) through a lane: only through an open gate, and only from
     * the side it was opened from. Anything else is undone. This is on top of the barriers, which
     * stop people anyway while the gate is shut.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCross(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || gates.isEmpty() || from.getWorld() == null || !from.getWorld().equals(to.getWorld())
                || (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ())) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.SPECTATOR || player.hasPermission(BYPASS)) {
            return;
        }
        for (Gate g : gates) {
            int fromSide = crossing(g, from, to, -0.5, 1.6);
            if (fromSide == 0) {
                continue;
            }
            Integer allowed = openSide.get(g.id());
            if (allowed != null && allowed == fromSide && openUntil.containsKey(g.id())) {
                return; // through an open gate, the way it was opened: fine
            }
            event.setCancelled(true);
            tellWrongWay(player);
            return;
        }
    }

    /** No ender pearls or chorus fruit across a lane. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleportAcross(PlayerTeleportEvent event) {
        String cause = event.getCause().name();
        if (!cause.equals("ENDER_PEARL") && !cause.equals("CHORUS_FRUIT") && !cause.equals("CONSUMABLE_EFFECT")) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        Player player = event.getPlayer();
        if (to == null || gates.isEmpty() || from.getWorld() == null || !from.getWorld().equals(to.getWorld())
                || player.getGameMode() == GameMode.SPECTATOR || player.hasPermission(BYPASS)) {
            return;
        }
        for (Gate g : gates) {
            if (crossing(g, from, to, -1.0, 3.5) != 0) {
                event.setCancelled(true);
                tellWrongWay(player);
                return;
            }
        }
    }

    /**
     * Whether the straight line from -> to goes through this gate's lane (between yLow and yHigh
     * blocks above the gate's floor, for the feet): 0 if not, else the side it comes from (-1 or +1).
     */
    private static int crossing(Gate g, Location from, Location to, double yLow, double yHigh) {
        if (!g.world().equals(from.getWorld().getName())) {
            return 0;
        }
        double cx = g.x() + 0.5, cz = g.z() + 0.5;
        // Quick no: the gate isn't anywhere near the line.
        if (Math.max(from.getX(), to.getX()) < cx - 1.5 || Math.min(from.getX(), to.getX()) > cx + 1.5
                || Math.max(from.getZ(), to.getZ()) < cz - 1.5 || Math.min(from.getZ(), to.getZ()) > cz + 1.5) {
            return 0;
        }
        double[] a = GateModel.toLocal(from.getX() - cx, from.getZ() - cz, g.yaw());
        double[] b = GateModel.toLocal(to.getX() - cx, to.getZ() - cz, g.yaw());
        if ((a[1] < 0) == (b[1] < 0)) {
            return 0; // stays on one side
        }
        double t = a[1] / (a[1] - b[1]);
        double x = a[0] + t * (b[0] - a[0]);
        double y = from.getY() + t * (to.getY() - from.getY()) - g.y();
        if (Math.abs(x) >= 0.8 || y < yLow || y > yHigh) {
            return 0; // beside or above the lane
        }
        return a[1] < 0 ? -1 : 1;
    }

    private void tellWrongWay(Player player) {
        long now = System.currentTimeMillis();
        Long last = toldWrongWay.get(player.getUniqueId());
        if (last == null || now - last > 1500) {
            toldWrongWay.put(player.getUniqueId(), now);
            plugin.msg().actionBar(player, "gate.wrong-way-bar");
            plugin.gates().playDeny(player);
        }
    }

    private static Transformation transform(GateModel.Part p) {
        AxisAngle4f tilt = p.tiltDeg() == 0 ? new AxisAngle4f()
                : new AxisAngle4f((float) Math.toRadians(p.tiltDeg()), 1f, 0f, 0f);
        return new Transformation(new Vector3f(p.tx(), p.ty(), p.tz()), tilt, new Vector3f(p.sx(), p.sy(), p.sz()), new AxisAngle4f());
    }

    private static void kill(UUID id) {
        Entity e = Bukkit.getEntity(id);
        if (e != null) {
            e.remove();
        }
    }
}
