package nl.jamie1408g.lumina.guide;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.network.Line;
import nl.jamie1408g.lumina.network.Network;
import nl.jamie1408g.lumina.network.Place;
import nl.jamie1408g.lumina.network.Station;
import nl.jamie1408g.lumina.network.StationLocation;
import nl.jamie1408g.lumina.storage.PlayerData;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.FileConfiguration;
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
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The journey planner without typing: a menu with every place and station as an item. Pick where you
 * want to go and the trip is planned from the nearest station (or one you pick at the top), shown in
 * chat and guided with the bar at the top of the screen.
 *
 * Opened with the Journey Planner item (right-click; players get one the first time they enter
 * Lumina), a [Journey Planner] sign at a station (starts from that station), the button under
 * "Welcome to Lumina", or /route without anything after it.
 */
public final class PlannerMenu implements Listener {

    private enum Screen { TO, FROM }

    /** Marks our inventories and remembers what they show. */
    static final class View implements InventoryHolder {
        final Screen screen;
        final String fromKey;   // null = nearest station
        final String filter;    // null = everything, "places", or a line code
        final int page;
        final Map<Integer, Runnable> buttons = new HashMap<>();
        Inventory inventory;

        View(Screen screen, String fromKey, String filter, int page) {
            this.screen = screen;
            this.fromKey = fromKey;
            this.filter = filter;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int SIZE = 54;
    private static final int PER_PAGE = 36; // rows 2 to 5

    private final LuminaPlugin plugin;
    private final NamespacedKey itemKey;
    private boolean giveItem = true;
    private final java.util.Set<java.util.UUID> keptOnDeath = new java.util.HashSet<>();
    private Material itemMaterial = Material.COMPASS;

    public PlannerMenu(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "journey_planner");
    }

    public void load() {
        FileConfiguration c = plugin.getConfig();
        giveItem = c.getBoolean("planner.give-item", true);
        Material m = Material.matchMaterial(c.getString("planner.item", "COMPASS"));
        itemMaterial = m == null || !m.isItem() ? Material.COMPASS : m;
    }

    // ------------------------------------------------------------ the item

    public ItemStack item() {
        ItemStack item = new ItemStack(itemMaterial);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(plugin.msg().get("planner.item-name"));
            meta.setLore(lines("planner.item-lore"));
            meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
            meta.addItemFlags(ItemFlag.values());
            item.setItemMeta(meta);
        }
        return item;
    }

    private boolean isPlanner(ItemStack item) {
        ItemMeta meta = item == null ? null : item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private boolean hasItem(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (isPlanner(item)) {
                return true;
            }
        }
        return false;
    }

    /** Gives the Journey Planner item if they don't have one. False if there was no room. */
    public boolean give(Player player) {
        return give(player, true);
    }

    private boolean give(Player player, boolean announce) {
        if (hasItem(player)) {
            return true;
        }
        if (!player.getInventory().addItem(item()).isEmpty()) {
            return false;
        }
        if (announce) {
            announce(player);
        }
        return true;
    }

    /** Dying doesn't lose the planner: it isn't dropped, and it's back after respawning. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        boolean had = event.getDrops().removeIf(this::isPlanner);
        if (had) {
            keptOnDeath.add(event.getEntity().getUniqueId());
        }
    }

    @EventHandler
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (keptOnDeath.remove(player.getUniqueId())) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    give(player, false);
                }
            });
        }
    }

    /**
     * Tells them they got the planner: a title on screen, a sound, a chat message and a clickable
     * button. If the Lumina walkthrough is on screen (first visit), it waits until that's done, so the
     * title isn't lost under it.
     */
    private void announce(Player player) {
        new org.bukkit.scheduler.BukkitRunnable() {
            private int tries;

            @Override
            public void run() {
                if (!player.isOnline()) {
                    cancel();
                    return;
                }
                if (plugin.city().walkthrough().isRunning(player) && tries++ < 90) {
                    return; // check again in 2 seconds (at most 3 minutes)
                }
                cancel();
                player.sendTitle(plugin.msg().get("planner.item-given-title"), plugin.msg().get("planner.item-given-subtitle"),
                        10, 70, 20);
                player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                plugin.msg().send(player, "planner.item-given");
                sendButton(player);
            }
        }.runTaskTimer(plugin, 20L, 40L);
    }

