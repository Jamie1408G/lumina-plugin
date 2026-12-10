package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.build.BuildSession.Replace;
import nl.jamie1408g.lumina.build.BuildSession.Task;
import nl.jamie1408g.lumina.build.Shapes.Fill;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The build menu (/build): what the radial menu of the Effortless Structure mod does,
 * as a chest menu. Modes on top, shape options, mirror / radial / array, and undo, redo, copy and
 * paste at the bottom. Left-click: more or on; right-click: less or off.
 */
public final class BuildMenu implements InventoryHolder {

    private static final Material[] MODE_ICONS = {
            Material.BARRIER, Material.STONE, Material.END_ROD, Material.BRICKS, Material.SMOOTH_STONE_SLAB,
            Material.BLAZE_ROD, Material.COBBLESTONE_WALL, Material.STONE_STAIRS, Material.STONE_BRICKS,
            Material.SNOWBALL, Material.CAULDRON, Material.ENDER_PEARL, Material.CHISELED_SANDSTONE, Material.POINTED_DRIPSTONE};
    private static final int[] MODE_SLOTS = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};

    private Inventory inventory;

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public static void open(LuminaPlugin plugin, Player p, BuildSession s) {
        BuildMenu holder = new BuildMenu();
        holder.inventory = Bukkit.createInventory(holder, 54, ChatColor.DARK_AQUA + "Advanced Building");
        fill(plugin, p, s, holder.inventory);
        p.openInventory(holder.inventory);
    }

    private static String on(boolean v) {
        return v ? ChatColor.GREEN + "on" : ChatColor.RED + "off";
    }

    private static ItemStack item(Material m, String name, boolean glow, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.RESET + "" + ChatColor.WHITE + name);
        List<String> lines = new ArrayList<>();
        for (String l : lore) {
            lines.add(ChatColor.GRAY + l);
        }
        meta.setLore(lines);
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        it.setItemMeta(meta);
        return it;
    }

    static void fill(LuminaPlugin plugin, Player p, BuildSession s, Inventory inv) {
        inv.clear();
        BuildMode[] modes = BuildMode.values();
        for (int i = 0; i < modes.length; i++) {
            BuildMode m = modes[i];
            boolean chosen = s.mode == m && s.task == Task.BUILD;
            inv.setItem(MODE_SLOTS[i], item(MODE_ICONS[i], (chosen ? ChatColor.GREEN + "» " : "") + m.title, chosen,
                    m.description, m.clicks > 1 ? m.clicks + " right-clicks" : m.clicks == 1 ? "1 right-click" : "",
                    chosen ? ChatColor.GREEN + "Chosen" : "Click to choose"));
        }
        inv.setItem(15, item(Material.WHITE_WOOL, "Fill: " + ChatColor.AQUA + BuildSession.nice(s.fill), false,
                "Filled, hollow, or skeleton (only the edges)", "for walls, floors, cubes, circles...", "Click to change"));
        inv.setItem(16, item(Material.COMPASS, "Circles start " + ChatColor.AQUA + (s.fromCenter ? "from the centre" : "from a corner"),
                false, "Circle, cylinder, sphere and cone:", "the first click is the centre, or a corner", "Click to change"));
        inv.setItem(17, item(Material.DIAMOND_PICKAXE, "Replace: " + ChatColor.AQUA + s.replace.title, false,
                s.replace.description, "Creative only (survival only fills air)", "Click to change"));

        inv.setItem(18, item(Material.RED_STAINED_GLASS, "Mirror X: " + on(s.mirrorX), s.mirrorX, "Mirror east-west", "Click to switch"));
        inv.setItem(19, item(Material.LIME_STAINED_GLASS, "Mirror Y: " + on(s.mirrorY), s.mirrorY, "Mirror up-down", "Click to switch"));
        inv.setItem(20, item(Material.LIGHT_BLUE_STAINED_GLASS, "Mirror Z: " + on(s.mirrorZ), s.mirrorZ, "Mirror north-south", "Click to switch"));
        inv.setItem(21, item(Material.TARGET, "Mirror centre: " + ChatColor.AQUA + pos(s.mirrorCenter), false,
                "Click: the block you stand on", "The coloured dots show the mirror"));
        inv.setItem(22, item(Material.REPEATER, "Mirror: " + ChatColor.AQUA + (s.mirrorEven ? "even (along the block's edge)" : "odd (through the block)"),
                false, "Odd: a middle block; even: no middle block", "Click to change"));

        inv.setItem(24, item(Material.CLOCK, "Radial: " + on(s.radialOn), s.radialOn, "Copies turned around a centre", "Click to switch"));
        inv.setItem(25, item(Material.SUNFLOWER, "Radial slices: " + ChatColor.AQUA + s.radialSlices, false,
                "How many copies around the circle", "Left: more, right: fewer"));
        inv.setItem(26, item(Material.LODESTONE, "Radial centre: " + ChatColor.AQUA + pos(s.radialCenter), false,
                "Click: the block you stand on", "The orange dots show it"));

        inv.setItem(27, item(Material.PISTON,
                "Array: " + on(s.arrayOn), s.arrayOn, "Copies in a row, each one moved", "Click to switch"));
        inv.setItem(28, item(Material.RED_DYE, "Array step X: " + ChatColor.AQUA + s.arrayX, false, "Left: +1, right: -1, shift: ±5"));
        inv.setItem(29, item(Material.LIME_DYE, "Array step Y: " + ChatColor.AQUA + s.arrayY, false, "Left: +1, right: -1, shift: ±5"));
        inv.setItem(30, item(Material.LIGHT_BLUE_DYE, "Array step Z: " + ChatColor.AQUA + s.arrayZ, false, "Left: +1, right: -1, shift: ±5"));
        inv.setItem(31, item(Material.PAPER, "Array count: " + ChatColor.AQUA + s.arrayCount, false,
                "How many in all (the original too)", "Left: +1, right: -1, shift: ±5"));
        inv.setItem(33, item(Material.MAGENTA_GLAZED_TERRACOTTA, "Radial alternate: " + on(s.radialAlternate), s.radialAlternate,
                "Every other slice mirrored", "Click to switch"));
        inv.setItem(34, item(Material.BUNDLE, "Randomizer: " + on(s.randomizer), s.randomizer,
                "Places random blocks from your hotbar", "(more of a block = more often)", "Click to switch"));
        inv.setItem(35, item(Material.SPYGLASS, "Reach: " + ChatColor.AQUA + s.reach + " blocks", false,
                "How far away you can build", "Left: more, right: less", "Shift: double / half"));

        inv.setItem(36, item(Material.GLASS, "Preview: " + on(s.preview), s.preview, "Ghost blocks only you see", "Click to switch"));
        inv.setItem(37, item(Material.GLOWSTONE_DUST, "Show mirror/radial dots: " + on(s.showPlanes), s.showPlanes, "Click to switch"));
        inv.setItem(38, item(Material.MOSSY_STONE_BRICKS, "Texture mode: " + on(s.textureOn), s.textureOn,
                "Build with a mix of blocks in a pattern", "(wall textures, stripes, gradients...)",
                "On: after picking a mode you choose the blocks", s.textureBlocks.isEmpty() ? "No blocks chosen yet"
                        : s.textureBlocks.size() + " blocks, " + s.texturePattern.title.toLowerCase(java.util.Locale.ROOT),
                "Click to switch"));
        inv.setItem(39, item(Material.PAINTING, "Texture blocks and pattern...", false,
                "Choose the blocks to combine", "and the pattern"));
        inv.setItem(40, item(Material.KNOWLEDGE_BOOK, "How it works", false,
                "Hold blocks (or a Lumina light) and right-click", "each point of the shape: you see it first.",
                "Left-click the points: breaks the same shape", "(survival: the blocks go back into your inventory).",
                "Left-click in the air: start over.", "Survival: blocks come from your inventory."));

        inv.setItem(45, item(Material.ARROW, "Undo", false, "Take back your last build (" + s.undo.size() + ")"));
        inv.setItem(46, item(Material.SPECTRAL_ARROW, "Redo", false, "Do it again (" + s.redo.size() + ")"));
        inv.setItem(48, item(Material.WRITABLE_BOOK, "Copy", s.task == Task.COPY, "Then right-click two corners"));
        inv.setItem(49, item(Material.WRITTEN_BOOK, "Paste: " + on(s.task == Task.PASTE), s.task == Task.PASTE,
                s.clipboard == null ? "Nothing copied yet" : s.clipboard.blocks().size() + " blocks copied",
                "Look where it goes, right-click to pin it,", "right-click again to build it", "Click to switch"));
        inv.setItem(50, item(Material.RECOVERY_COMPASS,
                "Turn the clipboard", false, "A quarter turn clockwise",
                s.clipboard == null ? "" : "Now: " + s.clipboard.turns() * 90 + "°"));
        inv.setItem(47, item(Material.PRISMARINE_SHARD, "Mirror to the left", false,
                "A mirrored copy of what you copied,", "right against its left side (as you look now).",
                "You see it first: right-click to build it.", "Left-click: push it 1 block (to share the middle row)"));
        inv.setItem(51, item(Material.AMETHYST_SHARD, "Mirror to the right", false,
                "A mirrored copy of what you copied,", "right against its right side (as you look now).",
                "You see it first: right-click to build it.", "Left-click: push it 1 block (to share the middle row)"));
        inv.setItem(44, item(Material.GLASS_PANE, "Flip the clipboard", false, "Mirrors it left-right (as you look now)",
                "to paste a mirrored copy anywhere"));
        inv.setItem(52, item(Material.STRUCTURE_VOID, "Start over", false, "Forget the points you clicked"));
        inv.setItem(53, item(Material.OAK_DOOR, "Close", false));
        inv.setItem(14, item(Material.BELL, "Prebuilt buildings...", false, "Ready-made Lumina buildings: sports,",
                "the zoo, apartments, the Civic Skyline hangout...", "They set themselves up when pasted"));
        Arrays.asList(23, 32, 41, 42, 43).forEach(i -> inv.setItem(i,
                item(Material.GRAY_STAINED_GLASS_PANE, " ", false)));
    }

    private static String pos(Shapes.Pos p) {
        return p == null ? "not set" : p.x() + " " + p.y() + " " + p.z();
    }

    /** A click in the menu. */
    static void click(LuminaPlugin plugin, BuildManager build, Player p, int slot, ClickType type, Inventory inv) {
        BuildSession s = build.session(p);
        boolean less = type.isRightClick();
        int step = type.isShiftClick() ? 5 : 1;
        for (int i = 0; i < MODE_SLOTS.length; i++) {
            if (MODE_SLOTS[i] == slot) {
                build.setMode(p, BuildMode.values()[i]);
                fill(plugin, p, s, inv);
                return;
            }
        }
        switch (slot) {
            case 15 -> s.fill = Fill.values()[(s.fill.ordinal() + (less ? 2 : 1)) % 3];
            case 16 -> s.fromCenter = !s.fromCenter;
            case 17 -> s.replace = Replace.values()[(s.replace.ordinal() + (less ? 3 : 1)) % 4];
            case 18 -> s.mirrorX = !s.mirrorX;
            case 19 -> s.mirrorY = !s.mirrorY;
            case 20 -> s.mirrorZ = !s.mirrorZ;
            case 21 -> s.mirrorCenter = BuildManager.here(p);
            case 22 -> s.mirrorEven = !s.mirrorEven;
            case 24 -> {
                s.radialOn = !s.radialOn;
                if (s.radialOn && s.radialCenter == null) {
                    s.radialCenter = BuildManager.here(p);
                }
            }
            case 25 -> s.radialSlices = Math.max(2, Math.min(64, s.radialSlices + (less ? -step : step)));
            case 26 -> s.radialCenter = BuildManager.here(p);
            case 27 -> s.arrayOn = !s.arrayOn;
            case 28 -> s.arrayX = clamp(s.arrayX + (less ? -step : step), -64, 64);
            case 29 -> s.arrayY = clamp(s.arrayY + (less ? -step : step), -64, 64);
            case 30 -> s.arrayZ = clamp(s.arrayZ + (less ? -step : step), -64, 64);
            case 31 -> s.arrayCount = clamp(s.arrayCount + (less ? -step : step), 1, 100);
            case 33 -> s.radialAlternate = !s.radialAlternate;
            case 34 -> s.randomizer = !s.randomizer;
            case 35 -> {
                int by = s.reach < 64 ? 4 : s.reach < 256 ? 16 : 64;
                int to = type.isShiftClick() ? (less ? s.reach / 2 : s.reach * 2) : s.reach + (less ? -by : by);
                s.reach = clamp(to, 5, build.reachCreative);
            }
            case 36 -> s.preview = !s.preview;
            case 37 -> s.showPlanes = !s.showPlanes;
            case 38 -> {
                s.textureOn = !s.textureOn;
                if (s.textureOn && s.textureBlocks.isEmpty()) { // nothing chosen yet: choose now
                    build.save(p, s);
                    Bukkit.getScheduler().runTask(plugin, () -> TextureMenu.open(plugin, p, s)); // after this click
                    return;
                }
            }
            case 39 -> {
                Bukkit.getScheduler().runTask(plugin, () -> TextureMenu.open(plugin, p, s)); // after this click
                return;
            }
            case 44 -> {
                p.closeInventory();
                build.flipClipboard(p);
                return;
            }
            case 14 -> {
                p.closeInventory();
                Bukkit.getScheduler().runTask(plugin, () -> build.openPrebuilts(p)); // after this click
                return;
            }
            case 47, 51 -> {
                p.closeInventory();
                build.mirrorPaste(p, slot == 47);
                return;
            }
            case 45 -> {
                p.closeInventory();
                build.undo(p);
                return;
            }
            case 46 -> {
                p.closeInventory();
                build.redo(p);
                return;
            }
            case 48 -> {
                p.closeInventory();
                build.startCopy(p);
                return;
            }
            case 49 -> {
                p.closeInventory();
                build.startPaste(p);
                return;
            }
            case 50 -> build.rotateClipboard(p);
            case 52 -> build.cancel(p);
            case 53 -> {
                p.closeInventory();
                return;
            }
            default -> {
                return;
            }
        }
        if ((slot == 18 || slot == 19 || slot == 20) && s.mirrorCenter == null) {
            s.mirrorCenter = BuildManager.here(p);
        }
        build.save(p, s);
        fill(plugin, p, s, inv);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
