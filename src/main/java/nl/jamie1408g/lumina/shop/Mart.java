package nl.jamie1408g.lumina.shop;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.util.Menus;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataHolder;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import java.util.UUID;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lumi Mart: shop shelves (barrels or chests) that sell everyday things for LumiCoins and restock
 * themselves. Every shelf has a category (food, snacks, drinks, home, tools, building); right-click
 * it for its menu, click an item to buy it. Each shelf has its own stock, which fills up again
 * every mart.restock-minutes (30). Staff: look at a barrel and /lumina mart &lt;category&gt;; the
 * Civic Skyline hangout prebuilt sets its shelves up by itself.
 */
public final class Mart implements Listener {

    /** One thing on a shelf: what, how many per purchase, the price, and how many the shelf holds. */
    public record Goods(Material material, int amount, double price, int stock, String name) {
        /** "4 Onigiri" or "16 Torch". */
        public String label() {
            String base = name != null ? name : Character.toUpperCase(material.name().charAt(0))
                    + material.name().substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
            return amount + " " + base;
        }
    }

    /** Konbini names for vanilla food and drink (the item gets this name). */
    private static final Map<Material, String> NAMES = Map.ofEntries(
            Map.entry(Material.BREAD, "Melon pan"), Map.entry(Material.COOKED_CHICKEN, "Karaage"),
            Map.entry(Material.BAKED_POTATO, "Curry puff"), Map.entry(Material.COOKED_BEEF, "Beef bento"),
            Map.entry(Material.PUMPKIN_PIE, "Egg tart"), Map.entry(Material.COOKED_SALMON, "Salmon onigiri"),
            Map.entry(Material.GOLDEN_CARROT, "Nasi lemak"), Map.entry(Material.COOKIE, "Pocky"),
            Map.entry(Material.DRIED_KELP, "Seaweed snack"), Map.entry(Material.SWEET_BERRIES, "Gummies"),
            Map.entry(Material.MELON_SLICE, "Melon bar"), Map.entry(Material.GLOW_BERRIES, "Mochi"),
            Map.entry(Material.CAKE, "Swiss roll"), Map.entry(Material.MILK_BUCKET, "Milk tea"),
            Map.entry(Material.HONEY_BOTTLE, "Bubble tea"), Map.entry(Material.MUSHROOM_STEW, "Cup noodles"),
            Map.entry(Material.BEETROOT_SOUP, "Laksa cup"), Map.entry(Material.RABBIT_STEW, "Ramen"),
            Map.entry(Material.SUSPICIOUS_STEW, "Mystery soup"), Map.entry(Material.APPLE, "Apple"));

    public static final Map<String, List<Goods>> CATEGORIES = new LinkedHashMap<>();

    private static void add(String cat, Object... g) {
        List<Goods> list = new ArrayList<>();
        for (int i = 0; i < g.length; i += 4) {
            list.add(new Goods((Material) g[i], (Integer) g[i + 1], ((Number) g[i + 2]).doubleValue(), (Integer) g[i + 3],
                    NAMES.get((Material) g[i])));
        }
        CATEGORIES.put(cat, list);
    }

