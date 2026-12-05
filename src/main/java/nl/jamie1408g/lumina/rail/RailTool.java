package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.RailNetwork;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Hit;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Node;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.RailNetwork.RailType;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Side;
import nl.jamie1408g.lumina.rail.core.Vec3;
import nl.jamie1408g.lumina.util.Msg;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The Rail Connector, like the MTR mod's: right-click two spots to lay a rail between them (it curves
 * by itself to fit the direction you faced at each spot). Sneak + right-click for its settings:
 * normal rail, platform, siding, trace existing rails, speed, remove. Rails, nodes and platforms show
 * as particles while you hold it.
 */
public final class RailTool implements Listener {

    public enum Mode { RAIL, PLATFORM, SIDING, DESTROY, TRACE, SPEED, REMOVE, INFO, PIDS }

    private final RailService rail;
    private final NamespacedKey modeKey;
    private final NamespacedKey speedKey;
    private final Map<UUID, Node> selected = new HashMap<>();
    private final Map<UUID, Mark> marked = new HashMap<>();

    /** The first end clicked for a platform, siding or destroy track: where on which rail, and the spot. */
    private record Mark(Hit hit, Vec3 spot, String world, RailType type) {
    }

    public RailTool(RailService rail) {
        this.rail = rail;
        this.modeKey = new NamespacedKey(rail.plugin(), "rail_tool");
        this.speedKey = new NamespacedKey(rail.plugin(), "rail_tool_speed");
    }

    // ------------------------------------------------------------ the item