    /** The first time someone is in Lumina: hand them the planner (once; signs and /lumina planner give it again). */
    public void giveOnce(Player player) {
        PlayerData data = plugin.data(player);
        if (!giveItem || data.plannerGiven()) {
            return;
        }
        if (give(player)) {
            data.setPlannerGiven(true);
            plugin.storage().markDirty();
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isPlanner(event.getItem())) {
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
            Material type = event.getClickedBlock().getType();
            if (type.isInteractable() || org.bukkit.Tag.ALL_SIGNS.isTagged(type)) {
                return; // doors, buttons, signs (a [Journey Planner] sign opens it itself) work as usual
            }
        } else if (event.getAction() != Action.RIGHT_CLICK_AIR) {
            return;
        }
        event.setCancelled(true);
        open(event.getPlayer(), null);
    }

    /** A clickable "[Plan a journey]" line in chat (no typing needed). */
    public void sendButton(Player player) {
        net.md_5.bungee.api.chat.TextComponent line = new net.md_5.bungee.api.chat.TextComponent(
                net.md_5.bungee.api.chat.TextComponent.fromLegacyText(plugin.msg().get("planner.button")));
        line.setClickEvent(new net.md_5.bungee.api.chat.ClickEvent(
                net.md_5.bungee.api.chat.ClickEvent.Action.RUN_COMMAND, "/route"));
        line.setHoverEvent(new net.md_5.bungee.api.chat.HoverEvent(net.md_5.bungee.api.chat.HoverEvent.Action.SHOW_TEXT,
                new net.md_5.bungee.api.chat.hover.content.Text(plugin.msg().get("planner.button-hover"))));
        player.spigot().sendMessage(line);
    }

    // ------------------------------------------------------------ the menu

    /** Opens "Where to?". fromStationKey: start from this station (a sign at it), or null for the nearest. */
    public void open(Player player, String fromStationKey) {
        show(player, new View(Screen.TO, fromStationKey, null, 0));
    }

    private void show(Player player, View view) {
        String title = plugin.msg().get(view.screen == Screen.TO ? "planner.title-to" : "planner.title-from");
        view.inventory = Bukkit.createInventory(view, SIZE, title);
        fill(player, view);
        player.openInventory(view.inventory);
    }

    private void fill(Player player, View view) {
        Network network = plugin.network().network();
        ItemStack pane = item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, " ", List.of(), false);
        for (int i = 0; i < 9; i++) {
            view.inventory.setItem(i, pane);
            view.inventory.setItem(45 + i, pane);
        }

        // Top row: where you start, a short explanation, close.
        Station from = view.fromKey == null ? null : network.byKey(view.fromKey);
        Network.Nearest nearest = network.nearest(player.getWorld().getName(), player.getLocation().getX(), player.getLocation().getZ());
        if (view.screen == Screen.TO) {
            String fromText = from != null ? from.name()
                    : nearest != null ? plugin.msg().get("planner.from-nearest", "station", nearest.station().name())
                    : plugin.msg().get("planner.from-unknown");
            button(view, 0, item(Material.ARMOR_STAND, plugin.msg().get("planner.from", "station", fromText),
                    lines("planner.from-lore"), false), () -> show(player, new View(Screen.FROM, view.fromKey, null, 0)));
            view.inventory.setItem(4, item(Material.COMPASS, plugin.msg().get("planner.help-title"), lines("planner.help"), false));
        } else {
            button(view, 0, item(Material.ARROW, plugin.msg().get("planner.back"), List.of(), false),
                    () -> show(player, new View(Screen.TO, view.fromKey, null, 0)));
            button(view, 4, item(Material.ARMOR_STAND, plugin.msg().get("planner.use-nearest"),
                    nearest == null ? lines("planner.from-unknown-lore")
                            : lines("planner.use-nearest-lore", "station", nearest.station().name()), view.fromKey == null),
                    () -> show(player, new View(Screen.TO, null, null, 0)));
        }
        button(view, 8, item(Material.BARRIER, plugin.msg().get("planner.close"), List.of(), false), player::closeInventory);

