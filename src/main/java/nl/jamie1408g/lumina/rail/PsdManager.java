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
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.util.BoundingBox;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Platform screen doors (and half-height platform gates), part of the railway instead of separate
 * TrainCarts carts: a platform with PSDs gets a row of the Audia PSD models from the pack, one door
 * set at every train door, so they always line up. The doors open and close together with the
 * train's doors; the light strips go green when open and flash red while closing. Barrier blocks
 * (invisible) keep people off the track: in the glass panels always, in the doorways while shut.
 */
public final class PsdManager implements Listener {

    private final RailService rail;
    private final File file;
    private final Map<String, Row> rows = new HashMap<>();
    private long builtVersion = -1;
    private final Set<String> placed = new LinkedHashSet<>();
    private final Map<String, Map<String, Integer>> models = new HashMap<>();
    private double slide = 0.95;
    private boolean barriers = true;
    private double viewDistance = 96;

    private static final class Module {
        final Vec3 pos;
        final Quat rot;
        final Vec3 forward;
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
        boolean doorsOpen;
        long checked;
        String type = "psd";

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
        this.file = new File(rail.plugin().getDataFolder(), "railway-psd.yml");
    }

    public void loadSettings(YamlConfiguration c) {
        slide = c.getDouble("psd.door-slide", 0.95);
        barriers = c.getBoolean("psd.barriers", true);
        viewDistance = c.getDouble("psd.view-distance", 96);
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

    public void load() {
        if (!file.exists()) {
            return;
        }
        placed.addAll(YamlConfiguration.loadConfiguration(file).getStringList("barriers"));
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Barrier blocks placed by Lumina's platform screen doors (so they can be taken away again)."));
        y.set("barriers", new ArrayList<>(placed));
        try {
            y.save(file);
        } catch (IOException e) {
            rail.plugin().getLogger().warning("Could not save railway-psd.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ building the rows

    /** The train kind that stops at a platform (the depot of a route through it), for the door layout. */
    private TrainSpec specFor(Platform p) {
        RailNetwork net = rail.network();
        for (Depot d : net.depots()) {
            for (long routeId : d.routes) {
                Route r = net.route(routeId);
                if (r != null && r.platforms.contains(p.railId)) {
                    return rail.simulator().spec(d);
                }
            }
        }
        return rail.spec("");
    }

    private void rebuild() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (Row r : rows.values()) {
            r.destroy(online);
        }
        rows.clear();
        Set<String> wanted = new HashSet<>();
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
                for (Module m : row.modules) {
                    wanted.addAll(m.doorBlocks);
                    wanted.addAll(m.wallBlocks);
                }
            }
        }
        // barriers that are no longer needed go
        for (String key : new ArrayList<>(placed)) {
            if (!wanted.contains(key)) {
                Block b = block(key);
                if (b != null && b.getType() == Material.BARRIER) {
                    b.setType(Material.AIR, false);
                }
                placed.remove(key);
            }
        }
        // glass panels: always a barrier
        if (barriers) {
            for (Row r : rows.values()) {
                for (Module m : r.modules) {
                    for (String key : m.wallBlocks) {
                        putBarrier(key);
                    }
                    for (String key : m.doorBlocks) {
                        putBarrier(key);
                    }
                }
            }
        }
        builtVersion = rail.network().version();
    }

    private Row build(Platform p, Rail r, boolean right) {
        TrainSpec spec = specFor(p);
        Row row = new Row(p.railId, r.world());
        row.type = models.containsKey(p.psdType) ? p.psdType : "psd";
        double len = r.length();
        double train = spec.totalLength();
        double head = Math.min(len, (len + train) / 2);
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

    private void putBarrier(String key) {
        Block b = block(key);
        if (b == null) {
            return;
        }
        if (b.getType() == Material.AIR || b.getType() == Material.CAVE_AIR) {
            for (Entity e : b.getWorld().getNearbyEntities(BoundingBox.of(b), en -> en instanceof LivingEntity)) {
                return; // someone is standing in the doorway
            }
            b.setType(Material.BARRIER, false);
            placed.add(key);
        }
    }

    private void takeBarrier(String key) {
        if (!placed.contains(key)) {
            return;
        }
        Block b = block(key);
        if (b != null && b.getType() == Material.BARRIER) {
            b.setType(Material.AIR, false);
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
        Set<Long> arriving = new HashSet<>();
        for (Train t : rail.simulator().trains()) {
            var stop = t.stop();
            if (stop == null || stop.platform == null) {
                continue;
            }
            if (t.state() == Train.State.STOPPED) {
                stopped.put(stop.platform.railId, t);
            } else if (t.arriving()) {
                arriving.add(stop.platform.railId);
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
            boolean flashGreen = t == null && arriving.contains(row.platform) && (now / 400) % 2 == 0;
            for (Module m : row.modules) {
                double s = slide * doors;
                if (m.doorLeft != null) {
                    m.doorLeft.setTransformTicks(interp);
                    m.doorLeft.setTransform(m.pos.sub(row.center).add(m.forward.mul(-s)), m.rot, new Vec3(1, 1, 1));
                }
                if (m.doorRight != null) {
                    m.doorRight.setTransformTicks(interp);
                    m.doorRight.setTransform(m.pos.sub(row.center).add(m.forward.mul(s)), m.rot, new Vec3(1, 1, 1));
                }
                boolean green = open || flashGreen;
                boolean red = !open && flashRed;
                show(m.green, green);
                show(m.red, red);
                show(m.white, !green && !red);
                show(m.lightOn, open || phase == DoorPhase.WARNING || phase == DoorPhase.CLOSING);
                show(m.lightOff, !(open || phase == DoorPhase.WARNING || phase == DoorPhase.CLOSING));
            }
            // doorways: open with the doors, shut again when they are nearly closed
            boolean passable = doors > 0.3;
            if (barriers && passable != row.doorsOpen) {
                row.doorsOpen = passable;
                for (Module m : row.modules) {
                    for (String key : m.doorBlocks) {
                        if (passable) {
                            takeBarrier(key);
                        } else {
                            putBarrier(key);
                        }
                    }
                }
            } else if (barriers && now - row.checked > 5000) {
                // someone stood in a doorway when it shut, or the chunk wasn't loaded: try again now and then
                row.checked = now;
                for (Module m : row.modules) {
                    for (String key : m.wallBlocks) {
                        putBarrier(key);
                    }
                    if (!passable) {
                        for (String key : m.doorBlocks) {
                            putBarrier(key);
                        }
                    }
                }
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

    /** Puts all doorway barriers back (on shutdown the doors count as shut). */
    public void clear() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (Row r : rows.values()) {
            if (barriers) {
                for (Module m : r.modules) {
                    for (String key : m.doorBlocks) {
                        putBarrier(key);
                    }
                }
            }
            r.destroy(online);
        }
        rows.clear();
        builtVersion = -1;
    }

    public int barrierCount() {
        return placed.size();
    }

    /** Takes every barrier this plugin placed away (when PSDs are switched off everywhere). */
    public int removeAllBarriers() {
        int n = 0;
        for (String key : new ArrayList<>(placed)) {
            Block b = block(key);
            if (b != null && b.getType() == Material.BARRIER) {
                b.setType(Material.AIR, false);
                n++;
            }
            placed.remove(key);
        }
        save();
        return n;
    }

    private void forget(UUID player) {
        for (Row r : rows.values()) {
            r.forget(player);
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
