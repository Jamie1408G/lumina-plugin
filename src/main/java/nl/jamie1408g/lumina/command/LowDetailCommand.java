package nl.jamie1408g.lumina.command;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.rail.TrainRenderer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;

/** /lowdetail: low detail trains for this player (for slow computers). Saved on the player. */
public final class LowDetailCommand implements TabExecutor {

    private final LuminaPlugin plugin;

    public LowDetailCommand(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.msg().send(sender, "general.players-only");
            return true;
        }
        boolean on;
        if (args.length > 0 && args[0].equalsIgnoreCase("on")) {
            on = true;
        } else if (args.length > 0 && args[0].equalsIgnoreCase("off")) {
            on = false;
        } else {
            on = !TrainRenderer.lowDetail(p);
        }
        TrainRenderer.setLowDetail(p, on);
        plugin.msg().send(p, on ? "lowdetail.on" : "lowdetail.off");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 ? List.of("on", "off") : List.of();
    }
}
