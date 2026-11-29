package nl.jamie1408g.lumina.signage;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Rotation;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.GlowItemFrame;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapPalette;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lumina signs without a resource pack: each sign is a picture cut into 128x128 pieces, drawn on maps
 * in invisible glow item frames on a wall. The pictures come with the plugin (signs/ in the jar) or
 * from plugins/Lumina/signs/. Placed signs are kept in signs.yml and drawn again after a restart.
 */
public final class SignageManager implements Listener {

    public static final String TAG = "lumina_sign";
    private static final int TILE = 128;

    private final LuminaPlugin plugin;
    private final File file;
    private final File folder;
    private final NamespacedKey key;

    private final Map<String, String> builtIn = new LinkedHashMap<>();
    private final Map<String, Art> art = new ConcurrentHashMap<>();
    private final Map<Integer, Byte> colours = new ConcurrentHashMap<>();
    private final List<Placed> placed = new ArrayList<>();
    private final Deque<Integer> freeMaps = new ArrayDeque<>();
    private int nextId = 1;

    /** A sign picture as map colours, row by row. */
    private record Art(int width, int height, byte[] pixels) {
        int cols() {
            return (width + TILE - 1) / TILE;
        }

        int rows() {
            return (height + TILE - 1) / TILE;
        }
    }

    /** One block of a placed sign: its map, which piece of the picture, where the frame hangs. */
    public record Tile(int map, int col, int row, int x, int y, int z, UUID frame) {
    }

    public record Placed(int id, String sign, String world, BlockFace facing, List<Tile> tiles) {
    }

    /** A message key with its placeholders. */
    public record Result(String key, Object... args) {
    }

