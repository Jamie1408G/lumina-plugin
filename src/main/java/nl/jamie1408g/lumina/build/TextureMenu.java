package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.build.TexturePattern.Kind;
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
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Texture mode's menu: which blocks to combine (click them in your own inventory; you keep them),
 * how much of each, and the pattern: a random mix, horizontal or vertical stripes, a checkerboard or
 * a gradient. A sample shows how a wall comes out. With texture mode on, it opens after picking a
 * build mode, and every shape is built with this mix.
 */
public final class TextureMenu implements InventoryHolder {

    private static final int[] BLOCK_SLOTS = {9, 10, 11, 12, 13, 14, 15, 16, 17};
    private static final int[] PATTERN_SLOTS = {20, 21, 22, 23, 24};
    private static final Material[] PATTERN_ICONS = {
            Material.MOSSY_STONE_BRICKS, Material.BOOKSHELF, Material.IRON_BARS, Material.CHISELED_STONE_BRICKS,
            Material.DRIPSTONE_BLOCK};
    private static final int SAMPLE_TOP = 27; // two rows of 9: a piece of wall, top row first

    private Inventory inventory;

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    static void open(LuminaPlugin plugin, Player p, BuildSession s) {
        TextureMenu holder = new TextureMenu();
        holder.inventory = Bukkit.createInventory(holder, 54, ChatColor.DARK_AQUA + "Texture: blocks and pattern");
        fill(s, holder.inventory);
        p.openInventory(holder.inventory);
    }

