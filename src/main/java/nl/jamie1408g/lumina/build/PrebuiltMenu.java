package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** Advanced Building → Prebuilt buildings: click one, then point, pin, drag and build it. */
public final class PrebuiltMenu implements InventoryHolder {

    private Inventory inventory;
    private final List<String> keys = new ArrayList<>();

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    static void open(LuminaPlugin plugin, Player p) {
        PrebuiltMenu m = new PrebuiltMenu();
        m.inventory = Bukkit.createInventory(m, 54, ChatColor.DARK_AQUA + "Prebuilt buildings");
        for (String key : Prebuilt.keys()) {
            if (m.keys.size() >= 45) {
                break;
            }
            Prebuilt pb = Prebuilt.get(key, plugin.getLogger());
            if (pb == null) {
                continue;
            }
            ItemStack it = new ItemStack(pb.icon);
            ItemMeta meta = it.getItemMeta();
            meta.setDisplayName(ChatColor.RESET + "" + ChatColor.AQUA + pb.name);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + pb.description);
            lore.add(ChatColor.DARK_GRAY + "" + pb.sizeX + " x " + pb.sizeY + " x " + pb.sizeZ + ", " + pb.solid + " blocks");
            long setup = pb.markers.stream().filter(mk -> !mk.kind().equals("light") && !mk.kind().equals("frame")).count();
            if (setup > 0) {
                lore.add(ChatColor.GREEN + "Sets itself up when pasted (" + setup + " spots)");
            }
            lore.add(ChatColor.YELLOW + "Click: put it on your clipboard and paste it");
            meta.setLore(lore);
            it.setItemMeta(meta);
            m.inventory.setItem(m.keys.size(), it);
            m.keys.add(key);
        }
        ItemStack help = new ItemStack(Material.KNOWLEDGE_BOOK);
        ItemMeta hm = help.getItemMeta();
        hm.setDisplayName(ChatColor.RESET + "" + ChatColor.WHITE + "How to place one");
        hm.setLore(List.of(ChatColor.GRAY + "It follows where you look (point at the spot)",
                ChatColor.GRAY + "Right-click: pin it there",
                ChatColor.GRAY + "Right-click an arrow (red X, green Y, blue Z): drag it",
                ChatColor.GRAY + "   along that axis, right-click again to drop it",
                ChatColor.GRAY + "Left-click: 1 block away, sneak + left-click: 1 closer",
                ChatColor.GRAY + "Turn / flip in /build, sneak + right-click: let go",
                ChatColor.GRAY + "Right-click (twice for big ones): build it"));
        help.setItemMeta(hm);
        m.inventory.setItem(49, help);
        ItemStack close = new ItemStack(Material.OAK_DOOR);
        ItemMeta cm = close.getItemMeta();
        cm.setDisplayName(ChatColor.RESET + "" + ChatColor.WHITE + "Back");
        close.setItemMeta(cm);
        m.inventory.setItem(53, close);
        p.openInventory(m.inventory);
    }

    void click(BuildManager build, Player p, int slot) {
        if (slot == 53) {
            p.closeInventory();
            build.openMenuLater(p);
            return;
        }
        if (slot >= 0 && slot < keys.size()) {
            p.closeInventory();
            build.startPrebuilt(p, keys.get(slot));
        }
    }
}