        // The places and stations for this filter and page.
        List<Runnable> actions = new ArrayList<>();
        List<ItemStack> items = new ArrayList<>();
        boolean showPlaces = view.screen == Screen.TO && (view.filter == null || view.filter.equals("places"));
        if (showPlaces) {
            List<Place> places = new ArrayList<>(network.places());
            places.sort(Comparator.comparing(p -> p.name().toLowerCase(Locale.ROOT)));
            for (Place place : places) {
                items.add(placeItem(player, place));
                actions.add(() -> go(player, view.fromKey, place.name()));
            }
        }
        if (view.filter == null || !view.filter.equals("places")) {
            for (Station station : stationsFor(network, view.filter)) {
                items.add(stationItem(player, network, station, view.screen == Screen.FROM && station.key().equals(view.fromKey)));
                if (view.screen == Screen.TO) {
                    actions.add(() -> go(player, view.fromKey, arg(station)));
                } else {
                    actions.add(() -> show(player, new View(Screen.TO, station.key(), null, 0)));
                }
            }
        }
        int pages = Math.max(1, (items.size() + PER_PAGE - 1) / PER_PAGE);
        int page = Math.min(view.page, pages - 1);
        for (int i = 0; i < PER_PAGE; i++) {
            int index = page * PER_PAGE + i;
            if (index >= items.size()) {
                break;
            }
            button(view, 9 + i, items.get(index), actions.get(index));
        }
        if (items.isEmpty()) {
            view.inventory.setItem(22, item(Material.GRAY_DYE, plugin.msg().get("planner.empty"), List.of(), false));
        }

