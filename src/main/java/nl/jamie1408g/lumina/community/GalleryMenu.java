package nl.jamie1408g.lumina.community;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.community.Gallery.Kind;
import nl.jamie1408g.lumina.community.Gallery.Post;
import nl.jamie1408g.lumina.util.Menus;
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

/** The /gallery menu: builds, fan art, posting your own, and for staff the posts to review. */
public final class GalleryMenu implements InventoryHolder {

    public enum Page { BUILDS, ART, REVIEW }

    private static final int BUILDS = 45, ART = 46, POST_BUILD = 48, POST_ART = 49, REVIEW = 51, CLOSE = 53;

    private Inventory inventory;
    private Page page;
    private final List<Integer> ids = new ArrayList<>();

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public static void open(LuminaPlugin plugin, Gallery g, Player p, Page page) {
        if (page == Page.REVIEW && !g.isStaff(p)) {
            page = Page.BUILDS;
        }
        GalleryMenu m = new GalleryMenu();
        m.page = page;
        m.inventory = Bukkit.createInventory(m, 54, plugin.msg().get(switch (page) {
            case BUILDS -> "gallery.menu-builds";
            case ART -> "gallery.menu-art";
            case REVIEW -> "gallery.menu-review";
        }));
        m.fill(plugin, g, p);
        p.openInventory(m.inventory);
    }

    private void fill(LuminaPlugin plugin, Gallery g, Player p) {
        inventory.clear();
        ids.clear();
        ItemStack pane = Menus.item(Material.PINK_STAINED_GLASS_PANE, " ", false, List.of());
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, pane);
        }
        List<Post> list = switch (page) {
            case BUILDS -> g.list(Kind.BUILD, true);
            case ART -> g.list(Kind.ART, true);
            case REVIEW -> g.pending();
        };
        boolean staff = g.isStaff(p);
        for (Post post : list) {
            if (ids.size() >= 45) {
                break;
            }
            List<String> lore = new ArrayList<>(Menus.lore(plugin.msg().get("gallery.entry", "author", post.authorName,
                    "likes", post.likes.size(), "when", Gallery.when(post.created),
                    "x", Math.round(post.x), "y", Math.round(post.y), "z", Math.round(post.z))));
            if (!post.text.isEmpty()) {
                lore.addAll(Menus.wrap(post.text, 34));
            }
            if (post.likes.contains(p.getUniqueId())) {
                lore.add(ChatColor.RESET + plugin.msg().get("gallery.you-like"));
            }
            if (page == Page.REVIEW) {
                lore.add(ChatColor.RESET + plugin.msg().get(post.kind == Kind.ART ? "gallery.kind-art" : "gallery.kind-build"));
                lore.addAll(Menus.lore(plugin.msg().get("gallery.click-review")));
            } else {
                lore.addAll(Menus.lore(plugin.msg().get(page == Page.BUILDS ? "gallery.click-build" : "gallery.click-art")));
                if (staff || p.getUniqueId().equals(post.author)) {
                    lore.add(ChatColor.RESET + plugin.msg().get("gallery.click-remove"));
                }
            }
            ItemStack icon;
            if (post.kind == Kind.ART && post.map != null) {
                icon = post.map.clone();
                ItemMeta meta = icon.getItemMeta();
                if (meta != null) {
                    meta.setDisplayName(ChatColor.RESET + plugin.msg().get("gallery.entry-name", "title", post.title));
                    meta.setLore(lore);
                    icon.setItemMeta(meta);
                }
            } else {
                icon = Menus.item(Material.BRICKS, plugin.msg().get("gallery.entry-name", "title", post.title), false, lore);
            }
            inventory.setItem(ids.size(), icon);
            ids.add(post.id);
        }
        if (list.isEmpty()) {
            inventory.setItem(22, Menus.item(Material.PAPER, plugin.msg().get(page == Page.REVIEW ? "gallery.none-review"
                    : "gallery.none"), false, List.of()));
        }
        inventory.setItem(BUILDS, Menus.item(Material.BRICKS, plugin.msg().get("gallery.tab-builds"), page == Page.BUILDS,
                Menus.lore(plugin.msg().get("gallery.tab-count", "count", g.list(Kind.BUILD, true).size()))));
        inventory.setItem(ART, Menus.item(Material.FILLED_MAP, plugin.msg().get("gallery.tab-art"), page == Page.ART,
                Menus.lore(plugin.msg().get("gallery.tab-count", "count", g.list(Kind.ART, true).size()))));
        inventory.setItem(POST_BUILD, Menus.item(Material.OAK_SAPLING, plugin.msg().get("gallery.post-build"), false,
                Menus.lore(plugin.msg().get("gallery.post-build-lore"))));
        inventory.setItem(POST_ART, Menus.item(Material.MAP, plugin.msg().get("gallery.post-art"), false,
                Menus.lore(plugin.msg().get("gallery.post-art-lore"))));
        if (staff) {
            inventory.setItem(REVIEW, Menus.item(Material.WRITABLE_BOOK, plugin.msg().get("gallery.tab-review"), page == Page.REVIEW,
                    Menus.lore(plugin.msg().get("gallery.tab-count", "count", g.pending().size()))));
        }
        inventory.setItem(CLOSE, Menus.item(Material.BARRIER, plugin.msg().get("gallery.close"), false, List.of()));
    }

    void click(LuminaPlugin plugin, Gallery g, Player p, int slot, ClickType click) {
        switch (slot) {
            case BUILDS -> open(plugin, g, p, Page.BUILDS);
            case ART -> open(plugin, g, p, Page.ART);
            case POST_BUILD -> g.startPost(p, Kind.BUILD);
            case POST_ART -> g.startPost(p, Kind.ART);
            case REVIEW -> open(plugin, g, p, Page.REVIEW);
            case CLOSE -> p.closeInventory();
            default -> {
                if (slot >= ids.size()) {
                    return;
                }
                Post post = g.get(ids.get(slot));
                if (post == null) {
                    return;
                }
                if (page == Page.REVIEW) {
                    if (click == ClickType.LEFT) {
                        g.approve(p, post);
                    } else if (click == ClickType.RIGHT) {
                        g.remove(p, post);
                    } else if (click == ClickType.SHIFT_LEFT) {
                        p.closeInventory();
                        g.showWay(p, post);
                        return;
                    }
                    open(plugin, g, p, page);
                    return;
                }
                if (click == ClickType.SHIFT_RIGHT && (g.isStaff(p) || p.getUniqueId().equals(post.author))) {
                    g.remove(p, post);
                    open(plugin, g, p, page);
                } else if (click == ClickType.RIGHT) {
                    g.like(p, post);
                    open(plugin, g, p, page);
                } else if (click == ClickType.LEFT) {
                    p.closeInventory();
                    if (post.kind == Kind.BUILD) {
                        g.showWay(p, post);
                    } else {
                        g.showArt(p, post);
                    }
                }
            }
        }
    }
}
