package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.build.BuildSession.Clipboard;
import nl.jamie1408g.lumina.build.Shapes.Pos;
import nl.jamie1408g.lumina.lights.LightManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.block.SignChangeEvent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * After a prebuilt is pasted: makes it work. Every marker becomes the real thing, turned and
 * flipped the way the building was pasted: sports venues (bowling lanes, pool tables, beer pong
 * tables, tennis, boxing, baseball), golf courses with their tees and cups, parkour plates, Lumina
 * lights, Lumi Mart shelves, photo booths, apartments and side bases, and signs (written as if a
 * staff member wrote them). Names get the building's short name ("civic-lane-1"); if that is taken
 * (pasted twice), "civic2-lane-1" and so on.
 */
final class PrebuiltSetup {

    private final LuminaPlugin plugin;

    PrebuiltSetup(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    private Location where(World w, Clipboard c, Pos at, Prebuilt.Marker m, double dy) {
        Pos q = PasteMath.place(m.pos(), c.turns(), c.flipX(), c.flipZ());
        float yaw = m.yaw() + 90f * c.turns();
        if (c.flipX()) {
            yaw = -yaw;
        }
        if (c.flipZ()) {
            yaw = 180f - yaw;
        }
        yaw = ((yaw % 360f) + 540f) % 360f - 180f;
        return new Location(w, at.x() + q.x() + 0.5, at.y() + q.y() + dy, at.z() + q.z() + 0.5, yaw, 0f);
    }

    private static BlockFace turn(BlockFace f, Clipboard c) {
        BlockFace t = BlockTurn.face(f, false, false, false, c.turns());
        return BlockTurn.face(t, c.flipX(), false, c.flipZ(), 0);
    }

    /** Every name the markers will use, with this prefix. */
    private static Set<String> names(Prebuilt pb, String prefix) {
        Set<String> out = new LinkedHashSet<>();
        for (Prebuilt.Marker m : pb.markers) {
            if (m.data().contains("{p}")) {
                String d = m.data().replace("{p}", prefix);
                String[] parts = d.split("\\|");
                for (String part : parts) {
                    if (part.startsWith(prefix)) {
                        out.add(part.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        return out;
    }

    private boolean taken(String name) {
        return plugin.sports().exists(name) || plugin.parkour().exists(name) || plugin.properties().get(name) != null
                || plugin.booths().exists(name);
    }

    private String prefix(Prebuilt pb) {
        String base = pb.shortName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (base.isEmpty()) {
            base = "lumina";
        }
        for (int n = 1; n < 100; n++) {
            String p = n == 1 ? base : base + n;
            boolean free = true;
            for (String name : names(pb, p)) {
                if (taken(name)) {
                    free = false;
                    break;
                }
            }
            if (free) {
                return p;
            }
        }
        return base + System.currentTimeMillis() % 1000;
    }

    void apply(Player p, World w, Clipboard c, Pos at) {
        Prebuilt pb = c.prebuilt();
        String prefix = prefix(pb);
        int venues = 0, holes = 0, plates = 0, lights = 0, shelves = 0, booths = 0, signs = 0, homes = 0;
        List<String> problems = new ArrayList<>();
        List<Prebuilt.Marker> later = new ArrayList<>(); // signs last: what they point at exists by then
        for (Prebuilt.Marker m : pb.markers) {
            String[] d = m.data().replace("{p}", prefix).split("\\|", -1);
            try {
                switch (m.kind()) {
                    case "venue" -> {
                        if (plugin.sports().createVenue(d[0], d[1], where(w, c, at, m, 0))) {
                            venues++;
                        } else {
                            problems.add(d[1]);
                        }
                    }
                    case "golf" -> {
                        if (plugin.sports().createVenue("golf", d[0], where(w, c, at, m, 0))) {
                            venues++;
                        }
                    }
                    case "tee", "cup" -> {
                        int par = d.length > 2 && !d[2].isEmpty() ? Integer.parseInt(d[2]) : 3;
                        if (plugin.sports().setHole(d[0], Integer.parseInt(d[1]), m.kind(), where(w, c, at, m, 0), par)) {
                            holes++;
                        }
                    }
                    case "parkour" -> {
                        Location l = where(w, c, at, m, 0);
                        if (plugin.parkour().setPoint(d[0], l.getBlock(), d[1])) {
                            plates++;
                        }
                    }
                    case "light" -> {
                        Location l = where(w, c, at, m, 0);
                        Block spot = l.getBlock();
                        BlockFace along = turn(BlockFace.valueOf(d[2]), c);
                        var r = plugin.lights().place(d[0], LightManager.DEFAULT_LEVEL, Integer.parseInt(d[1]),
                                spot.getRelative(BlockFace.UP), BlockFace.DOWN, along);
                        if ("lights.placed".equals(r.key())) {
                            lights++;
                        }
                    }
                    case "mart" -> {
                        if (plugin.mart().setShelf(where(w, c, at, m, 0).getBlock(), d[0])) {
                            shelves++;
                        }
                    }
                    case "booth" -> {
                        plugin.booths().add(d[0], where(w, c, at, m, 0));
                        booths++;
                    }
                    case "property" -> {
                        Location a = where(w, c, at, m, 0);
                        Pos far = new Pos(m.pos().x() + Integer.parseInt(d[2]), m.pos().y() + Integer.parseInt(d[3]),
                                m.pos().z() + Integer.parseInt(d[4]));
                        Location b = where(w, c, at, new Prebuilt.Marker(m.kind(), far, 0, ""), 0);
                        long price = nl.jamie1408g.lumina.util.Money.fromDouble(Double.parseDouble(d[1]));
                        if (plugin.properties().createAt(d[0], a, b, price, d.length > 5 && d[5].equals("base"))) {
                            homes++;
                        }
                    }
                    case "sign" -> later.add(m);
                    default -> {
                        // frame: only for lining it up
                    }
                }
            } catch (RuntimeException e) {
                problems.add(m.kind() + " " + m.data() + ": " + e.getMessage());
            }
        }
        for (Prebuilt.Marker m : later) {
            String[] lines = m.data().replace("{p}", prefix).split("\\|", -1);
            Block b = where(w, c, at, m, 0).getBlock();
            if (writeSign(p, b, lines)) {
                signs++;
            }
        }
        plugin.msg().send(p, "build.prebuilt-setup", "name", pb.name, "prefix", prefix, "venues", venues, "holes", holes,
                "plates", plates, "lights", lights, "shelves", shelves, "booths", booths, "signs", signs, "homes", homes);
        if (!problems.isEmpty()) {
            plugin.getLogger().info("Prebuilt " + pb.key + " setup skipped: " + String.join("; ", problems));
        }
    }

    /** Writes a sign as if the player wrote it (so Lumina formats it and checks it, like any [Bowling] sign). */
    private boolean writeSign(Player p, Block b, String[] raw) {
        if (!(b.getState() instanceof Sign)) {
            return false;
        }
        String[] lines = new String[4];
        for (int i = 0; i < 4; i++) {
            lines[i] = i < raw.length ? raw[i] : "";
        }
        SignChangeEvent event = new SignChangeEvent(b, p, lines, Side.FRONT);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return false;
        }
        Sign sign = (Sign) b.getState();
        for (int i = 0; i < 4; i++) {
            String line = event.getLine(i);
            sign.getSide(Side.FRONT).setLine(i, line == null ? "" : line);
        }
        sign.setWaxed(true);
        sign.update(true, false);
        return true;
    }
}
