package nl.jamie1408g.lumina.command;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.network.Station;
import nl.jamie1408g.lumina.storage.PlayerData;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * /travel [info] | history | pass [buy|stop|renew]. There are no tickets or cards: walking through
 * the faregates and riding the LRT pays straight from your LumiCoins. (Also /luminacard, /card.)
 */
public final class TravelCommand implements TabExecutor {

    private final LuminaPlugin plugin;

    public TravelCommand(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.msg().send(sender, "general.players-only");
            return true;
        }
        PlayerData data = plugin.data(player);
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "info", "balance", "status" -> {
                String status;
                if (data.tappedIn() != null) {
                    Station station = plugin.network().network().byKey(data.tappedIn());
                    status = plugin.msg().get("travel.status-in", "station", station == null ? data.tappedIn() : station.name());
                } else {
                    status = plugin.msg().get("travel.status-out");
                }
                plugin.msg().line(player, "travel.info", "balance", Money.format(data.balance()), "status", status,
                        "pass", plugin.passes().status(player.getUniqueId()),
                        "min", Money.format(plugin.gates().minToEnter()), "label", label);
            }
            case "history", "trips" -> {
                List<String> history = data.history();
                if (history.isEmpty()) {
                    plugin.msg().send(player, "travel.history-empty");
                    return true;
                }
                plugin.msg().line(player, "travel.history-header");
                for (int i = history.size() - 1; i >= 0; i--) {
                    plugin.msg().line(player, "travel.history-entry", "entry", history.get(i));
                }
            }
            case "pass", "monthly" -> {
                String action = args.length < 2 ? "" : args[1].toLowerCase(Locale.ROOT);
                switch (action) {
                    case "buy" -> plugin.passes().buy(player);
                    case "stop", "cancel" -> plugin.passes().setRenew(player, false);
                    case "renew", "resume" -> plugin.passes().setRenew(player, true);
                    default -> plugin.msg().send(player, "pass.info", "status", plugin.passes().status(player.getUniqueId()),
                            "label", label, "price", Money.format(plugin.passes().price()), "days", plugin.passes().days());
                }
            }
            case "buy", "topup", "top-up", "auto", "replace" -> plugin.msg().send(player, "travel.cards-gone");
            default -> plugin.msg().send(player, "travel.usage", "label", label);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return Cmd.filter(args[0], "info", "history", "pass");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("pass")) {
            return Cmd.filter(args[1], "buy", "stop", "renew");
        }
        return List.of();
    }
}