    private static ItemStack item(Material m, int amount, String name, boolean glow, String... lore) {
        ItemStack it = new ItemStack(m, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = it.getItemMeta();
        if (meta == null) {
            return it;
        }
        meta.setDisplayName(ChatColor.RESET + "" + ChatColor.WHITE + name);
        List<String> lines = new ArrayList<>();
        for (String l : lore) {
            if (!l.isEmpty()) {
                lines.add(ChatColor.GRAY + l);
            }
        }
        meta.setLore(lines);
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack pane(String name, String... lore) {
        return item(Material.GRAY_STAINED_GLASS_PANE, 1, name, false, lore);
    }

    /** What a share means for this pattern. */
    private static String shareText(Kind kind, int share, int total) {
        return switch (kind) {
            case RANDOM -> "Share: " + share + " (" + Math.round(100.0 * share / Math.max(1, total)) + "%)";
            case GRADIENT -> "Band height: " + share + " (" + Math.round(100.0 * share / Math.max(1, total)) + "% of the shape)";
            case LAYERS -> share + (share == 1 ? " block thick" : " blocks thick");
            case STRIPES -> share + (share == 1 ? " block wide" : " blocks wide");
            case CHECKER -> share + " in a row";
        };
    }

    static void fill(BuildSession s, Inventory inv) {
        inv.clear();
        for (int i = 0; i < 9; i++) {
            inv.setItem(i, pane(" "));
        }
        inv.setItem(4, item(Material.KNOWLEDGE_BOOK, 1, "Texture: how it works", false,
                "1. Click blocks in your own inventory below", "   to add them (you keep them). Up to 9.",
                "2. Left-click a block here: more of it,", "   right-click: less, shift-click: take it out.",
                "3. Pick a pattern. The sample shows a wall.",
                "Then build any shape: it uses this mix,", "whatever is in your hand. Survival: the blocks",
                "come from your inventory."));
        int total = 0;
        for (int sh : s.textureShares) {
            total += sh;
        }
        for (int i = 0; i < BLOCK_SLOTS.length; i++) {
            if (i < s.textureBlocks.size()) {
                Material m = s.textureBlocks.get(i);
                int share = s.textureShares.get(i);
                inv.setItem(BLOCK_SLOTS[i], item(m, share, (i + 1) + ". " + BuildSession.nice(m), false,
                        shareText(s.texturePattern, share, total), "Left-click: more, right-click: less",
                        "Shift-click: take it out"));
            } else {
                inv.setItem(BLOCK_SLOTS[i], item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, 1, "Empty", false,
                        "Click a block in your inventory", "to add it here (you keep it)"));
            }
        }
        inv.setItem(18, pane(ChatColor.AQUA + "Pattern »"));
        Kind[] kinds = Kind.values();
        for (int i = 0; i < kinds.length; i++) {
            boolean chosen = s.texturePattern == kinds[i];
            inv.setItem(PATTERN_SLOTS[i], item(PATTERN_ICONS[i], 1, (chosen ? ChatColor.GREEN + "» " : "") + kinds[i].title, chosen,
                    kinds[i].line1, kinds[i].line2, chosen ? ChatColor.GREEN + "Chosen" : "Click to choose"));
        }
        inv.setItem(19, pane(" "));
        inv.setItem(25, pane(" "));
        inv.setItem(26, pane(ChatColor.AQUA + "« Pattern"));
        // the sample: a piece of wall 9 wide and 2 high, as it will be built
        int[] shares = s.textureShares.stream().mapToInt(Integer::intValue).toArray();
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 9; col++) {
                int slot = SAMPLE_TOP + row * 9 + col;
                if (s.textureBlocks.isEmpty()) {
                    inv.setItem(slot, pane("Sample", "Add blocks to see how a wall looks"));
                    continue;
                }
                int y = 1 - row;
                Material m = s.textureBlocks.get(TexturePattern.pick(s.texturePattern, shares, col, y, 0, 0, 1, s.textureSeed));
                inv.setItem(slot, item(m, 1, "Sample: " + BuildSession.nice(m), false, "A piece of wall (9 wide, 2 high)",
                        "as it will be built"));
            }
        }
        inv.setItem(45, item(Material.ARROW, 1, "Back to the build menu", false));
        inv.setItem(46, pane(" "));
        inv.setItem(47, item(Material.ENDER_EYE, 1, "Shuffle", false, "A new random mix", "(random mix and gradient)"));
        inv.setItem(48, pane(" "));
        inv.setItem(49, item(Material.BARRIER, 1, "Take all blocks out", false));
        inv.setItem(50, pane(" "));
        inv.setItem(51, item(Material.LEVER, 1, "Texture mode: " + (s.textureOn ? ChatColor.GREEN + "on" : ChatColor.RED + "off"),
                s.textureOn, "On: shapes are built with this mix,", "and this menu opens after picking a mode.",
                "Off: shapes use the block in your hand.", "Click to switch"));
        inv.setItem(52, pane(" "));
        inv.setItem(53, item(Material.LIME_DYE, 1, "Done", false, "Close this menu and build"));
    }

    /** A click in the top part (the menu). */
    static void click(LuminaPlugin plugin, BuildManager build, Player p, int slot, ClickType type, Inventory inv) {
        BuildSession s = build.session(p);
        for (int i = 0; i < BLOCK_SLOTS.length; i++) {
            if (BLOCK_SLOTS[i] != slot) {
                continue;
            }
            if (i >= s.textureBlocks.size()) {
                plugin.msg().actionBar(p, "build.texture-add-hint");
                return;
            }
            int share = s.textureShares.get(i);
            if (type.isShiftClick() || (type.isRightClick() && share <= 1)) {
                s.removeTexture(i);
            } else {
                s.textureShares.set(i, Math.max(1, Math.min(64, share + (type.isRightClick() ? -1 : 1))));
            }
            changed(build, p, s, inv);
            return;
        }
        for (int i = 0; i < PATTERN_SLOTS.length; i++) {
            if (PATTERN_SLOTS[i] == slot) {
                s.texturePattern = Kind.values()[i];
                changed(build, p, s, inv);
                return;
            }
        }
        switch (slot) {
            case 45 -> {
                build.save(p, s);
                Bukkit.getScheduler().runTask(plugin, () -> build.openMenu(p)); // after this click
            }
            case 47 -> {
                s.textureSeed = ThreadLocalRandom.current().nextLong();
                changed(build, p, s, inv);
            }
            case 49 -> {
                s.textureBlocks.clear();
                s.textureShares.clear();
                changed(build, p, s, inv);
            }
            case 51 -> {
                s.textureOn = !s.textureOn;
                changed(build, p, s, inv);
            }
            case 53 -> p.closeInventory();
            default -> {
            }
        }
    }

    /** A click in your own inventory: that block goes into the texture (you keep it). */
    static void add(LuminaPlugin plugin, BuildManager build, Player p, ItemStack clicked, Inventory inv) {
        if (clicked == null || clicked.getType().isAir()) {
            return;
        }
        if (!BuildManager.buildable(clicked.getType())
                || (plugin.lightItems() != null && plugin.lightItems().typeOf(clicked) != null)) {
            plugin.msg().actionBar(p, "build.texture-not-block");
            return;
        }
        BuildSession s = build.session(p);
        if (!s.addTexture(clicked.getType())) {
            plugin.msg().actionBar(p, "build.texture-full", "max", BuildSession.TEXTURE_MAX);
            return;
        }
        s.textureOn = true; // adding blocks means you want to build with them
        changed(build, p, s, inv);
    }

    private static void changed(BuildManager build, Player p, BuildSession s, Inventory inv) {
        s.previewKey = "";
        build.save(p, s);
        fill(s, inv);
    }
}
