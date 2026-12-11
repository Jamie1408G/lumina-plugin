package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.Quat;
import nl.jamie1408g.lumina.rail.core.RailNetwork;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Depot;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.rail.core.Train.DoorPhase;
import nl.jamie1408g.lumina.rail.core.TrainSpec;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Platform screen doors (and half-height platform gates), part of the railway instead of separate
 * TrainCarts carts: a platform with PSDs gets a row of the Audia PSD models from the pack, one door
 * set at every train door, so they always line up. The doors open and close together with the
 * train's doors; the light strips go green when open and flash red while closing. Invisible barrier
 * blocks keep people off the track (in the glass panels always, in the doorways while shut); like the
 * models they only exist for the players nearby, so nothing is placed in the world.
 */
public final class PsdManager implements Listener {

    private final RailService rail;
    private final Map<String, Row> rows = new HashMap<>();
    private long builtVersion = -1;
    private final Map<String, Map<String, Integer>> models = new HashMap<>();
    private double slide = 0.95;
    private boolean barriers = true;
    private double viewDistance = 96;
    private double barrierDistance = 48;

    private static final class Module {
        final Vec3 pos;
        final Quat rot;
        final Vec3 forward;
        /** Where along the platform rail this door set is (blocks from its start). */
        double at;
        Fake doorLeft, doorRight, white, green, red, lightOff, lightOn;
        final List<String> doorBlocks = new ArrayList<>();
        final List<String> wallBlocks = new ArrayList<>();

        Module(Vec3 pos, Vec3 forward) {
            this.pos = pos;
            this.forward = forward;
            this.rot = Quat.euler(forward.yaw(), 0, 0);
        }
    }

    private final class Row {
        final long platform;
        final String world;
        final Fake carrier = Fake.carrier();
        final List<Fake> parts = new ArrayList<>();
        final List<Module> modules = new ArrayList<>();
        Vec3 center = Vec3.ZERO;
        String type = "psd";
        /** Players who were sent this row's barriers, and which doorways were open then. */
        final Map<UUID, String> sent = new HashMap<>();
        double length;
        /** Per train kind: which modules have one of that train's doors in front of them. */
        final Map<String, boolean[]> served = new HashMap<>();
        final Map<UUID, Long> sentAt = new HashMap<>();

        Row(long platform, String world) {
            this.platform = platform;
            this.world = world;
        }

        Fake add(String model, Vec3 at, Quat rot) {
            Integer cmd = models.getOrDefault(type, Map.of()).get(model);
            if (cmd == null) {
                return null;
            }
            Fake f = Fake.item(Fake.modelItem(Material.STRUCTURE_VOID, "", cmd), (byte) 5);
            f.setViewRange(3f);
            f.setTransform(at.sub(center), rot, new Vec3(1, 1, 1));
            parts.add(f);
            return f;
        }

        void show(Player p) {
            if (carrier.seenBy(p)) {
                return;
            }
            carrier.show(p);
            int[] ids = new int[parts.size()];
            for (int i = 0; i < ids.length; i++) {
                parts.get(i).spawnAt(center);
                parts.get(i).show(p);
                ids[i] = parts.get(i).id;
            }
            Fake.mount(p, carrier.id, ids);
        }

        void hide(Player p) {
            carrier.hide(p);
            for (Fake f : parts) {
                f.hide(p);
            }
        }

        void flush(Collection<? extends Player> online) {
            carrier.flush(online);
            for (Fake f : parts) {
                f.flush(online);
            }
        }

        void destroy(Collection<? extends Player> online) {
            carrier.destroy(online);
            for (Fake f : parts) {
                f.destroy(online);
            }
        }

        void forget(UUID p) {
            carrier.forget(p);
            for (Fake f : parts) {
                f.forget(p);
            }
        }
    }

    public PsdManager(RailService rail) {
        this.rail = rail;
    }

    public void loadSettings(YamlConfiguration c) {
        slide = c.getDouble("psd.door-slide", 0.95);
        barriers = c.getBoolean("psd.barriers", true);
        viewDistance = c.getDouble("psd.view-distance", 96);
        barrierDistance = c.getDouble("psd.barrier-distance", 48);
        models.clear();
        ConfigurationSection m = c.getConfigurationSection("psd.models");
        if (m != null) {
            for (String type : m.getKeys(false)) {
                Map<String, Integer> map = new HashMap<>();
                ConfigurationSection t = m.getConfigurationSection(type);
                if (t != null) {
                    for (String k : t.getKeys(false)) {
                        map.put(k, t.getInt(k));
                    }
                }
                models.put(type, map);
            }
        }
        builtVersion = -1;
    }

    /** Nothing is stored: the rows follow from the platforms, the barriers only exist on screens. */
    public void load() {
    }

