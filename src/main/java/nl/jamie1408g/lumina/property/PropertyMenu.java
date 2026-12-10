package nl.jamie1408g.lumina.property;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.command.Cmd;
import nl.jamie1408g.lumina.network.Network;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The apartments menu, so nobody has to type /property: what's for sale (click one to see it and
 * buy it), your own homes (who may build there, the way there, selling back), and a page per
 * apartment. Opened with /property, an [Apartments] sign (the housing office) or an [Apartment]
 * sign on an apartment's door.
 */
public final class PropertyMenu implements InventoryHolder {

    public enum Page { FOR_SALE, BASES, MINE, DETAIL, SELL }

    private static final int SIZE = 54;
    private static final int TAB_SALE = 45, TAB_BASES = 46, TAB_MINE = 47, BACK = 45, CLOSE = 53;
    private static final int BUY = 31, WAY = 29, SELL = 33, CONFIRM = 30, CANCEL = 32;

    private Inventory inventory;
    private Page page;
    private String id;
    private final List<String> slots = new ArrayList<>();

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public Page page() {
        return page;
    }

    public static void open(LuminaPlugin plugin, Player p, Page page, String id) {
        PropertyMenu menu = new PropertyMenu();
        menu.page = page;
        menu.id = id;
        String title = switch (page) {
            case FOR_SALE -> plugin.msg().get("property.menu-title");
            case BASES -> plugin.msg().get("property.menu-bases-title");
            case MINE -> plugin.msg().get("property.menu-mine-title");
            case DETAIL, SELL -> plugin.msg().get("property.menu-detail-title", "id", id);
        };
        menu.inventory = Bukkit.createInventory(menu, SIZE, title);
        menu.fill(plugin, p);
        p.openInventory(menu.inventory);
    }

