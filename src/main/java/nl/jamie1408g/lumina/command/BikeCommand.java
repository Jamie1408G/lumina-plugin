package nl.jamie1408g.lumina.command;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;

import java.util.List;

/** /bike: your E-Step or E-Bike ride (time, cost, where you left it), or the nearest hubs. /bike hubs: all hubs. */
public final class BikeCommand implements TabExecutor {

    private final LuminaPlugin plugin;

    public BikeCommand(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        plugin.bikes().info(sender, args);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 ? Cmd.filter(args[0], "hubs") : List.of();
    }
}
