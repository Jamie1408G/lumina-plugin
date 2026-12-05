package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;

import java.io.File;

/**
 * Older versions put the Advanced Building menu on Minecraft's "Quick Actions" key with a small
 * datapack in the main world. That shortcut is gone (only /build opens the menu now), so this
 * removes the datapack those versions wrote. The server stops using it from its next start.
 */
final class QuickActions {

    static final String PACK = "lumina_advanced_building";

    /** The files the old versions wrote, deepest first. */
    private static final String[] FILES = {
            "data/lumina/dialog/advanced_building.json",
            "data/minecraft/tags/dialog/quick_actions.json",
            "pack.mcmeta",
    };

    /** Folders those files sit in, deepest first (only removed once empty). */
    private static final String[] FOLDERS = {
            "data/lumina/dialog", "data/lumina",
            "data/minecraft/tags/dialog", "data/minecraft/tags", "data/minecraft",
            "data", "",
    };

    private QuickActions() {
    }

    /** Removes the old Quick Actions datapack if it is there. True when something was removed. */
    static boolean remove(LuminaPlugin plugin) {
        if (Bukkit.getWorlds().isEmpty()) {
            return false;
        }
        File pack = new File(new File(Bukkit.getWorlds().get(0).getWorldFolder(), "datapacks"), PACK);
        if (!pack.isDirectory()) {
            return false;
        }
        for (String f : FILES) {
            File file = new File(pack, f);
            if (file.isFile() && !file.delete()) {
                plugin.getLogger().warning("Advanced Building: could not remove " + file.getPath());
            }
        }
        for (String d : FOLDERS) {
            File dir = d.isEmpty() ? pack : new File(pack, d);
            String[] left = dir.list();
            if (left != null && left.length == 0) {
                dir.delete();
            }
        }
        if (pack.exists()) {
            plugin.getLogger().warning("Advanced Building: the old Quick Actions datapack (datapacks/" + PACK
                    + ") still has other files in it; remove that folder yourself.");
        } else {
            plugin.getLogger().info("Advanced Building: removed the old Quick Actions datapack (" + PACK
                    + "); the Quick Actions key stops opening the build menu from the next restart.");
        }
        return true;
    }
}
