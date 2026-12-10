package nl.jamie1408g.lumina.property;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.storage.PlayerData;
import nl.jamie1408g.lumina.storage.Storage;
import nl.jamie1408g.lumina.command.Cmd;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/** Properties (apartments), buying and selling, and optional build protection. */
public final class PropertyManager implements Listener {

    private final LuminaPlugin plugin;
    private final File file;
    private final Map<String, Property> properties = new LinkedHashMap<>();
    private final Map<UUID, Location[]> selections = new HashMap<>();
    /** /lumina pos1 to pos20, kept over restarts. */
    private final File positionsFile;
    private int maxPerPlayer = 2;
    private int maxBases = 1;
    private int sellBackPercent = 75;
    private boolean protection = true;

    public PropertyManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "properties.yml");
        this.positionsFile = new File(plugin.getDataFolder(), "positions.yml");
    }

    public void loadSettings() {
        maxPerPlayer = Math.max(1, plugin.getConfig().getInt("property.max-per-player", 2));
        maxBases = Math.max(1, plugin.getConfig().getInt("property.max-bases", 1));
        sellBackPercent = Math.max(0, Math.min(100, plugin.getConfig().getInt("property.sell-back-percent", 75)));
        protection = plugin.getConfig().getBoolean("property.protection", true);
    }

    public void load() {
        loadSettings();
        loadPositions();
        properties.clear();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yaml.getConfigurationSection("properties");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            Property property = new Property(id, s.getString("world", "world"),
                    s.getInt("min.x"), s.getInt("min.y"), s.getInt("min.z"),
                    s.getInt("max.x"), s.getInt("max.y"), s.getInt("max.z"),
                    s.getLong("price"), s.getString("district", ""));
            property.setBase(s.getBoolean("base", false));
            String owner = s.getString("owner");
            if (owner != null && !owner.isEmpty()) {
                try {
                    property.setOwner(UUID.fromString(owner), s.getString("owner-name", "?"));
                    for (String t : s.getStringList("trusted")) {
                        property.trusted().add(UUID.fromString(t));
                    }
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning("Property " + id + " has an invalid owner; it is for sale again.");
                    property.setOwner(null, null);
                }
            }
            properties.put(id.toLowerCase(Locale.ROOT), property);
        }
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Property p : properties.values()) {
            String base = "properties." + p.id() + ".";
            yaml.set(base + "world", p.world());
            yaml.set(base + "min.x", p.minX());
            yaml.set(base + "min.y", p.minY());
            yaml.set(base + "min.z", p.minZ());
            yaml.set(base + "max.x", p.maxX());
            yaml.set(base + "max.y", p.maxY());
            yaml.set(base + "max.z", p.maxZ());
            yaml.set(base + "price", p.price());
            yaml.set(base + "district", p.district());
            if (p.isBase()) {
                yaml.set(base + "base", true);
            }
            if (p.owner() != null) {
                yaml.set(base + "owner", p.owner().toString());
                yaml.set(base + "owner-name", p.ownerName());
                List<String> trusted = new ArrayList<>();
                for (UUID uuid : p.trusted()) {
                    trusted.add(uuid.toString());
                }
                yaml.set(base + "trusted", trusted);
            }
        }
        try {
            Storage.writeAtomic(file.toPath(), yaml.saveToString());
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save properties.yml", e);
        }
    }

    // ------------------------------------------------------------ lookups

    public Collection<Property> all() {
        return Collections.unmodifiableCollection(properties.values());
    }

    public Property get(String id) {
        return id == null ? null : properties.get(id.toLowerCase(Locale.ROOT));
    }

    /** The smallest property at a location (so an apartment inside a building wins). */
    public Property at(Location location) {
        Property best = null;
        for (Property p : properties.values()) {
            if (p.contains(location) && (best == null || p.volume() < best.volume())) {
                best = p;
            }
        }
        return best;
    }

    public List<Property> ownedBy(UUID uuid) {
        List<Property> result = new ArrayList<>();
        for (Property p : properties.values()) {
            if (uuid.equals(p.owner())) {
                result.add(p);
            }
        }
        return result;
    }

    public int sellBackPercent() {
        return sellBackPercent;
    }

    public int maxPerPlayer() {
        return maxPerPlayer;
    }

    public int maxBases() {
        return maxBases;
    }

    /** How many apartments (or side bases) this player owns. */
    public int owned(UUID uuid, boolean bases) {
        int n = 0;
        for (Property p : ownedBy(uuid)) {
            if (p.isBase() == bases) {
                n++;
            }
        }
        return n;
    }

    /** The limit for this kind: apartments max-per-player, side bases max-bases. */
    public int max(boolean bases) {
        return bases ? maxBases : maxPerPlayer;
    }

    // ------------------------------------------------------------ menu and signs (no commands needed)

    /** The apartments menu: what's for sale. */
    public void openMenu(Player player) {
        PropertyMenu.open(plugin, player, PropertyMenu.Page.FOR_SALE, null);
    }

    /** Where it is: coordinates, the nearest station and which way to walk; the compass points there. */
    public void showWay(Player player, Property p) {
        int x = (p.minX() + p.maxX()) / 2, z = (p.minZ() + p.maxZ()) / 2;
        String station = PropertyMenu.nearestStation(plugin, p);
        boolean sameWorld = player.getWorld().getName().equals(p.world());
        String direction = sameWorld ? Cmd.compass(player.getLocation().getX(), player.getLocation().getZ(), x, z) : "-";
        long distance = sameWorld ? Math.round(Math.hypot(player.getLocation().getX() - x, player.getLocation().getZ() - z)) : -1;
        plugin.msg().send(player, "property.way", "id", p.id(), "x", x, "y", p.minY(), "z", z,
                "distance", distance < 0 ? "-" : Cmd.distance(distance), "direction", direction,
                "station", station == null ? plugin.msg().get("property.way-no-station") : station);
        if (sameWorld) {
            player.setCompassTarget(new Location(player.getWorld(), x + 0.5, p.minY(), z + 0.5));
        }
    }

    private static String signType(String firstLine) {
        String t = Msg.strip(firstLine).trim().toLowerCase(Locale.ROOT);
        return switch (t) {
            case "[apartment]", "[property]", "[home]" -> "one";
            case "[apartments]", "[properties]", "[housing]" -> "list";
            default -> null;
        };
    }

    /** Staff write [Apartment] + the property id on a sign at its door, or [Apartments] at the housing office. */
    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        String type = signType(event.getLine(0));
        if (type == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().send(player, "signs.no-permission");
            return;
        }
        if (event.getSide() != Side.FRONT) {
            event.setCancelled(true);
            plugin.msg().send(player, "signs.front-only");
            return;
        }
        if (type.equals("list")) {
            event.setLine(0, Msg.color("&3&l[Apartments]"));
            event.setLine(1, Msg.color("&0" + plugin.msg().get("property.sign-list-1")));
            event.setLine(2, Msg.color("&0" + plugin.msg().get("property.sign-list-2")));
            event.setLine(3, Msg.color("&8" + plugin.msg().get("property.sign-list-3")));
            plugin.msg().send(player, "property.sign-list-created");
            return;
        }
        Property p = get(Msg.strip(event.getLine(1)).trim());
        if (p == null) {
            event.setCancelled(true);
            plugin.msg().send(player, "property.sign-unknown", "id", Msg.strip(event.getLine(1)).trim());
            return;
        }
        String[] lines = signLines(p);
        for (int i = 0; i < 4; i++) {
            event.setLine(i, lines[i]);
        }
        plugin.msg().send(player, "property.sign-created", "id", p.id());
    }

    private String[] signLines(Property p) {
        return new String[] {
                Msg.color("&3&l[Apartment]"),
                Msg.color("&0&l" + p.id()),
                Msg.color(p.forSale() ? "&2" + Money.format(p.price()) : "&8" + plugin.msg().get("property.sign-sold")),
                Msg.color(p.forSale() ? "&8" + plugin.msg().get("property.sign-click") : "&8" + (p.ownerName() == null ? "" : p.ownerName()))};
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSignClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !Tag.ALL_SIGNS.isTagged(block.getType())) {
            return;
        }
        BlockState state = block.getState();
        if (!(state instanceof Sign sign)) {
            return;
        }
        String[] lines = sign.getSide(Side.FRONT).getLines();
        String type = signType(lines[0]);
        if (type == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (type.equals("list")) {
            openMenu(player);
            return;
        }
        Property p = get(Msg.strip(lines[1]).trim());
        if (p == null) {
            plugin.msg().send(player, "property.unknown", "id", Msg.strip(lines[1]).trim());
            return;
        }
        // keep the sign up to date (sold / for sale again)
        String[] fresh = signLines(p);
        boolean changed = false;
        for (int i = 0; i < 4; i++) {
            if (!fresh[i].equals(lines[i])) {
                sign.getSide(Side.FRONT).setLine(i, fresh[i]);
                changed = true;
            }
        }
        if (changed) {
            sign.update(false, false);
        }
        PropertyMenu.open(plugin, player, PropertyMenu.Page.DETAIL, p.id());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof PropertyMenu menu)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player p && event.getClickedInventory() == event.getView().getTopInventory()) {
            menu.click(plugin, p, event.getSlot());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof PropertyMenu) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------ admin

    /** Number of positions: pos1 and pos2 for properties and districts, pos1 to pos20 for the city border. */
    public static final int POSITIONS = 20;

    public void setPos(Player player, int index) {
        Location[] selection = selections.computeIfAbsent(player.getUniqueId(), k -> new Location[POSITIONS]);
        selection[index] = player.getLocation().getBlock().getLocation();
        Location l = selection[index];
        plugin.msg().send(player, "property.pos-set", "pos", index + 1,
                "x", l.getBlockX(), "y", l.getBlockY(), "z", l.getBlockZ());
        savePositions();
    }

    /** Positions from positions.yml (worlds that aren't loaded are skipped). */
    private void loadPositions() {
        selections.clear();
        if (!positionsFile.exists()) {
            return;
        }
        ConfigurationSection root = YamlConfiguration.loadConfiguration(positionsFile).getConfigurationSection("players");
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (s == null) {
                continue;
            }
            Location[] selection = new Location[POSITIONS];
            for (int i = 0; i < POSITIONS; i++) {
                String text = s.getString(String.valueOf(i + 1));
                if (text == null) {
                    continue;
                }
                String[] parts = text.split(",");
                org.bukkit.World world = parts.length == 4 ? org.bukkit.Bukkit.getWorld(parts[0].trim()) : null;
                if (world == null) {
                    continue;
                }
                try {
                    selection[i] = new Location(world, Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()),
                            Integer.parseInt(parts[3].trim()));
                } catch (NumberFormatException ignored) {
                    // a damaged line: skip that position
                }
            }
            selections.put(uuid, selection);
        }
    }

    private void savePositions() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Location[]> e : selections.entrySet()) {
            for (int i = 0; i < e.getValue().length; i++) {
                Location l = e.getValue()[i];
                if (l != null && l.getWorld() != null) {
                    yaml.set("players." + e.getKey() + "." + (i + 1),
                            l.getWorld().getName() + "," + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ());
                }
            }
        }
        try {
            yaml.save(positionsFile);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Could not save positions.yml", ex);
        }
    }

    /** The positions set with /lumina pos1 to pos20 (any may be null), or null. Kept over restarts. */
    public Location[] selection(Player player) {
        return selections.get(player.getUniqueId());
    }

    public void clearPositions(Player player) {
        selections.remove(player.getUniqueId());
        savePositions();
    }

    public Property create(Player player, String id, long price, String district) {
        Location[] selection = selections.get(player.getUniqueId());
        if (selection == null || selection[0] == null || selection[1] == null) {
            plugin.msg().send(player, "property.need-selection");
            return null;
        }
        if (selection[0].getWorld() == null || !selection[0].getWorld().equals(selection[1].getWorld())) {
            plugin.msg().send(player, "property.need-selection");
            return null;
        }
        if (get(id) != null) {
            plugin.msg().send(player, "property.exists", "id", id);
            return null;
        }
        Property property = new Property(id, selection[0].getWorld().getName(),
                selection[0].getBlockX(), selection[0].getBlockY(), selection[0].getBlockZ(),
                selection[1].getBlockX(), selection[1].getBlockY(), selection[1].getBlockZ(), price, district);
        properties.put(id.toLowerCase(Locale.ROOT), property);
        save();
        return property;
    }

    /** A property from two corners (used by prebuilt buildings); false if the id is taken. */
    public boolean createAt(String id, Location a, Location b, long price, boolean base) {
        if (get(id) != null || a.getWorld() == null || !a.getWorld().equals(b.getWorld())) {
            return false;
        }
        Property property = new Property(id, a.getWorld().getName(), a.getBlockX(), a.getBlockY(), a.getBlockZ(),
                b.getBlockX(), b.getBlockY(), b.getBlockZ(), price, null);
        property.setBase(base);
        properties.put(id.toLowerCase(Locale.ROOT), property);
        save();
        return true;
    }

    public void delete(Property property) {
        properties.remove(property.id().toLowerCase(Locale.ROOT));
        save();
    }

    // ------------------------------------------------------------ player actions

    public void buy(Player player, Property property) {
        if (!property.forSale()) {
            plugin.msg().send(player, "property.not-for-sale", "id", property.id(), "owner", property.ownerName());
            return;
        }
        if (owned(player.getUniqueId(), property.isBase()) >= max(property.isBase())) {
            plugin.msg().send(player, property.isBase() ? "property.max-bases" : "property.max-owned", "max", max(property.isBase()));
            return;
        }
        PlayerData data = plugin.data(player);
        if (!plugin.economy().withdraw(player.getUniqueId(), property.price(), "buy property " + property.id())) {
            plugin.msg().send(player, "general.not-enough-money", "amount", Money.format(property.price()),
                    "balance", Money.format(data.balance()));
            return;
        }
        property.setOwner(player.getUniqueId(), player.getName());
        save();
        plugin.storage().markDirty();
        plugin.msg().send(player, "property.bought", "id", property.id(), "price", Money.format(property.price()));
        plugin.gates().playSuccess(player);
    }

    public void sell(Player player, Property property) {
        if (!player.getUniqueId().equals(property.owner())) {
            plugin.msg().send(player, "property.not-yours", "id", property.id());
            return;
        }
        long refund = property.price() * sellBackPercent / 100;
        property.setOwner(null, null);
        save();
        plugin.economy().deposit(player.getUniqueId(), refund, "sell property " + property.id());
        plugin.storage().markDirty();
        plugin.msg().send(player, "property.sold", "id", property.id(), "refund", Money.format(refund),
                "percent", sellBackPercent);
    }

    public void evict(Property property) {
        property.setOwner(null, null);
        save();
    }

    // ------------------------------------------------------------ protection

    /** Whether the player may build/change things at this location. */
    public boolean canBuild(Player player, Location location) {
        if (!protection) {
            return true;
        }
        Property property = at(location);
        if (property == null) {
            return true;
        }
        if (player.hasPermission("lumina.property.bypass") || plugin.jobs().propertyBypass(player)) {
            return true;
        }
        return !property.forSale() && property.isMember(player.getUniqueId());
    }

    private static boolean isEntrance(Material type) {
        return Tag.DOORS.isTagged(type) || Tag.TRAPDOORS.isTagged(type) || Tag.FENCE_GATES.isTagged(type)
                || Tag.BUTTONS.isTagged(type);
    }

    private boolean deny(Player player, Location location) {
        if (canBuild(player, location)) {
            return false;
        }
        Property property = at(location);
        plugin.msg().actionBar(player, property != null && property.forSale() ? "property.protected-for-sale-bar"
                : "property.protected-bar", "id", property == null ? "?" : property.id());
        return true;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (deny(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (deny(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        if (event.useInteractedBlock() == org.bukkit.event.Event.Result.DENY) {
            return;
        }
        Block block = event.getClickedBlock();
        if (!protection || !block.getType().isInteractable()) {
            return;
        }
        Property property = at(block.getLocation());
        // Doors, gates and buttons of empty properties stay usable, so people can look around before buying.
        if (property == null || (property.forSale() && isEntrance(block.getType()))) {
            return;
        }
        if (deny(event.getPlayer(), block.getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (deny(event.getPlayer(), event.getBlockClicked().getRelative(event.getBlockFace()).getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (deny(event.getPlayer(), event.getBlockClicked().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        if (event.getPlayer() != null && deny(event.getPlayer(), event.getEntity().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        Player player = playerOf(event.getRemover());
        if (player != null && deny(player, event.getEntity().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (entity instanceof Player) {
            return;
        }
        if (entity instanceof org.bukkit.entity.ItemFrame || entity instanceof org.bukkit.entity.ArmorStand) {
            if (deny(event.getPlayer(), entity.getLocation())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (deny(event.getPlayer(), event.getRightClicked().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        Entity target = event.getEntity();
        if (!(target instanceof org.bukkit.entity.ItemFrame || target instanceof org.bukkit.entity.ArmorStand)) {
            return;
        }
        Player player = playerOf(event.getDamager());
        if (player != null && deny(player, target.getLocation())) {
            event.setCancelled(true);
        }
    }

    private static Player playerOf(Entity entity) {
        if (entity instanceof Player player) {
            return player;
        }
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }
}
