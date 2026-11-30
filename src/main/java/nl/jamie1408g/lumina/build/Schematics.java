package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Candle;
import org.bukkit.block.data.type.SeaPickle;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Snow;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.data.type.TurtleEgg;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The Litematica schematics on the server: the .litematic files in plugins/Lumina/schematics (put
 * there by hand, or downloaded from a link), read and turned into blocks, and for each block the item
 * a survival player pays with.
 */
final class Schematics {

    /** A schematic ready to build: its blocks bottom-up, the block, the item it costs and how many. */
    record Loaded(String file, Litematic lit, BlockData[] data, Material[] items, int[] cost, int[] order, long modified) {
    }

    static final long MAX_FILE = 16L * 1024 * 1024;
    private final LuminaPlugin plugin;
    private final Map<String, Loaded> cache = new HashMap<>();
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10)).build();
    int maxBlocks = 500_000;

    Schematics(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    File folder() {
        File f = new File(plugin.getDataFolder(), "schematics");
        f.mkdirs();
        return f;
    }

    List<String> names() {
        File[] files = folder().listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".litematic"));
        List<String> out = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                out.add(f.getName().substring(0, f.getName().length() - ".litematic".length()));
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** The file for a name (any case, with or without .litematic), or null. */
    File file(String name) {
        String n = name.toLowerCase(Locale.ROOT).endsWith(".litematic") ? name.substring(0, name.length() - 10) : name;
        for (String have : names()) {
            if (have.equalsIgnoreCase(n)) {
                return new File(folder(), have + ".litematic");
            }
        }
        return null;
    }

    /** Reads a schematic (kept in memory until the file changes). Throws with a reason when it can't. */
    Loaded load(String name) throws IOException {
        File f = file(name);
        if (f == null) {
            throw new IOException("no schematic called " + name);
        }
        Loaded l = cache.get(f.getName());
        if (l != null && l.modified() == f.lastModified()) {
            return l;
        }
        if (f.length() > MAX_FILE) {
            throw new IOException("the file is bigger than 16 MB");
        }
        Litematic lit;
        try (InputStream in = new FileInputStream(f)) {
            lit = Litematic.read(in, maxBlocks);
        }
        int n = lit.palette.size();
        BlockData[] data = new BlockData[n];
        Material[] items = new Material[n];
        int[] cost = new int[n];
        for (int i = 0; i < n; i++) {
            try {
                data[i] = Bukkit.createBlockData(lit.palette.get(i));
            } catch (IllegalArgumentException e) {
                data[i] = null; // a block this version doesn't have
                continue;
            }
            items[i] = item(data[i]);
            cost[i] = cost(data[i]);
        }
        Integer[] idx = new Integer[lit.count];
        for (int i = 0; i < lit.count; i++) {
            idx[i] = i;
        }
        Arrays.sort(idx, (a, b) -> lit.ys[a] != lit.ys[b] ? Integer.compare(lit.ys[a], lit.ys[b])
                : lit.xs[a] != lit.xs[b] ? Integer.compare(lit.xs[a], lit.xs[b]) : Integer.compare(lit.zs[a], lit.zs[b]));
        int[] order = new int[lit.count];
        for (int i = 0; i < lit.count; i++) {
            order[i] = idx[i];
        }
        l = new Loaded(f.getName().substring(0, f.getName().length() - 10), lit, data, items, cost, order, f.lastModified());
        cache.put(f.getName(), l);
        return l;
    }

    /** The item a player places this block with (wall torch: torch, wheat: seeds...), or null. */
    static Material item(BlockData d) {
        Material m = d.getMaterial();
        if (m.isItem() && !m.isAir()) {
            return m;
        }
        String n = m.name();
        String to = switch (n) {
            case "WALL_TORCH" -> "TORCH";
            case "SOUL_WALL_TORCH" -> "SOUL_TORCH";
            case "REDSTONE_WALL_TORCH" -> "REDSTONE_TORCH";
            case "COPPER_WALL_TORCH" -> "COPPER_TORCH";
            case "REDSTONE_WIRE" -> "REDSTONE";
            case "TRIPWIRE" -> "STRING";
            case "WHEAT" -> "WHEAT_SEEDS";
            case "CARROTS" -> "CARROT";
            case "POTATOES" -> "POTATO";
            case "BEETROOTS" -> "BEETROOT_SEEDS";
            case "PUMPKIN_STEM", "ATTACHED_PUMPKIN_STEM" -> "PUMPKIN_SEEDS";
            case "MELON_STEM", "ATTACHED_MELON_STEM" -> "MELON_SEEDS";
            case "COCOA" -> "COCOA_BEANS";
            case "SWEET_BERRY_BUSH" -> "SWEET_BERRIES";
            case "CAVE_VINES", "CAVE_VINES_PLANT" -> "GLOW_BERRIES";
            case "KELP_PLANT" -> "KELP";
            case "BAMBOO_SAPLING" -> "BAMBOO";
            case "TWISTING_VINES_PLANT" -> "TWISTING_VINES";
            case "WEEPING_VINES_PLANT" -> "WEEPING_VINES";
            case "BIG_DRIPLEAF_STEM" -> "BIG_DRIPLEAF";
            case "TORCHFLOWER_CROP" -> "TORCHFLOWER_SEEDS";
            case "PITCHER_CROP" -> "PITCHER_POD";
            default -> null;
        };
        if (to == null) {
            for (String[] r : new String[][]{{"_WALL_HANGING_SIGN", "_HANGING_SIGN"}, {"_WALL_SIGN", "_SIGN"},
                    {"_WALL_BANNER", "_BANNER"}, {"_WALL_HEAD", "_HEAD"}, {"_WALL_SKULL", "_SKULL"}, {"_WALL_FAN", "_FAN"}}) {
                if (n.endsWith(r[0])) {
                    to = n.substring(0, n.length() - r[0].length()) + r[1];
                    break;
                }
            }
        }
        Material t = to == null ? null : Material.matchMaterial(to);
        return t != null && t.isItem() ? t : null;
    }

    /** How many items a block takes: a double slab 2, four candles 4, the top of a door or a bed's foot 0. */
    static int cost(BlockData d) {
        if (d instanceof Slab s && s.getType() == Slab.Type.DOUBLE) {
            return 2;
        }
        if (d instanceof Bisected b && !(d instanceof Stairs) && !(d instanceof TrapDoor) && b.getHalf() == Bisected.Half.TOP) {
            return 0; // the item places both halves; it was paid for at the bottom half
        }
        if (d instanceof Bed bed && bed.getPart() == Bed.Part.FOOT) {
            return 0; // paid for at the head (that half is what drops the bed)
        }
        if (d instanceof Candle c) {
            return c.getCandles();
        }
        if (d instanceof SeaPickle p) {
            return p.getPickles();
        }
        if (d instanceof TurtleEgg e) {
            return e.getEggs();
        }
        if (d instanceof Snow s) {
            return s.getLayers();
        }
        return 1;
    }

    /**
     * Downloads a .litematic from a link (https only, at most 16 MB, not from the server's own network),
     * checks it is a real schematic and saves it. Calls {@code done} on the main thread with the saved
     * name, or with "!reason" when it didn't work.
     */
    void download(String url, String wanted, Consumer<String> done) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String result;
            File tmp = null;
            try {
                URI uri = URI.create(url.trim());
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                    throw new IOException("only https:// links");
                }
                for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                    if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()) {
                        throw new IOException("that link points to a local network");
                    }
                }
                HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30))
                        .header("User-Agent", "Lumina").GET().build();
                tmp = File.createTempFile("lumina-schematic", ".litematic", folder());
                HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
                if (res.statusCode() != 200) {
                    throw new IOException("the link answered " + res.statusCode());
                }
                try (InputStream in = res.body(); var out = Files.newOutputStream(tmp.toPath())) {
                    byte[] buf = new byte[65536];
                    long total = 0;
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        total += r;
                        if (total > MAX_FILE) {
                            throw new IOException("the file is bigger than 16 MB");
                        }
                        out.write(buf, 0, r);
                    }
                }
                Litematic lit;
                try (InputStream in = new FileInputStream(tmp)) {
                    lit = Litematic.read(in, maxBlocks);
                }
                String base = wanted != null && !wanted.isBlank() ? wanted : fileName(uri.getPath(), lit.name);
                base = base.replaceAll("(?i)\\.litematic$", "").replaceAll("[^A-Za-z0-9_-]", "_");
                if (base.isBlank()) {
                    base = "schematic";
                }
                File target = new File(folder(), base + ".litematic");
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                tmp = null;
                result = base;
            } catch (IOException | InterruptedException | IllegalArgumentException e) {
                result = "!" + e.getMessage();
            } finally {
                if (tmp != null) {
                    tmp.delete();
                }
            }
            String r = result;
            Bukkit.getScheduler().runTask(plugin, () -> done.accept(r));
        });
    }

    private static String fileName(String path, String fallback) {
        if (path != null) {
            String last = path.substring(path.lastIndexOf('/') + 1);
            if (last.toLowerCase(Locale.ROOT).endsWith(".litematic") && last.length() > 10) {
                return last;
            }
        }
        return fallback;
    }
}
