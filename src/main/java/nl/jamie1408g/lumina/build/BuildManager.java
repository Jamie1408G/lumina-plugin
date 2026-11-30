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
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.RedstoneWire;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;
import org.bukkit.entity.ArmorStand;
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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Advanced Building: the building modes of the Effortless Structure mod, done on the server, so nobody
 * needs a mod. Pick a mode in the build menu (sneak + F, or /build), then right-click to place a
 * shape point by point, with a preview only you can see. Undo, redo, copy and paste, replace
 * modes, a randomizer, and array / mirror / radial copies, like the mod.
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
    private final Map<UUID, BuildSession> sessions = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private final Set<UUID> stop = new HashSet<>();
    private final Random random = new Random();
    private BukkitTask previewTask;
    private int tick;

    int maxBlocks = 5000;
    int reachCreative = 64;
    int reachSurvival = 8;
    int previewMax = 4096;
    int perTick = 2000;
    int history = 20;
    double survivalBreakSpeed = 1.0;

    final Schematics schematics;

    public BuildManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.settingsKey = new NamespacedKey(plugin, "build_settings");
        this.schematics = new Schematics(plugin);
    }

    public void load() {
        var c = plugin.getConfig();
        maxBlocks = Math.max(1, c.getInt("build.max-blocks", 5000));
        reachCreative = Math.max(5, c.getInt("build.max-reach-creative", 64));
        reachSurvival = Math.max(5, c.getInt("build.max-reach-survival", 8));
        previewMax = Math.max(0, c.getInt("build.preview-max-blocks", 4096));
        perTick = Math.max(100, c.getInt("build.blocks-per-tick", 2000));
        history = Math.max(1, c.getInt("build.undo-steps", 20));
        survivalBreakSpeed = Math.max(0.1, c.getDouble("build.survival-break-speed", 1.0));
        schematics.maxBlocks = Math.max(1000, c.getInt("build.max-schematic-blocks", 500_000));
        schematics.folder();
        if (previewTask != null) {
            previewTask.cancel();
        }
        previewTask = Bukkit.getScheduler().runTaskTimer(plugin, this::previewAll, 2L, 2L);
        QuickActions.install(plugin);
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
            }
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
    record Source(Material block, List<Material> random, List<Integer> weights, LightModel.Type light, ItemStack item) {
    }

    Source source(Player p, BuildSession s) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        LightModel.Type light = plugin.lightItems() == null ? null : plugin.lightItems().typeOf(hand);
        if (light != null) {
            return new Source(null, null, null, light, hand);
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
                return new Source(null, mats, weights, null, hand);
            }
        }
        if (buildable(hand.getType())) {
            return new Source(hand.getType(), null, null, null, hand);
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
        RayTraceResult r = p.rayTraceBlocks(reach(p, s), FluidCollisionMode.NEVER);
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
                && (p.getGameMode() == GameMode.CREATIVE || s.mode.clicks >= 2);
        boolean active = s.task != Task.BUILD || (s.mode != BuildMode.DISABLE && (src != null || (leftClick && breaks)));
        if (!active) {
            return;
        }
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            event.setCancelled(true);
            return;
        }
        if (a == Action.LEFT_CLICK_AIR) {
            if (busy.contains(p.getUniqueId())) {
                stop.add(p.getUniqueId()); // left-click in the air stops a slow (survival) break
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
            Pos at = firstTarget(p, s, false, null);
            if (at == null) {
                plugin.msg().actionBar(p, "build.look-at-block", "reach", reach(p, s));
                return;
            }
            paste(p, s, at);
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
            if (p.getGameMode() == GameMode.CREATIVE) {
                breakShape(p, plan);
            } else {
                breakSurvival(p, plan);
            }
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
        job(p, plan, pl -> {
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
            Material m = src.random() != null ? pick(src, p, survival) : src.block();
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
        }, () -> {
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

    private void breakShape(Player p, List<Placement> plan) {
        BuildSession s = session(p);
        World w = p.getWorld();
        List<Change> changes = new ArrayList<>();
        int[] stats = new int[3];
        job(p, plan, pl -> {
            if (!inWorld(w, pl.pos().y())) {
                return true;
            }
            Block b = w.getBlockAt(pl.pos().x(), pl.pos().y(), pl.pos().z());
            Material m = b.getType();
            if (m.isAir() || m.getHardness() < 0 || (m == Material.LIGHT && plugin.lights().at(b, null) != null)) {
                return true;
            }
            if (!mayBreak(p, b)) {
                stats[1]++;
                return true;
            }
            BlockData before = b.getBlockData();
            b.setType(Material.AIR, true);
            changes.add(new Change(b.getX(), b.getY(), b.getZ(), before, b.getBlockData()));
            stats[0]++;
            return true;
        }, () -> {
            if (!changes.isEmpty()) {
                remember(p, s, new Operation(w.getName(), changes, List.of(), List.of(), false));
                w.playSound(p.getLocation(), Sound.BLOCK_STONE_BREAK, 0.8f, 1f);
            }
            plugin.msg().actionBar(p, "build.broken", "count", stats[0]);
        });
    }

    /**
     * Breaking a shape in survival: with the tool in your hand (its drops, its wear, its enchantments),
     * and it takes as long as mining those blocks one by one (build.survival-break-speed: 2 = twice as
     * fast). Left-click in the air stops it. Can't be undone (the blocks dropped as items).
     */
    private void breakSurvival(Player p, List<Placement> plan) {
        UUID id = p.getUniqueId();
        World w = p.getWorld();
        List<Block> blocks = new ArrayList<>();
        for (Placement pl : plan) {
            if (!inWorld(w, pl.pos().y())) {
                continue;
            }
            Block b = w.getBlockAt(pl.pos().x(), pl.pos().y(), pl.pos().z());
            Material m = b.getType();
            if (!m.isAir() && !b.isLiquid() && m.getHardness() >= 0
                    && !(m == Material.LIGHT && plugin.lights().at(b, null) != null)) {
                blocks.add(b);
            }
        }
        if (blocks.isEmpty()) {
            return;
        }
        busy.add(id);
        stop.remove(id);
        new BukkitRunnable() {
            int i;
            int broken;
            int blocked;
            int ticks;
            double budget;

            @Override
            public void run() {
                ticks++;
                boolean done = !p.isOnline() || p.getGameMode() != GameMode.SURVIVAL || stop.remove(id)
                        || !p.getWorld().equals(w);
                budget += survivalBreakSpeed;
                int n = 0;
                while (!done && i < blocks.size() && n < perTick) {
                    Block b = blocks.get(i);
                    Material m = b.getType();
                    if (m.isAir() || b.isLiquid() || m.getHardness() < 0) {
                        i++;
                        continue;
                    }
                    float speed = b.getBreakSpeed(p);
                    if (speed <= 0) {
                        i++;
                        blocked++;
                        continue;
                    }
                    double cost = Math.ceil(1.0 / speed);
                    if (budget < cost) {
                        p.sendBlockDamage(b.getLocation(), (float) Math.min(0.99, budget / cost));
                        break;
                    }
                    budget -= cost;
                    if (breakInto(p, b)) {
                        broken++;
                    } else {
                        blocked++;
                    }
                    i++;
                    n++;
                }
                if (!done && ticks % 10 == 0) {
                    plugin.msg().actionBar(p, "build.breaking", "done", i, "total", blocks.size());
                }
                if (done || i >= blocks.size()) {
                    cancel();
                    busy.remove(id);
                    stop.remove(id);
                    if (p.isOnline()) {
                        plugin.msg().send(p, blocked > 0 ? "build.broken-some" : "build.broken-survival", "count", broken,
                                "blocked", blocked);
                    }
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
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
        s.clipboard = new Clipboard(s.clipboard.blocks(), s.clipboard.entities(), (s.clipboard.turns() + 1) % 4);
        s.previewKey = "";
        plugin.msg().actionBar(p, "build.rotated", "deg", s.clipboard.turns() * 90);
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
        s.clipboard = new Clipboard(blocks, entities, 0);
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
            Pos r = turn(e.getKey(), c.turns());
            shape.add(new Pos(at.x() + r.x(), at.y() + r.y(), at.z() + r.z()));
            data.add(BlockTurn.transform(e.getValue(), false, false, false, c.turns()));
        }
        List<Placement> pl = Shapes.transform(shape, s.array(), s.mirror(), s.radial(), max);
        return pl == null ? null : new PastePlan(data, pl);
    }

    /** Turns a position clockwise (seen from above) around 0,0. */
    private static Pos turn(Pos p, int turns) {
        int x = p.x(), z = p.z();
        for (int i = 0; i < turns; i++) {
            int t = x;
            x = -z;
            z = t;
        }
        return new Pos(x, p.y(), z);
    }

    private void paste(Player p, BuildSession s, Pos at) {
        PastePlan plan = pastePlan(s, at, maxBlocks(p));
        clearPreview(p, s);
        if (plan == null) {
            plugin.msg().send(p, "build.too-big", "max", maxBlocks(p));
            return;
        }
        boolean survival = p.getGameMode() != GameMode.CREATIVE;
        World w = p.getWorld();
        Material offhand = p.getInventory().getItemInOffHand().getType();
        List<Change> changes = new ArrayList<>();
        int[] stats = new int[3];
        job(p, plan.placements(), pl -> {
            if (!inWorld(w, pl.pos().y())) {
                return true;
            }
            Block b = w.getBlockAt(pl.pos().x(), pl.pos().y(), pl.pos().z());
            if (!replaceable(b, s.replace, survival, offhand)) {
                return true;
            }
            BlockData data = BlockTurn.transform(plan.data().get(pl.src()), pl.mx(), pl.my(), pl.mz(), pl.turns());
            Material m = data.getMaterial();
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
        }, () -> {
            List<UUID> spawned = new ArrayList<>();
            if (!survival) {
                int turns = s.clipboard.turns();
                for (EntityCopy e : s.clipboard.entities()) {
                    double dx = e.dx() - 0.5, dz = e.dz() - 0.5;
                    for (int i = 0; i < turns; i++) {
                        double t = dx;
                        dx = -dz;
                        dz = t;
                    }
                    Location l = new Location(w, at.x() + dx + 0.5, at.y() + e.dy(), at.z() + dz + 0.5, e.yaw() + 90f * turns, 0f);
                    try {
                        Entity spawnedEntity = e.snapshot().createEntity(l);
                        if (spawnedEntity instanceof Hanging h && e.facing() != null) {
                            h.setFacingDirection(BlockTurn.face(e.facing(), false, false, false, turns), true);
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
                preview(p, s);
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
            Pos at = firstTarget(p, s, false, null);
            key = "paste" + at + s.clipboard.turns() + s.save();
            if (key.equals(s.previewKey)) {
                return;
            }
            if (at != null) {
                PastePlan plan = pastePlan(s, at, previewMax);
                if (plan == null) {
                    plugin.msg().actionBar(p, "build.too-big-preview");
                } else {
                    for (Placement pl : plan.placements()) {
                        want.put(pl.pos(), BlockTurn.transform(plan.data().get(pl.src()), pl.mx(), pl.my(), pl.mz(), pl.turns()));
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
                for (Placement pl : plan) {
                    Pos q = pl.pos();
                    if (!inWorld(w, q.y())) {
                        continue;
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
                    if (src.random() != null) {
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
        RayTraceResult r = p.rayTraceBlocks(reach(p, s), FluidCollisionMode.NEVER);
        return r == null || r.getHitBlockFace() == null ? BlockFace.UP : r.getHitBlockFace();
    }

    /** Sends the player the ghost blocks that changed, and the real blocks where ghosts went away. */
    private void show(Player p, BuildSession s, Map<Pos, BlockData> want) {
        World w = p.getWorld();
        if (s.previewWorld != null && !s.previewWorld.equals(w.getName())) {
            s.previewed.clear();
        }
        List<BlockState> send = new ArrayList<>();
        for (Map.Entry<Pos, BlockData> old : s.previewed.entrySet()) {
            if (!want.containsKey(old.getKey())) {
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
                send.add(w.getBlockAt(q.x(), q.y(), q.z()).getState());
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
        if (s.schematic != null && s.schematicOrigin != null && p.getWorld().getName().equals(s.schematicWorld)) {
            outline(p, s);
        }
    }

    /** The schematic's box in white dots, so you see where it will be built. */
    private void outline(Player p, BuildSession s) {
        Schematics.Loaded l;
        try {
            l = schematics.load(s.schematic);
        } catch (IOException e) {
            return;
        }
        Litematic lit = l.lit();
        int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (int[] c : new int[][]{{lit.minX, lit.minZ}, {lit.maxX, lit.minZ}, {lit.minX, lit.maxZ}, {lit.maxX, lit.maxZ}}) {
            int[] w = where(s, c[0], 0, c[1]);
            x0 = Math.min(x0, w[0]);
            x1 = Math.max(x1, w[0]);
            z0 = Math.min(z0, w[2]);
            z1 = Math.max(z1, w[2]);
        }
        double ax = x0, bx = x1 + 1, az = z0, bz = z1 + 1;
        double ay = s.schematicOrigin.y() + lit.minY, by = s.schematicOrigin.y() + lit.maxY + 1;
        if (p.getLocation().distanceSquared(new Location(p.getWorld(), (ax + bx) / 2, (ay + by) / 2, (az + bz) / 2))
                > Math.pow(96 + Math.max(bx - ax, bz - az), 2)) {
            return;
        }
        double perimeter = 4 * ((bx - ax) + (by - ay) + (bz - az));
        double step = Math.max(1, perimeter / 240);
        Color c = Color.WHITE;
        for (double t = 0; t <= bx - ax; t += step) {
            for (double[] yz : new double[][]{{ay, az}, {ay, bz}, {by, az}, {by, bz}}) {
                dot(p, ax + t, yz[0], yz[1], c);
            }
        }
        for (double t = 0; t <= bz - az; t += step) {
            for (double[] xy : new double[][]{{ax, ay}, {bx, ay}, {ax, by}, {bx, by}}) {
                dot(p, xy[0], xy[1], az + t, c);
            }
        }
        for (double t = 0; t <= by - ay; t += step) {
            for (double[] xz : new double[][]{{ax, az}, {bx, az}, {ax, bz}, {bx, bz}}) {
                dot(p, xz[0], ay + t, xz[1], c);
            }
        }
    }

    private static void dot(Player p, double x, double y, double z, Color color) {
        if (p.getLocation().distanceSquared(new Location(p.getWorld(), x, y, z)) < 64 * 64) {
            p.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, new Particle.DustOptions(color, 1.2f));
        }
    }

    // ------------------------------------------------------------------ menu key, leaving

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(org.bukkit.event.inventory.InventoryClickEvent event) {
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
        if (event.getView().getTopInventory().getHolder() instanceof BuildMenu) {
            event.setCancelled(true);
        }
    }

    public void openMenu(Player p) {
        BuildMenu.open(plugin, p, session(p));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player p = event.getPlayer();
        if (!p.hasPermission(PERMISSION)) {
            return;
        }
        if (!p.isSneaking()) {
            // F with a schematic chosen: build its next part
            BuildSession s = existing(p);
            if (s != null && s.schematic != null && s.schematicKey && canBuild(p)) {
                event.setCancelled(true);
                schematicStep(p);
            }
            return;
        }
        BuildSession s = session(p);
        if (!s.menuKey) {
            return;
        }
        event.setCancelled(true);
        BuildMenu.open(plugin, p, s);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        BuildSession s = sessions.remove(event.getPlayer().getUniqueId());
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
        }
    }

    @EventHandler
    public void onGameMode(PlayerGameModeChangeEvent event) {
        BuildSession s = sessions.get(event.getPlayer().getUniqueId());
        if (s != null) {
            s.cancel();
            clearPreview(event.getPlayer(), s);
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

    // ------------------------------------------------------------------ Litematica schematics

    /** Where block (x, y, z) of the schematic goes in the world: mirrored, then turned, like Litematica. */
    private static int[] where(BuildSession s, int x, int y, int z) {
        if (s.schematicMirror == 1) {
            z = -z;
        } else if (s.schematicMirror == 2) {
            x = -x;
        }
        for (int t = 0; t < s.schematicTurns; t++) {
            int tmp = x;
            x = -z;
            z = tmp;
        }
        return new int[]{s.schematicOrigin.x() + x, s.schematicOrigin.y() + y, s.schematicOrigin.z() + z};
    }

    private static final String[] ROTATIONS = {"none", "clockwise_90", "clockwise_180", "counterclockwise_90"};
    private static final String[] MIRRORS = {"none", "left_right", "front_back"};

    public List<String> schematicNames() {
        return schematics.names();
    }

    public void schematicList(Player p) {
        List<String> names = schematics.names();
        plugin.msg().send(p, names.isEmpty() ? "build.schem-none" : "build.schem-list", "names", String.join(", ", names),
                "folder", "plugins/Lumina/schematics");
    }

    /** Chooses a schematic; it goes where you stand until you place it like in Litematica. */
    public void schematicLoad(Player p, String name) {
        Schematics.Loaded l;
        try {
            l = schematics.load(name);
        } catch (IOException e) {
            plugin.msg().send(p, "build.schem-bad", "name", name, "reason", e.getMessage());
            return;
        }
        BuildSession s = session(p);
        s.schematic = l.file();
        s.schematicWorld = p.getWorld().getName();
        s.schematicOrigin = here(p);
        s.schematicTurns = 0;
        s.schematicMirror = 0;
        save(p, s);
        Litematic lit = l.lit();
        plugin.msg().send(p, "build.schem-loaded", "name", l.file(), "count", lit.count,
                "size", (lit.maxX - lit.minX + 1) + "x" + (lit.maxY - lit.minY + 1) + "x" + (lit.maxZ - lit.minZ + 1));
    }

    private BuildSession withSchematic(Player p) {
        BuildSession s = session(p);
        if (s.schematic == null || s.schematicOrigin == null) {
            plugin.msg().send(p, "build.schem-choose");
            return null;
        }
        return s;
    }

    /** Puts the schematic where Litematica has it: origin, rotation and mirror from its placement settings. */
    public void schematicPlace(Player p, int x, int y, int z, String rotation, String mirror) {
        BuildSession s = withSchematic(p);
        if (s == null) {
            return;
        }
        s.schematicOrigin = new Pos(x, y, z);
        s.schematicWorld = p.getWorld().getName();
        if (rotation != null) {
            int r = rotation(rotation);
            if (r < 0) {
                plugin.msg().send(p, "build.schem-usage");
                return;
            }
            s.schematicTurns = r;
        }
        if (mirror != null) {
            int m = mirror(mirror);
            if (m < 0) {
                plugin.msg().send(p, "build.schem-usage");
                return;
            }
            s.schematicMirror = m;
        }
        save(p, s);
        schematicInfo(p);
    }

    static int rotation(String r) {
        return switch (r.toLowerCase(Locale.ROOT).replace("-", "_")) {
            case "none", "0" -> 0;
            case "clockwise_90", "cw90", "cw", "90" -> 1;
            case "clockwise_180", "cw180", "180" -> 2;
            case "counterclockwise_90", "ccw90", "ccw", "270", "-90" -> 3;
            default -> -1;
        };
    }

    static int mirror(String m) {
        return switch (m.toLowerCase(Locale.ROOT).replace("-", "_")) {
            case "none", "off" -> 0;
            case "left_right", "lr", "leftright" -> 1;
            case "front_back", "fb", "frontback" -> 2;
            default -> -1;
        };
    }

    public void schematicHere(Player p) {
        BuildSession s = withSchematic(p);
        if (s != null) {
            schematicPlace(p, here(p).x(), here(p).y(), here(p).z(), null, null);
        }
    }

    public void schematicRotate(Player p) {
        BuildSession s = withSchematic(p);
        if (s != null) {
            s.schematicTurns = (s.schematicTurns + 1) % 4;
            save(p, s);
            schematicInfo(p);
        }
    }

    public void schematicMirror(Player p, String m) {
        BuildSession s = withSchematic(p);
        if (s == null) {
            return;
        }
        int v = m == null ? (s.schematicMirror + 1) % 3 : mirror(m);
        if (v < 0) {
            plugin.msg().send(p, "build.schem-usage");
            return;
        }
        s.schematicMirror = v;
        save(p, s);
        schematicInfo(p);
    }

    public void schematicOff(Player p) {
        BuildSession s = session(p);
        s.schematic = null;
        s.schematicOrigin = null;
        save(p, s);
        plugin.msg().send(p, "build.schem-off");
    }

    public void schematicKey(Player p, boolean on) {
        BuildSession s = session(p);
        s.schematicKey = on;
        save(p, s);
        plugin.msg().send(p, on ? "build.schem-key-on" : "build.schem-key-off");
    }

    public void schematicDownload(Player p, String url, String name) {
        plugin.msg().send(p, "build.schem-downloading");
        schematics.download(url, name, result -> {
            if (!p.isOnline()) {
                return;
            }
            if (result.startsWith("!")) {
                plugin.msg().send(p, "build.schem-download-failed", "reason", result.substring(1));
            } else {
                plugin.msg().send(p, "build.schem-downloaded", "name", result);
                schematicLoad(p, result);
            }
        });
    }

    /** Where the schematic is, how it's turned, and how far along it is. */
    public void schematicInfo(Player p) {
        BuildSession s = withSchematic(p);
        if (s == null) {
            return;
        }
        Schematics.Loaded l;
        try {
            l = schematics.load(s.schematic);
        } catch (IOException e) {
            plugin.msg().send(p, "build.schem-bad", "name", s.schematic, "reason", e.getMessage());
            return;
        }
        World w = Bukkit.getWorld(s.schematicWorld);
        int done = 0;
        if (w != null) {
            BlockData[] want = new BlockData[l.data().length];
            Litematic lit = l.lit();
            for (int i = 0; i < lit.count; i++) {
                BlockData d = wanted(l, want, lit.states[i], s);
                int[] at = where(s, lit.xs[i], lit.ys[i], lit.zs[i]);
                if (d != null && inWorld(w, at[1]) && w.isChunkLoaded(at[0] >> 4, at[2] >> 4)
                        && w.getBlockAt(at[0], at[1], at[2]).getBlockData().equals(d)) {
                    done++;
                }
            }
        }
        Pos o = s.schematicOrigin;
        plugin.msg().send(p, "build.schem-info", "name", s.schematic, "x", o.x(), "y", o.y(), "z", o.z(),
                "world", s.schematicWorld, "rotation", ROTATIONS[s.schematicTurns], "mirror", MIRRORS[s.schematicMirror],
                "done", done, "count", l.lit().count);
    }

    /**
     * Everything still needed to finish the schematic: per item how many, how many you have, how many
     * more you need. Blocks already right don't count; blocks that can't be made from an item are
     * listed apart. Page {@code page} of the list (10 per page), most missing first.
     */
    public void schematicMaterials(Player p, int page) {
        BuildSession s = withSchematic(p);
        if (s == null) {
            return;
        }
        Schematics.Loaded l;
        try {
            l = schematics.load(s.schematic);
        } catch (IOException e) {
            plugin.msg().send(p, "build.schem-bad", "name", s.schematic, "reason", e.getMessage());
            return;
        }
        World w = Bukkit.getWorld(s.schematicWorld);
        Litematic lit = l.lit();
        BlockData[] want = new BlockData[l.data().length];
        Map<Material, Integer> need = new HashMap<>();
        Map<String, Integer> special = new HashMap<>();
        int done = 0, inWay = 0;
        for (int i = 0; i < lit.count; i++) {
            int state = lit.states[i];
            BlockData d = wanted(l, want, state, s);
            if (d == null) {
                special.merge(lit.palette.get(state).replaceAll("\\[.*", "").replace("minecraft:", ""), 1, Integer::sum);
                continue;
            }
            int[] at = where(s, lit.xs[i], lit.ys[i], lit.zs[i]);
            if (w != null && inWorld(w, at[1]) && w.isChunkLoaded(at[0] >> 4, at[2] >> 4)) {
                Block b = w.getBlockAt(at[0], at[1], at[2]);
                if (b.getBlockData().equals(d)) {
                    done++;
                    continue;
                }
                if (!replaceable(b, Replace.DISABLE, true, Material.AIR)) {
                    inWay++;
                }
            }
            Material item = l.items()[state];
            int cost = l.cost()[state];
            if (cost <= 0) {
                continue;
            }
            if (item == null) {
                special.merge(itemName(d.getMaterial()), cost, Integer::sum);
            } else {
                need.merge(item, cost, Integer::sum);
            }
        }
        boolean creative = p.getGameMode() == GameMode.CREATIVE;
        List<Map.Entry<Material, Integer>> rows = new ArrayList<>(need.entrySet());
        Map<Material, Integer> have = new HashMap<>();
        for (Material m : need.keySet()) {
            have.put(m, count(p, m));
        }
        rows.sort((a, b) -> {
            int ma = Math.max(0, a.getValue() - have.get(a.getKey())), mb = Math.max(0, b.getValue() - have.get(b.getKey()));
            return ma != mb ? Integer.compare(mb, ma) : Integer.compare(b.getValue(), a.getValue());
        });
        int short_ = 0;
        int kinds = 0;
        for (Map.Entry<Material, Integer> e : rows) {
            int m = Math.max(0, e.getValue() - have.get(e.getKey()));
            short_ += m;
            if (m > 0) {
                kinds++;
            }
        }
        int pages = Math.max(1, (rows.size() + 9) / 10);
        page = Math.max(1, Math.min(page, pages));
        plugin.msg().line(p, "build.mat-header", "name", s.schematic, "done", done, "count", lit.count, "kinds", rows.size(),
                "page", page, "pages", pages);
        if (rows.isEmpty() && special.isEmpty()) {
            plugin.msg().line(p, "build.mat-nothing");
        }
        for (int i = (page - 1) * 10; i < Math.min(rows.size(), page * 10); i++) {
            Map.Entry<Material, Integer> e = rows.get(i);
            int h = have.get(e.getKey());
            int more = Math.max(0, e.getValue() - h);
            plugin.msg().line(p, more == 0 || creative ? "build.mat-row-ok" : "build.mat-row", "item", itemName(e.getKey()),
                    "need", e.getValue(), "have", h, "more", more);
        }
        if (page == pages && !special.isEmpty()) {
            List<String> names = new ArrayList<>();
            special.forEach((k, v) -> names.add(v + "x " + k));
            plugin.msg().line(p, "build.mat-special", "list", String.join(", ", names));
        }
        if (!creative) {
            plugin.msg().line(p, short_ == 0 ? "build.mat-all-there" : "build.mat-short", "more", short_, "kinds", kinds);
        }
        if (inWay > 0) {
            plugin.msg().line(p, "build.mat-in-way", "count", inWay);
        }
        if (pages > 1) {
            plugin.msg().line(p, "build.mat-more", "next", Math.min(pages, page + 1));
        }
    }

    private static BlockData wanted(Schematics.Loaded l, BlockData[] cache, int state, BuildSession s) {
        if (cache[state] == null && l.data()[state] != null) {
            cache[state] = BlockTurn.transform(l.data()[state], s.schematicMirror == 2, false, s.schematicMirror == 1, s.schematicTurns);
        }
        return cache[state];
    }

    private int count(Player p, Material m) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && it.getType() == m && plugin.lightItems().typeOf(it) == null) {
                n += it.getAmount();
            }
        }
        return n;
    }

    private static String itemName(Material m) {
        String n = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    /**
     * Builds the next part of the schematic (F): bottom layer first, block by block, until a block it
     * needs isn't in your inventory (survival), or 5000 blocks are placed. Blocks that are already right
     * are skipped; it only builds into air, never over other blocks.
     */
    public void schematicStep(Player p) {
        BuildSession s = withSchematic(p);
        if (s == null) {
            return;
        }
        if (busy.contains(p.getUniqueId())) {
            plugin.msg().actionBar(p, "build.busy");
            return;
        }
        Schematics.Loaded l;
        try {
            l = schematics.load(s.schematic);
        } catch (IOException e) {
            plugin.msg().send(p, "build.schem-bad", "name", s.schematic, "reason", e.getMessage());
            return;
        }
        World w = p.getWorld();
        if (!w.getName().equals(s.schematicWorld)) {
            plugin.msg().send(p, "build.schem-other-world", "world", s.schematicWorld);
            return;
        }
        boolean survival = p.getGameMode() != GameMode.CREATIVE;
        Litematic lit = l.lit();
        int[] order = l.order();
        BlockData[] want = new BlockData[l.data().length];
        List<Change> changes = new ArrayList<>();
        int[] st = new int[7]; // placed, already right, in the way, not allowed, not loaded, can't pay, unknown block
        Material[] missing = new Material[1];
        int[] missingNeed = new int[1];
        int max = maxBlocks(p);
        List<Integer> list = new java.util.AbstractList<>() {
            @Override
            public Integer get(int i) {
                return order[i];
            }

            @Override
            public int size() {
                return order.length;
            }
        };
        job(p, list, i -> {
            int state = lit.states[i];
            BlockData d = wanted(l, want, state, s);
            if (d == null) {
                st[6]++;
                return true;
            }
            int[] at = where(s, lit.xs[i], lit.ys[i], lit.zs[i]);
            if (!inWorld(w, at[1])) {
                return true;
            }
            if (!w.isChunkLoaded(at[0] >> 4, at[2] >> 4)) {
                st[4]++;
                return true;
            }
            Block b = w.getBlockAt(at[0], at[1], at[2]);
            if (b.getBlockData().equals(d)) {
                st[1]++;
                return true;
            }
            if (!replaceable(b, Replace.DISABLE, true, Material.AIR)) {
                st[2]++;
                return true;
            }
            Material item = l.items()[state];
            int cost = l.cost()[state];
            if (survival && cost > 0) {
                if (item == null) {
                    st[5]++;
                    return true;
                }
                if (count(p, item) < cost) {
                    missing[0] = item;
                    missingNeed[0] = cost;
                    return false; // the inventory doesn't have the next block: stop here
                }
            }
            if (!mayPlace(p, b, BlockFace.UP, new ItemStack(item != null ? item : Material.STONE))) {
                st[3]++;
                return true;
            }
            if (survival) {
                for (int k = 0; k < cost; k++) {
                    take(p, item);
                }
            }
            BlockData before = b.getBlockData();
            b.setBlockData(d, false);
            changes.add(new Change(b.getX(), b.getY(), b.getZ(), before, b.getBlockData()));
            st[0]++;
            return st[0] < max;
        }, () -> {
            if (!changes.isEmpty()) {
                remember(p, s, new Operation(w.getName(), changes, List.of(), List.of(), survival));
                w.playSound(p.getLocation(), Sound.BLOCK_STONE_PLACE, 0.8f, 1.2f);
            }
            if (missing[0] != null) {
                plugin.msg().send(p, "build.schem-out", "count", st[0], "item", itemName(missing[0]), "need", missingNeed[0]);
                schematicMaterials(p, 1);
            } else if (st[0] >= max) {
                plugin.msg().send(p, "build.schem-limit", "count", st[0]);
            } else if (st[2] + st[3] + st[4] + st[5] + st[6] == 0) {
                plugin.msg().send(p, "build.schem-done", "count", st[0], "name", s.schematic);
            } else {
                plugin.msg().send(p, "build.schem-left", "count", st[0], "way", st[2], "blocked", st[3], "far", st[4],
                        "pay", st[5], "unknown", st[6]);
            }
        });
    }

    /** Where you stand, as a block: the centre for mirror and radial. */
    public static Pos here(Player p) {
        Location l = p.getLocation();
        return new Pos(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }
}