    public void save() {
    }

    // ------------------------------------------------------------ building the rows

    /**
     * Every train kind that stops at a platform (the depots of the routes through it), longest first:
     * the gates are laid out for all of them, so a short Line 11 and a long T251 both line up.
     */
    private List<TrainSpec> specsFor(Platform p) {
        RailNetwork net = rail.network();
        Map<String, TrainSpec> found = new LinkedHashMap<>();
        for (Depot d : net.depots()) {
            for (long routeId : d.routes) {
                Route r = net.route(routeId);
                if (r != null && r.platforms.contains(p.railId)) {
                    TrainSpec spec = rail.simulator().spec(d);
                    found.putIfAbsent(spec.id, spec);
                }
            }
        }
        if (found.isEmpty()) {
            TrainSpec spec = rail.spec("");
            found.put(spec.id, spec);
        }
        List<TrainSpec> list = new ArrayList<>(found.values());
        list.sort((a, b) -> Double.compare(b.totalLength(), a.totalLength()));
        return list;
    }

    /** Where a train of this kind has its doors when it stops at a platform rail this long (it stops in the middle). */
    private static List<Double> doorsAt(TrainSpec spec, double len) {
        double head = Math.min(len, (len + spec.totalLength()) / 2);
        List<Double> doors = new ArrayList<>();
        for (int i = 0; i < spec.cars; i++) {
            double center = head - spec.carFront(i) - spec.carLength / 2;
            for (double dz : spec.doors) {
                double d = center + dz;
                if (d >= 0 && d <= len) {
                    doors.add(d);
                }
            }
        }
        return doors;
    }

    /** Which modules of a row have a door of this train kind in front of them. */
    private boolean[] served(Row row, TrainSpec spec) {
        return row.served.computeIfAbsent(spec.id, k -> {
            boolean[] out = new boolean[row.modules.size()];
            for (double d : doorsAt(spec, row.length)) {
                for (int i = 0; i < out.length; i++) {
                    if (Math.abs(row.modules.get(i).at - d) < 1.0) {
                        out[i] = true;
                    }
                }
            }
            return out;
        });
    }

