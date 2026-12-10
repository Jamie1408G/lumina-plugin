package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.build.Shapes.Pos;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

/**
 * A ready-made Lumina building that ships inside the plugin (resources/prebuilt/*.lpb): its blocks
 * (air = clear that spot), and setup markers so pasting it also makes it work (sports venues,
 * golf holes, parkour plates, Lumina lights, Lumi Mart shelves, photo booths, signs, apartments).
 *
 * <p>File format (gzip): "LPB1", UTF key, name, description, icon item, short name, int size x/y/z,
 * int palette size + UTF block states, int block count + (short x, y, z, unsigned short palette
 * index) each, int marker count + (UTF kind, int x, y, z, float yaw, UTF data) each.
 */
public final class Prebuilt {

    /** A setup spot: what (venue, tee, cup, light...), where (relative), which way, and its data. */
    public record Marker(String kind, Pos pos, float yaw, String data) {
    }

    public final String key;
    public final String name;
    public final String description;
    public final Material icon;
    public final String shortName;
    public final int sizeX, sizeY, sizeZ;
    public final Map<Pos, BlockData> blocks;
    public final List<Marker> markers;
    public final int solid;

    private Prebuilt(String key, String name, String description, Material icon, String shortName, int sx, int sy, int sz,
                     Map<Pos, BlockData> blocks, List<Marker> markers) {
        this.key = key;
        this.name = name;
        this.description = description;
        this.icon = icon;
        this.shortName = shortName;
        this.sizeX = sx;
        this.sizeY = sy;
        this.sizeZ = sz;
        this.blocks = blocks;
        this.markers = markers;
        int n = 0;
        for (BlockData d : blocks.values()) {
            if (!d.getMaterial().isAir()) {
                n++;
            }
        }
        this.solid = n;
    }

    private static final Map<String, Prebuilt> CACHE = new LinkedHashMap<>();
    private static List<String> index;

    /** The keys of every prebuilt in the jar, in menu order. */
    public static synchronized List<String> keys() {
        if (index == null) {
            List<String> keys = new ArrayList<>();
            InputStream in = Prebuilt.class.getResourceAsStream("/prebuilt/index.txt");
            if (in != null) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        line = line.trim();
                        if (!line.isEmpty()) {
                            keys.add(line);
                        }
                    }
                } catch (IOException ignored) {
                    // no list: no prebuilts
                }
            }
            index = Collections.unmodifiableList(keys);
        }
        return index;
    }

    /** Loads (once) the prebuilt with this key, or null. */
    public static synchronized Prebuilt get(String key, Logger log) {
        String k = key.toLowerCase(Locale.ROOT);
        if (CACHE.containsKey(k)) {
            return CACHE.get(k);
        }
        if (!keys().contains(k)) {
            return null;
        }
        Prebuilt p = null;
        try (InputStream raw = Prebuilt.class.getResourceAsStream("/prebuilt/" + k + ".lpb")) {
            if (raw != null) {
                p = read(new DataInputStream(new GZIPInputStream(raw)), log);
            }
        } catch (IOException | RuntimeException e) {
            log.warning("Prebuilt " + k + " couldn't be read: " + e);
        }
        CACHE.put(k, p);
        return p;
    }

    private static Prebuilt read(DataInputStream in, Logger log) throws IOException {
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!"LPB1".equals(new String(magic, StandardCharsets.US_ASCII))) {
            throw new IOException("not a Lumina prebuilt");
        }
        String key = in.readUTF();
        String name = in.readUTF();
        String desc = in.readUTF();
        Material icon = Material.matchMaterial(in.readUTF());
        String shortName = in.readUTF();
        int sx = in.readInt(), sy = in.readInt(), sz = in.readInt();
        int pn = in.readInt();
        BlockData[] palette = new BlockData[pn];
        for (int i = 0; i < pn; i++) {
            String state = in.readUTF();
            try {
                palette[i] = Bukkit.createBlockData(state);
            } catch (IllegalArgumentException e) {
                log.warning("Prebuilt " + key + ": unknown block " + state + " (left out)");
            }
        }
        int n = in.readInt();
        Map<Pos, BlockData> blocks = new LinkedHashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            int x = in.readShort(), y = in.readShort(), z = in.readShort();
            int pi = in.readUnsignedShort();
            BlockData d = pi < palette.length ? palette[pi] : null;
            if (d != null) {
                blocks.put(new Pos(x, y, z), d);
            }
        }
        int mn = in.readInt();
        List<Marker> markers = new ArrayList<>(mn);
        for (int i = 0; i < mn; i++) {
            String kind = in.readUTF();
            int x = in.readInt(), y = in.readInt(), z = in.readInt();
            float yaw = in.readFloat();
            String data = in.readUTF();
            markers.add(new Marker(kind, new Pos(x, y, z), yaw, data));
        }
        return new Prebuilt(key, name, desc, icon == null || !icon.isItem() ? Material.BRICKS : icon, shortName, sx, sy, sz,
                Collections.unmodifiableMap(blocks), Collections.unmodifiableList(markers));
    }
}
