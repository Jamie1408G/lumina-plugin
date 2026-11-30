package nl.jamie1408g.lumina.command;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.events.CityEvent;
import nl.jamie1408g.lumina.events.EventManager;
import nl.jamie1408g.lumina.events.EventTime;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /events: the event calendar menu. Also /events propose, /events list (works from the console),
 * and for staff /events approve|reject|cancel <id> and /events reward <id> <LumiCoins>.
 */
public final class EventsCommand implements TabExecutor {

    private final LuminaPlugin plugin;

    public EventsCommand(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(EventManager.PERMISSION)) {
            plugin.msg().send(sender, "general.no-permission");
            return true;
        }
        EventManager events = plugin.events();
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" -> {
                if (sender instanceof Player p) {
                    events.open(p);
                } else {
                    list(sender, events);
                }
            }
            case "list" -> list(sender, events);
            case "propose", "add", "new" -> {
                if (sender instanceof Player p) {
                    events.startProposal(p);
                } else {
                    plugin.msg().send(sender, "general.players-only");
                }
            }
            case "approve", "reject", "cancel", "reward" -> {
                if (!sender.hasPermission(EventManager.ADMIN)) {
                    plugin.msg().send(sender, "general.no-permission");
                    return true;
                }
                CityEvent e = null;
                try {
                    e = events.get(Integer.parseInt(args.length > 1 ? args[1] : ""));
                } catch (NumberFormatException ignored) {
                    // handled below
                }
                if (e == null) {
                    plugin.msg().send(sender, "events.no-such", "id", args.length > 1 ? args[1] : "?");
                    return true;
                }
                switch (sub) {
                    case "approve" -> {
                        events.approve(e, sender.getName());
                        plugin.msg().send(sender, "events.approved", "name", e.name);
                    }
                    case "reject" -> {
                        events.reject(e, sender.getName());
                        plugin.msg().send(sender, "events.rejected", "name", e.name);
                    }
                    case "cancel" -> {
                        events.cancel(e, sender.getName());
                        plugin.msg().send(sender, "events.cancelled", "name", e.name);
                    }
                    default -> {
                        long amount = args.length > 2 ? Money.parse(args[2]) : -1;
                        if (amount < 0) {
                            plugin.msg().send(sender, "events.usage");
                            return true;
                        }
                        e.reward = amount;
                        events.save();
                        plugin.msg().send(sender, "events.reward-set", "name", e.name, "reward", Money.format(amount));
                    }
                }
            }
            default -> plugin.msg().send(sender, "events.usage");
        }
        return true;
    }

    private void list(CommandSender sender, EventManager events) {
        List<CityEvent> upcoming = events.upcoming();
        if (upcoming.isEmpty()) {
            plugin.msg().send(sender, "events.empty-calendar");
        } else {
            plugin.msg().line(sender, "events.list-header", "count", upcoming.size());
            long now = System.currentTimeMillis();
            for (CityEvent e : upcoming) {
                plugin.msg().line(sender, "events.list-entry", "id", e.id, "name", e.name,
                        "when", e.live(now) ? plugin.msg().get("events.now-on") : EventTime.format(e.start, events.zone()),
                        "in", e.live(now) ? "" : EventTime.until(e.start, now));
            }
        }
        if (sender.hasPermission(EventManager.ADMIN)) {
            for (CityEvent e : events.pending()) {
                plugin.msg().line(sender, "events.list-pending", "id", e.id, "name", e.name, "player", e.proposerName,
                        "when", EventTime.format(e.start, events.zone()));
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("list", "propose"));
            if (sender.hasPermission(EventManager.ADMIN)) {
                out.addAll(List.of("approve", "reject", "cancel", "reward"));
            }
        } else if (args.length == 2 && sender.hasPermission(EventManager.ADMIN)
                && List.of("approve", "reject", "cancel", "reward").contains(args[0].toLowerCase(Locale.ROOT))) {
            List<CityEvent> list = args[0].equalsIgnoreCase("approve") || args[0].equalsIgnoreCase("reject")
                    ? plugin.events().pending() : plugin.events().upcoming();
            for (CityEvent e : list) {
                out.add(String.valueOf(e.id));
            }
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.startsWith(last));
        return out;
    }
}
