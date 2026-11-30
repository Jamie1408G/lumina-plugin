package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Advanced Building menu on Minecraft's "Quick Actions" key (Controls, Key Binds). Players can
 * put that key on Option (Mac) or Alt (Windows), like the Effortless Structure mod's menu key. The
 * server can't see keys, but since 1.21.6 the Quick Actions key opens a menu (a dialog) the server
 * lists in the tag #minecraft:quick_actions. Lumina writes a small datapack with that dialog into
 * the main world; the server loads it at its next start.
 */
final class QuickActions {

    static final String PACK = "lumina_advanced_building";

    private QuickActions() {
    }

    private static String q(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String button(String label, String tooltip, String command) {
        return "{\"label\":{\"text\":" + q(label) + "},\"tooltip\":{\"text\":" + q(tooltip) + "},\"width\":120,"
                + "\"action\":{\"type\":\"run_command\",\"command\":" + q(command) + "}}";
    }

    static String dialog() {
        List<String> buttons = new ArrayList<>();
        for (BuildMode m : BuildMode.values()) {
            buttons.add(button(m.title, m.description, "build mode " + m.name().toLowerCase(Locale.ROOT).replace('_', '-')));
        }
        buttons.add(button("Undo", "Take back your last build", "build undo"));
        buttons.add(button("Redo", "Do it again", "build redo"));
        buttons.add(button("Start over", "Forget the points you clicked", "build cancel"));
        buttons.add(button("Copy", "Then right-click two corners", "build copy"));
        buttons.add(button("Paste", "Right-click where it goes", "build paste"));
        buttons.add(button("Turn clipboard", "A quarter turn clockwise", "build rotate"));
        buttons.add(button("Build schematic (F)", "Builds the next part of your Litematica schematic", "build schematic build"));
        buttons.add(button("Materials needed", "What the rest of the schematic still needs", "build schematic materials"));
        buttons.add(button("All settings...", "Fill, replace, mirror, radial, array, randomizer, reach", "build menu"));
        return "{\"type\":\"minecraft:multi_action\","
                + "\"title\":{\"text\":\"Advanced Building\",\"color\":\"aqua\",\"bold\":true},"
                + "\"external_title\":{\"text\":\"Advanced Building\"},"
                + "\"body\":{\"type\":\"minecraft:plain_message\",\"width\":300,\"contents\":{\"text\":"
                + q("Pick a mode, then hold blocks and right-click each point of the shape (you see it first). "
                + "Left-click in the air to start over.") + ",\"color\":\"gray\"}},"
                + "\"can_close_with_escape\":true,\"pause\":false,\"after_action\":\"close\",\"columns\":3,"
                + "\"actions\":[" + String.join(",", buttons) + "],"
                + "\"exit_action\":{\"label\":{\"text\":\"Close\"},\"width\":120}}";
    }

    /** Writes (or updates) the datapack. True when it changed, so it works from the next start. */
    static boolean install(LuminaPlugin plugin) {
        if (Bukkit.getWorlds().isEmpty()) {
            return false;
        }
        World main = Bukkit.getWorlds().get(0);
        File pack = new File(new File(main.getWorldFolder(), "datapacks"), PACK);
        String meta = "{\"pack\":{\"description\":\"Lumina: the Advanced Building menu on the Quick Actions key\","
                + "\"min_format\":[88,0],\"max_format\":[199,0]}}";
        String tag = "{\"replace\":false,\"values\":[\"lumina:advanced_building\"]}";
        boolean changed = false;
        try {
            changed |= write(new File(pack, "pack.mcmeta"), meta);
            changed |= write(new File(pack, "data/lumina/dialog/advanced_building.json"), dialog());
            changed |= write(new File(pack, "data/minecraft/tags/dialog/quick_actions.json"), tag);
        } catch (IOException e) {
            plugin.getLogger().warning("Advanced Building: could not write the Quick Actions datapack: " + e.getMessage());
            return false;
        }
        if (changed) {
            plugin.getLogger().info("Advanced Building: the menu on the Quick Actions key is set up (datapack " + PACK
                    + "); it works from the next restart. Players can put Quick Actions on Option (Mac) or Alt (Windows) in Controls.");
        }
        return changed;
    }

    private static boolean write(File file, String text) throws IOException {
        if (file.isFile() && Files.readString(file.toPath(), StandardCharsets.UTF_8).equals(text)) {
            return false;
        }
        file.getParentFile().mkdirs();
        Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
        return true;
    }
}