    static {
        add("food", Material.BREAD, 4, 3, 16, Material.COOKED_CHICKEN, 2, 4, 12, Material.BAKED_POTATO, 4, 3, 16,
                Material.APPLE, 4, 2, 16, Material.COOKED_BEEF, 2, 5, 12, Material.PUMPKIN_PIE, 1, 3, 10,
                Material.GOLDEN_CARROT, 2, 8, 8, Material.COOKED_SALMON, 2, 4, 12);
        add("snacks", Material.COOKIE, 8, 2, 16, Material.SWEET_BERRIES, 8, 2, 16, Material.MELON_SLICE, 8, 2, 16,
                Material.DRIED_KELP, 8, 1, 16, Material.GLOW_BERRIES, 4, 3, 12, Material.CAKE, 1, 10, 4);
        add("drinks", Material.MILK_BUCKET, 1, 4, 8, Material.HONEY_BOTTLE, 2, 6, 10, Material.MUSHROOM_STEW, 1, 3, 10,
                Material.BEETROOT_SOUP, 1, 3, 10, Material.RABBIT_STEW, 1, 6, 6, Material.SUSPICIOUS_STEW, 1, 5, 4);
        add("home", Material.TORCH, 16, 2, 16, Material.LANTERN, 2, 4, 12, Material.WHITE_BED, 1, 8, 6,
                Material.FLOWER_POT, 2, 2, 12, Material.CANDLE, 2, 3, 12, Material.ITEM_FRAME, 2, 3, 12,
                Material.PAINTING, 1, 4, 8, Material.BOOK, 3, 4, 12, Material.WHITE_CARPET, 8, 3, 12);
        add("tools", Material.IRON_PICKAXE, 1, 25, 4, Material.IRON_AXE, 1, 20, 4, Material.IRON_SHOVEL, 1, 10, 4,
                Material.SHEARS, 1, 8, 6, Material.FLINT_AND_STEEL, 1, 6, 6, Material.FISHING_ROD, 1, 8, 6,
                Material.BUCKET, 1, 8, 6, Material.COMPASS, 1, 10, 4, Material.CLOCK, 1, 10, 4, Material.LEAD, 2, 5, 8,
                Material.NAME_TAG, 1, 15, 4);
        add("building", Material.WHITE_CONCRETE, 16, 6, 16, Material.LIGHT_BLUE_CONCRETE, 16, 6, 16,
                Material.GLASS, 16, 5, 16, Material.LIGHT_BLUE_STAINED_GLASS, 16, 6, 16, Material.QUARTZ_BLOCK, 8, 10, 12,
                Material.SMOOTH_QUARTZ, 8, 10, 12, Material.BIRCH_PLANKS, 32, 4, 16, Material.GLOWSTONE, 4, 8, 12,
                Material.SEA_LANTERN, 2, 10, 8);
    }

    private final LuminaPlugin plugin;
    private final NamespacedKey catKey, stockKey, timeKey;

    public Mart(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.catKey = new NamespacedKey(plugin, "mart_category");
        this.stockKey = new NamespacedKey(plugin, "mart_stock");
        this.timeKey = new NamespacedKey(plugin, "mart_restocked");
    }

    private long everyMs() {
        return Math.max(1, plugin.getConfig().getInt("mart.restock-minutes", 30)) * 60_000L;
    }

    private int everyMinutes() {
        return (int) (everyMs() / 60_000L);
    }

    /** Makes this barrel/chest a shelf of this category (false: not a container or no such category). */
    public boolean setShelf(Block b, String category) {
        String cat = category.toLowerCase(Locale.ROOT);
        if (!CATEGORIES.containsKey(cat) || !(b.getState() instanceof TileState ts)) {
            return false;
        }
        PersistentDataContainer pdc = ts.getPersistentDataContainer();
        pdc.set(catKey, PersistentDataType.STRING, cat);
        pdc.remove(stockKey);
        pdc.set(timeKey, PersistentDataType.LONG, 0L);
        ts.update(true, false);
        return true;
    }

    /**
     * A shelf without a block: an invisible interaction box (1 wide, 2 high) standing at {@code at}
     * (bottom centre), for shelves drawn by a Lumissentials model. Used by the hangout prebuilt.
     */
    public boolean addShelf(Location at, String category) {
        return addShelf(at, category, 2.05f);
    }

    /** Like {@link #addShelf(Location, String)} with the height of the box (a low gondola, a tall cooler). */
    public boolean addShelf(Location at, String category, float height) {
        String cat = category.toLowerCase(Locale.ROOT);
        if (!CATEGORIES.containsKey(cat) || at.getWorld() == null) {
            return false;
        }
        at.getWorld().spawn(at, Interaction.class, i -> {
            i.setInteractionWidth(1.05f);
            i.setInteractionHeight(height);
            i.setResponsive(true);
            i.setPersistent(true);
            i.addScoreboardTag("lumina_mart_shelf");
            i.getPersistentDataContainer().set(catKey, PersistentDataType.STRING, cat);
            i.getPersistentDataContainer().set(timeKey, PersistentDataType.LONG, 0L);
        });
        return true;
    }

    /** Saves changes to a block shelf (entities save by themselves). */
    private static void commit(PersistentDataHolder h) {
        if (h instanceof TileState ts) {
            ts.update(true, false);
        }
    }

