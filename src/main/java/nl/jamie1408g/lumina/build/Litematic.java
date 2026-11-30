package nl.jamie1408g.lumina.build;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

/**
 * Reads a Litematica schematic (.litematic): gzipped NBT with one or more regions, each a palette
 * of block states and the blocks packed tightly into longs. Plain Java (no Bukkit), so it can be
 * tested on its own. Only blocks are read (not chest contents, sign text or entities); air and
 * structure voids are left out.
 */
public final class Litematic {

    /** Every block state, as the game writes it: minecraft:oak_stairs[facing=east,half=bottom]. */
    public final List<String> palette = new ArrayList<>();
    /** The blocks: position relative to the schematic's origin, and their state (index in palette). */
    public final int[] xs;
    public final int[] ys;
    public final int[] zs;
    public final int[] states;
    public final int count;
    public final String name;
    public int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
    public int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

    private Litematic(String name, int[] xs, int[] ys, int[] zs, int[] states, int count) {
        this.name = name;
        this.xs = xs;
        this.ys = ys;
        this.zs = zs;
        this.states = states;
        this.count = count;
    }

    /** Reads a .litematic. {@code max}: the most blocks it may hold (bigger ones are refused). */
    @SuppressWarnings("unchecked")
    public static Litematic read(InputStream raw, int max) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw)));
        int type = in.readUnsignedByte();
        if (type != 10) {
            throw new IOException("not a schematic (no NBT compound)");
        }
        in.readUTF();
        Map<String, Object> root = (Map<String, Object>) tag(in, 10, 0);
        Map<String, Object> meta = root.get("Metadata") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        String name = meta.get("Name") instanceof String s ? s : "schematic";
        Map<String, Object> regions = root.get("Regions") instanceof Map<?, ?> r ? (Map<String, Object>) r : null;
        if (regions == null) {
            throw new IOException("not a Litematica schematic (no Regions)");
        }
        Map<String, Integer> paletteIndex = new HashMap<>();
        List<String> palette = new ArrayList<>();
        int cap = 1024;
        int[] xs = new int[cap], ys = new int[cap], zs = new int[cap], st = new int[cap];
        int n = 0;
        for (Object o : regions.values()) {
            if (!(o instanceof Map<?, ?> region)) {
                continue;
            }
            Map<String, Object> pos = (Map<String, Object>) region.get("Position");
            Map<String, Object> size = (Map<String, Object>) region.get("Size");
            List<Object> pal = (List<Object>) region.get("BlockStatePalette");
            long[] data = (long[]) region.get("BlockStates");
            if (pos == null || size == null || pal == null || data == null) {
                continue;
            }
            int sx = ((Number) size.get("x")).intValue(), sy = ((Number) size.get("y")).intValue(), sz = ((Number) size.get("z")).intValue();
            int px = ((Number) pos.get("x")).intValue(), py = ((Number) pos.get("y")).intValue(), pz = ((Number) pos.get("z")).intValue();
            // A negative size means the region runs the other way from its position.
            int ox = sx < 0 ? px + sx + 1 : px, oy = sy < 0 ? py + sy + 1 : py, oz = sz < 0 ? pz + sz + 1 : pz;
            int ax = Math.abs(sx), ay = Math.abs(sy), az = Math.abs(sz);
            int[] local = new int[pal.size()];
            for (int i = 0; i < pal.size(); i++) {
                String state = state((Map<String, Object>) pal.get(i));
                if (isAir(state)) {
                    local[i] = -1;
                    continue;
                }
                Integer idx = paletteIndex.get(state);
                if (idx == null) {
                    idx = palette.size();
                    palette.add(state);
                    paletteIndex.put(state, idx);
                }
                local[i] = idx;
            }
            int bits = Math.max(2, Integer.SIZE - Integer.numberOfLeadingZeros(pal.size() - 1));
            long mask = (1L << bits) - 1L;
            long volume = (long) ax * ay * az;
            if ((volume * bits + 63) / 64 > data.length) {
                throw new IOException("the block data of region is too short");
            }
            for (int y = 0; y < ay; y++) {
                for (int z = 0; z < az; z++) {
                    for (int x = 0; x < ax; x++) {
                        long index = (long) y * ax * az + (long) z * ax + x;
                        int v = (int) get(data, index, bits, mask);
                        if (v < 0 || v >= local.length || local[v] < 0) {
                            continue;
                        }
                        if (n == cap) {
                            cap *= 2;
                            xs = java.util.Arrays.copyOf(xs, cap);
                            ys = java.util.Arrays.copyOf(ys, cap);
                            zs = java.util.Arrays.copyOf(zs, cap);
                            st = java.util.Arrays.copyOf(st, cap);
                        }
                        xs[n] = ox + x;
                        ys[n] = oy + y;
                        zs[n] = oz + z;
                        st[n] = local[v];
                        n++;
                        if (n > max) {
                            throw new IOException("more than " + max + " blocks");
                        }
                    }
                }
            }
        }
        Litematic l = new Litematic(name, xs, ys, zs, st, n);
        l.palette.addAll(palette);
        for (int i = 0; i < n; i++) {
            l.minX = Math.min(l.minX, xs[i]);
            l.minY = Math.min(l.minY, ys[i]);
            l.minZ = Math.min(l.minZ, zs[i]);
            l.maxX = Math.max(l.maxX, xs[i]);
            l.maxY = Math.max(l.maxY, ys[i]);
            l.maxZ = Math.max(l.maxZ, zs[i]);
        }
        return l;
    }

    /** Litematica packs each value right after the previous one, so a value can span two longs. */
    static long get(long[] data, long index, int bits, long mask) {
        long start = index * bits;
        int startLong = (int) (start >> 6);
        int endLong = (int) (((index + 1L) * bits - 1L) >> 6);
        int offset = (int) (start & 0x3F);
        if (startLong == endLong) {
            return data[startLong] >>> offset & mask;
        }
        return (data[startLong] >>> offset | data[endLong] << (64 - offset)) & mask;
    }

    static boolean isAir(String state) {
        return state.startsWith("minecraft:air") || state.startsWith("minecraft:cave_air")
                || state.startsWith("minecraft:void_air") || state.startsWith("minecraft:structure_void");
    }

    @SuppressWarnings("unchecked")
    private static String state(Map<String, Object> entry) {
        String name = String.valueOf(entry.get("Name"));
        Object props = entry.get("Properties");
        if (!(props instanceof Map<?, ?> p) || p.isEmpty()) {
            return name;
        }
        StringBuilder b = new StringBuilder(name).append('[');
        boolean first = true;
        for (Map.Entry<String, Object> e : new TreeMap<>((Map<String, Object>) p).entrySet()) {
            b.append(first ? "" : ",").append(e.getKey()).append('=').append(e.getValue());
            first = false;
        }
        return b.append(']').toString();
    }

    // ---- a small NBT reader ----

    private static Object tag(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 64) {
            throw new IOException("NBT nested too deep");
        }
        switch (type) {
            case 1:
                return in.readByte();
            case 2:
                return in.readShort();
            case 3:
                return in.readInt();
            case 4:
                return in.readLong();
            case 5:
                return in.readFloat();
            case 6:
                return in.readDouble();
            case 7: {
                byte[] a = new byte[length(in)];
                in.readFully(a);
                return a;
            }
            case 8:
                return in.readUTF();
            case 9: {
                int t = in.readUnsignedByte();
                int len = length(in);
                List<Object> list = new ArrayList<>(Math.min(len, 4096));
                for (int i = 0; i < len; i++) {
                    list.add(tag(in, t, depth + 1));
                }
                return list;
            }
            case 10: {
                Map<String, Object> map = new LinkedHashMap<>();
                while (true) {
                    int t = in.readUnsignedByte();
                    if (t == 0) {
                        return map;
                    }
                    String key = in.readUTF();
                    map.put(key, tag(in, t, depth + 1));
                }
            }
            case 11: {
                int[] a = new int[length(in)];
                for (int i = 0; i < a.length; i++) {
                    a[i] = in.readInt();
                }
                return a;
            }
            case 12: {
                long[] a = new long[length(in)];
                for (int i = 0; i < a.length; i++) {
                    a[i] = in.readLong();
                }
                return a;
            }
            default:
                throw new IOException("unknown NBT tag " + type);
        }
    }

    private static int length(DataInputStream in) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > 64_000_000) {
            throw new IOException("bad NBT length " + len);
        }
        return len;
    }
}
