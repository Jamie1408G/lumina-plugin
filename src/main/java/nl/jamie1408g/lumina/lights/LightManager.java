package nl.jamie1408g.lumina.lights;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Modern light fixtures without a resource pack: each one is a few glowing block displays (the
 * look, from {@link LightModel}) plus an invisible light block in the same spot that gives real
 * light (level 0-15). Saved in lights.yml; the displays and light blocks are kept by the world.
 */
public final class LightManager {

    public static final String TAG = "lumina_light";
    public static final int MAX_RUN = 64;
    public static final int MAX_PILLAR = 4;
    /** The most lights one /lumina light place can put up at once (an area of rows). */
    public static final int MAX_AREA = 256;
    /** Pass as the level to use the type's own light level. */
    public static final int DEFAULT_LEVEL = -1;
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    private final LuminaPlugin plugin;
    private final File file;
    private final NamespacedKey key;
    private final List<Light> lights = new ArrayList<>();
    private int nextId = 1;

    /**
     * One placed fixture. {@code run}: the id of the first light of the row it was placed with.
     * {@code item}: placed by a player from a light item, so it can be taken down again as an item
     * (lights placed with /lumina light stay where staff put them).
     */
    public record Light(int id, int run, String type, int level, String world, int x, int y, int z,
                        LightModel.Face face, boolean alongZ, List<UUID> parts, boolean item) {
        Light withLevel(int newLevel) {
            return new Light(id, run, type, newLevel, world, x, y, z, face, alongZ, parts, item);
        }
    }

    /** A message key with its placeholders. */
    public record Result(String key, Object... args) {
    }