    public ItemStack item(Mode mode, int speed) {
        ItemStack item = new ItemStack(Material.BLAZE_ROD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(rail.t("tool-name", "mode", rail.t("mode-" + mode.name().toLowerCase(Locale.ROOT)), "speed", speed));
            List<String> lore = new ArrayList<>();
            for (String l : rail.t("tool-lore").split("\n")) {
                lore.add(l);
            }
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(modeKey, PersistentDataType.STRING, mode.name());
            meta.getPersistentDataContainer().set(speedKey, PersistentDataType.INTEGER, speed);
            meta.addItemFlags(ItemFlag.values());
            meta.setEnchantmentGlintOverride(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isTool(ItemStack item) {
        ItemMeta meta = item == null ? null : item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(modeKey, PersistentDataType.STRING);
    }

    public Mode mode(ItemStack item) {
        try {
            return Mode.valueOf(item.getItemMeta().getPersistentDataContainer().get(modeKey, PersistentDataType.STRING));
        } catch (RuntimeException e) {
            return Mode.RAIL;
        }
    }

    public int speed(ItemStack item) {
        Integer s = item.getItemMeta().getPersistentDataContainer().get(speedKey, PersistentDataType.INTEGER);
        return s == null ? rail.defaultSpeed() : s;
    }

    /** Changes the held tool's mode or speed. */
    public void set(Player p, Mode mode, Integer speed) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!isTool(hand)) {
            return;
        }
        p.getInventory().setItemInMainHand(item(mode == null ? mode(hand) : mode, speed == null ? speed(hand) : speed));
        selected.remove(p.getUniqueId());
        marked.remove(p.getUniqueId());
    }

    public void give(Player p) {
        p.getInventory().addItem(item(Mode.RAIL, rail.defaultSpeed()));
        rail.plugin().msg().send(p, "rail.tool-given");
    }

    // ------------------------------------------------------------ using it

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !isTool(e.getItem())) {
            return;
        }
        Player p = e.getPlayer();
        e.setCancelled(true);
        if (!p.hasPermission("lumina.admin.rail")) {
            rail.plugin().msg().send(p, "general.no-permission");
            return;
        }
        if (e.getAction() == Action.LEFT_CLICK_AIR || e.getAction() == Action.LEFT_CLICK_BLOCK) {
            if (selected.remove(p.getUniqueId()) != null || marked.remove(p.getUniqueId()) != null) {
                bar(p, rail.t("tool-cleared"));
            }
            return;
        }
        if (p.isSneaking()) {
            rail.dashboard().openTool(p);
            return;
        }
        Block b = e.getClickedBlock();
        if (b == null) {
            return;
        }
        Mode mode = mode(e.getItem());
        int speed = speed(e.getItem());
        Vec3 spot = spot(b);
        String world = b.getWorld().getName();
        RailNetwork net = rail.network();
        switch (mode) {
            case RAIL -> connect(p, world, spot, RailType.NORMAL, speed);
            case PLATFORM, SIDING, DESTROY -> {
                RailType type = mode == Mode.PLATFORM ? RailType.PLATFORM : mode == Mode.SIDING ? RailType.SIDING : RailType.DESTROY;
                Node at = net.nodeNear(world, spot, 0.7);
                Hit hit = at == null ? net.railNear(world, spot, 1.2) : null;
                if (hit != null || marked.containsKey(p.getUniqueId())) {
                    mark(p, world, spot, type);
                } else {
                    connect(p, world, spot, type, speed);
                }
            }
            case TRACE -> {
                if (!RailTracer.isRail(b)) {
                    rail.plugin().msg().send(p, "rail.trace-not-rail");
                    return;
                }
                RailTracer.Result r = RailTracer.trace(net, b, speed, rail.config().getDouble("rails.trace-curve-length", 12));
                rail.changed();
                if (r.problem() != null) {
                    rail.plugin().msg().send(p, "rail.trace-" + r.problem());
                } else {
                    rail.plugin().msg().send(p, "rail.traced", "nodes", r.nodes(), "rails", r.rails(), "length", Math.round(r.length()));
                }
            }
            case SPEED -> {
                Hit hit = net.railNear(world, spot, 1.5);
                if (hit == null) {
                    rail.plugin().msg().send(p, "rail.no-rail-here");
                    return;
                }
                hit.rail().speed = speed;
                rail.changed();
                bar(p, rail.t("speed-set", "speed", speed));
            }
            case REMOVE -> {
                Node n = net.nodeNear(world, spot, 0.7);
                if (n != null) {
                    net.removeNode(n);
                    rail.changed();
                    bar(p, rail.t("node-removed"));
                    return;
                }
                Hit hit = net.railNear(world, spot, 1.5);
                if (hit == null) {
                    rail.plugin().msg().send(p, "rail.no-rail-here");
                    return;
                }
                net.removeRail(hit.rail());
                net.removeLooseNodes();
                rail.changed();
                bar(p, rail.t("rail-removed"));
            }
            case PIDS -> {
                // a departure board on the side of the block, for the nearest platform (one direction)
                BlockFace face = e.getBlockFace();
                if (face == BlockFace.UP || face == BlockFace.DOWN) {
                    rail.plugin().msg().send(p, "rail.pids-look-at-wall");
                    return;
                }
                Vec3 wall = new Vec3(b.getX() + 0.5 + face.getModX() * 0.52, b.getY() + 0.5, b.getZ() + 0.5 + face.getModZ() * 0.52);
                Platform plat = rail.nearestPlatform(world, wall, 12);
                if (plat == null || plat.station.isEmpty()) {
                    rail.plugin().msg().send(p, "rail.pids-which-station");
                    return;
                }
                var board = rail.pids().add(b, face, plat.station, plat, 0, 0);
                rail.plugin().msg().send(p, "rail.pids-added", "id", board.id, "station", board.station);
                rail.dashboard().openBoard(p, board);
            }
            case INFO -> {
                Hit hit = net.railNear(world, spot, 1.5);
                if (hit == null) {
                    rail.plugin().msg().send(p, "rail.no-rail-here");
                    return;
                }
                info(p, hit.rail());
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isTool(e.getPlayer().getInventory().getItemInMainHand())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        selected.remove(e.getPlayer().getUniqueId());
        marked.remove(e.getPlayer().getUniqueId());
    }

    /** The point a click means: on top of the block, or the floor of a rail block. */
    private static Vec3 spot(Block b) {
        if (RailTracer.isRail(b)) {
            return new Vec3(b.getX() + 0.5, b.getY(), b.getZ() + 0.5);
        }
        return new Vec3(b.getX() + 0.5, b.getY() + 1, b.getZ() + 0.5);
    }

    private double snap(double yaw) {
        double step = rail.nodeSnap();
        return step <= 0 ? yaw : Math.round(yaw / step) * step;
    }

    private void connect(Player p, String world, Vec3 spot, RailType type, int speed) {
        RailNetwork net = rail.network();
        Node node = net.nodeNear(world, spot, 0.7);
        if (node == null) {
            node = net.addNode(world, spot, snap(p.getLocation().getYaw()));
            rail.changed();
        }
        Node first = selected.get(p.getUniqueId());
        if (first == null || first == node || rail.network().node(first.id) == null) {
            selected.put(p.getUniqueId(), node);
            bar(p, rail.t("node-selected"));
            return;
        }
        Rail r = net.connect(first, node, type, speed);
        if (r == null) {
            bar(p, rail.t("cant-connect"));
            selected.put(p.getUniqueId(), node);
            return;
        }
        rail.changed();
        selected.put(p.getUniqueId(), node); // carry on from here
        double radius = r.curve.minimumRadius();
        bar(p, rail.t("rail-made", "length", Math.round(r.length()), "speed", speed,
                "radius", radius == Double.MAX_VALUE ? "-" : String.valueOf(Math.round(radius))));
        if (radius < rail.config().getDouble("rails.warn-radius", 20)) {
            rail.plugin().msg().send(p, "rail.tight-curve", "radius", Math.round(radius));
        }
        afterMade(p, r, type);
    }

    /**
     * Platform/siding/destroy track from a stretch of existing track: click its two ends. The ends may
     * be on different pieces of one line of track (laid in parts, or with nodes in between); those
     * pieces are joined into one rail first.
     */
    private void mark(Player p, String world, Vec3 spot, RailType type) {
        RailNetwork net = rail.network();
        Mark mark = marked.get(p.getUniqueId());
        Hit hit = net.railNear(world, spot, 1.5);
        if (hit == null) {
            rail.plugin().msg().send(p, "rail.no-rail-here");
            return;
        }
        if (mark == null || net.rail(mark.hit().rail().id) == null || !mark.world().equals(world)) {
            marked.put(p.getUniqueId(), new Mark(hit, spot, world, type));
            bar(p, rail.t("mark-first"));
            return;
        }
        marked.remove(p.getUniqueId());
        Hit first = mark.hit();
        if (first.rail() != hit.rail()) {
            RailNetwork.Stretch stretch = net.stretch(first.rail(), hit.rail(), 64);
            if (stretch == null) {
                rail.plugin().msg().send(p, "rail.mark-same-rail");
                return;
            }
            for (Rail piece : stretch.rails()) {
                if (piece.type != RailType.NORMAL) {
                    rail.plugin().msg().send(p, "rail.mark-in-between");
                    return;
                }
            }
            Rail joined = net.join(stretch, 0.2);
            if (joined == null) {
                rail.plugin().msg().send(p, "rail.mark-bends");
                return;
            }
            rail.changed();
            first = net.nearestOn(joined, mark.spot());
            hit = net.nearestOn(joined, spot);
        }
        Rail r = hit.rail();
        double lo = Math.min(first.along(), hit.along()), hi = Math.max(first.along(), hit.along());
        if (hi - lo < 2) {
            rail.plugin().msg().send(p, "rail.mark-too-short");
            return;
        }
        Node a = r.a, b = r.b;
        Node nHi = hi > r.length() - 1 ? b : net.split(r, hi);
        Rail part = nHi == b ? r : net.railBetween(a, nHi);
        Node nLo = lo < 1 ? a : net.split(part, lo);
        Rail middle = net.railBetween(nLo, nHi);
        if (middle == null) {
            rail.plugin().msg().send(p, "rail.cant-connect");
            return;
        }
        net.setType(middle, type);
        rail.changed();
        afterMade(p, middle, type);
    }

    private void afterMade(Player p, Rail r, RailType type) {
        if (type == RailType.PLATFORM) {
            Platform plat = rail.network().platform(r.id);
            plat.side = detectSide(p.getWorld(), r);
            String code = nearestStationCode(p);
            if (code != null) {
                plat.station = code;
            }
            rail.changed();
            rail.dashboard().openPlatform(p, plat);
        } else if (type == RailType.SIDING) {
            rail.dashboard().openSidingDepot(p, rail.network().siding(r.id));
        } else if (type == RailType.DESTROY) {
            rail.plugin().msg().send(p, "rail.destroy-made", "length", Math.round(r.length()));
        }
    }

    /**
     * Which side the platform is on. At five spots along the rail it looks out to both sides (1 to 4
     * blocks from the middle of the track) for the first solid block at platform height (one block
     * above the rail line), and counts it as platform when there's room to stand on it; a wall,
     * pillar or tunnel side (solid above as well) doesn't count. The side found at most spots wins.
     */
    static Side detectSide(World w, Rail r) {
        int left = 0, right = 0;
        for (int i = 1; i <= 5; i++) {
            double d = r.length() * i / 6;
            Vec3 at = r.curve.pointAt(d);
            Vec3 t = r.curve.tangentAt(d);
            Vec3 toLeft = new Vec3(t.x(), 0, t.z()).normalize().right().mul(-1);
            if (platformThatWay(w, at, toLeft)) {
                left++;
            }
            if (platformThatWay(w, at, toLeft.mul(-1))) {
                right++;
            }
        }
        boolean l = left >= 3, rt = right >= 3; // at most of the spots
        if (!l && !rt && left != right) {
            l = left > right;
            rt = right > left;
        }
        return l && !rt ? Side.LEFT : rt && !l ? Side.RIGHT : Side.BOTH;
    }

    private static boolean platformThatWay(World w, Vec3 at, Vec3 dir) {
        for (double s = 1.0; s <= 4.01; s += 0.5) {
            Vec3 p = at.add(dir.mul(s));
            if (solid(w, p.add(new Vec3(0, 0.5, 0)))) {
                return !solid(w, p.add(new Vec3(0, 1.5, 0)));
            }
        }
        return false;
    }

    private static boolean solid(World w, Vec3 p) {
        return w.getBlockAt((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z())).getType().isSolid();
    }

    /** The station code (from network.yml) whose platform spot or location is nearest (within 80 blocks). */
    private String nearestStationCode(Player p) {
        String best = null;
        double bestD = 80;
        for (var station : rail.plugin().network().network().stations()) {
            for (String line : station.lineCodes()) {
                var at = station.locationOn(line);
                String code = station.codeOn(line);
                if (at == null || code == null) {
                    continue;
                }
                double d = at.horizontalDistance(p.getWorld().getName(), p.getLocation().getX(), p.getLocation().getZ());
                if (d >= 0 && d < bestD) {
                    bestD = d;
                    best = code;
                }
            }
        }
        return best;
    }

    private void info(Player p, Rail r) {
        Platform plat = rail.network().platform(r.id);
        String what = r.type == RailType.PLATFORM ? rail.t("type-platform") + " " + rail.platformLabel(plat)
                : r.type == RailType.SIDING ? rail.t("type-siding")
                : r.type == RailType.DESTROY ? rail.t("type-destroy") : rail.t("type-normal");
        rail.plugin().msg().send(p, "rail.info", "id", r.id, "what", what, "length", Math.round(r.length() * 10) / 10.0,
                "speed", r.speed, "radius", r.curve.isStraight() ? "-" : String.valueOf(Math.round(r.curve.minimumRadius())));
    }

    /** The spot on the block the player looks at (within 64 blocks), or null. */
    private static Vec3 looking(Player p) {
        Block b = p.getTargetBlockExact(64);
        return b == null ? null : spot(b);
    }

    /**
     * While marking a platform, siding or destroy track: how long it is from the first end to the spot
     * looked at (along the track), against the length of a train.
     */
    private void measure(Player p, Mark mark) {
        RailNetwork net = rail.network();
        if (net.rail(mark.hit().rail().id) == null) {
            return;
        }
        String what = rail.t("type-" + mark.type().name().toLowerCase(Locale.ROOT));
        double train = rail.spec("").totalLength();
        Vec3 at = looking(p);
        Hit hit = at == null ? null : net.railNear(mark.world(), at, 1.5);
        RailNetwork.Stretch s = hit == null ? null : net.stretch(mark.hit().rail(), hit.rail(), 64);
        if (s == null) {
            bar(p, rail.t("mark-measure-none", "what", what, "train", Math.round(train)));
            return;
        }
        double length = Math.abs(s.position(hit.rail(), hit.along()) - s.position(mark.hit().rail(), mark.hit().along()));
        bar(p, rail.t(length + 0.01 >= train ? "mark-measure-fits" : "mark-measure-short", "what", what,
                "length", Math.round(length * 10) / 10.0, "train", Math.round(train)));
    }

    private static void bar(Player p, String text) {
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(Msg.color(text)));
    }

