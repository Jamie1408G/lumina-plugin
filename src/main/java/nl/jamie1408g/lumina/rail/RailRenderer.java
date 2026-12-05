package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.Quat;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Draws the railway's own rails, like the MTR mod does: short pieces of track laid along every rail,
 * turned with its curves and slopes, so there are no vanilla rails needed under the trains. Like the
 * trains they only exist on the screens of players nearby.
 */
public final class RailRenderer implements Listener {

    private static final int PIECES_PER_GROUP = 16;

    private final RailService rail;
    private final Map<Long, List<Group>> byRail = new HashMap<>();
    private long builtVersion = -1;
    private boolean draw = true;
    private double width = 1.0;
    private double pieceLength = 1.0;
    private double viewDistance = 96;
    private double lift = 0;
    /** Height of the rail heads in the track model, above its rail line (blocks). */
    private double railTop = 0;
    private String look = "minecraft:rail[shape=north_south]";
    private Material item;
    private String model = "";
    private int customModelData = -1;
    /** A longer piece for straight track (fewer things to draw), and how long it is; "" = none. */
    private String longModel = "";
    private double longLength = 0;

    /** Up to 16 pieces of track that are shown and hidden together. */
    private static final class Group {
        final String world;
        final Vec3 center;
        final double radius;
        final List<Fake> pieces = new ArrayList<>();
        final Set<UUID> viewers = new HashSet<>();

        Group(String world, Vec3 center, double radius) {
            this.world = world;
            this.center = center;
            this.radius = radius;
        }
    }

    public RailRenderer(RailService rail) {
        this.rail = rail;
    }

    /** Height of the rail heads in the track model (blocks above its rail line). */
    public double railTop() {
        return railTop;
    }

    /** How far the track is raised (negative: sunk into the ground), blocks. */
    public double lift() {
        return lift;
    }

    public void load(YamlConfiguration c) {
        draw = c.getBoolean("rails.draw.enabled", true);
        width = c.getDouble("rails.draw.width", 1.0);
        pieceLength = Math.max(0.25, c.getDouble("rails.draw.piece-length", 1.0));
        viewDistance = c.getDouble("rails.draw.view-distance", 96);
        lift = c.getDouble("rails.draw.lift", 0);
        railTop = c.getDouble("rails.draw.rail-top", 0);
        TrainRenderer.railHeads = draw ? railTop + lift : Double.NaN;
        look = c.getString("rails.draw.block", "minecraft:rail[shape=north_south]");
        String it = c.getString("rails.draw.item", "");
        item = it.isEmpty() ? null : Material.matchMaterial(it);
        model = c.getString("rails.draw.model", "");
        customModelData = c.getInt("rails.draw.cmd", -1);
        longModel = c.getString("rails.draw.straight-model", "");
        longLength = c.getDouble("rails.draw.straight-piece-length", 0);
        builtVersion = -1; // build again with the new look
    }

    private Fake piece(boolean longPiece) {
        if (item != null) {
            return Fake.item(longPiece ? Fake.modelItem(item, longModel, -1) : Fake.modelItem(item, model, customModelData), (byte) 5);
        }
        BlockData data;
        try {
            data = Bukkit.createBlockData(look);
        } catch (IllegalArgumentException e) {
            data = Bukkit.createBlockData("minecraft:rail[shape=north_south]");
        }
        return Fake.block(data);
    }

    // ------------------------------------------------------------ building

