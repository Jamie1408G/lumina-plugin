package nl.jamie1408g.lumina.events;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.events.CityEvent.Status;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * The /events menu: what's coming up (click to get a reminder), proposing an event, your own
 * proposals, and for staff the proposals waiting for approval.
 */
public final class EventMenu implements InventoryHolder {

    public enum Page { CALENDAR, MINE, REVIEW }

    private Inventory inventory;
    private Page page;
    private final List<Integer> ids = new ArrayList<>();

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public static void open(LuminaPlugin plugin, EventManager events, Player p, Page page) {
        EventMenu menu = new EventMenu();
        menu.page = page;
        String title = switch (page) {
            case CALENDAR -> plugin.msg().get("events.menu-title");
            case MINE -> plugin.msg().get("events.menu-mine");
            case REVIEW -> plugin.msg().get("events.menu-review");
        };
        menu.inventory = Bukkit.createInventory(menu, 54, title);
        menu.fill(plugin, events, p);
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

    private static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > width) {
                lines.add(ChatColor.GRAY + line.toString());
                line.setLength(0);
            }
            line.append(line.length() == 0 ? "" : " ").append(word);
        }
        if (line.length() > 0) {
            lines.add(ChatColor.GRAY + line.toString());
        }
        return lines;
    }

    private void fill(LuminaPlugin plugin, EventManager events, Player p) {
        inventory.clear();
        ids.clear();
        long now = System.currentTimeMillis();
        List<CityEvent> list = switch (page) {
            case CALENDAR -> events.upcoming();
            case MINE -> events.mine(p.getUniqueId());
            case REVIEW -> events.pending();
        };
        boolean staff = p.hasPermission(EventManager.ADMIN);
        for (CityEvent e : list) {
            if (ids.size() >= 45) {
                break;
            }
            List<String> lore = new ArrayList<>();
            if (e.live(now)) {
                lore.add(plugin.msg().get("events.lore-live", "until", EventTime.clock(e.end(), events.zone())));
            } else {
                lore.add(plugin.msg().get("events.lore-when", "when", EventTime.format(e.start, events.zone()),
                        "until", EventTime.clock(e.end(), events.zone()), "in", EventTime.until(e.start, now)));
            }
            if (e.description != null && !e.description.isEmpty()) {
                lore.addAll(wrap(e.description, 38));
            }
            lore.add(plugin.msg().get("events.lore-where", "where", events.where(e, p)));
            if (e.hasPlace && e.reward > 0) {
                lore.add(plugin.msg().get("events.lore-reward", "reward", Money.format(e.reward),
                        "minutes", Math.min(events.minMinutes, Math.max(1, e.minutes))));
            }
            if (e.paid.contains(p.getUniqueId())) {
                lore.add(plugin.msg().get("events.lore-got-reward"));
            }
            lore.add(plugin.msg().get("events.lore-by", "player", e.proposerName));
            Material icon;
            boolean glow = false;
            switch (page) {
                case CALENDAR -> {
                    boolean reminding = e.remind.contains(p.getUniqueId());
                    icon = e.live(now) ? Material.FIREWORK_ROCKET : Material.CLOCK;
                    glow = reminding || e.live(now);
                    lore.add("");
                    lore.add(plugin.msg().get(reminding ? "events.lore-reminding" : "events.lore-remind-me"));
                    if (e.hasPlace && staff) {
                        lore.add(plugin.msg().get("events.lore-staff-go"));
                    }
                    if (staff) {
                        lore.add(plugin.msg().get("events.lore-staff-cancel"));
                    }
                }
                case MINE -> {
                    icon = e.status == Status.APPROVED ? Material.LIME_DYE : e.status == Status.PENDING ? Material.YELLOW_DYE
                            : Material.GRAY_DYE;
                    lore.add(plugin.msg().get("events.status-" + e.status.name().toLowerCase(java.util.Locale.ROOT)));
                    if (e.status == Status.PENDING) {
                        lore.add(plugin.msg().get("events.lore-withdraw"));
                    }
                }
                default -> {
                    icon = Material.WRITABLE_BOOK;
                    lore.add("");
                    lore.add(plugin.msg().get("events.lore-approve"));
                    lore.add(plugin.msg().get("events.lore-reject"));
                    if (e.hasPlace) {
                        lore.add(plugin.msg().get("events.lore-staff-go"));
                    }
                }
            }
            inventory.setItem(ids.size(), item(icon, ChatColor.WHITE + e.name, glow, lore));
            ids.add(e.id);
        }
        if (list.isEmpty()) {
            inventory.setItem(22, item(Material.PAPER, plugin.msg().get("events.empty-" + page.name().toLowerCase(java.util.Locale.ROOT)),
                    false, List.of()));
        }
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ", false, List.of());
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, pane);
        }
        if (page == Page.CALENDAR) {
            if (p.hasPermission(EventManager.PROPOSE)) {
                inventory.setItem(45, item(Material.WRITABLE_BOOK, plugin.msg().get("events.button-propose"), false,
                        List.of(plugin.msg().get(staff ? "events.button-propose-staff" : "events.button-propose-lore"))));
                inventory.setItem(46, item(Material.BOOK, plugin.msg().get("events.button-mine"), false, List.of()));
            }
            inventory.setItem(49, item(Material.KNOWLEDGE_BOOK, plugin.msg().get("events.button-help"), false,
                    wrap(ChatColor.stripColor(plugin.msg().get("events.help-lore", "minutes", events.minMinutes,
                            "radius", events.radius)), 38)));
            if (staff) {
                int waiting = events.pending().size();
                inventory.setItem(52, item(Material.BELL, plugin.msg().get("events.button-review", "count", waiting), waiting > 0,
                        List.of()));
            }
        } else {
            inventory.setItem(45, item(Material.ARROW, plugin.msg().get("events.button-back"), false, List.of()));
        }
        inventory.setItem(53, item(Material.OAK_DOOR, plugin.msg().get("events.button-close"), false, List.of()));
    }

    void click(LuminaPlugin plugin, EventManager events, Player p, int slot, ClickType type) {
        if (slot == 53) {
            p.closeInventory();
            return;
        }
        if (slot >= 45) {
            if (page != Page.CALENDAR && slot == 45) {
                open(plugin, events, p, Page.CALENDAR);
            } else if (page == Page.CALENDAR && slot == 45 && p.hasPermission(EventManager.PROPOSE)) {
                events.startProposal(p);
            } else if (page == Page.CALENDAR && slot == 46 && p.hasPermission(EventManager.PROPOSE)) {
                open(plugin, events, p, Page.MINE);
            } else if (page == Page.CALENDAR && slot == 52 && p.hasPermission(EventManager.ADMIN)) {
                open(plugin, events, p, Page.REVIEW);
            }
            return;
        }
        if (slot >= ids.size()) {
            return;
        }
        CityEvent e = events.get(ids.get(slot));
        if (e == null) {
            fill(plugin, events, p);
            return;
        }
        boolean staff = p.hasPermission(EventManager.ADMIN);
        switch (page) {
            case CALENDAR -> {
                if (staff && type == ClickType.SHIFT_RIGHT) {
                    events.cancel(e, p.getName());
                    plugin.msg().send(p, "events.cancelled", "name", e.name);
                } else if (staff && type == ClickType.SHIFT_LEFT && e.hasPlace) {
                    go(p, e);
                    return;
                } else {
                    boolean on = events.toggleReminder(e, p);
                    plugin.msg().send(p, on ? "events.reminder-on" : "events.reminder-off", "name", e.name);
                }
            }
            case MINE -> {
                if (e.status == Status.PENDING && type == ClickType.SHIFT_RIGHT) {
                    events.cancel(e, p.getName());
                    plugin.msg().send(p, "events.withdrawn", "name", e.name);
                }
            }
            case REVIEW -> {
                if (!staff) {
                    return;
                }
                if (type == ClickType.SHIFT_LEFT && e.hasPlace) {
                    go(p, e);
                    return;
                }
                if (type.isLeftClick()) {
                    events.approve(e, p.getName());
                    plugin.msg().send(p, "events.approved", "name", e.name);
                } else if (type.isRightClick()) {
                    events.reject(e, p.getName());
                    plugin.msg().send(p, "events.rejected", "name", e.name);
                }
            }
        }
        fill(plugin, events, p);
    }

    private static void go(Player p, CityEvent e) {
        World w = Bukkit.getWorld(e.world);
        if (w != null) {
            p.closeInventory();
            p.teleport(new Location(w, e.x, e.y, e.z, p.getLocation().getYaw(), p.getLocation().getPitch()));
        }
    }
}