        // Bottom row: filters (everything, places, each line) and pages.
        int slot = 45;
        button(view, slot++, item(Material.NETHER_STAR, plugin.msg().get("planner.filter-all"), List.of(), view.filter == null),
                () -> show(player, new View(view.screen, view.fromKey, null, 0)));
        if (view.screen == Screen.TO && !network.places().isEmpty()) {
            button(view, slot++, item(Material.FILLED_MAP, plugin.msg().get("planner.filter-places"), List.of(),
                    "places".equals(view.filter)), () -> show(player, new View(view.screen, view.fromKey, "places", 0)));
        }
        for (Line line : network.lines()) {
            if (slot > 51) {
                break;
            }
            button(view, slot++, item(material(line.color()), plugin.msg().get("planner.filter-line", "line", line.color() + line.name(),
                            "code", line.code()), lines("planner.filter-line-lore", "count", line.stations().size()),
                            line.code().equals(view.filter)),
                    () -> show(player, new View(view.screen, view.fromKey, line.code(), 0)));
        }
        if (page > 0) {
            button(view, 52, item(Material.ARROW, plugin.msg().get("planner.previous", "page", page, "pages", pages), List.of(), false),
                    () -> show(player, new View(view.screen, view.fromKey, view.filter, page - 1)));
        }
        if (page < pages - 1) {
            button(view, 53, item(Material.ARROW, plugin.msg().get("planner.next", "page", page + 2, "pages", pages), List.of(), false),
                    () -> show(player, new View(view.screen, view.fromKey, view.filter, page + 1)));
        }
    }

    /** All stations (alphabetical), or one line's stations in order. */
    private static List<Station> stationsFor(Network network, String lineCode) {
        if (lineCode != null) {
            Line line = network.line(lineCode);
            return line == null ? List.of() : new ArrayList<>(line.stations());
        }
        List<Station> all = new ArrayList<>(network.stations());
        all.sort(Comparator.comparing(s -> s.name().toLowerCase(Locale.ROOT)));
        return all;
    }

    /** Plans the trip, exactly like typing /route, and closes the menu. */
    private void go(Player player, String fromKey, String to) {
        player.closeInventory();
        Station from = fromKey == null ? null : plugin.network().network().byKey(fromKey);
        player.performCommand(from == null ? "route " + to : "route " + arg(from) + " " + to);
    }

    /** What to type for a station: its first code (unique), or its name. */
    private static String arg(Station station) {
        List<String> codes = station.codes();
        return codes.isEmpty() ? station.name() : codes.get(0);
    }

    private ItemStack placeItem(Player player, Place place) {
        List<String> lore = new ArrayList<>(lines("planner.place-lore", "stations", place.stationNames()));
        String away = away(player, place.location());
        if (away != null) {
            lore.add(away);
        }
        lore.add(plugin.msg().get("planner.click-to-go"));
        return item(Material.FILLED_MAP, plugin.msg().get("planner.place", "place", place.name()), lore, false);
    }

    private ItemStack stationItem(Player player, Network network, Station station, boolean selected) {
        List<String> lore = new ArrayList<>();
        List<String> lineNames = new ArrayList<>();
        Material material = Material.WHITE_CONCRETE;
        for (String code : station.lineCodes()) {
            Line line = network.line(code);
            if (line != null) {
                lineNames.add(line.color() + line.name() + " &8(" + station.codeOn(code) + ")");
                if (material == Material.WHITE_CONCRETE) {
                    material = material(line.color());
                }
            }
        }
        lore.add(plugin.msg().get("planner.station-lines", "lines", String.join("&7, ", lineNames)));
        if (!station.info().isEmpty()) {
            lore.add(plugin.msg().get("planner.station-info", "info", station.info()));
        }
        List<String> places = new ArrayList<>();
        for (Place place : network.placesAt(station)) {
            places.add(place.name());
        }
        if (!places.isEmpty()) {
            lore.add(plugin.msg().get("planner.station-places", "places", String.join(", ", places)));
        }
        String away = away(player, station.location());
        if (away != null) {
            lore.add(away);
        }
        lore.add(plugin.msg().get(selected ? "planner.selected" : "planner.click-to-go"));
        return item(material, plugin.msg().get("planner.station", "station", station.name(), "codes", station.codeLabel()),
                lore, selected || station.isInterchange());
    }

    private String away(Player player, StationLocation at) {
        if (at == null) {
            return null;
        }
        double d = at.horizontalDistance(player.getWorld().getName(), player.getLocation().getX(), player.getLocation().getZ());
        return d < 0 ? null : plugin.msg().get("planner.away", "distance", Math.round(d));
    }

    /** A concrete block in the line's chat colour. */
    static Material material(String color) {
        char c = 'f';
        if (color != null) {
            for (int i = 0; i + 1 < color.length(); i++) {
                if (color.charAt(i) == '&' || color.charAt(i) == '§') {
                    char next = Character.toLowerCase(color.charAt(i + 1));
                    if ("0123456789abcdef".indexOf(next) >= 0) {
                        c = next;
                    }
                }
            }
        }
        return switch (c) {
            case '0' -> Material.BLACK_CONCRETE;
            case '1', '9' -> Material.BLUE_CONCRETE;
            case '2' -> Material.GREEN_CONCRETE;
            case '3' -> Material.CYAN_CONCRETE;
            case '4', 'c' -> Material.RED_CONCRETE;
            case '5' -> Material.PURPLE_CONCRETE;
            case '6' -> Material.ORANGE_CONCRETE;
            case '7' -> Material.LIGHT_GRAY_CONCRETE;
            case '8' -> Material.GRAY_CONCRETE;
            case 'a' -> Material.LIME_CONCRETE;
            case 'b' -> Material.LIGHT_BLUE_CONCRETE;
            case 'd' -> Material.MAGENTA_CONCRETE;
            case 'e' -> Material.YELLOW_CONCRETE;
            default -> Material.WHITE_CONCRETE;
        };
    }

    // ------------------------------------------------------------ clicks

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof View view)) {
            return;
        }
        event.setCancelled(true);
        if (event.getRawSlot() < 0 || event.getRawSlot() >= SIZE) {
            return;
        }
        Runnable action = view.buttons.get(event.getRawSlot());
        if (action != null) {
            // Next tick: opening or closing inventories inside a click event is unreliable.
            Bukkit.getScheduler().runTask(plugin, action);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof View) {
            event.setCancelled(true);
        }
    }

    /** Closes open planner menus (when the plugin stops). */
    public void closeAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof View) {
                p.closeInventory();
            }
        }
    }

    // ------------------------------------------------------------ helpers

    private static void button(View view, int slot, ItemStack item, Runnable action) {
        view.inventory.setItem(slot, item);
        view.buttons.put(slot, action);
    }

    private List<String> lines(String key, Object... placeholders) {
        return Arrays.asList(plugin.msg().get(key, placeholders).split("\n"));
    }

    private ItemStack item(Material material, String name, List<String> lore, boolean glow) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> colored = new ArrayList<>();
            for (String l : lore) {
                colored.add(nl.jamie1408g.lumina.util.Msg.color(l));
            }
            meta.setLore(colored);
            meta.addItemFlags(ItemFlag.values());
            if (glow) {
                meta.setEnchantmentGlintOverride(true);
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
