package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.build.BuildSession.Change;
import nl.jamie1408g.lumina.build.BuildSession.Clipboard;
import nl.jamie1408g.lumina.build.BuildSession.EntityCopy;
import nl.jamie1408g.lumina.build.BuildSession.LightChange;
import nl.jamie1408g.lumina.build.BuildSession.Operation;
import nl.jamie1408g.lumina.build.BuildSession.Replace;
import nl.jamie1408g.lumina.build.BuildSession.Task;
import nl.jamie1408g.lumina.build.Shapes.Axis;
import nl.jamie1408g.lumina.build.Shapes.Placement;
import nl.jamie1408g.lumina.build.Shapes.Pos;
import nl.jamie1408g.lumina.lights.LightManager;
import nl.jamie1408g.lumina.lights.LightModel;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.RedstoneWire;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntitySnapshot;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Advanced Building: the building modes of the Effortless Structure mod, done on the server, so nobody
 * needs a mod. Pick a mode in the build menu (/build), then right-click to place a
 * shape point by point, with a preview only you can see. Undo, redo, copy and paste, replace
 * modes, a randomizer, and array / mirror / radial copies, like the mod. Texture mode builds with a
 * mix of blocks in a pattern (TextureMenu). Pasting pins the copy first so it can be moved block by
 * block, and Mirror left / right puts a mirrored copy right against what was copied.
 *
 * <p>Long reach (up to 1000 blocks in creative, 300 in survival): while a mode is on, the game's own block reach is raised to your build reach,
 * so the normal block outline shows on blocks up to 64 away (the game's limit); further than that Advanced Building
 * draws a glowing outline of its own. Whatever is outlined can be placed against and broken.
 *
 * <p>Survival: every block comes out of your inventory, the reach is shorter, replacing and breaking
 * shapes are creative only. At most 5000 blocks per build (config: build.max-blocks). Every block goes through the normal place and
 * break checks, so protection plugins (and Lumina's own property rules) decide where it's allowed.
 * Lumina lights in your hand build shapes of lights.
 */
public final class BuildManager implements Listener {

    public static final String PERMISSION = "lumina.build";
    private static final Set<Material> REPLACEABLE = new HashSet<>();

    static {
        for (String name : List.of("AIR", "CAVE_AIR", "VOID_AIR", "WATER", "LAVA", "SHORT_GRASS", "GRASS", "TALL_GRASS",
                "FERN", "LARGE_FERN", "DEAD_BUSH", "VINE", "GLOW_LICHEN", "SEAGRASS", "TALL_SEAGRASS", "FIRE", "SOUL_FIRE",
                "SNOW", "STRUCTURE_VOID", "HANGING_ROOTS", "CRIMSON_ROOTS", "WARPED_ROOTS", "NETHER_SPROUTS",
                "SHORT_DRY_GRASS", "TALL_DRY_GRASS", "BUSH", "LEAF_LITTER", "RESIN_CLUMP")) {
            Material m = Material.matchMaterial(name);
            if (m != null) {
                REPLACEABLE.add(m);
            }
        }
    }

    private final LuminaPlugin plugin;
    private final NamespacedKey settingsKey;
    private final NamespacedKey reachKey;
    private final Map<UUID, BuildSession> sessions = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private final Set<UUID> stop = new HashSet<>();
    private final Random random = new Random();
    private BukkitTask previewTask;
    private int tick;

    int maxBlocks = 5000;
    int reachCreative = 1000;
    int reachSurvival = 300;
    int previewMax = 4096;
    int perTick = 2000;
    int history = 20;
    int placeBlocks = 10; // placing: this many blocks...
    int placeTicks = 10;  // ...every this many ticks (0.5 s)
    int breakTicks = 16;  // breaking: this many ticks per block (0.8 s)
    int prebuiltMax = 150000; // prebuilt buildings (they are big, so their own limit)

    public BuildManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.settingsKey = new NamespacedKey(plugin, "build_settings");
        this.reachKey = new NamespacedKey(plugin, "build_reach");
    }

    public void load() {
        var c = plugin.getConfig();
        maxBlocks = Math.max(1, c.getInt("build.max-blocks", 5000));
        reachCreative = Math.max(5, c.getInt("build.reach-creative", 1000));
        reachSurvival = Math.max(5, c.getInt("build.reach-survival", 300));
        previewMax = Math.max(0, c.getInt("build.preview-max-blocks", 4096));
        perTick = Math.max(100, c.getInt("build.blocks-per-tick", 2000));
        history = Math.max(1, c.getInt("build.undo-steps", 20));
        placeBlocks = Math.max(1, c.getInt("build.place-blocks", 10));
        placeTicks = Math.max(1, (int) Math.round(c.getDouble("build.place-every-seconds", 0.5) * 20));
        breakTicks = Math.max(1, (int) Math.round(c.getDouble("build.break-seconds-per-block", 0.8) * 20));
        prebuiltMax = Math.max(1000, c.getInt("build.prebuilt-max-blocks", 150000));
        if (previewTask != null) {
            previewTask.cancel();
        }
        previewTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long t = nl.jamie1408g.lumina.lag.LuminaTimings.start();
            previewAll();
            nl.jamie1408g.lumina.lag.LuminaTimings.stop("build tool: previews", t);
        }, 2L, 2L);
        QuickActions.remove(plugin); // the old Quick Actions key shortcut
        for (Player p : Bukkit.getOnlinePlayers()) {
            syncReach(p, existing(p));
        }
    }

    public void stop() {
        if (previewTask != null) {
            previewTask.cancel();
            previewTask = null;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            BuildSession s = sessions.get(p.getUniqueId());
            if (s != null) {
                clearPreview(p, s);
                removeOutline(s);
            }
            syncReach(p, null);
        }
    }

    // ------------------------------------------------------------------ sessions

    public BuildSession session(Player p) {
        return sessions.computeIfAbsent(p.getUniqueId(), id -> {
            BuildSession s = new BuildSession();
            s.load(p.getPersistentDataContainer().get(settingsKey, PersistentDataType.STRING));
            s.reach = Math.min(s.reach, reachCreative);
            return s;
        });
    }

    /** The player's session if they ever used Advanced Building (settings are kept on the player), else null. */
    private BuildSession existing(Player p) {
        BuildSession s = sessions.get(p.getUniqueId());
        if (s == null && p.getPersistentDataContainer().has(settingsKey, PersistentDataType.STRING)) {
            s = session(p);
        }
        return s;
    }

    /** Keeps the settings on the player (they survive restarts). */
    public void save(Player p, BuildSession s) {
        p.getPersistentDataContainer().set(settingsKey, PersistentDataType.STRING, s.save());
        s.previewKey = ""; // settings changed: redraw the preview
        syncReach(p, s);
    }

    /** The most blocks one build may place or break: the same in every mode. */
    int maxBlocks(Player p) {
        return maxBlocks;
    }

    int reach(Player p, BuildSession s) {
        return Math.max(5, Math.min(s.reach, p.getGameMode() == GameMode.CREATIVE ? reachCreative : reachSurvival));
    }

    private static boolean canBuild(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SURVIVAL;
    }

    /**
     * Long reach. While Advanced Building is on (any mode but Disable, or copying / pasting), the player's own
     * block reach (the block_interaction_range attribute) goes up to their build reach. The game then draws the
     * normal block outline on blocks that far away, and the client and server both accept clicks on them, so
     * placing and breaking work on anything that is outlined (survival mining too, up to the survival reach).
     * Off again with Disable, in adventure or spectator, without the permission, and when leaving. The modifier has
     * its own key, so a leftover one (after a crash) is found and fixed on the next join.
     */
    private boolean longReach(Player p, BuildSession s) {
        return s != null && p.isOnline() && p.hasPermission(PERMISSION) && canBuild(p)
                && (s.task != Task.BUILD || s.mode != BuildMode.DISABLE);
    }

    /** The game never reaches further than this (block_interaction_range tops out at 64). */
    private static final double GAME_REACH_LIMIT = 64;

    /** How far the game itself outlines and clicks blocks for this player right now. */
    private static double gameReach(Player p) {
        AttributeInstance range = p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        return range == null ? 4.5 : range.getValue();
    }

    /**
     * How far a look may be traced: the build reach, but never into chunks that aren't loaded (a 1000-block
     * reach must not make the server load land) and never past what the player's game shows (view distance).
     */
    private double traceDistance(Player p, BuildSession s) {
        double max = reach(p, s);
        if (max <= GAME_REACH_LIMIT) {
            return max;
        }
        World w = p.getWorld();
        int view = Math.max(2, Math.min(p.getClientViewDistance(), w.getViewDistance()));
        max = Math.min(max, view * 16.0);
        Location eye = p.getEyeLocation();
        Vector d = eye.getDirection().normalize();
        // walk the chunk columns along the look (2D DDA) and stop just before the first one that isn't loaded
        double ox = eye.getX(), oz = eye.getZ(), dx = d.getX(), dz = d.getZ();
        int cx = Math.floorDiv((int) Math.floor(ox), 16), cz = Math.floorDiv((int) Math.floor(oz), 16);
        int stepX = dx > 0 ? 1 : -1, stepZ = dz > 0 ? 1 : -1;
        double tMaxX = Math.abs(dx) < 1e-9 ? Double.MAX_VALUE : ((dx > 0 ? (cx + 1) * 16.0 : cx * 16.0) - ox) / dx;
        double tMaxZ = Math.abs(dz) < 1e-9 ? Double.MAX_VALUE : ((dz > 0 ? (cz + 1) * 16.0 : cz * 16.0) - oz) / dz;
        double tDX = Math.abs(dx) < 1e-9 ? Double.MAX_VALUE : 16.0 / Math.abs(dx);
        double tDZ = Math.abs(dz) < 1e-9 ? Double.MAX_VALUE : 16.0 / Math.abs(dz);
        double entered = 0;
        while (true) {
            if (!w.isChunkLoaded(cx, cz)) {
                return Math.max(1, entered - 0.05);
            }
            double next = Math.min(tMaxX, tMaxZ);
            if (next >= max) {
                return max;
            }
            entered = next;
            if (tMaxX < tMaxZ) {
                cx += stepX;
                tMaxX += tDX;
            } else {
                cz += stepZ;
                tMaxZ += tDZ;
            }
        }
    }

    /** The block you look at (and its face), up to your build reach, loaded chunks only. */
    private RayTraceResult look(Player p, BuildSession s) {
        return p.rayTraceBlocks(traceDistance(p, s), FluidCollisionMode.NEVER);
    }

    /**
     * Further away than the game outlines (64 blocks): a glowing outline only this player sees, on the block they
     * look at, so what is about to be placed against or broken is always marked.
     */
    private void outline(Player p, BuildSession s) {
        Block target = null;
        if (longReach(p, s) && !busy.contains(p.getUniqueId()) && reach(p, s) > gameReach(p) + 0.5) {
            RayTraceResult r = look(p, s);
            if (r != null && r.getHitBlock() != null
                    && r.getHitPosition().distance(p.getEyeLocation().toVector()) > gameReach(p)) {
                target = r.getHitBlock();
            }
        }
        Entity old = s.outline == null ? null : Bukkit.getEntity(s.outline);
        if (target == null) {
            removeOutline(s);
            return;
        }
        Location at = target.getLocation();
        if (old instanceof BlockDisplay d && d.isValid() && d.getWorld().equals(at.getWorld())) {
            Location now = d.getLocation();
            if (now.getBlockX() != at.getBlockX() || now.getBlockY() != at.getBlockY() || now.getBlockZ() != at.getBlockZ()) {
                d.teleport(at);
            }
            return;
        }
        removeOutline(s);
        BlockDisplay d = at.getWorld().spawn(at, BlockDisplay.class, e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.setBlock(Material.WHITE_STAINED_GLASS.createBlockData());
            e.setTransformation(new Transformation(new Vector3f(-0.01f, -0.01f, -0.01f), new AxisAngle4f(),
                    new Vector3f(1.02f, 1.02f, 1.02f), new AxisAngle4f()));
            e.setGlowing(true);
            e.setGlowColorOverride(Color.WHITE);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setViewRange(16f);
            e.addScoreboardTag("lumina_build_outline");
        });
        p.showEntity(plugin, d);
        s.outline = d.getUniqueId();
    }

    /** Looking at a block further away than the game reaches (so only Advanced Building can click it)? */
    private boolean beyondGame(Player p, BuildSession s) {
        if (reach(p, s) <= gameReach(p) + 0.5) {
            return false;
        }
        RayTraceResult r = look(p, s);
        return r != null && r.getHitBlock() != null && r.getHitPosition().distance(p.getEyeLocation().toVector()) > gameReach(p);
    }

    private static void removeOutline(BuildSession s) {
        if (s.outline != null) {
            Entity e = Bukkit.getEntity(s.outline);
            if (e != null) {
                e.remove();
            }
            s.outline = null;
        }
    }

    void syncReach(Player p, BuildSession s) {
        AttributeInstance range = p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (range == null) {
            return;
        }
        AttributeModifier ours = null;
        for (AttributeModifier m : range.getModifiers()) {
            if (reachKey.equals(m.getKey())) {
                ours = m;
                break;
            }
        }
        double add = 0;
        if (longReach(p, s)) {
            double normal = range.getValue() - (ours == null ? 0 : ours.getAmount());
            add = Math.max(0, Math.min(reach(p, s), GAME_REACH_LIMIT) - normal);
        }
        if (ours != null && Math.abs(ours.getAmount() - add) < 0.01) {
            return;
        }
        if (ours != null) {
            range.removeModifier(ours);
        }
        if (add > 0) {
            range.addModifier(new AttributeModifier(reachKey, add, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        }
    }

    /** True when a click of this player is a Advanced Building click (other Lumina features leave it alone). */
    public boolean handles(Player p, ItemStack item) {
        BuildSession s = existing(p);
        if (s == null || !p.hasPermission(PERMISSION) || !canBuild(p)) {
            return false;
        }
        return s.task != Task.BUILD || (s.mode != BuildMode.DISABLE && source(p, s) != null);
    }

    // ------------------------------------------------------------------ what you build with

    /** What a build places: one kind of block, a random pick from the hotbar, or a Lumina light. */
    /** Texture mode's blocks, shares and pattern, with the seed of this build's random mix. */
    record Texture(List<Material> blocks, int[] shares, TexturePattern.Kind kind, long seed) {
        Material at(Pos q, int minY, int maxY) {
            return blocks.get(TexturePattern.pick(kind, shares, q.x(), q.y(), q.z(), minY, maxY, seed));
        }

        @Override
        public String toString() {
            return blocks + java.util.Arrays.toString(shares) + kind + seed;
        }
    }

    /** The lowest and highest y of a plan (the gradient needs them). */
    private static int[] yRange(List<Placement> plan) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (Placement pl : plan) {
            lo = Math.min(lo, pl.pos().y());
            hi = Math.max(hi, pl.pos().y());
        }
        return new int[]{lo, hi};
    }

    record Source(Material block, List<Material> random, List<Integer> weights, LightModel.Type light, ItemStack item,
                  Texture texture) {
    }

    Source source(Player p, BuildSession s) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        LightModel.Type light = plugin.lightItems() == null ? null : plugin.lightItems().typeOf(hand);
        if (light != null) {
            return new Source(null, null, null, light, hand, null);
        }
        if (s.textureOn && !s.textureBlocks.isEmpty()) { // texture mode: the chosen mix, whatever is in your hand
            int[] shares = s.textureShares.stream().mapToInt(Integer::intValue).toArray();
            return new Source(null, null, null, null, hand,
                    new Texture(List.copyOf(s.textureBlocks), shares, s.texturePattern, s.textureSeed));
        }
        if (s.randomizer) {
            List<Material> mats = new ArrayList<>();
            List<Integer> weights = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                ItemStack it = p.getInventory().getItem(i);
                if (it != null && buildable(it.getType()) && plugin.lightItems().typeOf(it) == null) {
                    int k = mats.indexOf(it.getType());
                    if (k < 0) {
                        mats.add(it.getType());
                        weights.add(it.getAmount());
                    } else {
                        weights.set(k, weights.get(k) + it.getAmount());
                    }
                }
            }
            if (!mats.isEmpty()) {
                return new Source(null, mats, weights, null, hand, null);
            }
        }
        if (buildable(hand.getType())) {
            return new Source(hand.getType(), null, null, null, hand, null);
        }
        return null;
    }

    static boolean buildable(Material m) {
        if (m == null || !m.isBlock() || !m.isItem() || m.isAir()) {
            return false;
        }
        try {
            return BlockTurn.single(m.createBlockData());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Material pick(Source src, Player p, boolean survival) {
        int total = 0;
        List<Integer> w = new ArrayList<>(src.weights());
        for (int i = 0; i < src.random().size(); i++) {
            if (survival && !has(p, src.random().get(i))) {
                w.set(i, 0);
            }
            total += w.get(i);
        }
        if (total <= 0) {
            return null;
        }
        int r = random.nextInt(total);
        for (int i = 0; i < w.size(); i++) {
            r -= w.get(i);
            if (r < 0) {
                return src.random().get(i);
            }
        }
        return src.random().get(0);
    }

    // ------------------------------------------------------------------ looking and clicking

    static Shapes.Ray ray(Player p) {
        Location eye = p.getEyeLocation();
        Vector d = eye.getDirection().normalize();
        return new Shapes.Ray(eye.getX(), eye.getY(), eye.getZ(), d.getX(), d.getY(), d.getZ());
    }

    /** The block a shape starts at: the block you look at, or the empty space in front of it. */
    private Pos firstTarget(Player p, BuildSession s, boolean onBlock, BlockFace[] face) {
        RayTraceResult r = look(p, s);
        if (r == null || r.getHitBlock() == null || r.getHitBlockFace() == null) {
            return null;
        }
        if (face != null) {
            face[0] = r.getHitBlockFace();
        }
        Block b = onBlock ? r.getHitBlock() : r.getHitBlock().getRelative(r.getHitBlockFace());
        return new Pos(b.getX(), b.getY(), b.getZ());
    }

    /** Does the next point go on blocks (breaking, replacing, copying) or in front of them (placing)? */
    private boolean onBlock(Player p, BuildSession s, Source src) {
        return s.task == Task.COPY || s.breaking
                || (src != null && src.light() == null && p.getGameMode() == GameMode.CREATIVE && s.replace != Replace.DISABLE);
    }

    /** The point the next click would add. */
    private Pos candidate(Player p, BuildSession s, Source src) {
        boolean onBlock = onBlock(p, s, src);
        if (s.points.isEmpty()) {
            return firstTarget(p, s, onBlock, null);
        }
        Shapes.Ray r = ray(p);
        Pos free = firstTarget(p, s, onBlock, null);
        return Shapes.nextPoint(s.mode, s.points, s.points.size(), r, free, s.fromCenter, plane(p, s), reach(p, s));
    }

    private Axis plane(Player p, BuildSession s) {
        if (s.mode == BuildMode.CONE) {
            return Axis.Y;
        }
        if ((s.mode == BuildMode.CIRCLE || s.mode == BuildMode.CYLINDER) && s.points.size() >= 2) {
            return s.plane;
        }
        return Shapes.facingPlane(ray(p));
    }

    /** The shape with the next point where you look, and the copies: what a click would build. Null: too big. */
    private List<Placement> plan(Player p, BuildSession s, Source src, boolean withCandidate, int max) {
        List<Pos> pts = new ArrayList<>(s.points);
        if (withCandidate && pts.size() < Math.max(1, s.mode.clicks)) {
            Pos c = candidate(p, s, src);
            if (c == null) {
                if (pts.isEmpty()) {
                    return List.of();
                }
            } else {
                pts.add(c);
            }
        }
        if (pts.isEmpty()) {
            return List.of();
        }
        List<Pos> shape = Shapes.shape(s.mode, pts, s.fill, s.fromCenter, plane(p, s), max);
        if (shape == null) {
            return null;
        }
        return Shapes.transform(shape, s.array(), s.mirror(), s.radial(), max);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onInteract(PlayerInteractEvent event) {
        Player p = event.getPlayer();
        BuildSession s = existing(p);
        if (s == null || !p.hasPermission(PERMISSION) || !canBuild(p)) {
            return;
        }
        Source src = source(p, s);
        Action a = event.getAction();
        boolean leftClick = a == Action.LEFT_CLICK_BLOCK || a == Action.LEFT_CLICK_AIR;
        // Left-click breaks the same shape: in creative in every mode, in survival in the shape modes
        // (single stays normal mining there).
        boolean breaks = s.task == Task.BUILD && s.mode != BuildMode.DISABLE
                && (p.getGameMode() == GameMode.CREATIVE || s.mode.clicks >= 2
                    || (a == Action.LEFT_CLICK_AIR && !busy.contains(p.getUniqueId()) && beyondGame(p, s)));
        boolean active = s.task != Task.BUILD || (s.mode != BuildMode.DISABLE && (src != null || (leftClick && breaks)));
        if (!active) {
            return;
        }
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            event.setCancelled(true);
            return;
        }
        if (s.task == Task.PASTE && s.pasteAt != null && !busy.contains(p.getUniqueId())
                && (leftClick || (p.isSneaking() && (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK)))) {
            event.setCancelled(true);
            long now = System.currentTimeMillis();
            if (now - s.lastClick < 180) {
                return; // the same click, reported twice
            }
            s.lastClick = now;
            if (leftClick && s.dragAxis != 0) {
                s.pasteAt = s.dragFrom; // left-click while dragging: put it back where it was
                s.dragAxis = 0;
                s.previewKey = "";
                plugin.msg().actionBar(p, "build.drag-cancelled");
                return;
            }
            if (leftClick) {
                nudge(p, s, p.isSneaking()); // left-click: push it 1 block away; sneak: pull it 1 block closer
            } else {
                s.pasteAt = null; // sneak + right-click: let go, it follows where you look again
                s.dragAxis = 0;
                s.previewKey = "";
                plugin.msg().actionBar(p, "build.paste-unpinned");
            }
            return;
        }
        if (a == Action.LEFT_CLICK_AIR) {
            if (busy.contains(p.getUniqueId())) {
                stop.add(p.getUniqueId()); // left-click in the air stops placing or breaking a shape
                return;
            }
            // Further away than normal reach, the game reports a click on a block as a click in the air.
            if (!breaks || firstTarget(p, s, true, null) == null) {
                if (!s.points.isEmpty() || s.task == Task.COPY) {
                    s.cancel();
                    clearPreview(p, s);
                    plugin.msg().actionBar(p, "build.cancelled");
                }
                return;
            }
        }
        if (a == Action.PHYSICAL) {
            return;
        }
        boolean place = a == Action.RIGHT_CLICK_BLOCK || a == Action.RIGHT_CLICK_AIR;
        if (!place && !breaks) {
            return; // copying and pasting are right-clicks; survival single mode mines normally
        }
        Block clicked = event.getClickedBlock();
        if (place && clicked != null && clicked.getType().isInteractable() && !p.isSneaking() && s.points.isEmpty()
                && s.task == Task.BUILD) {
            return; // doors, chests, buttons: use them as normal
        }
        event.setCancelled(true);
        long now = System.currentTimeMillis();
        if (now - s.lastClick < 180) {
            return; // the same click, reported twice
        }
        s.lastClick = now;
        if (busy.contains(p.getUniqueId())) {
            plugin.msg().actionBar(p, "build.busy");
            return;
        }
        click(p, s, src, place);
    }

    private void click(Player p, BuildSession s, Source src, boolean place) {
        if (s.task == Task.PASTE) {
            if (!place) {
                return;
            }
            if (s.pasteAt == null) { // first right-click: pin the copy where it is now
                Pos at = firstTarget(p, s, false, null);
                if (at == null) {
                    plugin.msg().actionBar(p, "build.look-at-block", "reach", reach(p, s));
                    return;
                }
                s.pasteAt = pasteOrigin(s.clipboard, at);
                s.previewKey = "";
                plugin.msg().send(p, "build.paste-pinned");
                return;
            }
            if (s.dragAxis != 0) { // dragging: right-click drops it here (still pinned)
                s.dragAxis = 0;
                s.previewKey = "";
                plugin.msg().actionBar(p, "build.drag-dropped");
                return;
            }
            char axis = handleAt(p, s);
            if (axis != 0) { // right-click on an arrow: drag the copy along that axis
                startDrag(p, s, axis);
                return;
            }
            long nowMs = System.currentTimeMillis();
            if (s.clipboard.blocks().size() > 2000 && nowMs > s.confirmUntil) {
                s.confirmUntil = nowMs + 5000; // big pastes: one more right-click to be sure
                plugin.msg().send(p, "build.paste-confirm", "count", s.clipboard.blocks().size(),
                        "minutes", Math.max(1, Math.round(s.clipboard.blocks().size() / (20.0 * placeBlocks / placeTicks) / 60)));
                return;
            }
            s.confirmUntil = 0;
            Pos origin = s.pasteAt; // second right-click: build it there
            s.pasteAt = null;
            paste(p, s, origin);
            return;
        }
        if (s.task == Task.COPY) {
            Pos at = firstTarget(p, s, true, null);
            if (at == null) {
                plugin.msg().actionBar(p, "build.look-at-block", "reach", reach(p, s));
                return;
            }
            s.points.add(at);
            if (s.points.size() >= 2) {
                copy(p, s);
            } else {
                plugin.msg().actionBar(p, "build.copy-second");
            }
            return;
        }
        if (!s.points.isEmpty() && s.breaking == place) {
            s.points.clear(); // switched between placing and breaking: start again
        }
        s.breaking = !place;
        if (s.points.isEmpty()) {
            BlockFace[] face = new BlockFace[1];
            Pos first = firstTarget(p, s, onBlock(p, s, src), face);
            if (first == null) {
                plugin.msg().actionBar(p, "build.look-at-block", "reach", reach(p, s));
                return;
            }
            s.firstFace = face[0];
            s.world = p.getWorld().getName();
            s.points.add(first);
        } else {
            if (!p.getWorld().getName().equals(s.world)) {
                s.cancel();
                return;
            }
            Axis plane = plane(p, s);
            Pos next = candidate(p, s, src);
            if (next == null) {
                plugin.msg().actionBar(p, "build.no-point");
                return;
            }
            if (s.points.size() == 1) {
                s.plane = plane;
            }
            s.points.add(next);
        }
        if (s.points.size() < Math.max(1, s.mode.clicks)) {
            hint(p, s);
            return;
        }
        List<Placement> plan = plan(p, s, src, false, maxBlocks(p));
        s.points.clear();
        clearPreview(p, s);
        if (plan == null) {
            plugin.msg().send(p, "build.too-big", "max", maxBlocks(p));
            return;
        }
        if (s.breaking) {
            breakShape(p, plan);
        } else if (src != null) {
            placeShape(p, s, plan, src);
        }
        s.breaking = false;
    }

    private void hint(Player p, BuildSession s) {
        plugin.msg().actionBar(p, "build.next-point", "mode", s.mode.title, "n", s.points.size() + 1, "of", s.mode.clicks,
                "what", plugin.msg().get("build.point-" + pointName(s.mode, s.points.size())));
    }

    private static String pointName(BuildMode mode, int n) {
        if (n == 2) {
            return "height";
        }
        return switch (mode) {
            case CIRCLE, CYLINDER, SPHERE, CONE -> "radius";
            case LINE, DIAGONAL_LINE -> "end";
            default -> "corner";
        };
    }

    // ------------------------------------------------------------------ placing and breaking

    /** Runs a long job a bit every tick, so even big builds don't freeze the server. */
    private <T> void job(Player p, List<T> list, Function<T, Boolean> step, Runnable done) {
        UUID id = p.getUniqueId();
        busy.add(id);
        new BukkitRunnable() {
            int i;

            @Override
            public void run() {
                int n = 0;
                while (i < list.size() && n < perTick) {
                    if (!p.isOnline()) {
                        i = list.size();
                        break;
                    }
                    boolean go = step.apply(list.get(i++));
                    n++;
                    if (!go) {
                        i = list.size();
                    }
                }
                if (i >= list.size()) {
                    cancel();
                    busy.remove(id);
                    done.run();
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** Ticks as seconds for texts: 10 -> "0.5", 16 -> "0.8", 20 -> "1". */
    static String seconds(int ticks) {
        return java.math.BigDecimal.valueOf(ticks / 20.0).stripTrailingZeros().toPlainString();
    }

    /**
     * Placing at a steady pace, in creative and survival: {@link #placeBlocks} blocks every
     * {@link #placeTicks} ticks (10 every 0.5 s). Only blocks that really go down count (stats[0]), so
     * spots that are skipped don't slow it down. Left-click in the air (or /build cancel) stops it;
     * what was placed by then stays and can be undone. {@code done} gets true when it was stopped.
     */
    private <T> void placing(Player p, List<T> list, int[] stats, Function<T, Boolean> step,
                             java.util.function.Consumer<Boolean> done) {
        UUID id = p.getUniqueId();
        GameMode mode = p.getGameMode();
        World world = p.getWorld();
        busy.add(id);
        stop.remove(id);
        new BukkitRunnable() {
            int i;
            int ticks;
            int allowed;

            @Override
            public void run() {
                boolean stopped = !p.isOnline() || p.getGameMode() != mode || !p.getWorld().equals(world) || stop.remove(id);
                if (ticks % placeTicks == 0) {
                    allowed = placeBlocks; // a new batch (never more than placeBlocks at once)
                }
                ticks++;
                int n = 0;
                while (!stopped && i < list.size() && allowed > 0 && n < perTick) {
                    int before = stats[0];
                    boolean go = step.apply(list.get(i++));
                    allowed -= stats[0] - before;
                    n++;
                    if (!go) {
                        i = list.size();
                    }
                }
                if (!stopped && i < list.size() && ticks % 10 == 1) {
                    plugin.msg().actionBar(p, "build.placing", "done", stats[0], "at", i, "total", list.size());
                }
                if (stopped || i >= list.size()) {
                    cancel();
                    busy.remove(id);
                    stop.remove(id);
                    done.accept(stopped && i < list.size());
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private boolean replaceable(Block b, Replace replace, boolean survival, Material offhand) {
        Material m = b.getType();
        if (m == Material.LIGHT && plugin.lights().at(b, null) != null) {
            return false; // a Lumina light is there
        }
        boolean empty = REPLACEABLE.contains(m) || m.isAir() || (m == Material.LIGHT);
        if (survival) {
            return empty;
        }
        boolean breakable = !empty && m.getHardness() >= 0;
        return switch (replace) {
            case DISABLE -> empty;
            case BLOCKS_AND_AIR -> empty || breakable;
            case BLOCKS_ONLY -> breakable;
            case OFFHAND_ONLY -> !m.isAir() && m == offhand;
        };
    }

    /** True while a build asks protection plugins about a block (other Lumina checks stay quiet then). */
    public boolean asking() {
        return asking;
    }

    private boolean asking;

    private boolean mayPlace(Player p, Block b, BlockFace against, ItemStack item) {
        BlockPlaceEvent check = new BlockPlaceEvent(b, b.getState(), b.getRelative(against.getOppositeFace()), item, p, true,
                EquipmentSlot.HAND);
        asking = true;
        try {
            Bukkit.getPluginManager().callEvent(check);
        } finally {
            asking = false;
        }
        return !check.isCancelled() && check.canBuild();
    }

    private boolean mayBreak(Player p, Block b) {
        BlockBreakEvent check = new BlockBreakEvent(b, p);
        check.setDropItems(false);
        asking = true;
        try {
            Bukkit.getPluginManager().callEvent(check);
        } finally {
            asking = false;
        }
        return !check.isCancelled();
    }

    private static boolean inWorld(World w, int y) {
        return y >= w.getMinHeight() && y < w.getMaxHeight();
    }

    private void placeShape(Player p, BuildSession s, List<Placement> plan, Source src) {
        boolean survival = p.getGameMode() != GameMode.CREATIVE;
        World w = p.getWorld();
        Material offhand = p.getInventory().getItemInOffHand().getType();
        List<Change> changes = new ArrayList<>();
        List<LightChange> lights = new ArrayList<>();
        int[] stats = new int[3]; // placed, not allowed, ran out
        BlockFace clicked = s.firstFace == null ? BlockFace.UP : s.firstFace;
        Map<Material, BlockData> placed = new HashMap<>();
        BlockFace facing = BlockTurn.horizontal(p.getLocation().getYaw());
        int[] ys = src.texture() != null ? yRange(plan) : null;
        placing(p, plan, stats, pl -> {
            if (!inWorld(w, pl.pos().y())) {
                return true;
            }
            Block b = w.getBlockAt(pl.pos().x(), pl.pos().y(), pl.pos().z());
            if (src.light() != null) {
                return placeLight(p, w, b, pl, src, clicked, facing, survival, lights, stats);
            }
            if (!replaceable(b, s.replace, survival, offhand)) {
                return true;
            }
            Material m = src.texture() != null ? src.texture().at(pl.pos(), ys[0], ys[1])
                    : src.random() != null ? pick(src, p, survival) : src.block();
            if (m == null || (survival && !has(p, m))) {
                stats[2]++;
                return false;
            }
            BlockData data = placed.computeIfAbsent(m, k -> BlockTurn.placed(k.createBlockData(), p, clicked));
            data = BlockTurn.transform(data, pl.mx(), pl.my(), pl.mz(), pl.turns());
            if (!mayPlace(p, b, clicked, new ItemStack(m))) {
                stats[1]++;
                return true;
            }
            if (survival && !take(p, m)) {
                stats[2]++;
                return false;
            }
            BlockData before = b.getBlockData();
            b.setBlockData(data, true);
            changes.add(new Change(b.getX(), b.getY(), b.getZ(), before, b.getBlockData()));
            stats[0]++;
            return true;
        }, stopped -> {
            if (src.texture() != null && stats[0] > 0) {
                s.textureSeed = random.nextLong(); // the next build gets a new random mix
                s.previewKey = "";
            }
            List<Change> done = connect(w, changes);
            if (!done.isEmpty() || !lights.isEmpty()) {
                remember(p, s, new Operation(w.getName(), done, lights, List.of(), survival));
                w.playSound(p.getLocation(), Sound.BLOCK_STONE_PLACE, 0.8f, 1.2f);
            }
            report(p, stats);
        });
    }

    private boolean placeLight(Player p, World w, Block spot, Placement pl, Source src, BlockFace clicked, BlockFace facing,
                               boolean survival, List<LightChange> lights, int[] stats) {
        BlockFace face = BlockTurn.face(clicked, pl.mx(), pl.my(), pl.mz(), pl.turns());
        Block mount = spot.getRelative(face.getOppositeFace());
        if (!mayPlace(p, spot, face, src.item())) {
            stats[1]++;
            return true;
        }
        if (survival && !hasLight(p, src.light())) {
            stats[2]++;
            return false;
        }
        LightManager.Result r = plugin.lights().place(src.light().name(), LightManager.DEFAULT_LEVEL, 1, mount, face,
                BlockTurn.face(facing, pl.mx(), pl.my(), pl.mz(), pl.turns()), true);
        if (!r.key().equals("lights.placed")) {
            return true; // no wall behind it, or something in the way: skip that one
        }
        if (survival) {
            takeLight(p, src.light());
        }
        LightManager.Light l = plugin.lights().at(spot, LightModel.Face.valueOf(face.name()));
        if (l != null) {
            lights.add(new LightChange(spot.getX(), spot.getY(), spot.getZ(), face, src.light().name(), l.id()));
        }
        stats[0]++;
        return true;
    }

    /**
     * Fences, panes, walls, stairs and redstone placed in one go only connect to blocks placed
     * before them. Placing each again (now that all are there) connects them all.
     */
    private static List<Change> connect(World w, List<Change> changes) {
        boolean any = false;
        for (Change c : changes) {
            BlockData d = c.after();
            if (d instanceof MultipleFacing || d instanceof Wall || d instanceof Stairs || d instanceof RedstoneWire) {
                Block b = w.getBlockAt(c.x(), c.y(), c.z());
                BlockData now = b.getBlockData();
                b.setType(Material.AIR, false);
                b.setBlockData(now, true);
                any = true;
            }
        }
        if (!any) {
            return changes;
        }
        List<Change> out = new ArrayList<>(changes.size());
        for (Change c : changes) {
            out.add(new Change(c.x(), c.y(), c.z(), c.before(), w.getBlockAt(c.x(), c.y(), c.z()).getBlockData()));
        }
        return out;
    }

    /**
     * Breaking a shape (left-click), in creative and survival: every block takes {@link #breakTicks}
     * ticks (0.8 s), whatever tool you hold, and you see the crack grow on the block being broken.
     * Survival: the blocks go into your inventory and the tool wears one use per block, like mining;
     * that can't be undone. Creative: nothing drops and it can be undone. Left-click in the air (or
     * /build cancel) stops it.
     */
    private void breakShape(Player p, List<Placement> plan) {
        UUID id = p.getUniqueId();
        World w = p.getWorld();
        GameMode mode = p.getGameMode();
        boolean creative = mode == GameMode.CREATIVE;
        BuildSession s = session(p);
        List<Block> blocks = new ArrayList<>();
        for (Placement pl : plan) {
            if (!inWorld(w, pl.pos().y())) {
                continue;
            }
            Block b = w.getBlockAt(pl.pos().x(), pl.pos().y(), pl.pos().z());
            if (breakable(b, creative)) {
                blocks.add(b);
            }
        }
        if (blocks.isEmpty()) {
            return;
        }
        List<Change> changes = new ArrayList<>();
        busy.add(id);
        stop.remove(id);
        new BukkitRunnable() {
            int i;
            int broken;
            int blocked;
            int ticks;
            int progress;

            @Override
            public void run() {
                ticks++;
                boolean done = !p.isOnline() || p.getGameMode() != mode || stop.remove(id) || !p.getWorld().equals(w);
                int n = 0;
                while (!done && i < blocks.size() && n < perTick) { // skip what's gone (or can't be broken) by now
                    Block b = blocks.get(i);
                    if (!breakable(b, creative)) {
                        i++;
                    } else if (!creative && b.getBreakSpeed(p) <= 0) {
                        i++;
                        blocked++;
                    } else {
                        break;
                    }
                    progress = 0;
                    n++;
                }
                if (!done && i < blocks.size()) {
                    Block b = blocks.get(i);
                    if (++progress < breakTicks) {
                        p.sendBlockDamage(b.getLocation(), Math.min(0.99f, progress / (float) breakTicks));
                    } else {
                        progress = 0;
                        p.sendBlockDamage(b.getLocation(), 0f);
                        if (creative ? breakCreative(p, b, changes) : breakInto(p, b)) {
                            broken++;
                        } else {
                            blocked++;
                        }
                        i++;
                    }
                }
                if (!done && i < blocks.size() && ticks % 10 == 0) {
                    plugin.msg().actionBar(p, "build.breaking", "done", i, "total", blocks.size());
                }
                if (done || i >= blocks.size()) {
                    cancel();
                    busy.remove(id);
                    stop.remove(id);
                    if (i < blocks.size() && p.isOnline()) {
                        p.sendBlockDamage(blocks.get(i).getLocation(), 0f); // stopped half way: no crack left behind
                    }
                    if (creative) {
                        if (!changes.isEmpty()) {
                            remember(p, s, new Operation(w.getName(), changes, List.of(), List.of(), false));
                            w.playSound(p.getLocation(), Sound.BLOCK_STONE_BREAK, 0.8f, 1f);
                        }
                        if (p.isOnline()) {
                            plugin.msg().actionBar(p, "build.broken", "count", broken);
                        }
                    } else if (p.isOnline()) {
                        plugin.msg().send(p, blocked > 0 ? "build.broken-some" : "build.broken-survival", "count", broken,
                                "blocked", blocked);
                    }
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** Something a shape break takes: no air, bedrock or Lumina light (and in survival no water or lava). */
    private boolean breakable(Block b, boolean creative) {
        Material m = b.getType();
        return !m.isAir() && m.getHardness() >= 0 && (creative || !b.isLiquid())
                && !(m == Material.LIGHT && plugin.lights().at(b, null) != null);
    }

    /** One block of a creative shape break: nothing drops, and it's remembered for undo. */
    private boolean breakCreative(Player p, Block b, List<Change> changes) {
        if (!mayBreak(p, b)) {
            return false;
        }
        BlockData before = b.getBlockData();
        b.setType(Material.AIR, true);
        changes.add(new Change(b.getX(), b.getY(), b.getZ(), before, b.getBlockData()));
        return true;
    }

    /**
     * Breaks one block for a survival player and puts it in their inventory as the block itself (like
     * Silk Touch: glass gives glass, stone gives stone), what a container held too. Like mining, a block
     * that needs a tool (stone needs a pickaxe) only comes back when you hold one; the tool wears.
     * Whatever doesn't fit lands at the player's feet.
     */
    private boolean breakInto(Player p, Block b) {
        BlockBreakEvent check = new BlockBreakEvent(b, p);
        check.setDropItems(false);
        Bukkit.getPluginManager().callEvent(check);
        if (check.isCancelled()) {
            return false;
        }
        ItemStack tool = p.getInventory().getItemInMainHand();
        ItemStack silk = tool.getType().isAir() ? new ItemStack(Material.STICK) : tool.clone();
        silk.addUnsafeEnchantment(org.bukkit.enchantments.Enchantment.SILK_TOUCH, 1);
        List<ItemStack> items = new ArrayList<>(b.getDrops(silk, p));
        boolean asBlock = !items.isEmpty();
        if (!asBlock) {
            items.addAll(b.getDrops(tool, p));
        }
        BlockState state = b.getState();
        if (state instanceof org.bukkit.block.Container container && !(state instanceof org.bukkit.block.ShulkerBox)) {
            org.bukkit.inventory.Inventory inv = state instanceof org.bukkit.block.Chest chest
                    ? chest.getBlockInventory() : container.getInventory();
            for (ItemStack it : inv.getContents()) {
                if (it != null && !it.getType().isAir()) {
                    items.add(it.clone());
                }
            }
            inv.clear(); // so they don't spill out as well
        }
        b.setType(Material.AIR, true);
        for (ItemStack it : items) {
            give(p, it);
        }
        if (!asBlock && check.getExpToDrop() > 0) {
            p.giveExp(check.getExpToDrop());
        }
        p.setExhaustion(p.getExhaustion() + 0.005f);
        wear(p, tool, b);
        return true;
    }

    /** One use of the tool, like mining (Unbreaking makes that less likely). */
    private static void wear(Player p, ItemStack tool, Block b) {
        if (tool == null || tool.getType().isAir() || tool.getType().getMaxDurability() <= 0
                || !(tool.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta) || meta.isUnbreakable()) {
            return;
        }
        int unbreaking = tool.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.UNBREAKING);
        if (unbreaking > 0 && Math.random() >= 1.0 / (unbreaking + 1)) {
            return;
        }
        meta.setDamage(meta.getDamage() + 1);
        if (meta.getDamage() >= tool.getType().getMaxDurability()) {
            tool.setAmount(0);
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 1f);
        } else {
            tool.setItemMeta(meta);
        }
    }

    private void report(Player p, int[] stats) {
        if (stats[2] > 0) {
            plugin.msg().send(p, "build.ran-out", "count", stats[0]);
        } else if (stats[1] > 0) {
            plugin.msg().send(p, "build.some-not-allowed", "count", stats[0], "blocked", stats[1]);
        } else {
            plugin.msg().actionBar(p, "build.placed", "count", stats[0]);
        }
    }

    private void remember(Player p, BuildSession s, Operation op) {
        s.undo.push(op);
        while (s.undo.size() > history) {
            s.undo.removeLast();
        }
        s.redo.clear();
    }

    // ------------------------------------------------------------------ survival: items

    private boolean has(Player p, Material m) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && it.getType() == m && it.getAmount() > 0 && plugin.lightItems().typeOf(it) == null) {
                return true;
            }
        }
        return false;
    }

    private boolean take(Player p, Material m) {
        PlayerInventory inv = p.getInventory();
        ItemStack hand = inv.getItemInMainHand();
        if (hand.getType() == m && hand.getAmount() > 0) {
            hand.setAmount(hand.getAmount() - 1);
            return true;
        }
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && it.getType() == m && it.getAmount() > 0 && plugin.lightItems().typeOf(it) == null) {
                it.setAmount(it.getAmount() - 1);
                return true;
            }
        }
        return false;
    }

    private boolean hasLight(Player p, LightModel.Type type) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && plugin.lightItems().typeOf(it) == type) {
                return true;
            }
        }
        return false;
    }

    private void takeLight(Player p, LightModel.Type type) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && plugin.lightItems().typeOf(it) == type) {
                it.setAmount(it.getAmount() - 1);
                return;
            }
        }
    }

    private static void give(Player p, ItemStack item) {
        for (ItemStack left : p.getInventory().addItem(item).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    // ------------------------------------------------------------------ undo and redo

    public void undo(Player p) {
        BuildSession s = session(p);
        Operation op = s.undo.poll();
        if (op == null) {
            plugin.msg().send(p, "build.nothing-to-undo");
            return;
        }
        World w = Bukkit.getWorld(op.world());
        if (w == null || busy.contains(p.getUniqueId())) {
            s.undo.push(op);
            return;
        }
        boolean refund = op.survival() && p.getGameMode() != GameMode.CREATIVE;
        for (LightChange lc : op.lights()) {
            for (LightManager.Light l : plugin.lights().lights()) {
                if (l.id() == lc.id()) {
                    plugin.lights().remove(List.of(l));
                    if (refund) {
                        LightModel.Type t = LightModel.TYPES.get(lc.type());
                        if (t != null) {
                            give(p, plugin.lightItems().item(t, 1));
                        }
                    }
                    break;
                }
            }
        }
        for (UUID u : op.entities()) {
            Entity e = Bukkit.getEntity(u);
            if (e != null) {
                e.remove();
            }
        }
        List<Change> back = new ArrayList<>(op.changes());
        java.util.Collections.reverse(back);
        int[] count = new int[1];
        job(p, back, c -> {
            Block b = w.getBlockAt(c.x(), c.y(), c.z());
            if (b.getBlockData().equals(c.after())) {
                b.setBlockData(c.before(), true);
                count[0]++;
                if (refund && c.before().getMaterial().isAir() && c.after().getMaterial().isItem()) {
                    give(p, new ItemStack(c.after().getMaterial()));
                }
            }
            return true;
        }, () -> {
            s.redo.push(new Operation(op.world(), op.changes(), op.lights(), List.of(), op.survival()));
            plugin.msg().actionBar(p, "build.undone", "count", count[0] + op.lights().size());
        });
    }

    public void redo(Player p) {
        BuildSession s = session(p);
        Operation op = s.redo.poll();
        if (op == null) {
            plugin.msg().send(p, "build.nothing-to-redo");
            return;
        }
        World w = Bukkit.getWorld(op.world());
        if (w == null || busy.contains(p.getUniqueId())) {
            s.redo.push(op);
            return;
        }
        boolean survival = p.getGameMode() != GameMode.CREATIVE;
        List<LightChange> lights = new ArrayList<>();
        for (LightChange lc : op.lights()) {
            LightModel.Type t = LightModel.TYPES.get(lc.type());
            if (t == null || (survival && !hasLight(p, t))) {
                continue;
            }
            Block spot = w.getBlockAt(lc.x(), lc.y(), lc.z());
            LightManager.Result r = plugin.lights().place(t.name(), LightManager.DEFAULT_LEVEL, 1,
                    spot.getRelative(lc.face().getOppositeFace()), lc.face(), BlockTurn.horizontal(p.getLocation().getYaw()), true);
            if (r.key().equals("lights.placed")) {
                if (survival) {
                    takeLight(p, t);
                }
                LightManager.Light l = plugin.lights().at(spot, LightModel.Face.valueOf(lc.face().name()));
                if (l != null) {
                    lights.add(new LightChange(lc.x(), lc.y(), lc.z(), lc.face(), lc.type(), l.id()));
                }
            }
        }
        List<Change> done = new ArrayList<>();
        job(p, op.changes(), c -> {
            Block b = w.getBlockAt(c.x(), c.y(), c.z());
            if (!b.getBlockData().equals(c.before())) {
                return true;
            }
            Material m = c.after().getMaterial();
            if (survival && !m.isAir()) {
                if (!op.survival() || !take(p, m)) {
                    return true;
                }
            }
            b.setBlockData(c.after(), true);
            done.add(c);
            return true;
        }, () -> {
            s.undo.push(new Operation(op.world(), done, lights, List.of(), survival));
            plugin.msg().actionBar(p, "build.redone", "count", done.size() + lights.size());
        });
    }

    // ------------------------------------------------------------------ clipboard

    public void startCopy(Player p) {
        BuildSession s = session(p);
        s.points.clear();
        s.task = Task.COPY;
        plugin.msg().send(p, "build.copy-start");
    }

    public void startPaste(Player p) {
        BuildSession s = session(p);
        if (s.clipboard == null) {
            plugin.msg().send(p, "build.clipboard-empty");
            return;
        }
        s.points.clear();
        s.pasteAt = null;
        s.task = s.task == Task.PASTE ? Task.BUILD : Task.PASTE;
        s.previewKey = "";
        plugin.msg().send(p, s.task == Task.PASTE ? "build.paste-start" : "build.paste-stop");
    }

    public void rotateClipboard(Player p) {
        BuildSession s = session(p);
        if (s.clipboard == null) {
            plugin.msg().send(p, "build.clipboard-empty");
            return;
        }
        Clipboard old = s.clipboard;
        // a mirrored copy turns the other way round inside, so on screen it still turns clockwise
        s.clipboard = old.with(old.turns() + (old.mirrored() ? 3 : 1), old.flipX(), old.flipZ());
        keepPlace(s, old);
        s.previewKey = "";
        plugin.msg().actionBar(p, "build.rotated", "deg", 90);
    }

    /** Flips the clipboard left-right, as you look at it now. A pinned copy stays where it is. */
    public void flipClipboard(Player p) {
        BuildSession s = session(p);
        if (s.clipboard == null) {
            plugin.msg().send(p, "build.clipboard-empty");
            return;
        }
        Clipboard old = s.clipboard;
        BlockFace facing = BlockTurn.horizontal(p.getLocation().getYaw());
        boolean eastWest = facing == BlockFace.NORTH || facing == BlockFace.SOUTH; // left-right is east-west then
        s.clipboard = old.with(old.turns(), old.flipX() ^ eastWest, old.flipZ() ^ !eastWest);
        keepPlace(s, old);
        if (s.task != Task.PASTE) {
            s.task = Task.PASTE;
            s.points.clear();
        }
        s.previewKey = "";
        plugin.msg().actionBar(p, "build.flipped");
    }

    /**
     * Mirror left / right: a mirrored copy of what was copied, right against its left or right side (as
     * you look now), pinned there so you see it first. Right-click to build it; left-click pushes it 1
     * block (for a shared middle row), sneak + right-click lets go.
     */
    public void mirrorPaste(Player p, boolean left) {
        BuildSession s = session(p);
        Clipboard c = s.clipboard;
        if (c == null) {
            plugin.msg().send(p, "build.clipboard-empty");
            return;
        }
        if (c.from() == null || !p.getWorld().getName().equals(c.world())) {
            plugin.msg().send(p, "build.mirror-other-world");
            return;
        }
        char facing = BlockTurn.horizontal(p.getLocation().getYaw()).name().charAt(0);
        char side = PasteMath.side(facing, left);
        boolean fx = PasteMath.flipsX(side);
        s.clipboard = c.with(0, fx, !fx);
        s.pasteAt = PasteMath.mirrorOrigin(side, c.from(), c.min(), c.max());
        s.points.clear();
        s.task = Task.PASTE;
        s.previewKey = "";
        plugin.msg().send(p, left ? "build.mirror-left" : "build.mirror-right");
    }

    /** Moves a pinned copy 1 block the way you look (up or down when you look steeply), or back towards you. */
    private void nudge(Player p, BuildSession s, boolean towards) {
        float pitch = p.getLocation().getPitch();
        BlockFace dir = pitch > 60 ? BlockFace.DOWN : pitch < -60 ? BlockFace.UP : BlockTurn.horizontal(p.getLocation().getYaw());
        if (towards) {
            dir = dir.getOppositeFace();
        }
        s.pasteAt = new Pos(s.pasteAt.x() + dir.getModX(), s.pasteAt.y() + dir.getModY(), s.pasteAt.z() + dir.getModZ());
        s.previewKey = "";
        plugin.msg().actionBar(p, "build.paste-moved", "dir", dir.name().toLowerCase(java.util.Locale.ROOT));
    }

    // ------------------------------------------------------------------ prebuilt buildings

    /** Picks a prebuilt: it goes on the clipboard and you paste it like a copy (point, pin, drag, build). */
    public void startPrebuilt(Player p, String key) {
        Prebuilt pb = Prebuilt.get(key, plugin.getLogger());
        if (pb == null) {
            plugin.msg().send(p, "build.prebuilt-unknown", "name", key, "list", String.join(", ", Prebuilt.keys()));
            return;
        }
        BuildSession s = session(p);
        s.clipboard = new Clipboard(pb.blocks, List.of(), 0, false, false, p.getWorld().getName(), null, null, null, pb);
        s.points.clear();
        s.task = Task.PASTE;
        s.pasteAt = null;
        s.dragAxis = 0;
        s.confirmUntil = 0;
        s.previewKey = "";
        plugin.msg().send(p, "build.prebuilt-picked", "name", pb.name, "x", pb.sizeX, "y", pb.sizeY, "z", pb.sizeZ,
                "count", pb.blocks.size(), "markers", pb.markers.size());
    }

    public void openPrebuilts(Player p) {
        PrebuiltMenu.open(plugin, p);
    }

    /** min x, y, z and max x, y, z (relative to the paste point) of the clipboard as it will be pasted. */
    private static int[] bounds(Clipboard c) {
        int[] r = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (Pos k : c.blocks().keySet()) {
            Pos q = PasteMath.place(k, c.turns(), c.flipX(), c.flipZ());
            r[0] = Math.min(r[0], q.x());
            r[1] = Math.min(r[1], q.y());
            r[2] = Math.min(r[2], q.z());
            r[3] = Math.max(r[3], q.x());
            r[4] = Math.max(r[4], q.y());
            r[5] = Math.max(r[5], q.z());
        }
        return r;
    }

    private Clipboard boundsOf; // the last clipboard measured (by identity: clipboards are big)
    private int[] boundsValue;

    private int[] cachedBounds(Clipboard c) {
        if (c != boundsOf) {
            boundsValue = bounds(c);
            boundsOf = c;
        }
        return boundsValue;
    }

    /** Big prebuilts: the edges of the box it fills (light blue glass) plus the frame it lines up with. */
    private void prebuiltOutline(BuildSession s, Pos at, Map<Pos, BlockData> want) {
        int[] r = cachedBounds(s.clipboard);
        Pos a = new Pos(at.x() + r[0], at.y() + r[1], at.z() + r[2]);
        Pos b = new Pos(at.x() + r[3], at.y() + r[4], at.z() + r[5]);
        List<Pos> edges = Shapes.shape(BuildMode.CUBE, List.of(a, new Pos(b.x(), a.y(), b.z()), b), Shapes.Fill.SKELETON,
                true, Axis.Y, previewMax);
        if (edges != null) {
            BlockData glass = Material.LIGHT_BLUE_STAINED_GLASS.createBlockData();
            for (Pos q : edges) {
                want.put(q, glass);
            }
        }
        prebuiltFrame(s, at, want);
        // the setup spots (lanes, tees, tables...) as little lime markers
        BlockData spot = Material.LIME_STAINED_GLASS.createBlockData();
        Clipboard c = s.clipboard;
        for (Prebuilt.Marker m : c.prebuilt().markers) {
            if (m.kind().equals("venue") || m.kind().equals("tee") || m.kind().equals("booth")) {
                Pos q = PasteMath.place(m.pos(), c.turns(), c.flipX(), c.flipZ());
                want.put(new Pos(at.x() + q.x(), at.y() + q.y() - 1, at.z() + q.z()), spot);
            }
        }
    }

    /**
     * A prebuilt made to go around something that is already there (the Civic Skyline hangout goes
     * around the station concourse) shows that thing's outline in white glass: line it up with the walls.
     */
    private void prebuiltFrame(BuildSession s, Pos at, Map<Pos, BlockData> want) {
        Clipboard c = s.clipboard;
        BlockData white = Material.WHITE_STAINED_GLASS.createBlockData();
        for (Prebuilt.Marker m : c.prebuilt().markers) {
            if (!m.kind().equals("frame")) {
                continue;
            }
            String[] d = m.data().split("\\|");
            Pos size = new Pos(Integer.parseInt(d[0]), Integer.parseInt(d[1]), Integer.parseInt(d[2]));
            Pos p1 = PasteMath.place(m.pos(), c.turns(), c.flipX(), c.flipZ());
            Pos p2 = PasteMath.place(new Pos(m.pos().x() + size.x(), m.pos().y() + size.y(), m.pos().z() + size.z()),
                    c.turns(), c.flipX(), c.flipZ());
            Pos a = new Pos(at.x() + Math.min(p1.x(), p2.x()), at.y() + p1.y(), at.z() + Math.min(p1.z(), p2.z()));
            Pos b = new Pos(at.x() + Math.max(p1.x(), p2.x()), at.y() + p2.y(), at.z() + Math.max(p1.z(), p2.z()));
            List<Pos> edges = Shapes.shape(BuildMode.CUBE, List.of(a, new Pos(b.x(), a.y(), b.z()), b), Shapes.Fill.SKELETON,
                    true, Axis.Y, previewMax);
            if (edges != null) {
                for (Pos q : edges) {
                    want.put(q, white);
                }
            }
        }
    }

    // ------------------------------------------------------------------ dragging a pinned copy along an axis

    private static Vector axisVector(char axis) {
        return switch (axis) {
            case 'x' -> new Vector(1, 0, 0);
            case 'y' -> new Vector(0, 1, 0);
            default -> new Vector(0, 0, 1);
        };
    }

    /** The bottom centre of the pinned copy (where the arrows start), and how long each arrow is. */
    private double[] gizmo(BuildSession s) {
        int[] r = cachedBounds(s.clipboard);
        Pos at = s.pasteAt;
        double cx = at.x() + (r[0] + r[3] + 1) / 2.0;
        double cy = at.y() + r[1];
        double cz = at.z() + (r[2] + r[5] + 1) / 2.0;
        double lx = (r[3] - r[0] + 1) / 2.0 + 3;
        double ly = (r[4] - r[1] + 1) + 3;
        double lz = (r[5] - r[2] + 1) / 2.0 + 3;
        return new double[]{cx, cy, cz, lx, ly, lz};
    }

    /**
     * Closest points between your line of sight (eye + s * dir) and an arrow (start + t * axis):
     * returns {distance between them, s, t}.
     */
    private static double[] closest(Vector eye, Vector dir, Vector start, Vector axis) {
        Vector w0 = eye.clone().subtract(start);
        double b = dir.dot(axis), d = dir.dot(w0), e = axis.dot(w0);
        double denom = 1 - b * b;
        if (denom < 1e-6) {
            return new double[]{Double.MAX_VALUE, 0, 0};
        }
        double sp = (b * e - d) / denom;
        double tp = (e - b * d) / denom;
        Vector a = eye.clone().add(dir.clone().multiply(sp));
        Vector q = start.clone().add(axis.clone().multiply(tp));
        return new double[]{a.distance(q), sp, tp};
    }

    /** The arrow you look at ('x', 'y' or 'z'), or 0. */
    private char handleAt(Player p, BuildSession s) {
        double[] g = gizmo(s);
        Vector start = new Vector(g[0], g[1] + 0.5, g[2]);
        Vector eye = p.getEyeLocation().toVector();
        Vector dir = p.getEyeLocation().getDirection().normalize();
        char best = 0;
        double bestDist = 0.9;
        for (char axis : new char[]{'x', 'y', 'z'}) {
            double len = axis == 'x' ? g[3] : axis == 'y' ? g[4] : g[5];
            double[] c = closest(eye, dir, start, axisVector(axis));
            boolean onArrow = axis == 'y' ? c[2] >= 0 && c[2] <= len : Math.abs(c[2]) <= len;
            if (c[1] > 0 && c[1] < reach(p, s) + 64 && onArrow && c[0] < bestDist) {
                best = axis;
                bestDist = c[0];
            }
        }
        return best;
    }

    private void startDrag(Player p, BuildSession s, char axis) {
        double[] g = gizmo(s);
        double[] c = closest(p.getEyeLocation().toVector(), p.getEyeLocation().getDirection().normalize(),
                new Vector(g[0], g[1] + 0.5, g[2]), axisVector(axis));
        s.dragAxis = axis;
        s.dragFrom = s.pasteAt;
        s.dragGrab = c[2];
        plugin.msg().send(p, "build.drag-start", "axis", String.valueOf(axis).toUpperCase(java.util.Locale.ROOT));
    }

    /** While dragging: the copy follows where you look, along the arrow you grabbed only. */
    private void drag(Player p, BuildSession s) {
        Pos from = s.dragFrom;
        int[] r = cachedBounds(s.clipboard);
        double cx = from.x() + (r[0] + r[3] + 1) / 2.0, cy = from.y() + r[1] + 0.5, cz = from.z() + (r[2] + r[5] + 1) / 2.0;
        double[] c = closest(p.getEyeLocation().toVector(), p.getEyeLocation().getDirection().normalize(),
                new Vector(cx, cy, cz), axisVector(s.dragAxis));
        if (c[0] == Double.MAX_VALUE || c[1] <= 0) {
            return;
        }
        int by = (int) Math.round(c[2] - s.dragGrab);
        by = Math.max(-512, Math.min(512, by));
        Pos to = switch (s.dragAxis) {
            case 'x' -> new Pos(from.x() + by, from.y(), from.z());
            case 'y' -> new Pos(from.x(), from.y() + by, from.z());
            default -> new Pos(from.x(), from.y(), from.z() + by);
        };
        if (!to.equals(s.pasteAt)) {
            s.pasteAt = to;
            s.previewKey = "";
        }
        plugin.msg().actionBar(p, "build.dragging", "axis", String.valueOf(s.dragAxis).toUpperCase(java.util.Locale.ROOT),
                "by", (by > 0 ? "+" : "") + by);
    }

    /** The three arrows on a pinned copy (only you see them): red X, green Y, blue Z. */
    private void handles(Player p, BuildSession s) {
        double[] g = gizmo(s);
        if (!p.getWorld().getName().equals(s.clipboard.world()) && s.clipboard.prebuilt() == null) {
            return;
        }
        double y0 = g[1] + 0.5;
        Color[] colors = {Color.fromRGB(240, 60, 60), Color.fromRGB(70, 220, 90), Color.fromRGB(60, 130, 255)};
        char[] axes = {'x', 'y', 'z'};
        for (int i = 0; i < 3; i++) {
            char axis = axes[i];
            boolean active = s.dragAxis == axis;
            Particle.DustOptions dust = new Particle.DustOptions(active ? Color.WHITE : colors[i], active ? 1.6f : 1.1f);
            double len = axis == 'x' ? g[3] : axis == 'y' ? g[4] : g[5];
            double from = axis == 'y' ? 0 : -len;
            Vector v = axisVector(axis);
            double step = Math.max(0.5, len / 40);
            for (double t = from; t <= len; t += step) {
                Location l = new Location(p.getWorld(), g[0] + v.getX() * t, y0 + v.getY() * t, g[2] + v.getZ() * t);
                p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, dust);
            }
            // arrow tips
            Location tip = new Location(p.getWorld(), g[0] + v.getX() * len, y0 + v.getY() * len, g[2] + v.getZ() * len);
            p.spawnParticle(Particle.DUST, tip, 6, 0.15, 0.15, 0.15, 0, new Particle.DustOptions(colors[i], 2f));
        }
    }

    /** Where a copy goes when you look at {@code target}: its bottom centre on that block. */
    private static Pos pasteOrigin(Clipboard c, Pos target) {
        return PasteMath.originFor(target, c.blocks().keySet(), c.turns(), c.flipX(), c.flipZ());
    }

    /** After turning or flipping a pinned copy: keep its bottom centre where it was. */
    private static void keepPlace(BuildSession s, Clipboard old) {
        if (s.pasteAt == null) {
            return;
        }
        Pos c = PasteMath.bottomCentre(old.blocks().keySet(), old.turns(), old.flipX(), old.flipZ());
        s.pasteAt = pasteOrigin(s.clipboard, new Pos(s.pasteAt.x() + c.x(), s.pasteAt.y() + c.y(), s.pasteAt.z() + c.z()));
    }

    private static boolean decorative(Entity e) {
        return (e instanceof ItemFrame || e instanceof Painting || e instanceof ArmorStand || e instanceof Display)
                && !e.getScoreboardTags().contains(LightManager.TAG) && !e.getScoreboardTags().contains("lumina_sign");
    }

    private void copy(Player p, BuildSession s) {
        Pos a = s.points.get(0);
        Pos b = s.points.get(1);
        s.points.clear();
        s.task = Task.BUILD;
        clearPreview(p, s);
        List<Pos> region = Shapes.region(a, b, maxBlocks(p) * 4);
        if (region == null) {
            plugin.msg().send(p, "build.too-big", "max", maxBlocks(p) * 4);
            return;
        }
        World w = p.getWorld();
        Map<Pos, BlockData> blocks = new LinkedHashMap<>();
        for (Pos q : region) {
            Block bl = w.getBlockAt(q.x(), q.y(), q.z());
            Material m = bl.getType();
            if (m.isAir() || m == Material.LIGHT || m == Material.STRUCTURE_VOID) {
                continue;
            }
            blocks.put(new Pos(q.x() - a.x(), q.y() - a.y(), q.z() - a.z()), bl.getBlockData());
        }
        List<EntityCopy> entities = new ArrayList<>();
        if (p.getGameMode() == GameMode.CREATIVE) {
            BoundingBox box = new BoundingBox(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()),
                    Math.max(a.x(), b.x()) + 1, Math.max(a.y(), b.y()) + 1, Math.max(a.z(), b.z()) + 1);
            for (Entity e : w.getNearbyEntities(box)) {
                if (!decorative(e)) {
                    continue;
                }
                EntitySnapshot snap = e.createSnapshot();
                if (snap != null) {
                    Location l = e.getLocation();
                    entities.add(new EntityCopy(l.getX() - a.x(), l.getY() - a.y(), l.getZ() - a.z(), l.getYaw(),
                            e instanceof Hanging h ? h.getFacing() : null, snap));
                }
            }
        }
        Pos min = new Pos(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
        Pos max = new Pos(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
        s.clipboard = new Clipboard(blocks, entities, 0, false, false, w.getName(), a, min, max, null);
        s.pasteAt = null;
        plugin.msg().send(p, "build.copied", "count", blocks.size(), "entities", entities.size());
    }

    /** The clipboard turned, at {@code at}: block positions (with their blocks, by index) and the copies. */
    private record PastePlan(List<BlockData> data, List<Placement> placements) {
    }

    private PastePlan pastePlan(BuildSession s, Pos at, int max) {
        Clipboard c = s.clipboard;
        List<Pos> shape = new ArrayList<>();
        List<BlockData> data = new ArrayList<>();
        for (Map.Entry<Pos, BlockData> e : c.blocks().entrySet()) {
            Pos r = PasteMath.place(e.getKey(), c.turns(), c.flipX(), c.flipZ());
            shape.add(new Pos(at.x() + r.x(), at.y() + r.y(), at.z() + r.z()));
            // turned first, then flipped (the same order as the positions)
            BlockData d = BlockTurn.transform(e.getValue(), false, false, false, c.turns());
            data.add(BlockTurn.transform(d, c.flipX(), false, c.flipZ(), 0));
        }
        List<Placement> pl = c.prebuilt() != null
                ? Shapes.transform(shape, new Shapes.Array(false, 1, 0, 0, 1), new Shapes.Mirror(false, false, false, null, false),
                        new Shapes.Radial(false, null, 4, false), max)
                : Shapes.transform(shape, s.array(), s.mirror(), s.radial(), max);
        return pl == null ? null : new PastePlan(data, pl);
    }

    private void paste(Player p, BuildSession s, Pos at) {
        Clipboard clip = s.clipboard; // as it is now (it can be turned while this is being built)
        Prebuilt pb = clip.prebuilt();
        int limit = pb != null ? prebuiltMax : maxBlocks(p);
        PastePlan plan = pastePlan(s, at, limit);
        clearPreview(p, s);
        if (plan == null) {
            plugin.msg().send(p, "build.too-big", "max", limit);
            return;
        }
        boolean survival = p.getGameMode() != GameMode.CREATIVE;
        World w = p.getWorld();
        Material offhand = p.getInventory().getItemInOffHand().getType();
        List<Change> changes = new ArrayList<>();
        int[] stats = new int[3];
        placing(p, plan.placements(), stats, pl -> {
            if (!inWorld(w, pl.pos().y())) {
                return true;
            }
            Block b = w.getBlockAt(pl.pos().x(), pl.pos().y(), pl.pos().z());
            BlockData data = BlockTurn.transform(plan.data().get(pl.src()), pl.mx(), pl.my(), pl.mz(), pl.turns());
            Material m = data.getMaterial();
            if (pb != null && !survival) {
                // a prebuilt in creative: it is cut out of whatever is there (not bedrock or Lumina lights)
                Material was = b.getType();
                if (was == Material.BEDROCK || (was == Material.LIGHT && plugin.lights().at(b, null) != null)
                        || b.getBlockData().equals(data) || (m.isAir() && was.isAir())) {
                    return true;
                }
                if (!mayPlace(p, b, BlockFace.UP, new ItemStack(m.isItem() && !m.isAir() ? m : Material.STONE))) {
                    stats[1]++;
                    return true;
                }
                BlockData before = b.getBlockData();
                b.setBlockData(data, false);
                changes.add(new Change(b.getX(), b.getY(), b.getZ(), before, b.getBlockData()));
                stats[0]++;
                return true;
            }
            if (m.isAir()) {
                return true; // survival: digging out the space is up to you
            }
            if (!replaceable(b, s.replace, survival, offhand)) {
                return true;
            }
            if (survival && (!m.isItem() || !has(p, m))) {
                stats[2]++;
                return true; // paste what you have; the rest is left out
            }
            if (!mayPlace(p, b, BlockFace.UP, new ItemStack(m.isItem() ? m : Material.STONE))) {
                stats[1]++;
                return true;
            }
            if (survival && !take(p, m)) {
                stats[2]++;
                return true;
            }
            BlockData before = b.getBlockData();
            b.setBlockData(data, false);
            changes.add(new Change(b.getX(), b.getY(), b.getZ(), before, b.getBlockData()));
            stats[0]++;
            return true;
        }, stopped -> {
            List<UUID> spawned = new ArrayList<>();
            if (!survival && !stopped) { // decorations only with a whole paste
                int turns = clip.turns();
                for (EntityCopy e : clip.entities()) {
                    double dx = e.dx() - 0.5, dz = e.dz() - 0.5;
                    for (int i = 0; i < turns; i++) {
                        double t = dx;
                        dx = -dz;
                        dz = t;
                    }
                    float yaw = e.yaw() + 90f * turns;
                    if (clip.flipX()) {
                        dx = -dx;
                        yaw = -yaw;
                    }
                    if (clip.flipZ()) {
                        dz = -dz;
                        yaw = 180f - yaw;
                    }
                    Location l = new Location(w, at.x() + dx + 0.5, at.y() + e.dy(), at.z() + dz + 0.5, yaw, 0f);
                    try {
                        Entity spawnedEntity = e.snapshot().createEntity(l);
                        if (spawnedEntity instanceof Hanging h && e.facing() != null) {
                            BlockFace f = BlockTurn.face(e.facing(), false, false, false, turns);
                            h.setFacingDirection(BlockTurn.face(f, clip.flipX(), false, clip.flipZ(), 0), true);
                        }
                        spawned.add(spawnedEntity.getUniqueId());
                    } catch (RuntimeException ignored) {
                        // no room for it there
                    }
                }
            }
            if (!changes.isEmpty() || !spawned.isEmpty()) {
                remember(p, s, new Operation(w.getName(), changes, List.of(), spawned, survival));
            }
            plugin.msg().send(p, stats[2] > 0 ? "build.pasted-missing" : "build.pasted", "count", stats[0],
                    "missing", stats[2], "entities", spawned.size());
            if (pb != null && !stopped && p.isOnline()) {
                // make it work: venues, holes, lights, shelves, booths, signs, apartments
                Bukkit.getScheduler().runTaskLater(plugin, () -> new PrebuiltSetup(plugin).apply(p, w, clip, at), 2L);
            }
        });
    }

    // ------------------------------------------------------------------ preview (only the builder sees it)

    private void previewAll() {
        tick++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            BuildSession s = sessions.get(p.getUniqueId());
            if (s == null) {
                continue;
            }
            try {
                if (tick % 5 == 0) {
                    syncReach(p, s); // mode, game mode, permission or reach changed: the outline follows
                }
                if (s.task == Task.PASTE && s.pasteAt != null && s.clipboard != null) {
                    if (s.dragAxis != 0) {
                        drag(p, s);
                    }
                    if (tick % 2 == 0) {
                        handles(p, s);
                    }
                }
                preview(p, s);
                outline(p, s);
                if (tick % 5 == 0 && s.showPlanes) {
                    planes(p, s);
                }
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Build preview for " + p.getName() + ": " + e);
                clearPreview(p, s);
            }
        }
    }

    private void preview(Player p, BuildSession s) {
        if (!s.preview || !p.hasPermission(PERMISSION) || !canBuild(p) || busy.contains(p.getUniqueId())
                || (s.task == Task.BUILD && s.mode == BuildMode.DISABLE)) {
            clearPreview(p, s);
            return;
        }
        Source src = source(p, s);
        Map<Pos, BlockData> want = new HashMap<>();
        String key;
        if (s.task == Task.PASTE && s.clipboard != null) {
            Clipboard c = s.clipboard;
            // pinned: where it was pinned; otherwise it sits on the block you look at, centred
            Pos target = s.pasteAt != null ? null : firstTarget(p, s, false, null);
            Pos at = s.pasteAt != null ? s.pasteAt : target == null ? null : pasteOrigin(c, target);
            key = "paste" + at + c.turns() + c.flipX() + c.flipZ() + (s.pasteAt != null) + s.save();
            if (key.equals(s.previewKey)) {
                return;
            }
            if (at != null) {
                PastePlan plan = c.prebuilt() != null && c.blocks().size() > previewMax ? null : pastePlan(s, at, previewMax);
                if (plan == null && c.prebuilt() != null) {
                    prebuiltOutline(s, at, want); // too big to show block by block: its outline and what it lines up with
                } else if (plan == null) {
                    plugin.msg().actionBar(p, "build.too-big-preview");
                } else {
                    for (Placement pl : plan.placements()) {
                        BlockData d = BlockTurn.transform(plan.data().get(pl.src()), pl.mx(), pl.my(), pl.mz(), pl.turns());
                        if (!d.getMaterial().isAir()) {
                            want.put(pl.pos(), d);
                        }
                    }
                    if (c.prebuilt() != null) {
                        prebuiltFrame(s, at, want);
                    }
                }
            }
        } else if (s.task == Task.COPY) {
            Pos at = firstTarget(p, s, true, null);
            key = "copy" + s.points + at;
            if (key.equals(s.previewKey)) {
                return;
            }
            if (at != null) {
                Pos from = s.points.isEmpty() ? at : s.points.get(0);
                List<Pos> edges = Shapes.shape(BuildMode.CUBE, List.of(from, new Pos(at.x(), from.y(), at.z()), at),
                        Shapes.Fill.SKELETON, true, Axis.Y, previewMax);
                if (edges != null) {
                    BlockData glass = Material.LIME_STAINED_GLASS.createBlockData();
                    for (Pos q : edges) {
                        want.put(q, glass);
                    }
                }
            }
        } else {
            if (src == null && !s.breaking) {
                clearPreview(p, s);
                return;
            }
            Pos cand = s.points.size() < Math.max(1, s.mode.clicks) ? candidate(p, s, src) : null;
            key = s.points + "|" + cand + "|" + s.breaking + "|" + plane(p, s) + "|" + s.save() + "|"
                    + (src == null ? "" : src.block() + "" + src.random() + src.light() + BlockTurn.horizontal(p.getLocation().getYaw()));
            if (key.equals(s.previewKey)) {
                return;
            }
            List<Placement> plan = plan(p, s, src, true, previewMax);
            if (plan == null) {
                plugin.msg().actionBar(p, "build.too-big-preview");
            } else {
                World w = p.getWorld();
                boolean survival = p.getGameMode() != GameMode.CREATIVE;
                Material offhand = p.getInventory().getItemInOffHand().getType();
                BlockFace clicked = s.points.isEmpty() ? lookFace(p, s) : s.firstFace;
                BlockData single = src != null && src.block() != null ? BlockTurn.placed(src.block().createBlockData(), p, clicked) : null;
                BlockData red = Material.RED_STAINED_GLASS.createBlockData();
                BlockData lightGhost = Material.LIGHT_BLUE_STAINED_GLASS.createBlockData();
                int[] ys = src != null && src.texture() != null ? yRange(plan) : null;
                for (Placement pl : plan) {
                    Pos q = pl.pos();
                    if (!inWorld(w, q.y()) || !w.isChunkLoaded(q.x() >> 4, q.z() >> 4)) {
                        continue; // far shapes: never load chunks just for a preview
                    }
                    Block b = w.getBlockAt(q.x(), q.y(), q.z());
                    if (s.breaking) {
                        if (!b.getType().isAir()) {
                            want.put(q, red);
                        }
                        continue;
                    }
                    if (src.light() != null) {
                        if (b.getType().isAir() || b.getType() == Material.LIGHT) {
                            want.put(q, lightGhost);
                        }
                        continue;
                    }
                    if (!replaceable(b, s.replace, survival, offhand)) {
                        continue;
                    }
                    BlockData d;
                    if (src.texture() != null) {
                        d = BlockTurn.placed(src.texture().at(q, ys[0], ys[1]).createBlockData(), p, clicked);
                    } else if (src.random() != null) {
                        Material m = src.random().get(Math.floorMod(q.hashCode(), src.random().size()));
                        d = BlockTurn.placed(m.createBlockData(), p, clicked);
                    } else {
                        d = single;
                    }
                    want.put(q, BlockTurn.transform(d, pl.mx(), pl.my(), pl.mz(), pl.turns()));
                }
                if (!s.points.isEmpty()) {
                    plugin.msg().actionBar(p, "build.preview-count", "mode", s.mode.title, "n", s.points.size() + 1,
                            "of", s.mode.clicks, "what", plugin.msg().get("build.point-" + pointName(s.mode, s.points.size())),
                            "count", want.size());
                }
            }
        }
        s.previewKey = key;
        show(p, s, want);
    }

    private BlockFace lookFace(Player p, BuildSession s) {
        RayTraceResult r = look(p, s);
        return r == null || r.getHitBlockFace() == null ? BlockFace.UP : r.getHitBlockFace();
    }

    /** Sends the player the ghost blocks that changed, and the real blocks where ghosts went away. */
    private void show(Player p, BuildSession s, Map<Pos, BlockData> want) {
        World w = p.getWorld();
        if (s.previewWorld != null && !s.previewWorld.equals(w.getName())) {
            s.previewed.clear();
        }
        List<BlockState> send = new ArrayList<>();
        want.keySet().removeIf(q -> !w.isChunkLoaded(q.x() >> 4, q.z() >> 4));
        for (Map.Entry<Pos, BlockData> old : s.previewed.entrySet()) {
            if (!want.containsKey(old.getKey()) && w.isChunkLoaded(old.getKey().x() >> 4, old.getKey().z() >> 4)) {
                send.add(w.getBlockAt(old.getKey().x(), old.getKey().y(), old.getKey().z()).getState());
            }
        }
        List<Map.Entry<Pos, BlockData>> single = new ArrayList<>();
        for (Map.Entry<Pos, BlockData> e : want.entrySet()) {
            BlockData was = s.previewed.get(e.getKey());
            if (was != null && was.equals(e.getValue())) {
                continue;
            }
            try {
                BlockState st = w.getBlockAt(e.getKey().x(), e.getKey().y(), e.getKey().z()).getState();
                st.setBlockData(e.getValue());
                send.add(st);
            } catch (RuntimeException ex) {
                single.add(e);
            }
        }
        s.previewed.clear();
        s.previewed.putAll(want);
        s.previewWorld = w.getName();
        if (!send.isEmpty()) {
            p.sendBlockChanges(send);
        }
        for (Map.Entry<Pos, BlockData> e : single) {
            p.sendBlockChange(new Location(w, e.getKey().x(), e.getKey().y(), e.getKey().z()), e.getValue());
        }
    }

    void clearPreview(Player p, BuildSession s) {
        s.previewKey = "";
        if (s.previewed.isEmpty()) {
            return;
        }
        World w = Bukkit.getWorld(s.previewWorld == null ? p.getWorld().getName() : s.previewWorld);
        if (w != null && w.equals(p.getWorld())) {
            List<BlockState> send = new ArrayList<>();
            for (Pos q : s.previewed.keySet()) {
                if (w.isChunkLoaded(q.x() >> 4, q.z() >> 4)) {
                    send.add(w.getBlockAt(q.x(), q.y(), q.z()).getState());
                }
            }
            p.sendBlockChanges(send);
        }
        s.previewed.clear();
    }

    /** Coloured dots where the mirror planes and the radial centre are (red x, green y, blue z, gold radial). */
    private void planes(Player p, BuildSession s) {
        if (s.mirror().on()) {
            Pos c = s.mirrorCenter;
            double off = s.mirrorEven ? 1.0 : 0.5;
            for (int i = -6; i <= 6; i++) {
                for (int j = -6; j <= 6; j += 3) {
                    if (s.mirrorX) {
                        dot(p, c.x() + off, c.y() + 0.5 + i, c.z() + 0.5 + j, Color.RED);
                    }
                    if (s.mirrorY) {
                        dot(p, c.x() + 0.5 + i, c.y() + off, c.z() + 0.5 + j, Color.LIME);
                    }
                    if (s.mirrorZ) {
                        dot(p, c.x() + 0.5 + i, c.y() + 0.5 + j, c.z() + off, Color.AQUA);
                    }
                }
            }
        }
        if (s.radialOn && s.radialCenter != null) {
            Pos c = s.radialCenter;
            for (int i = -6; i <= 6; i++) {
                dot(p, c.x() + 0.5, c.y() + 0.5 + i, c.z() + 0.5, Color.ORANGE);
            }
        }
        if (s.arrayOn && !s.points.isEmpty()) {
            Pos c = s.points.get(0);
            dot(p, c.x() + 0.5 + s.arrayX, c.y() + 0.5 + s.arrayY, c.z() + 0.5 + s.arrayZ, Color.YELLOW);
        }
    }

    private static void dot(Player p, double x, double y, double z, Color color) {
        if (p.getLocation().distanceSquared(new Location(p.getWorld(), x, y, z)) < 48 * 48) {
            p.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, new Particle.DustOptions(color, 1.2f));
        }
    }

    // ------------------------------------------------------------------ menu key, leaving

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof TextureMenu) {
            event.setCancelled(true); // nothing moves: blocks clicked in your inventory are only copied into the texture
            if (event.getWhoClicked() instanceof Player p && p.hasPermission(PERMISSION) && event.getClickedInventory() != null) {
                if (event.getClickedInventory() == event.getView().getTopInventory()) {
                    TextureMenu.click(plugin, this, p, event.getSlot(), event.getClick(), event.getView().getTopInventory());
                } else {
                    TextureMenu.add(plugin, this, p, event.getCurrentItem(), event.getView().getTopInventory());
                }
            }
            return;
        }
        if (event.getView().getTopInventory().getHolder() instanceof PrebuiltMenu menu) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p && event.getClickedInventory() == event.getView().getTopInventory()
                    && p.hasPermission(PERMISSION)) {
                menu.click(this, p, event.getSlot());
            }
            return;
        }
        if (!(event.getView().getTopInventory().getHolder() instanceof BuildMenu)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player p && event.getClickedInventory() == event.getView().getTopInventory()
                && p.hasPermission(PERMISSION)) {
            BuildMenu.click(plugin, this, p, event.getSlot(), event.getClick(), event.getView().getTopInventory());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuDrag(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BuildMenu
                || event.getView().getTopInventory().getHolder() instanceof PrebuiltMenu
                || event.getView().getTopInventory().getHolder() instanceof TextureMenu) {
            event.setCancelled(true);
        }
    }

    public void openMenu(Player p) {
        BuildMenu.open(plugin, p, session(p));
    }

    /** Opens the build menu next tick (from inside another menu's click). */
    public void openMenuLater(Player p) {
        Bukkit.getScheduler().runTask(plugin, () -> openMenu(p));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        syncReach(event.getPlayer(), existing(event.getPlayer()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        syncReach(event.getPlayer(), null); // never saved with the player: back to normal reach when leaving
        BuildSession s = sessions.remove(event.getPlayer().getUniqueId());
        if (s != null) {
            removeOutline(s);
        }
        busy.remove(event.getPlayer().getUniqueId());
        if (s != null) {
            s.previewed.clear();
        }
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent event) {
        BuildSession s = sessions.get(event.getPlayer().getUniqueId());
        if (s != null) {
            s.cancel();
            s.previewed.clear();
            s.previewKey = "";
            removeOutline(s);
        }
    }

    @EventHandler
    public void onGameMode(PlayerGameModeChangeEvent event) {
        Player p = event.getPlayer();
        BuildSession s = sessions.get(p.getUniqueId());
        if (s != null) {
            s.cancel();
            clearPreview(p, s);
            Bukkit.getScheduler().runTask(plugin, () -> syncReach(p, s)); // after the switch: creative and survival reach differ
        }
    }

    // ------------------------------------------------------------------ settings, from the menu and /build

    public void setMode(Player p, BuildMode mode) {
        BuildSession s = session(p);
        s.mode = mode;
        s.task = Task.BUILD;
        s.cancel();
        clearPreview(p, s);
        save(p, s);
        plugin.msg().actionBar(p, "build.mode", "mode", mode.title, "what", mode.description);
        if (s.textureOn && mode != BuildMode.DISABLE) {
            // texture mode: after picking a mode, choose the blocks and the pattern (next tick, after the click)
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    TextureMenu.open(plugin, p, s);
                }
            });
        }
    }

    public void openTextures(Player p) {
        TextureMenu.open(plugin, p, session(p));
    }

    public void cancel(Player p) {
        BuildSession s = session(p);
        if (busy.contains(p.getUniqueId())) {
            stop.add(p.getUniqueId());
        }
        s.cancel();
        if (s.task == Task.PASTE) {
            s.task = Task.BUILD;
        }
        clearPreview(p, s);
        plugin.msg().actionBar(p, "build.cancelled");
    }

    /** Where you stand, as a block: the centre for mirror and radial. */
    public static Pos here(Player p) {
        Location l = p.getLocation();
        return new Pos(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }
}