    public LightManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "lights.yml");
        this.key = new NamespacedKey(plugin, "light");
    }

    public void load() {
        lights.clear();
        nextId = 1;
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        nextId = Math.max(1, yml.getInt("next-id", 1));
        ConfigurationSection section = yml.getConfigurationSection("lights");
        if (section == null) {
            return;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            try {
                List<UUID> parts = new ArrayList<>();
                for (String u : s.getStringList("parts")) {
                    parts.add(UUID.fromString(u));
                }
                int n = Integer.parseInt(id);
                lights.add(new Light(n, s.getInt("run", n), s.getString("type", "strip"), s.getInt("level", 15),
                        s.getString("world", "world"), s.getInt("x"), s.getInt("y"), s.getInt("z"),
                        LightModel.Face.valueOf(s.getString("face", "DOWN").toUpperCase(Locale.ROOT)),
                        s.getBoolean("along-z", false), parts, s.getBoolean("item", false)));
                nextId = Math.max(nextId, n + 1);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Skipping a damaged light in lights.yml (" + id + ")");
            }
        }
        plugin.getLogger().info("Lights: " + lights.size() + " placed.");
    }

    public List<Light> lights() {
        return Collections.unmodifiableList(lights);
    }

    public static boolean isLightFace(BlockFace face) {
        return face == BlockFace.DOWN || face == BlockFace.UP || face == BlockFace.NORTH
                || face == BlockFace.SOUTH || face == BlockFace.EAST || face == BlockFace.WEST;
    }

    /** The way a player faces, as north/east/south/west. */
    public static BlockFace facing(Player player) {
        float yaw = ((player.getLocation().getYaw() % 360) + 360) % 360;
        if (yaw >= 315 || yaw < 45) {
            return BlockFace.SOUTH;
        } else if (yaw < 135) {
            return BlockFace.WEST;
        } else if (yaw < 225) {
            return BlockFace.NORTH;
        }
        return BlockFace.EAST;
    }

    private static BlockFace clockwise(BlockFace face) {
        return switch (face) {
            case NORTH -> BlockFace.EAST;
            case EAST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.WEST;
            default -> BlockFace.NORTH;
        };
    }

    private static boolean free(Block b) {
        Material m = b.getType();
        return m == Material.AIR || m == Material.CAVE_AIR || m == Material.LIGHT;
    }

    /**
     * Places a row of {@code length} lights on side {@code face} of the solid block {@code mount}
     * and the blocks next to it. On ceilings and floors the row (and the strips) run along
     * {@code along} (north/east/south/west); on walls they run to the right as you look at the wall.
     */
    public Result place(String typeName, int level, int length, Block mount, BlockFace face, BlockFace along) {
        return place(typeName, level, length, 1, mount, face, along, false);
    }

    /** Like the other place, {@code item}: placed by a player from a light item. */
    public Result place(String typeName, int level, int length, Block mount, BlockFace face, BlockFace along, boolean item) {
        return place(typeName, level, length, 1, mount, face, along, item);
    }

    /**
     * An area: {@code width} rows of {@code length}, side by side. On ceilings and floors the next
     * row is to the right of the way the rows run; on walls it is the one above. All of it is one
     * run, so /lumina light remove run and level run take the whole area.
     */
    public Result place(String typeName, int level, int length, int width, Block mount, BlockFace face, BlockFace along,
                        boolean item) {
        LightModel.Type type = LightModel.TYPES.get(typeName.toLowerCase(Locale.ROOT));
        if (type == null) {
            return new Result("lights.unknown", "type", typeName);
        }
        if (!isLightFace(face)) {
            return new Result("lights.look-at");
        }
        if (!type.where().fits(LightModel.Face.valueOf(face.name()))) {
            return wrongSurface(type);
        }
        if (level == DEFAULT_LEVEL) {
            level = type.level();
        }
        if (level < 0 || level > 15 || length < 1 || length > MAX_RUN || width < 1 || width > MAX_RUN) {
            return new Result("lights.bad-number", "max", MAX_RUN);
        }
        if (length * width > MAX_AREA) {
            return new Result("lights.too-big", "count", length * width, "max", MAX_AREA);
        }
        boolean wall = face != BlockFace.UP && face != BlockFace.DOWN;
        BlockFace step = wall ? clockwise(face.getOppositeFace()) : along;
        boolean alongZ = !wall && (step == BlockFace.NORTH || step == BlockFace.SOUTH);
        LightModel.Face modelFace = LightModel.Face.valueOf(face.name());

        BlockFace next = wall ? BlockFace.UP : clockwise(step);
        List<Block> spots = new ArrayList<>();
        for (int i = 0; i < length * width; i++) {
            Block back = mount.getRelative(next, i / length).getRelative(step, i % length);
            Block spot = back.getRelative(face);
            if (!back.getType().isSolid()) {
                return new Result("lights.no-mount", "x", back.getX(), "y", back.getY(), "z", back.getZ());
            }
            if (!free(spot) || at(spot, modelFace) != null) {
                return new Result("lights.blocked", "x", spot.getX(), "y", spot.getY(), "z", spot.getZ(),
                        "what", spot.getType().getKey().getKey().replace('_', ' '));
            }
            spots.add(spot);
        }

        int run = nextId;
        for (Block spot : spots) {
            spawn(type, level, spot, modelFace, alongZ, LightModel.Wrap.NONE, LightModel.Wrap.NONE, run, item);
        }
        save();
        return new Result("lights.placed", "count", spots.size(), "type", type.name(), "level", level);
    }

    /**
     * Puts a ring of lights around a pillar 1 to 4 blocks wide (any rectangle), at the height of
     * {@code start} (a block of the pillar): one light on every outside side, wrapping around the
     * corners. All of them are one row, so /lumina light remove run takes the whole ring down.
     */
    public Result pillar(String typeName, int level, Block start) {
        LightModel.Type type = LightModel.TYPES.get(typeName.toLowerCase(Locale.ROOT));
        if (type == null) {
            return new Result("lights.unknown", "type", typeName);
        }
        if (!type.where().fits(LightModel.Face.NORTH)) {
            return wrongSurface(type);
        }
        if (level == DEFAULT_LEVEL) {
            level = type.level();
        }
        if (level < 0 || level > 15) {
            return new Result("lights.bad-number", "max", MAX_RUN);
        }
        if (!start.getType().isSolid()) {
            return new Result("lights.not-pillar", "max", MAX_PILLAR);
        }
        // The pillar's outline at this height: solid blocks joined to this one, at most 4 by 4.
        Set<Block> pillar = new HashSet<>();
        Deque<Block> todo = new ArrayDeque<>();
        todo.add(start);
        int minX = start.getX();
        int maxX = minX;
        int minZ = start.getZ();
        int maxZ = minZ;
        while (!todo.isEmpty()) {
            Block b = todo.poll();
            if (!pillar.add(b)) {
                continue;
            }
            minX = Math.min(minX, b.getX());
            maxX = Math.max(maxX, b.getX());
            minZ = Math.min(minZ, b.getZ());
            maxZ = Math.max(maxZ, b.getZ());
            if (maxX - minX + 1 > MAX_PILLAR || maxZ - minZ + 1 > MAX_PILLAR) {
                return new Result("lights.not-pillar", "max", MAX_PILLAR);
            }
            for (BlockFace side : SIDES) {
                Block n = b.getRelative(side);
                if (n.getType().isSolid() && !pillar.contains(n)) {
                    todo.add(n);
                }
            }
        }
        // One light on every outside side. Going clockwise around the pillar (seen from above), each
        // light covers the corner at its clockwise end (OUTER) and meets the one before it (INNER).
        record Piece(Block spot, BlockFace side, LightModel.Wrap start, LightModel.Wrap end) {
        }
        List<Piece> pieces = new ArrayList<>();
        for (Block b : pillar) {
            for (BlockFace side : SIDES) {
                Block spot = b.getRelative(side);
                if (pillar.contains(spot)) {
                    continue;
                }
                if (!free(spot) || at(spot, LightModel.Face.valueOf(side.name())) != null) {
                    return new Result("lights.blocked", "x", spot.getX(), "y", spot.getY(), "z", spot.getZ(),
                            "what", spot.getType().getKey().getKey().replace('_', ' '));
                }
                // Ahead: an outside corner (wrap round it), a straight wall, or an inside corner of an
                // L- or T-shaped pillar (stop short, the light on the other wall closes it).
                BlockFace ahead0 = clockwise(side);
                LightModel.Wrap ahead = !pillar.contains(b.getRelative(ahead0)) ? LightModel.Wrap.OUTER
                        : pillar.contains(spot.getRelative(ahead0)) ? LightModel.Wrap.TRIM : LightModel.Wrap.NONE;
                LightModel.Wrap behind = pillar.contains(b.getRelative(clockwise(side).getOppositeFace()))
                        ? LightModel.Wrap.NONE : LightModel.Wrap.INNER;
                // Local x runs east on the north and south sides and south on the east and west
                // sides, so clockwise is towards the end on the north and east sides.
                boolean clockwiseIsEnd = side == BlockFace.NORTH || side == BlockFace.EAST;
                pieces.add(new Piece(spot, side, clockwiseIsEnd ? behind : ahead, clockwiseIsEnd ? ahead : behind));
            }
        }
        int run = nextId;
        for (Piece piece : pieces) {
            spawn(type, level, piece.spot(), LightModel.Face.valueOf(piece.side().name()), false,
                    piece.start(), piece.end(), run, false);
        }
        save();
        return new Result("lights.pillar-placed", "count", pieces.size(), "type", type.name(), "level", level,
                "w", maxX - minX + 1, "d", maxZ - minZ + 1);
    }

    private static Result wrongSurface(LightModel.Type type) {
        return new Result("lights.wrong-" + type.where().name().toLowerCase(Locale.ROOT), "type", type.name());
    }

    /** Builds one light: its model parts and its light block. */
    private void spawn(LightModel.Type type, int level, Block spot, LightModel.Face face, boolean alongZ,
                       LightModel.Wrap start, LightModel.Wrap end, int run, boolean item) {
        World world = spot.getWorld();
        int id = nextId++;
        List<UUID> parts = new ArrayList<>();
        for (LightModel.Part part : type.parts()) {
            LightModel.Box box = LightModel.place(part, face, alongZ, start, end, LightModel.depth(type));
            Material material = Material.matchMaterial(part.material());
            if (material == null) {
                continue;
            }
            BlockDisplay display = world.spawn(spot.getLocation(), BlockDisplay.class, d -> {
                d.setBlock(material.createBlockData());
                d.setTransformation(new Transformation(
                        new Vector3f((float) box.x(), (float) box.y(), (float) box.z()), new AxisAngle4f(),
                        new Vector3f((float) box.sx(), (float) box.sy(), (float) box.sz()), new AxisAngle4f()));
                if (part.glow()) {
                    d.setBrightness(new Display.Brightness(15, 15));
                }
                d.setShadowRadius(0f);
                d.setShadowStrength(0f);
                d.setPersistent(true);
                d.addScoreboardTag(TAG);
                d.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, id);
            });
            parts.add(display.getUniqueId());
        }
        Light light = new Light(id, run, type.name(), level, world.getName(), spot.getX(), spot.getY(), spot.getZ(),
                face, alongZ, parts, item);
        lights.add(light);
        setLight(spot, light);
    }

    /** Puts the light block in a fixture's spot: the brightest light of all fixtures in that block. */
    private void setLight(Block spot, Light changed) {
        int level = -1;
        for (Light l : lights) {
            if (l.world().equals(spot.getWorld().getName()) && l.x() == spot.getX() && l.y() == spot.getY() && l.z() == spot.getZ()) {
                level = Math.max(level, l.level());
            }
        }
        if (level < 0) {
            if (spot.getType() == Material.LIGHT) {
                spot.setType(Material.AIR, false);
            }
            return;
        }
        if (!free(spot)) {
            return; // someone built something there; leave their block alone
        }
        BlockData data = Material.LIGHT.createBlockData();
        if (data instanceof Levelled levelled) {
            levelled.setLevel(level);
        }
        spot.setBlockData(data, false);
    }

    /** Takes lights down: their models, and their light (unless another light shares the block). */
    public int remove(List<Light> remove) {
        int count = 0;
        for (Light l : new ArrayList<>(remove)) {
            World world = Bukkit.getWorld(l.world());
            for (UUID u : l.parts()) {
                Entity e = Bukkit.getEntity(u);
                if (e != null) {
                    e.remove();
                }
            }
            if (world != null) {
                // Parts that weren't loaded by their UUID yet: find them by their light id.
                for (Entity e : world.getNearbyEntities(new BoundingBox(l.x(), l.y(), l.z(), l.x() + 1, l.y() + 1, l.z() + 1))) {
                    Integer id = e.getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
                    if (id != null && id == l.id()) {
                        e.remove();
                    }
                }
            }
            if (lights.remove(l)) {
                count++;
            }
            if (world != null) {
                setLight(world.getBlockAt(l.x(), l.y(), l.z()), null);
            }
        }
        save();
        return count;
    }

    /** Changes the light level of these lights (the look stays the same). */
    public void setLevel(List<Light> change, int level) {
        for (Light l : change) {
            int i = lights.indexOf(l);
            if (i < 0) {
                continue;
            }
            Light updated = l.withLevel(level);
            lights.set(i, updated);
            World world = Bukkit.getWorld(l.world());
            if (world != null) {
                setLight(world.getBlockAt(l.x(), l.y(), l.z()), updated);
            }
        }
        save();
    }

    /** All lights placed together with this one (one /lumina light place). */
    public List<Light> run(Light light) {
        List<Light> run = new ArrayList<>();
        for (Light l : lights) {
            if (l.run() == light.run()) {
                run.add(l);
            }
        }
        return run;
    }

    /** The light a player is looking at (on the block side they look at, up to 8 blocks away). */
    public Light lookedAt(Player player) {
        RayTraceResult hit = player.rayTraceBlocks(8);
        if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null || !isLightFace(hit.getHitBlockFace())) {
            return null;
        }
        return at(hit.getHitBlock().getRelative(hit.getHitBlockFace()), LightModel.Face.valueOf(hit.getHitBlockFace().name()));
    }

    /** The lights placed from items that hang on any of these blocks (on any of their sides). */
    public List<Light> itemLightsOn(List<Block> mounts) {
        List<Light> on = new ArrayList<>();
        if (lights.stream().noneMatch(Light::item)) {
            return on;
        }
        Set<String> keys = new HashSet<>();
        for (Block b : mounts) {
            keys.add(b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ());
        }
        for (Light l : lights) {
            if (l.item()) {
                BlockFace side = BlockFace.valueOf(l.face().name());
                if (keys.contains(l.world() + "," + (l.x() - side.getModX()) + "," + (l.y() - side.getModY()) + ","
                        + (l.z() - side.getModZ()))) {
                    on.add(l);
                }
            }
        }
        return on;
    }

    /** The light in this block on this side, or (face null) any light in this block. */
    public Light at(Block spot, LightModel.Face face) {
        for (Light l : lights) {
            if (l.world().equals(spot.getWorld().getName()) && l.x() == spot.getX() && l.y() == spot.getY()
                    && l.z() == spot.getZ() && (face == null || l.face() == face)) {
                return l;
            }
        }
        return null;
    }

    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("next-id", nextId);
        for (Light l : lights) {
            String k = "lights." + l.id() + ".";
            yml.set(k + "run", l.run());
            yml.set(k + "type", l.type());
            yml.set(k + "level", l.level());
            yml.set(k + "world", l.world());
            yml.set(k + "x", l.x());
            yml.set(k + "y", l.y());
            yml.set(k + "z", l.z());
            yml.set(k + "face", l.face().name());
            yml.set(k + "along-z", l.alongZ());
            if (l.item()) {
                yml.set(k + "item", true);
            }
            List<String> parts = new ArrayList<>();
            for (UUID u : l.parts()) {
                parts.add(u.toString());
            }
            yml.set(k + "parts", parts);
        }
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save lights.yml: " + e.getMessage());
        }
    }
}
