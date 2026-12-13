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
        int venues = 0, holes = 0, plates = 0, lights = 0, shelves = 0, booths = 0, signs = 0, homes = 0, deco = 0;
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
                        Location l = where(w, c, at, m, 0);
                        boolean ok = l.getBlock().getState() instanceof org.bukkit.block.TileState
                                ? plugin.mart().setShelf(l.getBlock(), d[0])
                                : plugin.mart().addShelf(l, d[0], d.length > 1 ? Float.parseFloat(d[1]) : 2.05f);
                        if (ok) {
                            shelves++;
                        }
                    }
                    case "deco" -> {
                        spawnDeco(w, c, at, m, d);
                        deco++;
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
                "plates", plates, "lights", lights, "shelves", shelves, "booths", booths, "signs", signs, "homes", homes,
                "deco", deco);
        if (!problems.isEmpty()) {
            plugin.getLogger().info("Prebuilt " + pb.key + " setup skipped: " + String.join("; ", problems));
        }
    }

    /**
     * A Lumissentials deco model (lumina_deco:&lt;name&gt;) as an item display: data is model, scale x/y/z
     * and the offset inside the marker's block (0..1), turned and flipped with the paste.
     */
    private void spawnDeco(World w, Clipboard c, Pos at, Prebuilt.Marker m, String[] d) {
        String model = d[0];
        float sx = Float.parseFloat(d[1]), sy = Float.parseFloat(d[2]), sz = Float.parseFloat(d[3]);
        double ox = Double.parseDouble(d[4]) - 0.5, oy = Double.parseDouble(d[5]), oz = Double.parseDouble(d[6]) - 0.5;
        for (int i = 0; i < Math.floorMod(c.turns(), 4); i++) { // the same turn as the blocks: (x, z) -> (-z, x)
            double t = ox;
            ox = -oz;
            oz = t;
        }
        if (c.flipX()) {
            ox = -ox;
        }
        if (c.flipZ()) {
            oz = -oz;
        }
        Location base = where(w, c, at, m, 0); // block centre (x, z), block bottom (y), turned yaw
        Location l = new Location(w, base.getX() + ox, base.getY() + oy, base.getZ() + oz, base.getYaw(), 0f);
        boolean glow = DECO_GLOW.contains(model);
        w.spawn(l, org.bukkit.entity.ItemDisplay.class, e -> {
            org.bukkit.inventory.ItemStack it = new org.bukkit.inventory.ItemStack(org.bukkit.Material.PAPER);
            org.bukkit.inventory.meta.ItemMeta meta = it.getItemMeta();
            meta.setItemModel(new org.bukkit.NamespacedKey("lumina_deco", model));
            it.setItemMeta(meta);
            e.setItemStack(it);
            e.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE);
            e.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.AxisAngle4f(),
                    new org.joml.Vector3f(sx, sy, sz), new org.joml.AxisAngle4f()));
            e.setPersistent(true);
            e.addScoreboardTag("lumina_deco");
            if (glow) {
                e.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
            }
        });
    }

    /** Deco models that light up (screens, lamps, fridges). */
    private static final Set<String> DECO_GLOW = Set.of("tv", "floor_lamp", "pendant_orb", "score_screen", "fridge",
            "photo_camera", "photo_sign", "pool_lamp", "lighthouse", "pendant_warm", "floor_lamp_warm", "lane_masking_neon");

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