    private void rebuild() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (Row r : rows.values()) {
            restore(r, online);
            r.destroy(online);
        }
        rows.clear();
        for (Platform p : rail.network().platforms()) {
            Rail railObj = rail.network().rail(p.railId);
            if (!p.psd || railObj == null) {
                continue;
            }
            for (int side = 0; side < 2; side++) {
                boolean right = side == 1;
                if (!p.side.has(right)) {
                    continue;
                }
                Row row = build(p, railObj, right);
                rows.put(p.railId + (right ? ":r" : ":l"), row);
            }
        }
        builtVersion = rail.network().version();
    }

    private Row build(Platform p, Rail r, boolean right) {
        List<TrainSpec> specs = specsFor(p);
        TrainSpec spec = specs.get(0);
        Row row = new Row(p.railId, r.world());
        row.type = models.containsKey(p.psdType) ? p.psdType : "psd";
        double len = r.length();
        row.length = len;
        // the longest train's doors, plus the doors of shorter kinds that don't line up with those
        // (where there is room for a whole gate set: they are 5 blocks wide)
        List<Double> doors = new ArrayList<>(doorsAt(spec, len));
        for (TrainSpec other : specs.subList(1, specs.size())) {
            for (double d : doorsAt(other, len)) {
                boolean lined = false, room = true;
                for (double e : doors) {
                    lined |= Math.abs(e - d) < 1.0;
                    room &= Math.abs(e - d) >= 5.0;
                }
                if (!lined && room) {
                    doors.add(d);
                }
            }
        }
        doors.sort(Double::compare);
        if (doors.isEmpty()) {
            return row;
        }
        row.center = point(r, (doors.get(0) + doors.get(doors.size() - 1)) / 2, p.psdOffset, right, spec.floorHeight);
        row.carrier.spawnAt(row.center);
        row.carrier.moveTo(row.center, 0, 0);
        for (int i = 0; i < doors.size(); i++) {
            double d = doors.get(i);
            Vec3 t = r.curve.tangentAt(d);
            Vec3 flat = new Vec3(t.x(), 0, t.z()).normalize();
            Vec3 forward = right ? flat : flat.mul(-1);
            Module m = new Module(point(r, d, p.psdOffset, right, spec.floorHeight), forward);
            m.at = d;
            row.add("module", m.pos, m.rot);
            m.doorLeft = row.add("door-left", m.pos, m.rot);
            m.doorRight = row.add("door-right", m.pos, m.rot);
            m.white = row.add("strip-white", m.pos, m.rot);
            m.green = row.add("strip-green", m.pos, m.rot);
            m.red = row.add("strip-red", m.pos, m.rot);
            m.lightOff = row.add("light-off", m.pos, m.rot);
            m.lightOn = row.add("light-on", m.pos, m.rot);
            hide(m.green);
            hide(m.red);
            hide(m.lightOn);
            boolean first = i == 0, last = i == doors.size() - 1;
            // caps on the two ends: end-pos reaches to -z of a module, end-neg to +z
            boolean lowEndIsMinusZ = right; // facing along the rail: the start of the platform is behind
            if (first) {
                row.add(lowEndIsMinusZ ? "end-pos" : "end-neg", m.pos, m.rot);
            }
            if (last) {
                row.add(lowEndIsMinusZ ? "end-neg" : "end-pos", m.pos, m.rot);
            }
            // barrier blocks along the door set, two high on the platform
            for (double z = -2.25; z <= 2.25; z += 0.5) {
                Vec3 at = m.pos.add(forward.mul(z));
                for (int dy = 0; dy < 2; dy++) {
                    String key = key(r.world(), (int) Math.floor(at.x()), (int) Math.floor(at.y() + 0.01) + dy, (int) Math.floor(at.z()));
                    List<String> list = Math.abs(z) < 1.0 ? m.doorBlocks : m.wallBlocks;
                    if (!list.contains(key) && !m.doorBlocks.contains(key)) {
                        list.add(key);
                    }
                }
            }
            m.wallBlocks.removeAll(m.doorBlocks);
            row.modules.add(m);
        }
        // the box the game checks to see whether the doors are in sight holds the whole row
        double reach = 0;
        for (Module m : row.modules) {
            reach = Math.max(reach, m.pos.distance(row.center));
        }
        row.carrier.setCulling(2 * reach + 8, 4);
        for (Fake f : row.parts) {
            f.setCulling(2 * reach + 8, 4);
        }
        return row;
    }

    private static void hide(Fake f) {
        if (f != null) {
            f.setVisible(false);
        }
    }

    private static void show(Fake f, boolean visible) {
        if (f != null) {
            f.setVisible(visible);
        }
    }

    private static Vec3 point(Rail r, double d, double offset, boolean right, double floor) {
        Vec3 p = r.curve.pointAt(d);
        Vec3 t = r.curve.tangentAt(d);
        Vec3 flat = new Vec3(t.x(), 0, t.z()).normalize();
        Vec3 left = flat.right().mul(-1);
        return p.add(left.mul(right ? -offset : offset)).add(new Vec3(0, floor, 0));
    }

    // ------------------------------------------------------------ barriers

    private static String key(String world, int x, int y, int z) {
        return world + "," + x + "," + y + "," + z;
    }

    private static Block block(String key) {
        String[] p = key.split(",");
        World w = p.length == 4 ? Bukkit.getWorld(p[0]) : null;
        if (w == null) {
            return null;
        }
        int x = Integer.parseInt(p[1]), y = Integer.parseInt(p[2]), z = Integer.parseInt(p[3]);
        if (!w.isChunkLoaded(x >> 4, z >> 4)) {
            return null;
        }
        return w.getBlockAt(x, y, z);
    }

    private static final BlockData BARRIER = Bukkit.createBlockData(Material.BARRIER);

    /**
     * Sends a player invisible barriers on these spots (only where there is air), or the real blocks
     * back. The barriers are only on their screen: their client can't walk through, the world has air.
     */
    private static void send(Player p, Collection<String> keys, boolean barrier) {
        List<BlockState> states = new ArrayList<>(keys.size());
        for (String key : keys) {
            Block b = block(key);
            if (b == null || !b.getType().isAir()) {
                continue;
            }
            BlockState st = b.getState();
            if (barrier) {
                st.setBlockData(BARRIER);
            }
            states.add(st);
        }
        if (!states.isEmpty()) {
            p.sendBlockChanges(states);
        }
    }

    /** Gives everyone who got this row's barriers the real blocks back. */
    private void restore(Row r, Collection<? extends Player> online) {
        for (Player p : online) {
            if (r.sent.remove(p.getUniqueId()) != null) {
                for (Module m : r.modules) {
                    send(p, m.wallBlocks, false);
                    send(p, m.doorBlocks, false);
                }
            }
        }
        r.sent.clear();
        r.sentAt.clear();
    }

    /** Keeps the barriers of a row up to date for the players near it. */
    private void barriers(Row row, boolean[] passable, Collection<? extends Player> online, long now) {
        StringBuilder sb = new StringBuilder(passable.length);
        for (boolean b : passable) {
            sb.append(b ? '1' : '0');
        }
        String mask = sb.toString();
        for (Player p : online) {
            UUID id = p.getUniqueId();
            boolean near = p.getWorld().getName().equals(row.world) && TrainRenderer.near(p, row.center, barrierDistance);
            if (!near) {
                row.sent.remove(id);
                row.sentAt.remove(id);
                continue;
            }
            String was = row.sent.get(id);
            long at = row.sentAt.getOrDefault(id, 0L);
            boolean refresh = was == null || now - at > 5000; // after a chunk resend the client forgets them
            if (refresh) {
                for (int i = 0; i < row.modules.size(); i++) {
                    Module m = row.modules.get(i);
                    send(p, m.wallBlocks, true);
                    send(p, m.doorBlocks, !passable[i]);
                }
                row.sentAt.put(id, now);
                row.sent.put(id, mask);
            } else if (!was.equals(mask)) {
                for (int i = 0; i < row.modules.size(); i++) {
                    if (was.charAt(i) != mask.charAt(i)) {
                        send(p, row.modules.get(i).doorBlocks, !passable[i]);
                    }
                }
                row.sent.put(id, mask);
            }
        }
    }

    // ------------------------------------------------------------ every tick

    public void update(int interp) {
        if (builtVersion != rail.network().version()) {
            rebuild();
        }
        if (rows.isEmpty()) {
            return;
        }
        Map<Long, Train> stopped = new HashMap<>();
        Map<Long, Train> arriving = new HashMap<>();
        for (Train t : rail.simulator().trains()) {
            var stop = t.stop();
            if (stop == null || stop.platform == null) {
                continue;
            }
            if (t.state() == Train.State.STOPPED) {
                stopped.put(stop.platform.railId, t);
            } else if (t.arriving()) {
                arriving.put(stop.platform.railId, t);
            }
        }
        long now = System.currentTimeMillis();
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (Row row : rows.values()) {
            Train t = stopped.get(row.platform);
            double doors = t == null ? 0 : t.doors();
            DoorPhase phase = t == null ? DoorPhase.CLOSED : t.doorPhase();
            boolean open = phase == DoorPhase.OPENING || phase == DoorPhase.OPEN;
            boolean flashRed = phase == DoorPhase.WARNING ? (now / 500) % 2 == 0 : phase == DoorPhase.CLOSING && (now / 125) % 2 == 0;
            Train coming = arriving.get(row.platform);
            boolean flashGreen = t == null && coming != null && (now / 400) % 2 == 0;
            // only the gates with one of this train's doors in front of them work with it (a short
            // Line 11 at a platform built for longer trains leaves the others shut)
            Train which = t != null ? t : coming;
            boolean[] used = which == null ? null : served(row, which.spec);
            boolean[] passable = new boolean[row.modules.size()];
            for (int i = 0; i < row.modules.size(); i++) {
                Module m = row.modules.get(i);
                boolean mine = used == null || used[i];
                passable[i] = mine && doors > 0.3;
                double s = mine ? slide * doors : 0;
                if (m.doorLeft != null) {
                    m.doorLeft.setTransformTicks(interp);
                    m.doorLeft.setTransform(m.pos.sub(row.center).add(m.forward.mul(-s)), m.rot, new Vec3(1, 1, 1));
                }
                if (m.doorRight != null) {
                    m.doorRight.setTransformTicks(interp);
                    m.doorRight.setTransform(m.pos.sub(row.center).add(m.forward.mul(s)), m.rot, new Vec3(1, 1, 1));
                }
                boolean green = mine && (open || flashGreen);
                boolean red = mine && !open && flashRed;
                boolean lit = mine && (open || phase == DoorPhase.WARNING || phase == DoorPhase.CLOSING);
                show(m.green, green);
                show(m.red, red);
                show(m.white, !green && !red);
                show(m.lightOn, lit);
                show(m.lightOff, !lit);
            }
            // doorways: open with the doors, shut again when they are nearly closed
            if (barriers) {
                barriers(row, passable, online, now);
            }
            for (Player p : online) {
                if (p.getWorld().getName().equals(row.world) && TrainRenderer.near(p, row.center, viewDistance)) {
                    row.show(p);
                } else {
                    row.hide(p);
                }
            }
            row.flush(online);
        }
    }

    /** Takes everything (models and barriers) off everyone's screen. */
    public void clear() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (Row r : rows.values()) {
            restore(r, online);
            r.destroy(online);
        }
        rows.clear();
        builtVersion = -1;
    }

    /** How many barrier spots the PSDs have (sent to players nearby, never placed). */
    public int barrierCount() {
        int n = 0;
        for (Row r : rows.values()) {
            for (Module m : r.modules) {
                n += m.wallBlocks.size() + m.doorBlocks.size();
            }
        }
        return n;
    }

    private void forget(UUID player) {
        for (Row r : rows.values()) {
            r.forget(player);
            r.sent.remove(player);
            r.sentAt.remove(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        forget(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        forget(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        forget(e.getPlayer().getUniqueId());
    }
}
