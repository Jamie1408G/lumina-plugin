package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.build.Shapes.Axis;
import nl.jamie1408g.lumina.build.Shapes.Fill;
import nl.jamie1408g.lumina.build.Shapes.Pos;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.EntitySnapshot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** One player's Advanced Building settings and what they are in the middle of. */
public final class BuildSession {

    /** What replacing does: only empty space, also blocks, only blocks, or only the block in the off hand. */
    public enum Replace {
        DISABLE("Air only", "Fills only air and things like grass"),
        BLOCKS_AND_AIR("Blocks and air", "Also replaces blocks that can be broken"),
        BLOCKS_ONLY("Blocks only", "Only replaces blocks that can be broken"),
        OFFHAND_ONLY("Off hand only", "Only replaces the kind of block in your off hand");

        public final String title;
        public final String description;

        Replace(String title, String description) {
            this.title = title;
            this.description = description;
        }
    }

    /** Besides building shapes: picking two corners to copy, or pasting what was copied. */
    public enum Task { BUILD, COPY, PASTE }

    // Settings (kept on the player, see BuildManager#save)
    public BuildMode mode = BuildMode.DISABLE;
    public Fill fill = Fill.FILLED;
    public boolean fromCenter = true;
    public Replace replace = Replace.DISABLE;
    public boolean randomizer = false;
    public boolean mirrorX, mirrorY, mirrorZ, mirrorEven;
    public Pos mirrorCenter;
    public boolean arrayOn;
    public int arrayX = 1, arrayY, arrayZ, arrayCount = 3;
    public boolean radialOn, radialAlternate;
    public int radialSlices = 4;
    public Pos radialCenter;
    public int reach = 32;
    public boolean preview = true;
    public boolean showPlanes = true;
    /** Texture mode: build with a mix of blocks in a pattern (see TextureMenu), up to TEXTURE_MAX blocks. */
    public boolean textureOn;
    public final List<Material> textureBlocks = new ArrayList<>();
    public final List<Integer> textureShares = new ArrayList<>();
    public TexturePattern.Kind texturePattern = TexturePattern.Kind.RANDOM;
    public static final int TEXTURE_MAX = 9;

    // Right now
    public Task task = Task.BUILD;
    public final List<Pos> points = new ArrayList<>();
    public boolean breaking;
    public Axis plane = Axis.Y;
    public BlockFace firstFace = BlockFace.UP;
    public String world;
    public long lastClick;
    public final Map<Pos, BlockData> previewed = new HashMap<>();
    public String previewWorld;
    public String previewKey = "";
    public java.util.UUID outline; // the glowing outline past the game's 64-block reach (never saved)
    public long textureSeed = new java.util.Random().nextLong(); // the random mix (a new one after every build)
    public Pos pasteAt; // pasting: the pinned paste point (null: the copy follows where you look)
    /** Dragging a pinned copy along one axis ('x', 'y' or 'z'; 0 = not dragging). */
    public char dragAxis;
    public Pos dragFrom;
    public double dragGrab;
    public long confirmUntil; // big pastes: right-click again before this to build

    public final Deque<Operation> undo = new ArrayDeque<>();
    public final Deque<Operation> redo = new ArrayDeque<>();
    public Clipboard clipboard;

    /** One block change: what it was and what it became. */
    public record Change(int x, int y, int z, BlockData before, BlockData after) {
    }

    /** A Lumina light put up by a build: where, and on which side of its block. */
    public record LightChange(int x, int y, int z, BlockFace face, String type, int id) {
    }

    /** One build: everything it changed, so it can be undone and redone. */
    public record Operation(String world, List<Change> changes, List<LightChange> lights, List<UUID> entities,
                            boolean survival) {
    }

    /**
     * What was copied: blocks relative to the first corner clicked ({@code from}), decorative entities,
     * and how pasting turns (clockwise) and then flips it. Where it was copied (world, from, min, max)
     * is kept for Mirror left / right, which puts a mirrored copy right next to it.
     */
    public record Clipboard(Map<Pos, BlockData> blocks, List<EntityCopy> entities, int turns, boolean flipX,
                            boolean flipZ, String world, Pos from, Pos min, Pos max, Prebuilt prebuilt) {

        public Clipboard with(int turns, boolean flipX, boolean flipZ) {
            return new Clipboard(blocks, entities, Math.floorMod(turns, 4), flipX, flipZ, world, from, min, max, prebuilt);
        }

        /** Mirrored once (east-west or north-south, not both). */
        public boolean mirrored() {
            return flipX ^ flipZ;
        }
    }

    /** A copied entity: where it was (relative), which way it looked, and the entity itself. */
    public record EntityCopy(double dx, double dy, double dz, float yaw, BlockFace facing, EntitySnapshot snapshot) {
    }

