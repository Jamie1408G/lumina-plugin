package nl.jamie1408g.lumina.lights;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.StonecuttingRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lights as items, so players can make and place them in survival.
 *
 * <p>Made in a stonecutter: a torch gives station and building lights, a lantern gives decoration,
 * planks give that wood's accents (white versions included). Right-click a ceiling, wall or floor
 * to place one; sneak + left-click it to take it down again (it goes back into your inventory),
 * and breaking the block it hangs on drops it. Lights placed with /lumina light are not affected:
 * only lights that were placed from an item can be taken down this way.
 *
 * <p>Placing and taking down are checked like placing and breaking a block, so protection plugins
 * (and Lumina's own property rules) decide where players may do it.
 */
public final class LightItems implements Listener {

    public static final String PERMISSION = "lumina.lights.place";

    private final LuminaPlugin plugin;
    private final NamespacedKey itemKey;
    private final List<NamespacedKey> recipes = new ArrayList<>();
    /** True while Lumina asks protection plugins whether a player may build: Lumina's own checks skip it. */
    private boolean asking;

    public LightItems(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "light_item");
    }

    // ---------- Items ----------

    /** A stack of a light item. */
    public ItemStack item(LightModel.Type type, int amount) {
        ItemStack stack = new ItemStack(Material.GLOW_ITEM_FRAME, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(ChatColor.RESET + "" + ChatColor.WHITE + displayName(type.name()));
        List<String> lore = new ArrayList<>();
        for (String line : wrap(type.title(), 40)) {
            lore.add(ChatColor.GRAY + line);
        }
        lore.add(plugin.msg().get("lights.item-place", "where",
                plugin.msg().get("lights.where-" + type.where().name().toLowerCase(Locale.ROOT)), "level", type.level()));
        lore.add(plugin.msg().get("lights.item-take"));
        meta.setLore(lore);
        try {
            meta.setItemModel(NamespacedKey.minecraft(icon(type)));
        } catch (RuntimeException ignored) {
            // an icon this server doesn't know: it stays a glow item frame
        }
        if (LightModel.WHITE_VERSIONS.contains(type.name())) {
            meta.setEnchantmentGlintOverride(true); // white versions shimmer, so they stand out from the warm ones
        }
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, type.name());
        stack.setItemMeta(meta);
        return stack;
    }

    /** The light type of a light item, or null. */
    public LightModel.Type typeOf(ItemStack stack) {
        if (stack == null || stack.getType() != Material.GLOW_ITEM_FRAME || !stack.hasItemMeta()) {
            return null;
        }
        String name = stack.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        return name == null ? null : LightModel.TYPES.get(name);
    }

    /** "dark-oak-slats-white" -> "Dark Oak Slats (white)". */
    static String displayName(String name) {
        boolean white = LightModel.WHITE_VERSIONS.contains(name);
        String base = white ? name.substring(0, name.length() - "-white".length()) : name;
        StringBuilder b = new StringBuilder();
        for (String word : base.split("-")) {
            String w = switch (word) {
                case "xmas" -> "Christmas";
                case "cafe" -> "Café";
                default -> word.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1);
            };
            b.append(b.length() == 0 ? "" : " ").append(w);
        }
        if (white) {
            b.append(" (white)");
        } else if (name.equals("strip-warm")) {
            b.setLength(0);
            b.append("Strip (warm)");
        }
        return b.toString();
    }

    private static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > width) {
                lines.add(line.toString());
                line.setLength(0);
            }
            line.append(line.length() == 0 ? "" : " ").append(word);
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
        return lines;
    }

    private static final Map<String, String> DECO_ICONS = new HashMap<>();

    static {
        String[][] icons = {
                {"pendant", "lantern"}, {"globe-pendant", "white_stained_glass"}, {"edison", "torch"},
                {"chandelier", "white_candle"}, {"dome-light", "smooth_quartz_slab"}, {"paper-lantern", "red_wool"},
                {"paper-lantern-white", "white_wool"}, {"cafe-lights", "glow_berries"}, {"icicles", "packed_ice"},
                {"fairy", "string"}, {"party-lights", "firework_rocket"}, {"xmas-lights", "firework_star"},
                {"garland", "spruce_leaves"}, {"neon-pink", "pink_stained_glass_pane"},
                {"neon-purple", "purple_stained_glass_pane"}, {"neon-red", "red_stained_glass_pane"},
                {"neon-orange", "orange_stained_glass_pane"}, {"sconce", "soul_torch"}, {"wall-lantern", "lantern"},
                {"step-light", "polished_blackstone_button"}, {"table-lamp", "white_candle"}, {"floor-lamp", "end_rod"},
                {"lava-lamp", "magma_cream"}, {"bollard", "stone_brick_wall"}, {"post-lantern", "lantern"},
                {"globe-post", "pearlescent_froglight"}, {"uplight", "daylight_detector"}, {"xmas-star", "nether_star"},
        };
        for (String[] i : icons) {
            DECO_ICONS.put(i[0], i[1]);
        }
    }

    /** The item the light looks like in your inventory (and in the stonecutter). */
    static String icon(LightModel.Type type) {
        String name = LightModel.WHITE_VERSIONS.contains(type.name())
                ? type.name().substring(0, type.name().length() - "-white".length()) : type.name();
        if (type.group() == LightModel.Group.DECO) {
            return DECO_ICONS.getOrDefault(name, "lantern");
        }
        if (type.group() == LightModel.Group.WOOD) {
            String planks = planks(type);
            String wood = planks.substring(0, planks.length() - "_planks".length());
            String style = name.substring(wood.replace('_', '-').length() + 1);
            return wood + switch (style) {
                case "slats" -> "_trapdoor";
                case "slats-across" -> "_door";
                case "baffles" -> "_fence";
                case "coffer" -> "_pressure_plate";
                case "line" -> "_slab";
                default -> "_fence_gate";
            };
        }
        // Station lights: the biggest glowing part (glass as a pane, it looks more like a lens).
        LightModel.Part biggest = null;
        double size = -1;
        for (LightModel.Part p : type.parts()) {
            double v = (p.x1() - p.x0()) * (p.z1() - p.z0());
            if (p.glow() && v > size) {
                biggest = p;
                size = v;
            }
        }
        if (biggest == null) {
            return "end_rod";
        }
        String m = biggest.material();
        if (m.equals("white_concrete") || m.equals("smooth_sandstone")) {
            return "end_rod";
        }
        return m.endsWith("_stained_glass") ? m + "_pane" : m;
    }

    /** The planks a wood accent is made of. */
    static String planks(LightModel.Type type) {
        for (LightModel.Part p : type.parts()) {
            if (p.material().endsWith("_planks")) {
                return p.material();
            }
        }
        return "oak_planks";
    }

    // ---------- Recipes (stonecutter) ----------

    /**
     * One stonecutter recipe per light: torch -> 2 station lights, lantern -> 2 decoration lights (4
     * of the strings and tubes that go anywhere), planks -> 2 of that wood's accents.
     */
    public int registerRecipes() {
        for (NamespacedKey k : recipes) {
            Bukkit.removeRecipe(k);
        }
        recipes.clear();
        int added = 0;
        for (LightModel.Type type : LightModel.TYPES.values()) {
            Material input;
            int amount = 2;
            switch (type.group()) {
                case STATIONS -> input = Material.TORCH;
                case DECO -> {
                    input = Material.LANTERN;
                    amount = type.where() == LightModel.Where.ANY ? 4 : 2;
                }
                default -> input = Material.matchMaterial(planks(type));
            }
            if (input == null) {
                continue;
            }
            NamespacedKey k = new NamespacedKey(plugin, "light_" + type.name());
            Bukkit.removeRecipe(k);
            StonecuttingRecipe recipe = new StonecuttingRecipe(k, item(type, amount), input);
            recipe.setGroup("lumina_lights_" + type.group().name().toLowerCase(Locale.ROOT));
            try {
                if (Bukkit.addRecipe(recipe)) {
                    recipes.add(k);
                    added++;
                }
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Could not add the recipe for light " + type.name() + ": " + e.getMessage());
            }
        }
        if (!Bukkit.getOnlinePlayers().isEmpty()) {
            try {
                Bukkit.getServer().getClass().getMethod("updateRecipes").invoke(Bukkit.getServer());
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // older servers: players see the new recipes after they rejoin
            }
        }
        plugin.getLogger().info("Lights: " + added + " stonecutter recipes (torch: station lights, lantern: decoration, planks: wood accents).");
        return added;
    }

    // ---------- Placing and taking down ----------

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Block clicked = event.getClickedBlock();
        if (clicked == null || event.getHand() == null) {
            return;
        }
        if (plugin.build() != null && plugin.build().handles(player, player.getInventory().getItemInMainHand())
                && (event.getAction() == Action.RIGHT_CLICK_BLOCK || player.getGameMode() == GameMode.CREATIVE)) {
            return; // Advanced Building places it (as a shape)
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            LightModel.Type type = typeOf(event.getItem());
            if (type == null) {
                return;
            }
            // With a light in the main hand, the off hand doesn't place one too.
            if (event.getHand() == EquipmentSlot.OFF_HAND && typeOf(player.getInventory().getItemInMainHand()) != null) {
                event.setUseItemInHand(Event.Result.DENY);
                return;
            }
            event.setUseItemInHand(Event.Result.DENY); // never hang it up as an item frame
            if (clicked.getType().isInteractable() && !player.isSneaking()) {
                return; // doors, chests, buttons: use them as normal
            }
            event.setCancelled(true);
            if (!player.hasPermission(PERMISSION)) {
                plugin.msg().send(player, "general.no-permission");
                return;
            }
            BlockFace face = event.getBlockFace();
            if (!LightManager.isLightFace(face)) {
                return;
            }
            Block spot = clicked.getRelative(face);
            if (!mayBuild(player, spot, clicked, event.getItem(), event.getHand())) {
                return;
            }
            LightManager.Result r = plugin.lights().place(type.name(), LightManager.DEFAULT_LEVEL, 1, clicked, face,
                    LightManager.facing(player), true);
            if (!r.key().equals("lights.placed")) {
                plugin.msg().send(player, r.key(), r.args());
                return;
            }
            if (player.getGameMode() != GameMode.CREATIVE) {
                ItemStack held = event.getItem();
                held.setAmount(held.getAmount() - 1);
            }
            if (event.getHand() == EquipmentSlot.OFF_HAND) {
                player.swingOffHand();
            } else {
                player.swingMainHand();
            }
            spot.getWorld().playSound(spot.getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_LANTERN_PLACE, 1f, 1.2f);
        } else if (event.getAction() == Action.LEFT_CLICK_BLOCK && player.isSneaking()
                && event.getHand() == EquipmentSlot.HAND) {
            BlockFace face = event.getBlockFace();
            if (!LightManager.isLightFace(face)) {
                return;
            }
            Block spot = clicked.getRelative(face);
            LightManager.Light light = plugin.lights().at(spot, LightModel.Face.valueOf(face.name()));
            if (light == null || !light.item()) {
                return;
            }
            if (!mayBreak(player, spot)) {
                return;
            }
            event.setCancelled(true); // don't start breaking the block it hangs on
            plugin.lights().remove(List.of(light));
            LightModel.Type type = LightModel.TYPES.get(light.type());
            if (type != null && player.getGameMode() != GameMode.CREATIVE) {
                for (ItemStack left : player.getInventory().addItem(item(type, 1)).values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), left);
                }
            }
            spot.getWorld().playSound(spot.getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_LANTERN_BREAK, 1f, 1.2f);
        }
    }

    /** A light item never hangs up as a glow item frame. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHang(HangingPlaceEvent event) {
        if (typeOf(event.getItemStack()) != null) {
            event.setCancelled(true);
        }
    }

    /** No building into the block a light is in (the block would hide it). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (asking) {
            return;
        }
        if (plugin.lights().at(event.getBlockPlaced(), null) != null) {
            event.setCancelled(true);
            if (plugin.build() == null || !plugin.build().asking()) {
                plugin.msg().send(event.getPlayer(), "lights.light-in-the-way");
            }
        }
    }

    /** Breaking the block a light hangs on drops the light (lights placed from items only). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (asking) {
            return;
        }
        dropLightsOn(event.getBlock(), event.getPlayer().getGameMode() != GameMode.CREATIVE);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        dropLightsOn(event.blockList(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent event) {
        dropLightsOn(event.blockList(), true);
    }

    private void dropLightsOn(Block mount, boolean drop) {
        dropLightsOn(List.of(mount), drop);
    }

    private void dropLightsOn(List<Block> mounts, boolean drop) {
        if (mounts.isEmpty()) {
            return;
        }
        List<LightManager.Light> on = plugin.lights().itemLightsOn(mounts);
        if (on.isEmpty()) {
            return;
        }
        plugin.lights().remove(on);
        if (!drop) {
            return;
        }
        for (LightManager.Light l : on) {
            LightModel.Type type = LightModel.TYPES.get(l.type());
            org.bukkit.World world = Bukkit.getWorld(l.world());
            if (type != null && world != null) {
                world.dropItemNaturally(new Location(world, l.x() + 0.5, l.y() + 0.5, l.z() + 0.5), item(type, 1));
            }
        }
    }

    /** Asks the server (and so protection plugins) whether the player may build in this block. */
    private boolean mayBuild(Player player, Block spot, Block against, ItemStack item, EquipmentSlot hand) {
        BlockPlaceEvent check = new BlockPlaceEvent(spot, spot.getState(), against, item, player, true, hand);
        asking = true;
        try {
            Bukkit.getPluginManager().callEvent(check);
        } finally {
            asking = false;
        }
        return !check.isCancelled() && check.canBuild();
    }

    /** Asks the server (and so protection plugins) whether the player may break this block. */
    private boolean mayBreak(Player player, Block spot) {
        BlockBreakEvent check = new BlockBreakEvent(spot, player);
        check.setDropItems(false);
        asking = true;
        try {
            Bukkit.getPluginManager().callEvent(check);
        } finally {
            asking = false;
        }
        return !check.isCancelled();
    }
}