    private static ItemStack item(Material m, String name, boolean glow, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.RESET + name);
        meta.setLore(lore);
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        it.setItemMeta(meta);
        return it;
    }

    private static List<String> lines(LuminaPlugin plugin, String key, Object... placeholders) {
        List<String> out = new ArrayList<>();
        for (String l : plugin.msg().get(key, placeholders).split("\n")) {
            out.add(ChatColor.RESET + l);
        }
        return out;
    }

    /** "LM2 Civic Skyline, 120 m NE of it", or null if there is no station in that world. */
    static String nearestStation(LuminaPlugin plugin, Property p) {
        double x = (p.minX() + p.maxX()) / 2.0, z = (p.minZ() + p.maxZ()) / 2.0;
        Network.Nearest n = plugin.network().network().nearest(p.world(), x, z);
        if (n == null) {
            return null;
        }
        return plugin.msg().get("property.menu-station", "station", n.station().codeLabel() + " " + n.station().name(),
                "distance", Cmd.distance(Math.round(n.distance())),
                "direction", Cmd.compass(n.station().location().x(), n.station().location().z(), x, z));
    }

    private static String district(Property p) {
        return p.district().isEmpty() ? "-" : p.district();
    }

    private void fill(LuminaPlugin plugin, Player p) {
        inventory.clear();
        slots.clear();
        PropertyManager pm = plugin.properties();
        ItemStack pane = item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, " ", false, List.of());
        for (int i = 45; i < SIZE; i++) {
            inventory.setItem(i, pane);
        }
        inventory.setItem(CLOSE, item(Material.BARRIER, plugin.msg().get("property.menu-close"), false, List.of()));
        switch (page) {
            case FOR_SALE, BASES, MINE -> {
                boolean sale = page != Page.MINE;
                boolean bases = page == Page.BASES;
                List<Property> list = new ArrayList<>();
                for (Property pr : pm.all()) {
                    if (sale ? pr.forSale() && pr.isBase() == bases : pr.isMember(p.getUniqueId())) {
                        list.add(pr);
                    }
                }
                list.sort(Comparator.comparing((Property pr) -> pr.district().toLowerCase())
                        .thenComparingLong(Property::price).thenComparing(Property::id));
                for (Property pr : list) {
                    if (slots.size() >= 45) {
                        break;
                    }
                    List<String> lore = new ArrayList<>(lines(plugin, "property.menu-entry", "district", district(pr),
                            "size", pr.size(), "price", Money.format(pr.price()),
                            "x", (pr.minX() + pr.maxX()) / 2, "z", (pr.minZ() + pr.maxZ()) / 2));
                    String st = nearestStation(plugin, pr);
                    if (st != null) {
                        lore.add(ChatColor.RESET + st);
                    }
                    if (!sale && !p.getUniqueId().equals(pr.owner())) {
                        lore.add(ChatColor.RESET + plugin.msg().get("property.menu-trusted-in", "owner", pr.ownerName()));
                    }
                    lore.add(ChatColor.RESET + plugin.msg().get(sale ? "property.menu-click-buy" : "property.menu-click-open"));
                    Material icon = pr.isBase() ? Material.GRASS_BLOCK : sale ? Material.OAK_DOOR : Material.BIRCH_DOOR;
                    inventory.setItem(slots.size(), item(icon, plugin.msg().get("property.menu-name", "id", pr.id()), !sale, lore));
                    slots.add(pr.id());
                }
                if (list.isEmpty()) {
                    inventory.setItem(22, item(Material.PAPER, plugin.msg().get(bases ? "property.menu-none-bases"
                            : sale ? "property.menu-none-for-sale" : "property.menu-none-mine"), false, List.of()));
                }
                inventory.setItem(TAB_SALE, item(Material.OAK_DOOR, plugin.msg().get("property.menu-tab-sale"), page == Page.FOR_SALE,
                        lines(plugin, "property.menu-tab-sale-lore", "count", countForSale(pm, false))));
                inventory.setItem(TAB_BASES, item(Material.GRASS_BLOCK, plugin.msg().get("property.menu-tab-bases"), bases,
                        lines(plugin, "property.menu-tab-bases-lore", "count", countForSale(pm, true))));
                inventory.setItem(TAB_MINE, item(Material.BIRCH_DOOR, plugin.msg().get("property.menu-tab-mine"), !sale,
                        lines(plugin, "property.menu-tab-mine-lore", "count", pm.owned(p.getUniqueId(), false),
                                "max", pm.maxPerPlayer(), "bases", pm.owned(p.getUniqueId(), true), "maxbases", pm.maxBases())));
                inventory.setItem(49, item(Material.SUNFLOWER, plugin.msg().get("property.menu-wallet",
                        "balance", Money.format(plugin.economy().balance(p.getUniqueId()))), false, List.of()));
            }
            case DETAIL, SELL -> {
                Property pr = pm.get(id);
                inventory.setItem(BACK, item(Material.ARROW, plugin.msg().get("property.menu-back"), false, List.of()));
                if (pr == null) {
                    inventory.setItem(22, item(Material.PAPER, plugin.msg().get("property.unknown", "id", id), false, List.of()));
                    return;
                }
                String owner = pr.forSale() ? plugin.msg().get("property.for-sale") : pr.ownerName();
                List<String> lore = new ArrayList<>(lines(plugin, "property.menu-detail", "district", district(pr),
                        "size", pr.size(), "price", Money.format(pr.price()), "owner", owner,
                        "x", (pr.minX() + pr.maxX()) / 2, "y", pr.minY(), "z", (pr.minZ() + pr.maxZ()) / 2));
                String st = nearestStation(plugin, pr);
                if (st != null) {
                    lore.add(ChatColor.RESET + st);
                }
                inventory.setItem(13, item(pr.isBase() ? Material.GRASS_BLOCK : pr.forSale() ? Material.OAK_DOOR : Material.BIRCH_DOOR,
                        plugin.msg().get("property.menu-name", "id", pr.id()), false, lore));
                boolean mine = p.getUniqueId().equals(pr.owner());
                if (page == Page.SELL && mine) {
                    long refund = pr.price() * pm.sellBackPercent() / 100;
                    inventory.setItem(CONFIRM, item(Material.LIME_CONCRETE, plugin.msg().get("property.menu-sell-confirm"), false,
                            lines(plugin, "property.menu-sell-confirm-lore", "refund", Money.format(refund),
                                    "percent", pm.sellBackPercent())));
                    inventory.setItem(CANCEL, item(Material.RED_CONCRETE, plugin.msg().get("property.menu-cancel"), false, List.of()));
                    return;
                }
                inventory.setItem(WAY, item(Material.COMPASS, plugin.msg().get("property.menu-way"), false,
                        lines(plugin, "property.menu-way-lore")));
                if (pr.forSale()) {
                    long balance = plugin.economy().balance(p.getUniqueId());
                    boolean full = pm.owned(p.getUniqueId(), pr.isBase()) >= pm.max(pr.isBase());
                    String key = full ? "property.menu-buy-full" : balance < pr.price() ? "property.menu-buy-poor" : "property.menu-buy-lore";
                    inventory.setItem(BUY, item(full || balance < pr.price() ? Material.GRAY_CONCRETE : Material.LIME_CONCRETE,
                            plugin.msg().get("property.menu-buy", "price", Money.format(pr.price())), false,
                            lines(plugin, key, "balance", Money.format(balance), "max", pm.max(pr.isBase()))));
                } else if (mine) {
                    List<String> names = new ArrayList<>();
                    for (UUID u : pr.trusted()) {
                        OfflinePlayer op = Bukkit.getOfflinePlayer(u);
                        names.add(op.getName() == null ? u.toString().substring(0, 8) : op.getName());
                    }
                    inventory.setItem(BUY, item(Material.PLAYER_HEAD, plugin.msg().get("property.menu-trust"), false,
                            lines(plugin, "property.menu-trust-lore", "players", names.isEmpty() ? "-" : String.join(", ", names),
                                    "id", pr.id())));
                    inventory.setItem(SELL, item(Material.GOLD_INGOT, plugin.msg().get("property.menu-sell"), false,
                            lines(plugin, "property.menu-sell-lore", "refund", Money.format(pr.price() * pm.sellBackPercent() / 100),
                                    "percent", pm.sellBackPercent())));
                }
            }
        }
    }

    private static int countForSale(PropertyManager pm, boolean bases) {
        int n = 0;
        for (Property pr : pm.all()) {
            if (pr.forSale() && pr.isBase() == bases) {
                n++;
            }
        }
        return n;
    }

    void click(LuminaPlugin plugin, Player p, int slot) {
        PropertyManager pm = plugin.properties();
        if (slot == CLOSE) {
            p.closeInventory();
            return;
        }
        switch (page) {
            case FOR_SALE, BASES, MINE -> {
                if (slot == TAB_SALE) {
                    open(plugin, p, Page.FOR_SALE, null);
                } else if (slot == TAB_BASES) {
                    open(plugin, p, Page.BASES, null);
                } else if (slot == TAB_MINE) {
                    open(plugin, p, Page.MINE, null);
                } else if (slot < slots.size()) {
                    open(plugin, p, Page.DETAIL, slots.get(slot));
                }
            }
            case DETAIL, SELL -> {
                Property pr = pm.get(id);
                if (slot == BACK || pr == null) {
                    if (slot == BACK) {
                        open(plugin, p, pr != null && pr.isMember(p.getUniqueId()) ? Page.MINE
                                : pr != null && pr.isBase() ? Page.BASES : Page.FOR_SALE, null);
                    }
                    return;
                }
                boolean mine = p.getUniqueId().equals(pr.owner());
                if (page == Page.SELL) {
                    if (slot == CONFIRM && mine) {
                        pm.sell(p, pr);
                        open(plugin, p, Page.MINE, null);
                    } else if (slot == CANCEL) {
                        open(plugin, p, Page.DETAIL, id);
                    }
                    return;
                }
                if (slot == WAY) {
                    pm.showWay(p, pr);
                    p.closeInventory();
                } else if (slot == BUY && pr.forSale()) {
                    pm.buy(p, pr);
                    open(plugin, p, Page.DETAIL, id);
                } else if (slot == BUY && mine) {
                    p.closeInventory();
                    plugin.msg().send(p, "property.menu-trust-how", "id", pr.id());
                } else if (slot == SELL && mine) {
                    open(plugin, p, Page.SELL, id);
                }
            }
        }
    }
}
