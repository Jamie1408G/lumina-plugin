package nl.jamie1408g.lumina.util;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** Small helpers for chest menus. */
public final class Menus {

    private Menus() {
    }

    public static ItemStack item(Material m, String name, boolean glow, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.RESET + name);
            meta.setLore(lore);
            if (glow) {
                meta.setEnchantmentGlintOverride(true);
            }
            it.setItemMeta(meta);
        }
        return it;
    }

    /** A message split on "\n" into lore lines. */
    public static List<String> lore(String text) {
        List<String> out = new ArrayList<>();
        for (String l : text.split("\n")) {
            out.add(ChatColor.RESET + l);
        }
        return out;
    }

    /** Wraps plain text into grey lore lines of about this many characters. */
    public static List<String> wrap(String text, int width) {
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

    /** Player text without colour codes. */
    public static String clean(String input) {
        return input == null ? "" : ChatColor.stripColor(input.replace('&', ' ').replace('§', ' ')).trim();
    }
}