    private void rebuild() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        Set<Long> alive = new HashSet<>();
        for (Rail r : rail.network().rails()) {
            alive.add(r.id);
            if (!byRail.containsKey(r.id) && draw) {
                byRail.put(r.id, build(r));
            }
        }
        for (Long id : new ArrayList<>(byRail.keySet())) {
            if (!alive.contains(id) || !draw) {
                for (Group g : byRail.remove(id)) {
                    for (Fake f : g.pieces) {
                        f.destroy(online);
                    }
                }
            }
        }
        builtVersion = rail.network().version();
    }

    /** One piece of track on a rail: where it starts, how long it is, and whether it's a long one. */
    record Piece(double start, double length, boolean longPiece) {
    }

    /**
     * How a rail is cut into pieces: pieces of about piece-length, or on straight track as many long
     * pieces as fit with short ones at both ends; all stretched a little so they fill the rail exactly.
     */
    static List<Piece> layout(double len, boolean straight, double pieceLength, double longLength) {
        List<Piece> out = new ArrayList<>();
        int longs = straight && longLength > pieceLength ? (int) Math.floor(len / longLength) : 0;
        if (longs > 0) {
            int shorts = (int) Math.round((len - longs * longLength) / pieceLength);
            double k = len / (longs * longLength + shorts * pieceLength);
            double d = 0;
            int before = shorts / 2;
            for (int i = 0; i < shorts + longs; i++) {
                boolean isLong = i >= before && i < before + longs;
                double l = (isLong ? longLength : pieceLength) * k;
                out.add(new Piece(d, l, isLong));
                d += l;
            }
            return out;
        }
        int n = Math.max(1, (int) Math.round(len / pieceLength));
        for (int i = 0; i < n; i++) {
            out.add(new Piece(i * len / n, len / n, false));
        }
        return out;
    }

    /** A rail as pieces of track, each one turned along the track where it lies. */
    private List<Group> build(Rail r) {
        List<Group> groups = new ArrayList<>();
        boolean block = item == null;
        List<Piece> pieces = layout(r.length(), r.curve.isStraight(), pieceLength, block || longModel.isEmpty() ? 0 : longLength);
        for (int start = 0; start < pieces.size(); start += PIECES_PER_GROUP) {
            int end = Math.min(pieces.size(), start + PIECES_PER_GROUP);
            Piece first = pieces.get(start), last = pieces.get(end - 1);
            double from = first.start(), to = last.start() + last.length();
            Group g = new Group(r.world(), r.curve.pointAt((from + to) / 2), (to - from) / 2 + 1);
            for (int i = start; i < end; i++) {
                Piece p = pieces.get(i);
                double d = p.start() + p.length() / 2;
                Vec3 at = r.curve.pointAt(d);
                Vec3 dir = r.curve.tangentAt(d);
                Quat rot = Quat.euler(dir.yaw(), dir.pitch(), 0);
                Fake f = piece(p.longPiece());
                f.setViewRange(2f);
                double seg = p.length();
                // a model is made for its own length: stretched a little to fit this rail exactly
                Vec3 scale = new Vec3(width, 1, block ? seg * 1.02 : seg / (p.longPiece() ? longLength : pieceLength));
                Vec3 offset = block ? rot.rotate(new Vec3(-width / 2, lift, -seg * 1.02 / 2)) : new Vec3(0, lift, 0);
                f.spawnAt(at);
                f.setTransform(offset, rot, scale);
                g.pieces.add(f);
            }
            groups.add(g);
        }
        return groups;
    }

    // ------------------------------------------------------------ showing

    /** Every few ticks: shows the track near each player and hides the rest. */
    public void update() {
        if (builtVersion != rail.network().version()) {
            rebuild();
        }
        if (byRail.isEmpty()) {
            return;
        }
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (List<Group> groups : byRail.values()) {
            for (Group g : groups) {
                for (Player p : online) {
                    boolean see = p.getWorld().getName().equals(g.world) && TrainRenderer.near(p, g.center, viewDistance + g.radius);
                    if (see == g.viewers.contains(p.getUniqueId())) {
                        continue;
                    }
                    if (see) {
                        g.viewers.add(p.getUniqueId());
                    } else {
                        g.viewers.remove(p.getUniqueId());
                    }
                    for (Fake f : g.pieces) {
                        if (see) {
                            f.show(p);
                        } else {
                            f.hide(p);
                        }
                    }
                }
            }
        }
    }

    public void clear() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (List<Group> groups : byRail.values()) {
            for (Group g : groups) {
                for (Fake f : g.pieces) {
                    f.destroy(online);
                }
            }
        }
        byRail.clear();
        builtVersion = -1;
    }

    private void forget(UUID player) {
        for (List<Group> groups : byRail.values()) {
            for (Group g : groups) {
                g.viewers.remove(player);
                for (Fake f : g.pieces) {
                    f.forget(player);
                }
            }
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
