package nl.jamie1408g.lumina.command;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;

/** /sports: the places to play (menu); /sports leave: stop the game you're in. */
public final class SportsCommand implements TabExecutor {

    private final LuminaPlugin plugin;

    public SportsCommand(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.msg().send(sender, "general.players-only");
            return true;
        }
        if (args.length > 0 && (args[0].equalsIgnoreCase("leave") || args[0].equalsIgnoreCase("stop") || args[0].equalsIgnoreCase("quit"))) {
            plugin.sports().leave(p);
        } else {
            plugin.sports().openMenu(p);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 ? List.of("leave") : List.of();
    }
}