    private String category(Block b) {
        BlockState st = b.getState();
        if (!(st instanceof TileState ts)) {
            return null;
        }
        return ts.getPersistentDataContainer().get(catKey, PersistentDataType.STRING);
    }

    /** The stock on this shelf (filled up again if it is time), as counts per goods index. */
    private int[] stock(PersistentDataHolder ts, List<Goods> goods) {
        PersistentDataContainer pdc = ts.getPersistentDataContainer();
        long last = pdc.getOrDefault(timeKey, PersistentDataType.LONG, 0L);
        long now = System.currentTimeMillis();
        int[] s = new int[goods.size()];
        String saved = pdc.get(stockKey, PersistentDataType.STRING);
        if (saved == null || now - last >= everyMs()) {
            for (int i = 0; i < s.length; i++) {
                s[i] = goods.get(i).stock();
            }
            pdc.set(timeKey, PersistentDataType.LONG, now);
            save(ts, s);
            return s;
        }
        String[] parts = saved.split(",");
        for (int i = 0; i < s.length; i++) {
            try {
                s[i] = i < parts.length ? Integer.parseInt(parts[i]) : goods.get(i).stock();
            } catch (NumberFormatException e) {
                s[i] = 0;
            }
        }
        return s;
    }

    private void save(PersistentDataHolder ts, int[] s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(s[i]);
        }
        ts.getPersistentDataContainer().set(stockKey, PersistentDataType.STRING, sb.toString());
        commit(ts);
    }

    private long minutesLeft(PersistentDataHolder ts) {
        long last = ts.getPersistentDataContainer().getOrDefault(timeKey, PersistentDataType.LONG, 0L);
        return Math.max(0, (last + everyMs() - System.currentTimeMillis()) / 60_000L + 1);
    }

    // ------------------------------------------------------------ the menu

    static final class MartMenu implements InventoryHolder {
        Inventory inventory;
        Location shelf;
        UUID entity;
        String category;

        PersistentDataHolder holder() {
            if (entity != null) {
                Entity e = Bukkit.getEntity(entity);
                return e != null && e.isValid() ? e : null;
            }
            return shelf.getBlock().getState() instanceof TileState ts ? ts : null;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static String pretty(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private void open(Player p, Block b, String cat) {
        MartMenu m = new MartMenu();
        m.shelf = b.getLocation();
        open(p, m, cat);
    }

    private void open(Player p, MartMenu m, String cat) {
        PersistentDataHolder ts = m.holder();
        if (ts == null) {
            return;
        }
        List<Goods> goods = CATEGORIES.get(cat);
        int[] s = stock(ts, goods);
        m.category = cat;
        m.inventory = Bukkit.createInventory(m, 27, plugin.msg().get("mart.title", "category", pretty(cat)));
        for (int i = 0; i < goods.size() && i < 18; i++) {
            Goods g = goods.get(i);
            List<String> lore = new ArrayList<>(Menus.lore(s[i] > 0
                    ? plugin.msg().get("mart.entry", "amount", g.amount(), "price", Money.format(Money.fromDouble(g.price())), "stock", s[i])
                    : plugin.msg().get("mart.sold-out", "minutes", minutesLeft(ts))));
            ItemStack it = Menus.item(g.material(), "§f" + g.label(), false, lore);
            it.setAmount(Math.max(1, Math.min(g.material().getMaxStackSize(), g.amount())));
            m.inventory.setItem(i, it);
        }
        m.inventory.setItem(22, Menus.item(Material.CLOCK, plugin.msg().get("mart.restock-in", "every", everyMinutes(),
                "minutes", minutesLeft(ts)), false, List.of()));
        m.inventory.setItem(26, Menus.item(Material.BARRIER, plugin.msg().get("mart.close"), false, List.of()));
        p.openInventory(m.inventory);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) {
            return;
        }
        Material t = event.getClickedBlock().getType();
        if (t != Material.BARREL && t != Material.CHEST && t != Material.TRAPPED_CHEST) {
            return;
        }
        String cat = category(event.getClickedBlock());
        if (cat == null || !CATEGORIES.containsKey(cat)) {
            return;
        }
        event.setCancelled(true);
        open(event.getPlayer(), event.getClickedBlock(), cat);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onShelfEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Interaction i)) {
            return;
        }
        String cat = i.getPersistentDataContainer().get(catKey, PersistentDataType.STRING);
        if (cat == null || !CATEGORIES.containsKey(cat)) {
            return;
        }
        event.setCancelled(true);
        MartMenu m = new MartMenu();
        m.entity = i.getUniqueId();
        open(event.getPlayer(), m, cat);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof MartMenu m)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p) || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        int slot = event.getSlot();
        if (slot == 26) {
            p.closeInventory();
            return;
        }
        List<Goods> goods = CATEGORIES.get(m.category);
        PersistentDataHolder ts = m.holder();
        if (goods == null || slot >= goods.size() || ts == null) {
            return;
        }
        int[] s = stock(ts, goods);
        Goods g = goods.get(slot);
        if (s[slot] <= 0) {
            plugin.msg().send(p, "mart.sold-out", "minutes", minutesLeft(ts));
            return;
        }
        long price = Money.fromDouble(g.price());
        long balance = plugin.economy().balance(p.getUniqueId());
        String label = g.label();
        if (balance < price) {
            plugin.msg().send(p, "mart.too-expensive", "item", label, "price", Money.format(price), "balance", Money.format(balance));
            return;
        }
        if (p.getInventory().firstEmpty() < 0) {
            plugin.msg().send(p, "mart.inventory-full");
            return;
        }
        if (!plugin.economy().withdraw(p.getUniqueId(), price, "lumi mart " + g.material().name().toLowerCase(Locale.ROOT))) {
            return;
        }
        ItemStack bought = new ItemStack(g.material(), g.amount());
        if (g.name() != null) {
            org.bukkit.inventory.meta.ItemMeta meta = bought.getItemMeta();
            if (meta != null) {
                meta.setDisplayName("§f" + g.name());
                bought.setItemMeta(meta);
            }
        }
        p.getInventory().addItem(bought);
        s[slot]--;
        save(ts, s);
        plugin.storage().markDirty();
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.4f);
        plugin.msg().send(p, "mart.bought", "item", label, "price", Money.format(price),
                "balance", Money.format(plugin.economy().balance(p.getUniqueId())));
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.getOpenInventory().getTopInventory() == m.inventory) {
                MartMenu fresh = new MartMenu();
                fresh.shelf = m.shelf;
                fresh.entity = m.entity;
                open(p, fresh, m.category); // refresh the stock numbers
            }
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof MartMenu) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------ staff: /lumina mart

    public void command(Player p, String[] args) {
        String a = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (a.equals("restock")) {
            int n = 0;
            Chunk center = p.getLocation().getChunk();
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    if (!p.getWorld().isChunkLoaded(center.getX() + dx, center.getZ() + dz)) {
                        continue;
                    }
                    for (BlockState st : p.getWorld().getChunkAt(center.getX() + dx, center.getZ() + dz).getTileEntities()) {
                        if (st instanceof TileState ts && ts.getPersistentDataContainer().has(catKey, PersistentDataType.STRING)) {
                            ts.getPersistentDataContainer().remove(stockKey);
                            ts.update(true, false);
                            n++;
                        }
                    }
                }
            }
            for (Entity e : p.getNearbyEntities(64, 32, 64)) {
                if (e instanceof Interaction i && i.getPersistentDataContainer().has(catKey, PersistentDataType.STRING)) {
                    i.getPersistentDataContainer().remove(stockKey);
                    n++;
                }
            }
            plugin.msg().send(p, "mart.restocked", "count", n);
            return;
        }
        Block b = p.getTargetBlockExact(6);
        if (a.isEmpty() || (!a.equals("remove") && !CATEGORIES.containsKey(a))) {
            plugin.msg().send(p, "mart.usage", "categories", String.join("|", CATEGORIES.keySet()), "every", everyMinutes());
            return;
        }
        if (b == null || !(b.getState() instanceof TileState ts)) {
            plugin.msg().send(p, "mart.look-at-barrel");
            return;
        }
        if (a.equals("remove")) {
            ts.getPersistentDataContainer().remove(catKey);
            ts.getPersistentDataContainer().remove(stockKey);
            ts.update(true, false);
            plugin.msg().send(p, "mart.shelf-removed");
            return;
        }
        setShelf(b, a);
        plugin.msg().send(p, "mart.shelf-set", "category", a);
    }
}