    // ------------------------------------------------------------ showing the rails

    /** Particles along the rails near everyone holding the tool (every few ticks). */
    public void preview() {
        for (Player p : rail.plugin().getServer().getOnlinePlayers()) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (!isTool(hand)) {
                continue;
            }
            String world = p.getWorld().getName();
            Vec3 me = new Vec3(p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ());
            double range = 48;
            for (Rail r : rail.network().rails()) {
                if (!r.world().equals(world)) {
                    continue;
                }
                double len = r.length();
                if (r.curve.pointAt(len / 2).distance(me) > range + len / 2) {
                    continue;
                }
                Color c = switch (r.type) {
                    case PLATFORM -> Color.fromRGB(80, 220, 255);
                    case SIDING -> Color.fromRGB(255, 170, 40);
                    case DESTROY -> Color.fromRGB(255, 50, 50);
                    default -> Color.WHITE;
                };
                Particle.DustOptions dust = new Particle.DustOptions(c, 0.8f);
                for (double d = 0; d <= len; d += 1.0) {
                    Vec3 pt = r.curve.pointAt(d);
                    if (pt.distance(me) <= range) {
                        p.spawnParticle(Particle.DUST, pt.x(), pt.y() + 0.15, pt.z(), 1, 0, 0, 0, 0, dust);
                    }
                }
            }
            Node sel = selected.get(p.getUniqueId());
            for (Node n : rail.network().nodes()) {
                if (!n.world.equals(world) || n.pos.distance(me) > range) {
                    continue;
                }
                Vec3 axis = Vec3.ofYaw(n.yaw);
                Particle.DustOptions dust = new Particle.DustOptions(n == sel ? Color.LIME : Color.fromRGB(255, 80, 200), 1.2f);
                for (double d = -0.8; d <= 0.81; d += 0.4) {
                    Vec3 pt = n.pos.add(axis.mul(d));
                    p.spawnParticle(Particle.DUST, pt.x(), pt.y() + 0.3, pt.z(), 1, 0, 0, 0, 0, dust);
                }
            }
            Mark mark = marked.get(p.getUniqueId());
            if (mark != null) {
                measure(p, mark);
            } else if (sel != null && rail.network().node(sel.id) != null && mode(hand) == Mode.RAIL) {
                Vec3 at = looking(p);
                if (at != null) {
                    bar(p, rail.t("rail-measure", "length", Math.round(sel.pos.sub(at).horizontalLength())));
                }
            } else if (sel == null) {
                Mode mode = mode(hand);
                bar(p, rail.t("tool-bar", "mode", rail.t("mode-" + mode.name().toLowerCase(Locale.ROOT)), "speed", speed(hand)));
            }
        }
    }
}