    public Shapes.Array array() {
        return new Shapes.Array(arrayOn, arrayX, arrayY, arrayZ, arrayCount);
    }

    public Shapes.Mirror mirror() {
        return new Shapes.Mirror(mirrorX, mirrorY, mirrorZ, mirrorCenter, mirrorEven);
    }

    public Shapes.Radial radial() {
        return new Shapes.Radial(radialOn, radialCenter, radialSlices, radialAlternate);
    }

    public void cancel() {
        points.clear();
        breaking = false;
        pasteAt = null;
        dragAxis = 0;
        if (task == Task.COPY) {
            task = Task.BUILD;
        }
    }

    // ---- saving the settings as one line (on the player, so they survive restarts) ----

    public String save() {
        return String.join(";", mode.name(), fill.name(), b(fromCenter), replace.name(), b(randomizer), b(mirrorX), b(mirrorY),
                b(mirrorZ), b(mirrorEven), pos(mirrorCenter), b(arrayOn), arrayX + "," + arrayY + "," + arrayZ + "," + arrayCount,
                b(radialOn), b(radialAlternate), String.valueOf(radialSlices), pos(radialCenter), String.valueOf(reach),
                b(preview), "1", b(showPlanes), // "1": the place of the old sneak + F switch, so older lines still load
                b(textureOn), texturePattern.name(), textureLine());
    }

    /** The texture blocks as one piece of the settings line: STONE*2,ANDESITE*1 */
    private String textureLine() {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < textureBlocks.size(); i++) {
            parts.add(textureBlocks.get(i).name() + "*" + textureShares.get(i));
        }
        return String.join(",", parts);
    }

    /** Adds a block to the texture (or one more share of it). False when the texture is full. */
    public boolean addTexture(Material m) {
        int i = textureBlocks.indexOf(m);
        if (i >= 0) {
            textureShares.set(i, Math.min(64, textureShares.get(i) + 1));
            return true;
        }
        if (textureBlocks.size() >= TEXTURE_MAX) {
            return false;
        }
        textureBlocks.add(m);
        textureShares.add(1);
        return true;
    }

    public void removeTexture(int i) {
        if (i >= 0 && i < textureBlocks.size()) {
            textureBlocks.remove(i);
            textureShares.remove(i);
        }
    }

    public void load(String line) {
        if (line == null || line.isEmpty()) {
            return;
        }
        String[] p = line.split(";", -1);
        try {
            mode = BuildMode.valueOf(p[0]);
            fill = Fill.valueOf(p[1]);
            fromCenter = p[2].equals("1");
            replace = Replace.valueOf(p[3]);
            randomizer = p[4].equals("1");
            mirrorX = p[5].equals("1");
            mirrorY = p[6].equals("1");
            mirrorZ = p[7].equals("1");
            mirrorEven = p[8].equals("1");
            mirrorCenter = pos(p[9]);
            arrayOn = p[10].equals("1");
            String[] a = p[11].split(",");
            arrayX = Integer.parseInt(a[0]);
            arrayY = Integer.parseInt(a[1]);
            arrayZ = Integer.parseInt(a[2]);
            arrayCount = Integer.parseInt(a[3]);
            radialOn = p[12].equals("1");
            radialAlternate = p[13].equals("1");
            radialSlices = Integer.parseInt(p[14]);
            radialCenter = pos(p[15]);
            reach = Integer.parseInt(p[16]);
            preview = p[17].equals("1");
            // p[18] was the sneak + F switch (that shortcut is gone)
            showPlanes = p[19].equals("1");
            textureOn = p[20].equals("1");
            TexturePattern.Kind kind = TexturePattern.Kind.parse(p[21]);
            if (kind != null) {
                texturePattern = kind;
            }
            textureBlocks.clear();
            textureShares.clear();
            for (String part : p[22].split(",")) {
                String[] ms = part.split("\\*");
                Material m = ms[0].isEmpty() ? null : Material.matchMaterial(ms[0]);
                if (m != null && textureBlocks.size() < TEXTURE_MAX && !textureBlocks.contains(m)) {
                    textureBlocks.add(m);
                    textureShares.add(ms.length > 1 ? Math.max(1, Math.min(64, Integer.parseInt(ms[1]))) : 1);
                }
            }
        } catch (RuntimeException ignored) {
            // an older or damaged line: what was read so far stays, the rest keeps its default
        }
    }

    private static String b(boolean v) {
        return v ? "1" : "0";
    }

    private static String pos(Pos p) {
        return p == null ? "" : p.x() + "," + p.y() + "," + p.z();
    }

    private static Pos pos(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        String[] a = s.split(",");
        return new Pos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
    }

    public static String nice(Enum<?> e) {
        String s = e.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