    public SignageManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "signs.yml");
        this.folder = new File(plugin.getDataFolder(), "signs");
        this.key = new NamespacedKey(plugin, "sign");
    }

    // ------------------------------------------------------------ loading

    public void load() {
        if (!folder.exists() && folder.mkdirs()) {
            writeReadme();
        }
        builtIn.clear();
        InputStream index = plugin.getResource("signs/signs.txt");
        if (index != null) {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(index, StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    int eq = line.indexOf('=');
                    if (line.isBlank() || line.startsWith("#") || eq < 0) {
                        continue;
                    }
                    builtIn.put(line.substring(0, eq).trim().toLowerCase(Locale.ROOT), line.substring(eq + 1).trim());
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Could not read the list of signs: " + e.getMessage());
            }
        }
        art.clear();

        placed.clear();
        freeMaps.clear();
        nextId = 1;
        if (file.exists()) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
            nextId = Math.max(1, yml.getInt("next-id", 1));
            freeMaps.addAll(yml.getIntegerList("free-maps"));
            ConfigurationSection section = yml.getConfigurationSection("placed");
            if (section != null) {
                for (String id : section.getKeys(false)) {
                    ConfigurationSection s = section.getConfigurationSection(id);
                    if (s == null) {
                        continue;
                    }
                    try {
                        List<Tile> tiles = new ArrayList<>();
                        for (String t : s.getStringList("tiles")) {
                            String[] p = t.trim().split(" ");
                            tiles.add(new Tile(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                                    Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]), UUID.fromString(p[6])));
                        }
                        placed.add(new Placed(Integer.parseInt(id), s.getString("sign", ""), s.getString("world", "world"),
                                BlockFace.valueOf(s.getString("facing", "SOUTH").toUpperCase(Locale.ROOT)), tiles));
                        nextId = Math.max(nextId, Integer.parseInt(id) + 1);
                    } catch (RuntimeException e) {
                        plugin.getLogger().warning("Skipping a damaged sign in signs.yml (" + id + ")");
                    }
                }
            }
        }

        int missing = 0;
        for (Placed p : placed) {
            for (Tile t : p.tiles()) {
                if (!attach(p.sign(), t)) {
                    missing++;
                }
            }
        }
        if (missing > 0) {
            plugin.getLogger().warning(missing + " sign pieces have no map any more (map files deleted?). "
                    + "Remove those signs with /lumina sign remove and place them again.");
        }
        // Turn the pictures into map colours now, off the main thread, so drawing them later costs nothing.
        List<String> names = new ArrayList<>(designs().keySet());
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> names.forEach(this::art));
        plugin.getLogger().info("Signs: " + names.size() + " designs, " + placed.size() + " placed.");
    }

    private void writeReadme() {
        try {
            Files.writeString(new File(folder, "README.txt").toPath(), String.join(System.lineSeparator(),
                    "Lumina signs",
                    "",
                    "Put your own sign pictures here as PNG files. The file name is the sign's name:",
                    "  my-sign.png  ->  /lumina sign place my-sign",
                    "",
                    "Width and height should be multiples of 128 pixels; every 128x128 piece is one block.",
                    "A file with the same name as a built-in sign (see /lumina sign list) replaces it.",
                    "After adding or changing a picture: /lumina reload. Placed signs show the new picture.",
                    ""), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // just the readme
        }
    }

    /** All signs that can be placed: name -> what it is. Built-in ones first, then your own pictures. */
    public Map<String, String> designs() {
        Map<String, String> all = new LinkedHashMap<>(builtIn);
        File[] files = folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".png"));
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                String name = f.getName().substring(0, f.getName().length() - 4).toLowerCase(Locale.ROOT);
                all.putIfAbsent(name, "your own picture");
            }
        }
        return all;
    }

    public List<Placed> placed() {
        return Collections.unmodifiableList(placed);
    }

    /** Size of a sign in blocks, or null if there's no such picture. */
    public int[] size(String sign) {
        Art a = art(sign);
        return a == null ? null : new int[]{a.cols(), a.rows()};
    }

    private Art art(String sign) {
        Art cached = art.get(sign);
        if (cached != null) {
            return cached;
        }
        BufferedImage image = null;
        try {
            File own = new File(folder, sign + ".png");
            if (own.isFile()) {
                image = ImageIO.read(own);
            } else {
                InputStream in = plugin.getResource("signs/" + sign + ".png");
                if (in != null) {
                    try (in) {
                        image = ImageIO.read(in);
                    }
                }
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read sign picture " + sign + ".png: " + e.getMessage());
        }
        if (image == null) {
            return null;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        byte[] pixels = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = image.getRGB(x, y);
                pixels[y * w + x] = (argb >>> 24) < 128 ? 0 : colour(argb & 0xFFFFFF);
            }
        }
        Art made = new Art(w, h, pixels);
        art.put(sign, made);
        return made;
    }

    /** The map colour for an RGB colour (the built-in pictures only use exact map colours). */
    @SuppressWarnings("deprecation")
    private byte colour(int rgb) {
        Byte c = colours.get(rgb);
        if (c == null) {
            c = MapPalette.matchColor(new Color(rgb));
            colours.put(rgb, c);
        }
        return c;
    }

    // ------------------------------------------------------------ drawing

    /** Draws one piece of a sign on its map. Draws once; the map keeps showing it. */
    private final class Piece extends MapRenderer {
        private final String sign;
        private final int col;
        private final int row;
        private boolean drawn;

        Piece(String sign, int col, int row) {
            super(false);
            this.sign = sign;
            this.col = col;
            this.row = row;
        }

        @Override
        @SuppressWarnings("deprecation")
        public void render(MapView map, MapCanvas canvas, Player player) {
            if (drawn) {
                return;
            }
            drawn = true;
            Art a = art(sign);
            int ox = col * TILE;
            int oy = row * TILE;
            for (int y = 0; y < TILE; y++) {
                for (int x = 0; x < TILE; x++) {
                    int px = ox + x;
                    int py = oy + y;
                    byte c = a != null && px < a.width() && py < a.height() ? a.pixels()[py * a.width() + px] : 0;
                    canvas.setPixel(x, y, c);
                }
            }
        }
    }

    private static void clear(MapView view) {
        for (MapRenderer r : new ArrayList<>(view.getRenderers())) {
            view.removeRenderer(r);
        }
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        view.setLocked(true);
    }

    @SuppressWarnings("deprecation")
    private boolean attach(String sign, Tile t) {
        MapView view = Bukkit.getMap(t.map());
        if (view == null) {
            return false;
        }
        clear(view);
        view.addRenderer(new Piece(sign, t.col(), t.row()));
        return true;
    }

    @SuppressWarnings("deprecation")
    private MapView newMap(World world) {
        while (!freeMaps.isEmpty()) {
            MapView reused = Bukkit.getMap(freeMaps.poll());
            if (reused != null) {
                return reused;
            }
        }
        return Bukkit.createMap(world);
    }

    // ------------------------------------------------------------ placing and removing

    /**
     * Places a sign. The given wall block gets the top-left corner; the sign faces {@code facing}
     * (the side of the wall people look at) and runs to their right and down.
     */
    public Result place(String name, Block wall, BlockFace facing) {
        String sign = name.toLowerCase(Locale.ROOT);
        if (!designs().containsKey(sign)) {
            return new Result("signage.unknown", "sign", name);
        }
        if (!isWall(facing)) {
            return new Result("signage.look-at-wall");
        }
        Art a = art(sign);
        if (a == null) {
            return new Result("signage.bad-image", "sign", sign);
        }
        int cols = a.cols();
        int rows = a.rows();
        BlockFace right = clockwise(facing.getOppositeFace());
        World world = wall.getWorld();
        List<Block> spots = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                Block back = wall.getRelative(right, col).getRelative(BlockFace.DOWN, row);
                Block spot = back.getRelative(facing);
                if (!back.getType().isSolid()) {
                    return new Result("signage.no-wall", "x", back.getX(), "y", back.getY(), "z", back.getZ(),
                            "width", cols, "height", rows);
                }
                if (spot.getType().isSolid() || hangingAt(spot, facing)) {
                    String what = spot.getType().isSolid()
                            ? spot.getType().getKey().getKey().replace('_', ' ')
                            : "a frame, painting or another sign";
                    return new Result("signage.blocked", "x", spot.getX(), "y", spot.getY(), "z", spot.getZ(),
                            "what", what, "width", cols, "height", rows);
                }
                spots.add(spot);
            }
        }

        int id = nextId++;
        List<Tile> tiles = new ArrayList<>();
        int i = 0;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                Block spot = spots.get(i++);
                MapView view = newMap(world);
                clear(view);
                view.addRenderer(new Piece(sign, col, row));
                ItemStack item = new ItemStack(Material.FILLED_MAP);
                MapMeta meta = (MapMeta) item.getItemMeta();
                if (meta != null) {
                    meta.setMapView(view);
                    item.setItemMeta(meta);
                }
                GlowItemFrame frame = world.spawn(spot.getLocation(), GlowItemFrame.class, f -> {
                    f.setFacingDirection(facing, true);
                    f.setItem(item, false);
                    f.setRotation(Rotation.NONE);
                    f.setVisible(false);
                    f.setFixed(true);
                    f.setInvulnerable(true);
                    f.setPersistent(true);
                    f.setSilent(true);
                    f.addScoreboardTag(TAG);
                    f.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, id);
                });
                tiles.add(new Tile(view.getId(), col, row, spot.getX(), spot.getY(), spot.getZ(), frame.getUniqueId()));
            }
        }
        placed.add(new Placed(id, sign, world.getName(), facing, tiles));
        save();
        return new Result("signage.placed", "sign", sign, "width", cols, "height", rows);
    }

    /** Takes a placed sign down; its maps are used again for the next sign. */
    public void remove(Placed p) {
        World world = Bukkit.getWorld(p.world());
        for (Tile t : p.tiles()) {
            Entity frame = Bukkit.getEntity(t.frame());
            if (frame == null && world != null) {
                for (Entity e : world.getNearbyEntities(new BoundingBox(t.x(), t.y(), t.z(), t.x() + 1, t.y() + 1, t.z() + 1))) {
                    Integer id = idOf(e);
                    if (id != null && id == p.id()) {
                        frame = e;
                        break;
                    }
                }
            }
            if (frame != null) {
                frame.remove();
            }
            @SuppressWarnings("deprecation")
            MapView view = Bukkit.getMap(t.map());
            if (view != null) {
                clear(view);
                freeMaps.add(t.map());
            }
        }
        placed.remove(p);
        save();
    }

    /** The sign a player is looking at (the wall behind it, up to 8 blocks away). */
    public Placed lookedAt(Player player) {
        RayTraceResult hit = player.rayTraceBlocks(8);
        if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null) {
            return null;
        }
        Block spot = hit.getHitBlock().getRelative(hit.getHitBlockFace());
        for (Placed p : placed) {
            if (p.facing() == hit.getHitBlockFace() && p.world().equals(spot.getWorld().getName()) && has(p, spot.getX(), spot.getY(), spot.getZ())) {
                return p;
            }
        }
        return null;
    }

    /** The sign with a piece at (or on the wall block at) these coordinates. */
    public Placed at(World world, int x, int y, int z) {
        for (Placed p : placed) {
            if (!p.world().equals(world.getName())) {
                continue;
            }
            if (has(p, x, y, z)) {
                return p;
            }
            BlockFace out = p.facing();
            if (has(p, x + out.getModX(), y + out.getModY(), z + out.getModZ())) {
                return p;
            }
        }
        return null;
    }

    private static boolean has(Placed p, int x, int y, int z) {
        for (Tile t : p.tiles()) {
            if (t.x() == x && t.y() == y && t.z() == z) {
                return true;
            }
        }
        return false;
    }

    private static boolean hangingAt(Block spot, BlockFace facing) {
        BoundingBox box = BoundingBox.of(spot);
        for (Entity e : spot.getWorld().getNearbyEntities(box, candidate -> candidate instanceof Hanging)) {
            if (e.getLocation().getBlock().equals(spot) && ((Hanging) e).getFacing() == facing) {
                return true;
            }
        }
        return false;
    }

    public static boolean isWall(BlockFace face) {
        return face == BlockFace.NORTH || face == BlockFace.EAST || face == BlockFace.SOUTH || face == BlockFace.WEST;
    }

    private static BlockFace clockwise(BlockFace face) {
        return switch (face) {
            case NORTH -> BlockFace.EAST;
            case EAST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.WEST;
            default -> BlockFace.NORTH;
        };
    }

    private Integer idOf(Entity e) {
        if (!(e instanceof GlowItemFrame)) {
            return null;
        }
        return e.getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
    }

    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("next-id", nextId);
        yml.set("free-maps", new ArrayList<>(freeMaps));
        for (Placed p : placed) {
            String k = "placed." + p.id() + ".";
            yml.set(k + "sign", p.sign());
            yml.set(k + "world", p.world());
            yml.set(k + "facing", p.facing().name());
            List<String> tiles = new ArrayList<>();
            for (Tile t : p.tiles()) {
                tiles.add(t.map() + " " + t.col() + " " + t.row() + " " + t.x() + " " + t.y() + " " + t.z() + " " + t.frame());
            }
            yml.set(k + "tiles", tiles);
        }
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save signs.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ protection

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(HangingBreakEvent event) {
        if (idOf(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (idOf(event.getEntity()) == null) {
            return;
        }
        event.setCancelled(true);
        if (event instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Player player
                && player.hasPermission("lumina.admin.signs")) {
            plugin.msg().actionBar(player, "signage.protected");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (idOf(event.getRightClicked()) != null) {
            event.setCancelled(true);
        }
    }
}
