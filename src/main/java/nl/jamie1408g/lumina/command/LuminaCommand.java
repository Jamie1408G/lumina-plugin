package nl.jamie1408g.lumina.command;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.card.FaregateListener;
import nl.jamie1408g.lumina.city.CityBorder;
import nl.jamie1408g.lumina.city.CityManager;
import nl.jamie1408g.lumina.card.ModelGateManager;
import nl.jamie1408g.lumina.jobs.JobManager;
import nl.jamie1408g.lumina.lag.DatapackGuard;
import nl.jamie1408g.lumina.lag.DatapackTimer;
import nl.jamie1408g.lumina.network.Exit;
import nl.jamie1408g.lumina.network.Line;
import nl.jamie1408g.lumina.network.Network;
import nl.jamie1408g.lumina.network.Place;
import nl.jamie1408g.lumina.network.Station;
import nl.jamie1408g.lumina.property.Property;
import nl.jamie1408g.lumina.property.PropertyManager;
import nl.jamie1408g.lumina.shop.ShopManager;
import nl.jamie1408g.lumina.signage.SignageManager;
import nl.jamie1408g.lumina.lights.LightManager;
import nl.jamie1408g.lumina.lights.LightModel;
import nl.jamie1408g.lumina.update.Updater;
import nl.jamie1408g.lumina.storage.PlayerData;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** /lumina - overview for players, plus all admin tools. */
public final class LuminaCommand implements TabExecutor {

    private final LuminaPlugin plugin;

    public LuminaCommand(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sub.matches("pos\\d{1,2}")) {
            int number = Integer.parseInt(sub.substring(3));
            if (number >= 1 && number <= PropertyManager.POSITIONS) {
                setPosition(sender, number - 1);
                return true;
            }
        }
        switch (sub) {
            case "" -> overview(sender);
            case "help" -> {
                plugin.msg().line(sender, "admin.player-help");
                if (sender.hasPermission("lumina.admin")) {
                    plugin.msg().line(sender, "admin.admin-help");
                }
            }
            case "reload" -> {
                if (check(sender, "lumina.admin.reload")) {
                    plugin.reload();
                    plugin.msg().send(sender, "admin.reloaded", "lines", plugin.network().network().lines().size(),
                            "stations", plugin.network().network().stations().size(),
                            "quests", plugin.quests().quests().size(), "jobs", plugin.jobs().roles().size());
                }
            }
            case "setstation" -> {
                if (!check(sender, "lumina.admin.network") || !(sender instanceof Player player)) {
                    playersOnly(sender);
                    return true;
                }
                String query = args.length < 2 ? "" : Cmd.join(args, 1);
                Station station = plugin.network().network().findStation(query);
                if (station == null) {
                    plugin.msg().send(sender, "route.unknown-station", "station", query);
                    return true;
                }
                // A code (LM2, CT2) sets that line's platform; at an interchange each line can have its own.
                String line = plugin.network().network().lineOfCode(query);
                Location at = player.getLocation();
                if (line != null) {
                    plugin.network().setPlatform(station, line, at);
                    var l = plugin.network().network().line(line);
                    plugin.msg().send(sender, station.isInterchange() ? "admin.platform-set" : "admin.station-set",
                            "station", station.name(), "code", query.trim().toUpperCase(Locale.ROOT),
                            "line", l == null ? line : l.color() + l.name(),
                            "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ());
                } else {
                    plugin.network().setLocation(station, at);
                    plugin.msg().send(sender, "admin.station-set", "station", station.name(),
                            "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ());
                    if (station.isInterchange()) {
                        plugin.msg().send(sender, "admin.platform-tip", "station", station.name(),
                                "codes", String.join(", ", station.codes()));
                    }
                }
            }
            case "network" -> {
                if (!check(sender, "lumina.admin.network")) {
                    return true;
                }
                List<String> missing = new ArrayList<>();
                for (Station station : plugin.network().network().stations()) {
                    if (station.location() == null) {
                        missing.add(station.codeLabel() + " " + station.name());
                    }
                }
                plugin.msg().line(sender, "admin.network-status", "lines", plugin.network().network().lines().size(),
                        "stations", plugin.network().network().stations().size(), "missing", missing.size());
                if (!missing.isEmpty()) {
                    plugin.msg().line(sender, "admin.network-missing", "list", String.join("&7, &f", missing));
                }
                List<String> noPlatform = new ArrayList<>();
                for (Station station : plugin.network().network().stations()) {
                    if (!station.isInterchange()) {
                        continue;
                    }
                    for (String lineCode : station.lineCodes()) {
                        String code = station.codeOn(lineCode);
                        if (code != null && station.platform(lineCode) == null) {
                            noPlatform.add(code);
                        }
                    }
                }
                if (!noPlatform.isEmpty()) {
                    plugin.msg().line(sender, "admin.network-platforms", "list", String.join("&7, &f", noPlatform));
                }
                for (String warning : plugin.network().network().warnings()) {
                    plugin.msg().line(sender, "admin.network-warning", "warning", warning);
                }
            }
            case "pos", "positions" -> positions(sender, args);
            case "property" -> property(sender, args);
            case "place", "places" -> place(sender, args);
            case "exit", "exits" -> door(sender, args, false);
            case "entrance", "entrances" -> door(sender, args, true);
            case "gate", "gates" -> gate(sender, args);
            case "sign", "signs", "signage" -> sign(sender, args);
            case "light", "lights" -> light(sender, args);
            case "lag", "tps", "lagfinder" -> lag(sender, args);
            case "where" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return true;
                }
                plugin.msg().send(sender, "city.where", "place", plugin.city().describe(player.getLocation()));
            }
            case "city" -> city(sender, args);
            case "walkthrough", "tour", "tutorial" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return true;
                }
                String action = args.length < 2 ? "" : args[1].toLowerCase(Locale.ROOT);
                if (action.equals("skip") || action.equals("stop")) {
                    plugin.city().walkthrough().skip(player);
                    plugin.msg().send(sender, "walkthrough.skipped");
                } else {
                    plugin.city().walkthrough().start(player);
                }
            }
            case "fares", "fare" -> fares(sender, args);
            case "pilot" -> pilot(sender, args);
            case "transport" -> {
                if (check(sender, "lumina.admin.eco")) {
                    plugin.transport().command(sender, args);
                }
            }
            case "walkway", "walkways", "escalator", "escalators" -> {
                if (check(sender, "lumina.admin")) {
                    plugin.walkways().command(sender, args);
                }
            }
            case "update" -> {
                if (check(sender, Updater.PERMISSION)) {
                    plugin.msg().send(sender, "update.checking");
                    plugin.updater().check(sender, true);
                }
            }
            case "version" -> {
                if (check(sender, Updater.PERMISSION)) {
                    plugin.updater().status(sender);
                }
            }
            case "shop" -> {
                plugin.msg().line(sender, "shop.list-header", "count", plugin.shop().items().size());
                for (ShopManager.Item item : plugin.shop().items()) {
                    plugin.msg().line(sender, "shop.list-entry", "item", item.label(), "price", Money.format(item.price()),
                            "id", item.key());
                }
            }
            case "tax", "entrytax" -> tax(sender, args);
            case "trader", "traders", "tradinghall" -> trader(sender, args);
            case "gallery" -> {
                if (check(sender, "lumina.admin.gallery") && sender instanceof Player player) {
                    String a = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
                    if (a.equals("frame") || a.equals("unframe")) {
                        plugin.gallery().markFrame(player, a.equals("frame"));
                    } else {
                        plugin.msg().send(sender, "gallery.admin-usage", "frames", plugin.gallery().frameCount());
                    }
                }
            }
            case "parkour" -> {
                if (check(sender, "lumina.admin.city") && sender instanceof Player player) {
                    plugin.parkour().command(player, args);
                }
            }
            case "sports", "sport" -> {
                if (check(sender, "lumina.admin.city") && sender instanceof Player player) {
                    plugin.sports().command(player, args);
                }
            }
            case "mart", "lumimart" -> {
                if (check(sender, "lumina.admin.city") && sender instanceof Player player) {
                    plugin.mart().command(player, args);
                }
            }
            case "booth", "photobooth" -> {
                if (check(sender, "lumina.admin.city") && sender instanceof Player player) {
                    plugin.booths().command(player, args);
                }
            }
            case "zoo" -> {
                if (check(sender, "lumina.admin.city") && sender instanceof Player player) {
                    plugin.zoo().command(player, args);
                }
            }
            case "district", "districts" -> district(sender, args);
            case "planner", "journeyplanner" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return true;
                }
                if (!plugin.planner().give(player)) {
                    plugin.msg().send(sender, "planner.no-room");
                }
                plugin.planner().open(player, null);
            }
            case "trips", "trip" -> {
                // A player's trips: inside the gates or not, last fares; "reset" lets them out without paying.
                if (!check(sender, "lumina.admin.card")) {
                    return true;
                }
                PlayerData target = args.length < 2 ? null : plugin.storage().findByName(args[1]);
                if (target == null) {
                    plugin.msg().send(sender, "general.unknown-player", "player", args.length < 2 ? "" : args[1]);
                    return true;
                }
                if (args.length >= 3 && args[2].equalsIgnoreCase("reset")) {
                    target.setTappedIn(null, 0);
                    plugin.storage().markDirty();
                    plugin.msg().send(sender, "admin.trips-reset", "player", target.name());
                    return true;
                }
                if (args.length >= 3 && args[2].equalsIgnoreCase("forgive")) {
                    int had = target.gateFines();
                    target.setGateFines(0);
                    plugin.storage().markDirty();
                    plugin.msg().send(sender, "admin.trips-forgiven", "player", target.name(), "fines", had);
                    return true;
                }
                Station inside = target.tappedIn() == null ? null : plugin.network().network().byKey(target.tappedIn());
                plugin.msg().line(sender, "admin.trips-info", "player", target.name(),
                        "balance", Money.format(target.balance()),
                        "inside", target.tappedIn() == null ? "-" : inside == null ? target.tappedIn() : inside.name(),
                        "trips", target.trips(), "pass", plugin.passes().status(target.uuid()));
                plugin.msg().line(sender, "admin.trips-fines", "player", target.name(), "fines", target.gateFines(),
                        "max", plugin.gates().abuseAfter(), "fine", Money.format(plugin.gates().abuseFine()));
                for (int i = target.history().size() - 1; i >= 0; i--) {
                    plugin.msg().line(sender, "travel.history-entry", "entry", target.history().get(i));
                }
            }
            case "givecard", "card", "blockcard", "unblockcard", "machine", "machines", "ticketmachine" ->
                    plugin.msg().send(sender, "travel.cards-gone");
            case "job" -> {
                if (!check(sender, "lumina.admin.jobs")) {
                    return true;
                }
                if (args.length < 3) {
                    plugin.msg().send(sender, "admin.job-usage", "label", label);
                    return true;
                }
                PlayerData target = plugin.storage().findByName(args[1]);
                if (target == null) {
                    plugin.msg().send(sender, "general.unknown-player", "player", args[1]);
                    return true;
                }
                JobManager.Role role = args[2].equalsIgnoreCase("none") ? null : plugin.jobs().role(args[2]);
                if (role == null && !args[2].equalsIgnoreCase("none")) {
                    plugin.msg().send(sender, "jobs.unknown", "job", args[2]);
                    return true;
                }
                plugin.jobs().adminSet(target, role);
                plugin.msg().send(sender, "admin.job-set", "player", target.name(),
                        "job", role == null ? "none" : role.name());
            }
            case "questreset" -> {
                if (!check(sender, "lumina.admin.quests")) {
                    return true;
                }
                PlayerData target = args.length < 2 ? null : plugin.storage().findByName(args[1]);
                if (target == null) {
                    plugin.msg().send(sender, "general.unknown-player", "player", args.length < 2 ? "" : args[1]);
                    return true;
                }
                plugin.quests().reset(target, args.length >= 3 ? args[2] : null);
                plugin.msg().send(sender, "admin.quests-reset", "player", target.name());
            }
            default -> plugin.msg().send(sender, "admin.unknown-sub", "label", label);
        }
        return true;
    }

    private void overview(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            plugin.msg().line(sender, "admin.player-help");
            plugin.msg().line(sender, "admin.admin-help");
            return;
        }
        PlayerData data = plugin.data(player);
        JobManager.Role role = plugin.jobs().roleOf(data);
        plugin.msg().line(player, "admin.overview", "player", player.getName(),
                "balance", Money.format(data.balance()),
                "card", plugin.passes().status(player.getUniqueId()),
                "job", role == null ? plugin.msg().get("admin.overview-no-job") : role.name(),
                "trips", data.trips(), "distance", Cmd.distance(data.distance()),
                "stations", data.visitedStations().size(),
                "properties", plugin.properties().ownedBy(player.getUniqueId()).size());
        plugin.msg().line(player, "admin.player-help");
    }

    private void property(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.property")) {
            return;
        }
        if (args.length < 2) {
            plugin.msg().send(sender, "admin.property-usage");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("create")) {
            if (!(sender instanceof Player player)) {
                playersOnly(sender);
                return;
            }
            long price = args.length >= 4 ? Money.parse(args[3]) : -1;
            if (args.length < 4 || price < 0 || !args[2].matches("[A-Za-z0-9_-]{1,32}")) {
                plugin.msg().send(sender, "admin.property-usage");
                return;
            }
            String district = args.length >= 5 ? Cmd.join(args, 4) : "";
            Property created = plugin.properties().create(player, args[2], price, district);
            if (created != null) {
                plugin.msg().send(sender, "admin.property-created", "id", created.id(), "size", created.size(),
                        "price", Money.format(created.price()));
            }
            return;
        }
        Property p = args.length >= 3 ? plugin.properties().get(args[2]) : null;
        if (p == null) {
            plugin.msg().send(sender, "property.unknown", "id", args.length >= 3 ? args[2] : "");
            return;
        }
        switch (action) {
            case "delete" -> {
                plugin.properties().delete(p);
                plugin.msg().send(sender, "admin.property-deleted", "id", p.id());
            }
            case "price" -> {
                long price = args.length >= 4 ? Money.parse(args[3]) : -1;
                if (price < 0) {
                    plugin.msg().send(sender, "general.invalid-amount");
                    return;
                }
                p.setPrice(price);
                plugin.properties().save();
                plugin.msg().send(sender, "admin.property-price", "id", p.id(), "price", Money.format(price));
            }
            case "kind", "type" -> {
                String kind = args.length >= 4 ? args[3].toLowerCase(Locale.ROOT) : "";
                if (!kind.equals("base") && !kind.equals("apartment")) {
                    plugin.msg().send(sender, "admin.property-kind-usage");
                    return;
                }
                p.setBase(kind.equals("base"));
                plugin.properties().save();
                plugin.msg().send(sender, "admin.property-kind", "id", p.id(), "kind", kind);
            }
            case "evict" -> {
                plugin.properties().evict(p);
                plugin.msg().send(sender, "admin.property-evicted", "id", p.id());
            }
            default -> plugin.msg().send(sender, "admin.property-usage");
        }
    }

    /** Fare settings that /lumina fares can change: name -> config.yml path. */
    private static final java.util.LinkedHashMap<String, String> FARE_KEYS = new java.util.LinkedHashMap<>();

    static {
        FARE_KEYS.put("base", "fares.base");
        FARE_KEYS.put("per-step", "fares.per-step");
        FARE_KEYS.put("step-blocks", "fares.step-blocks");
        FARE_KEYS.put("min", "fares.min");
        FARE_KEYS.put("max", "fares.max");
        FARE_KEYS.put("incomplete", "fares.incomplete-trip-fare");
        FARE_KEYS.put("min-to-enter", "fares.min-value-to-enter");
    }

    /** /lumina fares [set <name> <amount>]: MRT and LRT fares (they're the same). */
    /**
     * /lumina pilot: the elytra pilot (elytra flights in Lumina cost LumiCoins, the MRT is free) and
     * what it has shown so far. start [days] starts a new one (counts from zero), extend <days> moves
     * the end to that many days from now, stop ends it now, price <LumiCoins> changes the price.
     */
    private void pilot(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.eco")) {
            return;
        }
        var pilot = plugin.pilot();
        String action = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "" , "status", "stats" -> pilot.show(sender);
            case "start" -> {
                int days = args.length >= 3 ? parseDays(args[2]) : 14;
                if (days < 1) {
                    plugin.msg().send(sender, "pilot.usage");
                    return;
                }
                pilot.begin(days);
                plugin.msg().send(sender, "pilot.started", "days", days);
            }
            case "extend" -> {
                int days = args.length >= 3 ? parseDays(args[2]) : -1;
                if (days < 1) {
                    plugin.msg().send(sender, "pilot.usage");
                    return;
                }
                pilot.extend(days);
                plugin.msg().send(sender, "pilot.extended", "days", days);
            }
            case "stop", "end" -> {
                pilot.finish();
                plugin.msg().send(sender, "pilot.stopped");
            }
            case "price" -> {
                long amount = args.length >= 3 ? Money.parse(args[2]) : -1;
                if (amount < 0) {
                    plugin.msg().send(sender, "pilot.usage");
                    return;
                }
                pilot.setPrice(amount);
                plugin.msg().send(sender, "pilot.price-set", "price", Money.format(amount));
            }
            default -> plugin.msg().send(sender, "pilot.usage");
        }
    }

    private static int parseDays(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void fares(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.network")) {
            return;
        }
        if (args.length >= 4 && args[1].equalsIgnoreCase("set")) {
            String name = args[2].toLowerCase(Locale.ROOT);
            String path = FARE_KEYS.get(name);
            if (name.equals("step-blocks")) {
                int blocks;
                try {
                    blocks = Integer.parseInt(args[3]);
                } catch (NumberFormatException e) {
                    blocks = 0;
                }
                if (blocks < 1) {
                    plugin.msg().send(sender, "fares.usage", "names", String.join(", ", FARE_KEYS.keySet()));
                    return;
                }
                plugin.getConfig().set(path, blocks);
                plugin.saveConfig();
                plugin.reload();
                plugin.msg().send(sender, "fares.changed", "name", name, "amount", blocks + " blocks");
            } else {
                long amount = Money.parse(args[3]);
                if (path == null || amount < 0) {
                    plugin.msg().send(sender, "fares.usage", "names", String.join(", ", FARE_KEYS.keySet()));
                    return;
                }
                plugin.getConfig().set(path, amount / 100.0);
                plugin.saveConfig();
                plugin.reload();
                plugin.msg().send(sender, "fares.changed", "name", name, "amount", Money.format(amount));
            }
        } else if (args.length >= 2) {
            plugin.msg().send(sender, "fares.usage", "names", String.join(", ", FARE_KEYS.keySet()));
            return;
        }
        var c = plugin.getConfig();
        var fares = plugin.network().fares();
        plugin.msg().send(sender, "fares.show",
                "base", Money.format(Money.fromDouble(c.getDouble("fares.base"))),
                "step", Money.format(fares.perStep()), "blocks", fares.stepBlocks(),
                "min", Money.format(Money.fromDouble(c.getDouble("fares.min"))),
                "max", Money.format(fares.max()),
                "incomplete", Money.format(Money.fromDouble(c.getDouble("fares.incomplete-trip-fare"))),
                "enter", Money.format(Money.fromDouble(c.getDouble("fares.min-value-to-enter"))),
                "ex1", Money.format(fares.fare(fares.stepBlocks() - 1)), "ex1b", fares.stepBlocks() - 1,
                "ex2", Money.format(fares.fare(fares.stepBlocks() * 2)), "ex2b", fares.stepBlocks() * 2,
                "ex3", Money.format(fares.fare(1000)));
    }

    /** The pos1/pos2 corners as a box on the map, or null (with a message). */
    private CityManager.Box selectionBox(Player player) {
        Location[] sel = plugin.properties().selection(player);
        if (sel == null || sel[0] == null || sel[1] == null || sel[0].getWorld() == null
                || !sel[0].getWorld().equals(sel[1].getWorld())) {
            plugin.msg().send(player, "city.need-selection");
            return null;
        }
        return CityManager.Box.of(sel[0].getWorld().getName(), sel[0].getBlockX(), sel[0].getBlockZ(),
                sel[1].getBlockX(), sel[1].getBlockZ());
    }

    private static String describe(CityManager.Box b) {
        return "x " + b.minX() + " to " + b.maxX() + ", z " + b.minZ() + " to " + b.maxZ() + " (" + b.world() + ")";
    }

    private static String describe(CityBorder b) {
        List<String> points = new ArrayList<>();
        for (CityBorder.Point p : b.points()) {
            points.add(p.x() + ", " + p.z());
        }
        return b.points().size() + " points: " + String.join(" | ", points) + " (" + b.world() + ", "
                + String.format(Locale.ROOT, "%,d", b.area()) + " blocks)";
    }

    /** /lumina pos<n>: pos1 and pos2 are also the corners of properties and districts; the rest are only for the city border. */
    private void setPosition(CommandSender sender, int index) {
        String permission = index < 2 && sender.hasPermission("lumina.admin.property") ? "lumina.admin.property" : "lumina.admin.city";
        if (!check(sender, permission)) {
            return;
        }
        if (!(sender instanceof Player player)) {
            playersOnly(sender);
            return;
        }
        plugin.properties().setPos(player, index);
    }

    /**
     * The city border from the positions that are set (pos1 to pos20), in number order; missing
     * numbers are simply skipped. At least 3 points; only pos1 and pos2 make a plain rectangle.
     * Null (with a message) if it can't be made.
     */
    private CityBorder selectionBorder(Player player) {
        Location[] sel = plugin.properties().selection(player);
        List<Location> set = new ArrayList<>();
        List<Integer> numbers = new ArrayList<>();
        for (int i = 0; sel != null && i < sel.length; i++) {
            if (sel[i] != null) {
                set.add(sel[i]);
                numbers.add(i + 1);
            }
        }
        if (set.size() == 2 && numbers.get(0) == 1 && numbers.get(1) == 2) {
            CityManager.Box box = selectionBox(player);
            return box == null ? null : CityBorder.rectangle(box.world(), box.minX(), box.minZ(), box.maxX(), box.maxZ());
        }
        if (set.size() < 3) {
            plugin.msg().send(player, "city.need-points", "count", set.size(), "max", PropertyManager.POSITIONS);
            return null;
        }
        World world = set.get(0).getWorld();
        List<CityBorder.Point> points = new ArrayList<>();
        for (Location l : set) {
            if (world == null || !world.equals(l.getWorld())) {
                plugin.msg().send(player, "city.points-world");
                return null;
            }
            points.add(new CityBorder.Point(l.getBlockX(), l.getBlockZ()));
        }
        CityBorder border = new CityBorder(world.getName(), points);
        CityBorder.Problem problem = border.problem();
        if (problem == null) {
            return border;
        }
        // Problems count the points that are set; say them as the pos numbers the admin used.
        int n = points.size();
        switch (problem.kind()) {
            case SAME_SPOT -> plugin.msg().send(player, "city.same-spot",
                    "a", numbers.get(problem.first()), "b", numbers.get(problem.second()));
            case CROSSING -> plugin.msg().send(player, "city.crosses",
                    "a", numbers.get(problem.first()), "b", numbers.get((problem.first() + 1) % n),
                    "c", numbers.get(problem.second()), "d", numbers.get((problem.second() + 1) % n));
            case FLAT -> plugin.msg().send(player, "city.flat");
        }
        return null;
    }

    /** /lumina pos done: makes the city border from the positions that are set. */
    private void positionsDone(Player player) {
        CityBorder border = selectionBorder(player);
        if (border != null) {
            plugin.city().setCity(border);
            plugin.msg().send(player, "city.set", "area", describe(border));
            plugin.msg().send(player, "city.set-show");
        }
    }

    /** /lumina place add <station> <place> | remove <place> | list: destinations for the journey planner. */
    private void place(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.network")) {
            return;
        }
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "add" -> {
                if (args.length < 4) {
                    plugin.msg().send(sender, "admin.place-usage");
                    return;
                }
                Station station = plugin.network().network().findStation(args[2]);
                if (station == null) {
                    plugin.msg().send(sender, "route.unknown-station", "station", args[2]);
                    return;
                }
                String name = Cmd.join(args, 3).trim();
                if (name.contains(".")) {
                    plugin.msg().send(sender, "admin.place-dot");
                    return;
                }
                if (!plugin.network().addPlace(name, station)) {
                    plugin.msg().send(sender, "admin.place-is-station", "place", name);
                    return;
                }
                Place place = plugin.network().network().findPlace(name);
                plugin.msg().send(sender, "admin.place-added", "place", place == null ? name : place.name(),
                        "stations", place == null ? station.name() : place.stationNames());
            }
            case "here", "setlocation" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return;
                }
                String name = args.length < 3 ? "" : Cmd.join(args, 2).trim();
                Place place = plugin.network().network().findPlace(name);
                if (place == null) {
                    plugin.msg().send(sender, "admin.place-unknown", "place", name);
                    return;
                }
                plugin.network().setPlaceLocation(place, player.getLocation());
                plugin.msg().send(sender, "admin.place-here", "place", place.name(),
                        "x", player.getLocation().getBlockX(), "y", player.getLocation().getBlockY(),
                        "z", player.getLocation().getBlockZ());
            }
            case "remove", "delete" -> {
                String name = args.length < 3 ? "" : Cmd.join(args, 2).trim();
                Place place = plugin.network().network().findPlace(name);
                if (place == null || !plugin.network().removePlace(place.name())) {
                    plugin.msg().send(sender, "admin.place-unknown", "place", name);
                    return;
                }
                plugin.msg().send(sender, "admin.place-removed", "place", place.name());
            }
            case "list" -> {
                var places = plugin.network().network().places();
                plugin.msg().line(sender, "metro.places-header", "count", places.size());
                for (Place place : places) {
                    var loc = place.location();
                    plugin.msg().line(sender, "admin.place-entry", "place", place.name(), "stations", place.stationNames(),
                            "where", loc == null ? plugin.msg().get("admin.place-no-location", "place", place.name())
                                    : plugin.msg().get("admin.place-location", "x", Math.round(loc.x()), "z", Math.round(loc.z())));
                }
                if (places.isEmpty()) {
                    plugin.msg().line(sender, "admin.place-usage");
                }
            }
            default -> plugin.msg().send(sender, "admin.place-usage");
        }
    }

    /**
     * /lumina exit|entrance add <station> <name> [x y z [world]] | link <station> <name> <place or line> |
     * unlink ... | remove <station> <name> | list [station]. Exits (platform level) lead to places and
     * lines; entrances (ground level) are where trips start, optionally for a place. MRT only.
     */
    private void door(CommandSender sender, String[] args, boolean entrance) {
        if (!check(sender, "lumina.admin.network")) {
            return;
        }
        String k = entrance ? "admin.entrance-" : "admin.exit-";
        Network network = plugin.network().network();
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        if (action.equals("list")) {
            doorList(sender, args.length < 3 ? null : network.findStation(args[2]), args.length >= 3, entrance);
            return;
        }
        if (action.equals("missing") || action.equals("todo")) {
            doorsMissing(sender, entrance);
            return;
        }
        if (args.length < 4) {
            plugin.msg().send(sender, k + "usage");
            return;
        }
        Station station = network.findStation(args[2]);
        if (station == null) {
            plugin.msg().send(sender, "route.unknown-station", "station", args[2]);
            return;
        }
        String code = station.codes().isEmpty() ? station.name().replace(' ', '-') : station.codes().get(0);
        switch (action) {
            case "add", "set", "move", "here" -> {
                String world;
                double x;
                double y;
                double z;
                if (args.length >= 7) {
                    try {
                        x = Double.parseDouble(args[4]);
                        y = Double.parseDouble(args[5]);
                        z = Double.parseDouble(args[6]);
                    } catch (NumberFormatException e) {
                        plugin.msg().send(sender, k + "usage");
                        return;
                    }
                    world = args.length >= 8 ? args[7]
                            : sender instanceof Player p ? p.getWorld().getName()
                            : station.location() != null ? station.location().world()
                            : Bukkit.getWorlds().get(0).getName();
                } else if (sender instanceof Player player) {
                    Location l = player.getLocation();
                    world = l.getWorld() == null ? "world" : l.getWorld().getName();
                    x = l.getX();
                    y = l.getY();
                    z = l.getZ();
                } else {
                    plugin.msg().send(sender, k + "usage");
                    return;
                }
                boolean existed = (entrance ? station.entrance(args[3]) : station.exit(args[3])) != null;
                String name = entrance ? plugin.network().setEntrance(station, args[3], world, x, y, z)
                        : plugin.network().setExit(station, args[3], world, x, y, z);
                if (name == null) {
                    plugin.msg().send(sender, "admin.exit-bad-name");
                    return;
                }
                plugin.msg().send(sender, k + (existed ? "moved" : "added"), "exit", name,
                        "station", station.name(), "x", Math.round(x), "y", Math.round(y), "z", Math.round(z), "code", code);
                if (!station.hasMrt(network)) {
                    plugin.msg().send(sender, "admin.door-no-mrt", "station", station.name());
                }
            }
            case "link", "unlink" -> {
                Exit door = entrance ? station.entrance(args[3]) : station.exit(args[3]);
                if (door == null) {
                    plugin.msg().send(sender, k + "unknown", "exit", args[3], "station", station.name());
                    return;
                }
                String query = args.length < 5 ? "" : Cmd.join(args, 4).trim();
                boolean link = action.equals("link");
                // Exits can lead to a line too (for changing there): a line code (CTL) or line name.
                Line line = entrance ? null : findLine(network, query);
                if (line != null) {
                    if (station.codeOn(line.code()) == null) {
                        plugin.msg().send(sender, "admin.exit-line-elsewhere", "line", line.color() + line.name(),
                                "station", station.name());
                        return;
                    }
                    boolean done = link ? plugin.network().linkExitLine(station, door.name(), line)
                            : plugin.network().unlinkExitLine(station, door.name(), line);
                    plugin.msg().send(sender, link ? "admin.exit-line-linked"
                                    : done ? "admin.exit-line-unlinked" : "admin.exit-line-not-linked",
                            "exit", door.name(), "station", station.name(), "line", line.color() + line.name());
                    return;
                }
                Place place = network.findPlace(query);
                if (place == null) {
                    plugin.msg().send(sender, "admin.place-unknown", "place", query);
                    return;
                }
                if (!link) {
                    boolean done = entrance ? plugin.network().unlinkEntrance(station, door.name(), place)
                            : plugin.network().unlinkExit(station, door.name(), place);
                    plugin.msg().send(sender, k + (done ? "unlinked" : "not-linked"),
                            "exit", door.name(), "station", station.name(), "place", place.name());
                    return;
                }
                if (!place.stations().contains(station)) {
                    plugin.msg().send(sender, k + "place-elsewhere", "place", place.name(),
                            "station", station.name(), "stations", place.stationNames(), "code", code);
                    return;
                }
                if (entrance) {
                    plugin.network().linkEntrance(station, door.name(), place);
                } else {
                    plugin.network().linkExit(station, door.name(), place);
                }
                plugin.msg().send(sender, k + "linked", "exit", door.name(), "station", station.name(),
                        "place", place.name());
                if (!entrance && place.location() == null) {
                    plugin.msg().send(sender, "admin.exit-place-no-location", "place", place.name());
                }
            }
            case "remove", "delete" -> {
                Exit door = entrance ? station.entrance(args[3]) : station.exit(args[3]);
                boolean removed = door != null && (entrance ? plugin.network().removeEntrance(station, door.name())
                        : plugin.network().removeExit(station, door.name()));
                if (!removed) {
                    plugin.msg().send(sender, k + "unknown", "exit", args[3], "station", station.name());
                    return;
                }
                plugin.msg().send(sender, k + "removed", "exit", door.name(), "station", station.name());
            }
            default -> plugin.msg().send(sender, k + "usage");
        }
    }

    /**
     * /lumina exit missing, /lumina entrance missing: what still has to be set up. MRT stations
     * without exits (or entrances), and for exits also the places at MRT stations without one.
     */
    private void doorsMissing(CommandSender sender, boolean entrance) {
        Network network = plugin.network().network();
        List<String> stations = new ArrayList<>();
        for (Station station : network.stations()) {
            if (station.hasMrt(network) && (entrance ? station.entrances() : station.exits()).isEmpty()) {
                stations.add(station.codeLabel() + " " + station.name());
            }
        }
        plugin.msg().line(sender, entrance ? "admin.entrance-missing-stations" : "admin.exit-missing-stations",
                "count", stations.size());
        plugin.msg().line(sender, stations.isEmpty() ? "admin.missing-none" : "admin.missing-list",
                "list", String.join("&7, &f", stations));
        if (entrance) {
            return;
        }
        List<String[]> places = new ArrayList<>();
        for (Place place : network.places()) {
            for (Station station : place.stations()) {
                if (station.hasMrt(network) && station.exitFor(place) == null) {
                    places.add(new String[] {place.name(), station.name(),
                            station.codes().isEmpty() ? station.name().replace(' ', '-') : station.codes().get(0)});
                }
            }
        }
        plugin.msg().line(sender, "admin.exit-missing-places", "count", places.size());
        if (places.isEmpty()) {
            plugin.msg().line(sender, "admin.missing-none");
        }
        for (String[] p : places) {
            plugin.msg().line(sender, "admin.exit-missing-place", "place", p[0], "station", p[1], "code", p[2]);
        }
    }

    /** "Still missing: ..." under /lumina exit list and /lumina entrance list. */
    private void doorsMissingHint(CommandSender sender, boolean entrance) {
        Network network = plugin.network().network();
        int stations = 0;
        int places = 0;
        for (Station station : network.stations()) {
            if (station.hasMrt(network) && (entrance ? station.entrances() : station.exits()).isEmpty()) {
                stations++;
            }
        }
        if (!entrance) {
            for (Place place : network.places()) {
                for (Station station : place.stations()) {
                    if (station.hasMrt(network) && station.exitFor(place) == null) {
                        places++;
                    }
                }
            }
        }
        if (stations > 0 || places > 0) {
            plugin.msg().line(sender, entrance ? "admin.entrance-missing-hint" : "admin.exit-missing-hint",
                    "stations", stations, "places", places);
        }
    }

    /** A line by code (CTL) or by name (CrossTown Line, crosstown-line), or null. */
    private static Line findLine(Network network, String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        Line byCode = network.line(query.trim().toUpperCase(Locale.ROOT));
        if (byCode != null) {
            return byCode;
        }
        String key = Station.keyOf(query);
        for (Line line : network.lines()) {
            if (Station.keyOf(line.name()).equals(key)) {
                return line;
            }
        }
        return null;
    }

    /** The exits or entrances of one station, or of all stations (only null and asked: unknown station). */
    private void doorList(CommandSender sender, Station only, boolean asked, boolean entrance) {
        String k = entrance ? "admin.entrance-" : "admin.exit-";
        Network network = plugin.network().network();
        if (asked && only == null) {
            plugin.msg().send(sender, k + "usage");
            return;
        }
        int count = 0;
        for (Station station : only != null ? List.of(only) : network.stations()) {
            List<Exit> doors = entrance ? station.entrances() : station.exits();
            if (doors.isEmpty()) {
                continue;
            }
            plugin.msg().line(sender, "admin.exit-station", "station", station.name(), "codes", station.codeLabel());
            for (Exit door : doors) {
                count++;
                List<String> places = new ArrayList<>();
                for (String key : door.placeKeys()) {
                    Place place = network.findPlace(key);
                    places.add(place == null ? key : place.name());
                }
                List<String> lines = new ArrayList<>();
                for (String lineCode : door.lineCodes()) {
                    Line line = network.line(lineCode);
                    lines.add(line == null ? lineCode : line.color() + line.name());
                }
                var loc = door.location();
                String placesText = places.isEmpty() ? (lines.isEmpty() ? plugin.msg().get(k + "no-places") : "")
                        : String.join("&7, &f", places);
                if (!lines.isEmpty()) {
                    placesText += plugin.msg().get("admin.exit-entry-lines", "lines", String.join("&7, ", lines));
                    if (places.isEmpty()) {
                        placesText = placesText.replaceFirst("^&7, ", "&7");
                    }
                }
                plugin.msg().line(sender, k + "entry", "exit", door.name(),
                        "where", loc == null ? "?" : Math.round(loc.x()) + ", " + Math.round(loc.y()) + ", " + Math.round(loc.z()),
                        "places", placesText);
            }
        }
        if (count == 0) {
            plugin.msg().line(sender, k + (only == null ? "none" : "none-here"),
                    "station", only == null ? "" : only.name());
            plugin.msg().line(sender, k + "usage");
        }
        if (only == null) {
            doorsMissingHint(sender, entrance);
        }
    }

    /** /lumina pos [done | clear]: the positions you've set; done makes the city border from them. */
    private void positions(CommandSender sender, String[] args) {
        if (!sender.hasPermission("lumina.admin.property") && !check(sender, "lumina.admin.city")) {
            return;
        }
        if (!(sender instanceof Player player)) {
            playersOnly(sender);
            return;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("clear")) {
            plugin.properties().clearPositions(player);
            plugin.msg().send(sender, "city.pos-cleared");
            return;
        }
        if (args.length >= 2 && (args[1].equalsIgnoreCase("done") || args[1].equalsIgnoreCase("finish"))) {
            if (check(sender, "lumina.admin.city")) {
                positionsDone(player);
            }
            return;
        }
        Location[] sel = plugin.properties().selection(player);
        List<String> parts = new ArrayList<>();
        for (int i = 0; sel != null && i < sel.length; i++) {
            if (sel[i] != null) {
                parts.add("&fpos" + (i + 1) + "&7 " + sel[i].getBlockX() + ", " + sel[i].getBlockZ());
            }
        }
        plugin.msg().send(sender, "city.pos-list", "count", parts.size(), "max", PropertyManager.POSITIONS,
                "list", parts.isEmpty() ? "-" : String.join("&8 | ", parts));
    }

    /** /lumina city set | show | info */
    private void city(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.city")) {
            return;
        }
        String action = args.length < 2 ? "info" : args[1].toLowerCase(Locale.ROOT);
        if (action.equals("set")) {
            if (!(sender instanceof Player player)) {
                playersOnly(sender);
                return;
            }
            CityBorder border = selectionBorder(player);
            if (border != null) {
                plugin.city().setCity(border);
                plugin.msg().send(sender, "city.set", "area", describe(border));
                plugin.msg().send(sender, "city.set-show");
            }
            return;
        }
        CityBorder c = plugin.city().city();
        if (action.equals("show")) {
            if (!(sender instanceof Player player)) {
                playersOnly(sender);
                return;
            }
            if (c == null) {
                plugin.msg().send(sender, "city.no-border");
            } else if (!player.getWorld().getName().equals(c.world())) {
                plugin.msg().send(sender, "city.show-other-world", "world", c.world());
            } else {
                plugin.city().showBorder(player);
                plugin.msg().send(sender, "city.show", "seconds", CityManager.PREVIEW_SECONDS,
                        "radius", CityManager.PREVIEW_RADIUS,
                        "distance", Math.round(c.distanceTo(player.getLocation().getX(), player.getLocation().getZ())));
            }
            return;
        }
        if (c == null) {
            plugin.msg().send(sender, "city.no-border");
            return;
        }
        plugin.msg().send(sender, "city.info", "area", describe(c), "districts", plugin.city().districts().size());
    }

    /** /lumina district add <name> | remove <name> | list */
    private void district(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.city")) {
            return;
        }
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        String name = args.length < 3 ? "" : Cmd.join(args, 2);
        switch (action) {
            case "add" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return;
                }
                if (name.isBlank()) {
                    plugin.msg().send(sender, "city.district-usage");
                    return;
                }
                CityManager.Box box = selectionBox(player);
                if (box != null) {
                    plugin.city().addDistrict(name, box);
                    plugin.msg().send(sender, "city.district-added", "district", name.trim(), "area", describe(box));
                }
            }
            case "remove", "delete" -> plugin.msg().send(sender,
                    !name.isBlank() && plugin.city().removeDistrict(name) ? "city.district-removed" : "city.district-unknown",
                    "district", name);
            case "list" -> {
                plugin.msg().line(sender, "city.district-header", "count", plugin.city().districts().size());
                for (CityManager.District d : plugin.city().districts()) {
                    plugin.msg().line(sender, "city.district-entry", "district", d.name(), "area", describe(d.box()));
                }
            }
            default -> plugin.msg().send(sender, "city.district-usage");
        }
    }

    /** /lumina lag [scan | history | tp <n> | guard | datapacks ...]: where on the server lag comes from. */
    private void lag(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.lag")) {
            return;
        }
        var lag = plugin.lag();
        String action = args.length < 2 ? "status" : args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "status" -> {
                if (!lag.enabled()) {
                    plugin.msg().send(sender, "lag.disabled");
                    return;
                }
                int[] totals = lag.totals();
                double mspt = lag.mspt();
                plugin.msg().line(sender, "lag.status", "tps1", nl.jamie1408g.lumina.lag.LagMonitor.fmt(lag.tps(1)),
                        "tps10", nl.jamie1408g.lumina.lag.LagMonitor.fmt(lag.tps(10)),
                        "tps60", nl.jamie1408g.lumina.lag.LagMonitor.fmt(lag.tps(60)),
                        "worst", lag.worstTick(60), "spikes", lag.spikes(60), "spike-ms", lag.spikeMs(),
                        "mspt", mspt < 0 ? "-" : String.format(Locale.ROOT, "%.1f", mspt),
                        "chunks", String.format("%,d", totals[0]), "entities", String.format("%,d", totals[1]));
                double datapackMs = plugin.datapacks().totalMs();
                if (datapackMs >= 0) {
                    int slowed = plugin.datapacks().timer().slowedDown();
                    plugin.msg().line(sender, "lag.dp-status", "ms", DatapackGuard.ms(datapackMs),
                            "slowed", slowed > 0 ? plugin.msg().get("lag.dp-status-slowed", "count", slowed) : "");
                }
                double own = nl.jamie1408g.lumina.lag.LuminaTimings.totalMsPerTick();
                if (own > 0) {
                    plugin.msg().line(sender, "lag.lumina-status", "ms", nl.jamie1408g.lumina.lag.LuminaTimings.ms(own),
                            "parts", nl.jamie1408g.lumina.lag.LuminaTimings.summary(4));
                }
                plugin.msg().line(sender, "lag.top-header");
                suspects(sender, lag.lastSuspects(), 5);
            }
            case "scan" -> {
                plugin.msg().line(sender, "lag.scan-header");
                suspects(sender, lag.scan(10), 10);
            }
            case "history", "log" -> {
                var events = lag.history();
                plugin.msg().line(sender, "lag.history-header", "count", events.size());
                for (int i = 0; i < events.size() && i < 10; i++) {
                    var e = events.get(i);
                    var top = e.suspects().isEmpty() ? null : e.suspects().get(0);
                    plugin.msg().line(sender, "lag.history-entry", "time", e.time(),
                            "tps", nl.jamie1408g.lumina.lag.LagMonitor.fmt(e.tps()), "worst", e.worstTickMs(),
                            "where", top == null ? "-" : top.world + " " + top.blockX() + ", " + top.blockZ(),
                            "reasons", top == null ? "" : top.reasons(2));
                }
                if (events.isEmpty()) {
                    plugin.msg().line(sender, "lag.history-none");
                } else {
                    plugin.msg().line(sender, "lag.history-file");
                    if (sender instanceof Player player && !events.isEmpty()) {
                        lag.remember(player, events.get(0).suspects());
                    }
                }
            }
            case "tp" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return;
                }
                int rank;
                try {
                    rank = args.length < 3 ? 1 : Integer.parseInt(args[2]);
                } catch (NumberFormatException e) {
                    rank = -1;
                }
                var s = lag.shownTo(player, rank);
                var world = s == null ? null : Bukkit.getWorld(s.world);
                if (world == null) {
                    plugin.msg().send(sender, "lag.tp-unknown");
                    return;
                }
                int y = world.getHighestBlockYAt(s.blockX(), s.blockZ()) + 1;
                player.teleport(new Location(world, s.blockX() + 0.5, y, s.blockZ() + 0.5, player.getLocation().getYaw(), 30f));
                plugin.msg().send(sender, "lag.tp", "world", s.world, "x", s.blockX(), "y", y, "z", s.blockZ(),
                        "reasons", s.reasons(4));
            }
            case "guard", "changes", "alerts" -> {
                DatapackGuard dp = plugin.datapacks();
                DatapackTimer.Settings settings = dp.settings();
                StringBuilder slowed = new StringBuilder();
                for (DatapackTimer.Pack p : dp.ranked()) {
                    if (p.interval() > 1) {
                        slowed.append(slowed.length() == 0 ? "" : ", ").append(p.name).append(" (every ")
                                .append(p.interval()).append(")");
                    }
                }
                plugin.msg().line(sender, "lag.guard-header",
                        "state", dp.guardOn()
                                ? plugin.msg().get("lag.dp-guard-on", "above", DatapackGuard.ms(settings.slowDownAboveMs()),
                                        "max", settings.maxInterval())
                                : plugin.msg().get("lag.dp-guard-off"),
                        "slowed", slowed.length() == 0 ? plugin.msg().get("lag.guard-none-slowed") : slowed.toString());
                List<String[]> changes = dp.recentChanges();
                for (int i = 0; i < changes.size() && i < 10; i++) {
                    plugin.msg().line(sender, "lag.guard-entry", "time", changes.get(i)[0], "text", changes.get(i)[1]);
                }
                plugin.msg().line(sender, changes.isEmpty() ? "lag.guard-no-changes" : "lag.guard-footer");
            }
            case "datapacks", "datapack", "dp", "functions" -> datapacks(sender, args);
            default -> plugin.msg().send(sender, "lag.usage");
        }
    }

    /** /lumina lag datapacks [reset | normal <namespace> | guard on|off]: what datapacks cost each tick. */
    private void datapacks(CommandSender sender, String[] args) {
        DatapackGuard dp = plugin.datapacks();
        String action = args.length < 3 ? "show" : args[2].toLowerCase(Locale.ROOT);
        switch (action) {
            case "show", "list" -> {
                if (!dp.timingEnabled()) {
                    plugin.msg().send(sender, "lag.dp-off");
                    return;
                }
                if (dp.unavailable() != null) {
                    plugin.msg().send(sender, "lag.dp-unavailable", "reason", dp.unavailable());
                    return;
                }
                double total = dp.totalMs();
                if (total < 0) {
                    plugin.msg().line(sender, "lag.dp-none");
                    return;
                }
                double mspt = plugin.lag().mspt();
                var settings = dp.settings();
                plugin.msg().line(sender, "lag.dp-header", "ms", DatapackGuard.ms(total),
                        "share", mspt > 0 ? plugin.msg().get("lag.dp-share", "percent", Math.round(100 * total / mspt),
                                "mspt", DatapackGuard.ms(mspt)) : "",
                        "guard", dp.guardOn()
                                ? plugin.msg().get("lag.dp-guard-on", "above", DatapackGuard.ms(settings.slowDownAboveMs()),
                                "max", settings.maxInterval())
                                : plugin.msg().get("lag.dp-guard-off"));
                int rank = 0;
                for (DatapackTimer.Pack p : dp.ranked()) {
                    if (rank >= 8) {
                        break;
                    }
                    if (p.perTickMs() < 0.05 && p.interval() <= 1) {
                        continue;
                    }
                    rank++;
                    String every = p.interval() > 1 ? plugin.msg().get("lag.dp-every", "n", p.interval())
                            : !DatapackTimer.isProtected(p.name, dp.settings()) && !p.keepNormal() ? plugin.msg().get("lag.dp-may-tag")
                            : plugin.msg().get("lag.dp-kept-tag");
                    plugin.msg().line(sender, "lag.dp-entry", "rank", rank, "name", p.name,
                            "ms", DatapackGuard.ms(p.perTickMs()), "every", every,
                            "pack", p.source() == null || p.source().isEmpty() ? ""
                                    : plugin.msg().get("lag.dp-pack", "pack", p.source()),
                            "top", p.topFunction() == null ? "" : plugin.msg().get("lag.dp-top", "function", p.topFunction()));
                }
                if (rank == 0) {
                    plugin.msg().line(sender, "lag.dp-quiet");
                }
                plugin.msg().line(sender, "lag.dp-footer-2");
            }
            case "reset" -> {
                dp.resetAll();
                plugin.msg().send(sender, "lag.dp-reset");
            }
            case "normal", "keep" -> {
                if (args.length < 4) {
                    plugin.msg().send(sender, "lag.dp-usage");
                    return;
                }
                DatapackTimer.Pack p = dp.keepNormal(args[3]);
                if (p == null) {
                    plugin.msg().send(sender, "lag.dp-unknown", "name", args[3]);
                } else {
                    plugin.msg().send(sender, "lag.dp-kept", "name", p.name);
                }
            }
            case "allow", "slow", "may-slow" -> {
                if (args.length < 4) {
                    plugin.msg().send(sender, "lag.dp-usage-2");
                    return;
                }
                dp.allow(args[3]);
                plugin.msg().send(sender, "lag.dp-allowed", "name", args[3].toLowerCase(Locale.ROOT));
            }
            case "protect", "never", "always" -> {
                if (args.length < 4) {
                    plugin.msg().send(sender, "lag.dp-usage-2");
                    return;
                }
                dp.protect(args[3]);
                plugin.msg().send(sender, "lag.dp-protected", "name", args[3].toLowerCase(Locale.ROOT));
            }
            case "guard" -> {
                boolean on = args.length < 4 ? !dp.guardOn() : !args[3].equalsIgnoreCase("off");
                dp.setGuard(on);
                plugin.msg().send(sender, on ? "lag.dp-guard-now-on" : "lag.dp-guard-now-off",
                        "above", DatapackGuard.ms(dp.settings().slowDownAboveMs()), "max", dp.settings().maxInterval());
            }
            default -> plugin.msg().send(sender, "lag.dp-usage-2");
        }
    }

    /** Lists chunks with their causes; for players each line can be clicked to teleport there. */
    private void suspects(CommandSender sender, List<nl.jamie1408g.lumina.lag.LagMonitor.Suspect> list, int max) {
        if (list.isEmpty()) {
            plugin.msg().line(sender, "lag.none");
            return;
        }
        if (sender instanceof Player player) {
            plugin.lag().remember(player, list);
        }
        for (int i = 0; i < list.size() && i < max; i++) {
            var s = list.get(i);
            String text = plugin.msg().get("lag.entry", "rank", i + 1, "world", s.world, "x", s.blockX(), "z", s.blockZ(),
                    "cx", s.cx, "cz", s.cz, "score", String.format("%,d", Math.round(s.score)), "reasons", s.reasons(4),
                    "near", s.nearPlayer == null ? "" : plugin.msg().get("lag.near", "player", s.nearPlayer));
            if (sender instanceof Player player) {
                net.md_5.bungee.api.chat.TextComponent line = new net.md_5.bungee.api.chat.TextComponent(
                        net.md_5.bungee.api.chat.TextComponent.fromLegacyText(text));
                line.setClickEvent(new net.md_5.bungee.api.chat.ClickEvent(
                        net.md_5.bungee.api.chat.ClickEvent.Action.RUN_COMMAND, "/lumina lag tp " + (i + 1)));
                line.setHoverEvent(new net.md_5.bungee.api.chat.HoverEvent(net.md_5.bungee.api.chat.HoverEvent.Action.SHOW_TEXT,
                        new net.md_5.bungee.api.chat.hover.content.Text(plugin.msg().get("lag.click-tp"))));
                player.spigot().sendMessage(line);
            } else {
                sender.sendMessage(text);
            }
        }
    }

    /** /lumina gate place <station> [in|out|both] | remove | rebuild | list */
    private void gate(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.signs")) {
            return;
        }
        ModelGateManager gates = plugin.modelGates();
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                plugin.msg().line(sender, "modelgate.list-header", "count", gates.all().size());
                int twoWay = 0;
                for (ModelGateManager.Gate g : gates.all()) {
                    Station st = plugin.network().network().byKey(g.stationKey());
                    boolean both = g.mode() == FaregateListener.Mode.BOTH;
                    if (both) {
                        twoWay++;
                    }
                    plugin.msg().line(sender, both ? "modelgate.list-entry-both" : "modelgate.list-entry",
                            "station", st == null ? g.stationKey() : st.name(),
                            "mode", g.mode().name().toLowerCase(Locale.ROOT), "x", g.x(), "y", g.y(), "z", g.z(), "world", g.world());
                }
                if (twoWay > 0) {
                    plugin.msg().line(sender, "modelgate.list-both-hint", "count", twoWay);
                }
            }
            case "set" -> {
                // /lumina gate set in|out: the nearest gate becomes one-way, entered from where you stand.
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return;
                }
                String m = args.length < 3 ? "" : args[2].toLowerCase(Locale.ROOT);
                if (!m.equals("in") && !m.equals("out")) {
                    plugin.msg().send(sender, "modelgate.set-usage");
                    return;
                }
                ModelGateManager.Gate g = gates.near(player.getLocation(), 3);
                if (g == null) {
                    plugin.msg().send(sender, "modelgate.none-near");
                    return;
                }
                String problem = gates.setMode(g, FaregateListener.Mode.valueOf(m.toUpperCase(Locale.ROOT)), player.getLocation());
                plugin.msg().send(sender, problem != null ? problem : "modelgate.set-done", "mode", m);
            }
            case "place" -> {
                if (!(sender instanceof Player player)) {
                    // From the console: /lumina gate place <station> <in|out|both> <x> <y> <z> <yaw> [world]
                    if (args.length < 8) {
                        plugin.msg().send(sender, "modelgate.usage-console");
                        return;
                    }
                    Station station = plugin.network().network().findStation(args[2]);
                    FaregateListener.Mode mode;
                    int x;
                    int y;
                    int z;
                    float yaw;
                    try {
                        mode = FaregateListener.Mode.valueOf(args[3].toUpperCase(Locale.ROOT));
                        if (mode == FaregateListener.Mode.BOTH) {
                            throw new IllegalArgumentException("gates are in or out");
                        }
                        x = Integer.parseInt(args[4]);
                        y = Integer.parseInt(args[5]);
                        z = Integer.parseInt(args[6]);
                        yaw = Float.parseFloat(args[7]);
                    } catch (IllegalArgumentException e) {
                        plugin.msg().send(sender, "modelgate.usage-console");
                        return;
                    }
                    World world = args.length >= 9 ? Bukkit.getWorld(args[8]) : Bukkit.getWorlds().get(0);
                    if (station == null || world == null) {
                        plugin.msg().send(sender, station == null ? "route.unknown-station" : "modelgate.no-world",
                                "station", args[2]);
                        return;
                    }
                    String problem = gates.placeAt(world, x, y, z, yaw, station, mode);
                    plugin.msg().send(sender, problem != null ? problem : "modelgate.placed",
                            "station", station.name(), "mode", mode.name().toLowerCase(Locale.ROOT));
                    return;
                }
                if (args.length < 3) {
                    plugin.msg().send(sender, "modelgate.usage");
                    return;
                }
                // Every gate is one-way: in or out (no two-way gates).
                String last = args[args.length - 1].toLowerCase(Locale.ROOT);
                if (args.length < 4 || (!last.equals("in") && !last.equals("out"))) {
                    plugin.msg().send(sender, "modelgate.usage");
                    return;
                }
                FaregateListener.Mode mode = FaregateListener.Mode.valueOf(last.toUpperCase(Locale.ROOT));
                int end = args.length - 1;
                Station station = plugin.network().network().findStation(Cmd.join(args, 2, end));
                if (station == null) {
                    plugin.msg().send(sender, "route.unknown-station", "station", Cmd.join(args, 2, end));
                    return;
                }
                String problem = gates.place(player, station, mode);
                if (problem != null) {
                    plugin.msg().send(sender, problem);
                    return;
                }
                plugin.msg().send(sender, "modelgate.placed", "station", station.name(), "mode", mode.name().toLowerCase(Locale.ROOT));
            }
            case "remove" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return;
                }
                ModelGateManager.Gate g = gates.near(player.getLocation(), 3);
                if (g == null) {
                    plugin.msg().send(sender, "modelgate.none-near");
                    return;
                }
                gates.remove(g);
                plugin.msg().send(sender, "modelgate.removed");
            }
            case "rebuild" -> {
                int[] r = gates.rebuildAll();
                plugin.msg().send(sender, "modelgate.rebuilt", "count", r[0], "skipped", r[1]);
            }
            default -> plugin.msg().send(sender, "modelgate.usage");
        }
    }

    /** /lumina sign place <sign> | remove | list: signs on walls, drawn on maps (no resource pack). */
    private void sign(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.signs")) {
            return;
        }
        SignageManager signs = plugin.signs();
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                Map<String, String> designs = signs.designs();
                plugin.msg().line(sender, "signage.list-header", "count", designs.size());
                for (Map.Entry<String, String> d : designs.entrySet()) {
                    int[] size = signs.size(d.getKey());
                    long count = signs.placed().stream().filter(p -> p.sign().equals(d.getKey())).count();
                    plugin.msg().line(sender, "signage.list-entry", "sign", d.getKey(),
                            "width", size == null ? "?" : size[0], "height", size == null ? "?" : size[1],
                            "title", d.getValue(),
                            "placed", count == 0 ? "" : plugin.msg().get("signage.list-placed", "count", count));
                }
                plugin.msg().line(sender, "signage.list-total", "count", signs.placed().size());
            }
            case "place" -> {
                if (args.length < 3) {
                    signUsage(sender);
                    return;
                }
                if (sender instanceof Player player && args.length == 3) {
                    RayTraceResult hit = player.rayTraceBlocks(10);
                    if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null
                            || !SignageManager.isWall(hit.getHitBlockFace())) {
                        plugin.msg().send(sender, "signage.look-at-wall");
                        return;
                    }
                    SignageManager.Result r = signs.place(args[2], hit.getHitBlock(), hit.getHitBlockFace());
                    plugin.msg().send(sender, r.key(), r.args());
                    return;
                }
                // /lumina sign place <sign> <x> <y> <z> <north|east|south|west> [world]
                if (args.length < 7) {
                    signUsage(sender);
                    return;
                }
                int x;
                int y;
                int z;
                BlockFace facing;
                try {
                    x = Integer.parseInt(args[3]);
                    y = Integer.parseInt(args[4]);
                    z = Integer.parseInt(args[5]);
                    facing = BlockFace.valueOf(args[6].toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    signUsage(sender);
                    return;
                }
                World world = signWorld(sender, args, 7);
                if (world == null) {
                    return;
                }
                SignageManager.Result r = signs.place(args[2], world.getBlockAt(x, y, z), facing);
                plugin.msg().send(sender, r.key(), r.args());
            }
            case "remove", "delete" -> {
                SignageManager.Placed target;
                if (args.length >= 5) {
                    int x;
                    int y;
                    int z;
                    try {
                        x = Integer.parseInt(args[2]);
                        y = Integer.parseInt(args[3]);
                        z = Integer.parseInt(args[4]);
                    } catch (NumberFormatException e) {
                        signUsage(sender);
                        return;
                    }
                    World world = signWorld(sender, args, 5);
                    if (world == null) {
                        return;
                    }
                    target = signs.at(world, x, y, z);
                    if (target == null) {
                        plugin.msg().send(sender, "signage.none-at", "x", x, "y", y, "z", z);
                        return;
                    }
                } else if (sender instanceof Player player) {
                    target = signs.lookedAt(player);
                    if (target == null) {
                        plugin.msg().send(sender, "signage.none");
                        return;
                    }
                } else {
                    signUsage(sender);
                    return;
                }
                signs.remove(target);
                plugin.msg().send(sender, "signage.removed", "sign", target.sign());
            }
            default -> signUsage(sender);
        }
    }

    /** /lumina light place <type> [level] [length] | remove [run] | level <0-15> [run] | list: modern lights with real light. */
    /** A light level from a command: 0 to 15, or "default" (or "-") for the type's own level. */
    private static int lightLevel(String arg) {
        if (arg.equalsIgnoreCase("default") || arg.equals("-")) {
            return LightManager.DEFAULT_LEVEL;
        }
        return Integer.parseInt(arg);
    }

    private void light(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.lights")) {
            return;
        }
        LightManager lights = plugin.lights();
        String action = args.length < 2 ? "list" : args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list", "types" -> {
                // /lumina light list [stations|wood|deco]
                String only = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
                plugin.msg().line(sender, "lights.list-header", "count", LightModel.TYPES.size(), "placed", lights.lights().size());
                plugin.msg().line(sender, "lights.list-crafting");
                for (LightModel.Group group : LightModel.Group.values()) {
                    String key = group.name().toLowerCase(Locale.ROOT);
                    if (!only.isEmpty() && !key.startsWith(only) && !only.startsWith(key.substring(0, 4))) {
                        continue;
                    }
                    plugin.msg().line(sender, "lights.list-" + key);
                    if (group == LightModel.Group.WOOD) {
                        // 12 woods times 6 styles: list the styles once, then the woods.
                        for (Map.Entry<String, String> style : LightModel.WOOD_STYLES.entrySet()) {
                            plugin.msg().line(sender, "lights.list-entry-wood", "style", style.getKey(), "title", style.getValue(),
                                    "level", LightModel.TYPES.get("oak-" + style.getKey()).level());
                        }
                        plugin.msg().line(sender, "lights.list-woods", "woods", String.join(", ", LightModel.WOODS.keySet()));
                        plugin.msg().line(sender, "lights.list-wood-white");
                        continue;
                    }
                    for (LightModel.Type t : LightModel.TYPES.values()) {
                        if (t.group() == group && !LightModel.WHITE_VERSIONS.contains(t.name())) {
                            String white = LightModel.whiteOf(t.name());
                            plugin.msg().line(sender, group == LightModel.Group.DECO ? "lights.list-entry-deco" : "lights.list-entry",
                                    "type", t.name(), "title", t.title() + (white == null ? "" : plugin.msg().get("lights.also-white", "white", white)),
                                    "where", plugin.msg().get("lights.where-" + t.where().name().toLowerCase(Locale.ROOT)),
                                    "level", t.level());
                        }
                    }
                }
            }
            case "place" -> {
                if (args.length < 3) {
                    lightUsage(sender);
                    return;
                }
                int level = LightManager.DEFAULT_LEVEL;
                int length = 1;
                int width = 1;
                try {
                    if (args.length > 3) {
                        level = lightLevel(args[3]);
                    }
                    if (args.length > 4) {
                        // a row (6), or an area: 4x6 = rows of 4, 6 of them (to the right, or on walls upwards)
                        String[] size = args[4].toLowerCase(Locale.ROOT).split("x", 2);
                        length = Integer.parseInt(size[0]);
                        width = size.length > 1 ? Integer.parseInt(size[1]) : 1;
                    }
                } catch (NumberFormatException e) {
                    lightUsage(sender);
                    return;
                }
                if (sender instanceof Player player && args.length <= 5) {
                    RayTraceResult hit = player.rayTraceBlocks(10);
                    if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null
                            || !LightManager.isLightFace(hit.getHitBlockFace())) {
                        plugin.msg().send(sender, "lights.look-at");
                        return;
                    }
                    LightManager.Result r = lights.place(args[2], level, length, width, hit.getHitBlock(), hit.getHitBlockFace(),
                            LightManager.facing(player), false);
                    plugin.msg().send(sender, r.key(), r.args());
                    return;
                }
                // /lumina light place <type> <level> <length> <x> <y> <z> <face> [x|z] [world]
                if (args.length < 9) {
                    lightUsage(sender);
                    return;
                }
                int x;
                int y;
                int z;
                BlockFace face;
                try {
                    x = Integer.parseInt(args[5]);
                    y = Integer.parseInt(args[6]);
                    z = Integer.parseInt(args[7]);
                    face = BlockFace.valueOf(args[8].toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    lightUsage(sender);
                    return;
                }
                BlockFace along = args.length > 9 && args[9].equalsIgnoreCase("z") ? BlockFace.SOUTH : BlockFace.EAST;
                World world = signWorld(sender, args, 10);
                if (world == null) {
                    return;
                }
                LightManager.Result r = lights.place(args[2], level, length, width, world.getBlockAt(x, y, z), face, along, false);
                plugin.msg().send(sender, r.key(), r.args());
            }
            case "give", "item", "items" -> {
                // /lumina light give <type> [amount] [player]
                if (args.length < 3) {
                    plugin.msg().send(sender, "lights.give-usage");
                    return;
                }
                LightModel.Type type = LightModel.TYPES.get(args[2].toLowerCase(Locale.ROOT));
                if (type == null) {
                    plugin.msg().send(sender, "lights.unknown", "type", args[2]);
                    return;
                }
                int amount = 1;
                try {
                    if (args.length > 3) {
                        amount = Math.max(1, Math.min(64, Integer.parseInt(args[3])));
                    }
                } catch (NumberFormatException e) {
                    plugin.msg().send(sender, "lights.give-usage");
                    return;
                }
                Player target = args.length > 4 ? Bukkit.getPlayerExact(args[4]) : sender instanceof Player self ? self : null;
                if (target == null) {
                    plugin.msg().send(sender, "lights.give-usage");
                    return;
                }
                for (org.bukkit.inventory.ItemStack left : target.getInventory().addItem(plugin.lightItems().item(type, amount)).values()) {
                    target.getWorld().dropItemNaturally(target.getLocation(), left);
                }
                plugin.msg().send(sender, "lights.given", "amount", amount, "type", type.name(), "player", target.getName());
            }
            case "pillar", "ring" -> {
                String typeName = args.length > 2 ? args[2] : "aero-pillar";
                int level = LightManager.DEFAULT_LEVEL;
                try {
                    if (args.length > 3) {
                        level = lightLevel(args[3]);
                    }
                } catch (NumberFormatException e) {
                    lightUsage(sender);
                    return;
                }
                if (sender instanceof Player player && args.length <= 4) {
                    RayTraceResult hit = player.rayTraceBlocks(10);
                    if (hit == null || hit.getHitBlock() == null) {
                        plugin.msg().send(sender, "lights.look-at-pillar");
                        return;
                    }
                    LightManager.Result r = lights.pillar(typeName, level, hit.getHitBlock());
                    plugin.msg().send(sender, r.key(), r.args());
                    return;
                }
                // /lumina light pillar <type> <level> <x> <y> <z> [world]
                if (args.length < 7) {
                    lightUsage(sender);
                    return;
                }
                int x;
                int y;
                int z;
                try {
                    x = Integer.parseInt(args[4]);
                    y = Integer.parseInt(args[5]);
                    z = Integer.parseInt(args[6]);
                } catch (NumberFormatException e) {
                    lightUsage(sender);
                    return;
                }
                World world = signWorld(sender, args, 7);
                if (world == null) {
                    return;
                }
                LightManager.Result r = lights.pillar(typeName, level, world.getBlockAt(x, y, z));
                plugin.msg().send(sender, r.key(), r.args());
            }
            case "remove", "delete" -> {
                LightManager.Light target;
                boolean wholeRun;
                if (args.length >= 5 && isNumber(args[2])) {
                    int x;
                    int y;
                    int z;
                    try {
                        x = Integer.parseInt(args[2]);
                        y = Integer.parseInt(args[3]);
                        z = Integer.parseInt(args[4]);
                    } catch (NumberFormatException e) {
                        lightUsage(sender);
                        return;
                    }
                    World world = sender instanceof Player player ? player.getWorld() : Bukkit.getWorlds().get(0);
                    target = lights.at(world.getBlockAt(x, y, z), null);
                    wholeRun = args.length > 5 && args[5].equalsIgnoreCase("run");
                    if (target == null) {
                        plugin.msg().send(sender, "lights.none-at", "x", x, "y", y, "z", z);
                        return;
                    }
                } else if (sender instanceof Player player) {
                    target = lights.lookedAt(player);
                    wholeRun = args.length > 2 && args[2].equalsIgnoreCase("run");
                    if (target == null) {
                        plugin.msg().send(sender, "lights.none");
                        return;
                    }
                } else {
                    lightUsage(sender);
                    return;
                }
                int removed = lights.remove(wholeRun ? lights.run(target) : List.of(target));
                plugin.msg().send(sender, "lights.removed", "count", removed);
            }
            case "level" -> {
                if (!(sender instanceof Player player)) {
                    playersOnly(sender);
                    return;
                }
                int level;
                try {
                    level = Integer.parseInt(args.length > 2 ? args[2] : "x");
                } catch (NumberFormatException e) {
                    lightUsage(sender);
                    return;
                }
                if (level < 0 || level > 15) {
                    plugin.msg().send(sender, "lights.bad-number", "max", LightManager.MAX_RUN);
                    return;
                }
                LightManager.Light target = lights.lookedAt(player);
                if (target == null) {
                    plugin.msg().send(sender, "lights.none");
                    return;
                }
                List<LightManager.Light> change = args.length > 3 && args[3].equalsIgnoreCase("run")
                        ? lights.run(target) : List.of(target);
                lights.setLevel(change, level);
                plugin.msg().send(sender, "lights.level-set", "level", level, "count", change.size());
            }
            default -> lightUsage(sender);
        }
    }

    private void lightUsage(CommandSender sender) {
        plugin.msg().send(sender, sender instanceof Player ? "lights.usage" : "lights.usage-console");
    }

    private static boolean isNumber(String s) {
        try {
            Integer.parseInt(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void signUsage(CommandSender sender) {
        plugin.msg().send(sender, sender instanceof Player ? "signage.usage" : "signage.usage-console");
    }

    /** The world named at args[index], else the sender's world, else the main world. */
    private World signWorld(CommandSender sender, String[] args, int index) {
        if (args.length > index) {
            World world = Bukkit.getWorld(args[index]);
            if (world == null) {
                plugin.msg().send(sender, "signage.no-world", "world", args[index]);
            }
            return world;
        }
        return sender instanceof Player player ? player.getWorld() : Bukkit.getWorlds().get(0);
    }

    /** /lumina tax [amount | off | on | grace <minutes>]: the entry tax for coming into Lumina. */
    private void tax(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.eco")) {
            return;
        }
        var tax = plugin.entryTax();
        if (args.length >= 2) {
            String a = args[1].toLowerCase(Locale.ROOT);
            if (a.equals("off") || a.equals("on")) {
                plugin.getConfig().set("entry-tax.enabled", a.equals("on"));
            } else if (a.equals("grace") && args.length >= 3) {
                int minutes;
                try {
                    minutes = Integer.parseInt(args[2]);
                } catch (NumberFormatException e) {
                    minutes = -1;
                }
                if (minutes < 0) {
                    plugin.msg().send(sender, "tax.usage");
                    return;
                }
                plugin.getConfig().set("entry-tax.grace-minutes", minutes);
            } else {
                long amount = Money.parse(args[1]);
                if (amount < 0) {
                    plugin.msg().send(sender, "tax.usage");
                    return;
                }
                plugin.getConfig().set("entry-tax.amount", amount / 100.0);
                plugin.getConfig().set("entry-tax.enabled", true);
            }
            plugin.saveConfig();
        }
        plugin.msg().send(sender, "tax.status", "state", plugin.msg().get(tax.enabled() ? "tax.state-on" : "tax.state-off"),
                "amount", Money.format(tax.amount()), "minutes", tax.graceMinutes());
    }

    /** /lumina trader <price> [name] | remove | info, looking at a villager: the trading hall. */
    private void trader(CommandSender sender, String[] args) {
        if (!check(sender, "lumina.admin.eco")) {
            return;
        }
        if (!(sender instanceof Player player)) {
            playersOnly(sender);
            return;
        }
        if (args.length < 2) {
            plugin.msg().send(sender, "trader.usage");
            return;
        }
        org.bukkit.entity.AbstractVillager villager = plugin.traders().lookedAt(player);
        if (villager == null) {
            plugin.msg().send(sender, "trader.look");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        long current = plugin.traders().price(villager);
        switch (action) {
            case "remove", "off" -> {
                if (current < 0) {
                    plugin.msg().send(sender, "trader.not-a-trader");
                    return;
                }
                plugin.traders().remove(villager);
                plugin.msg().send(sender, "trader.removed");
            }
            case "info" -> plugin.msg().send(sender, current < 0 ? "trader.not-a-trader" : "trader.info",
                    "price", Money.format(Math.max(0, current)));
            default -> {
                long price = Money.parse(args[1]);
                if (price < 0) {
                    plugin.msg().send(sender, "general.invalid-amount");
                    return;
                }
                String name = args.length >= 3 ? Cmd.join(args, 2) : null;
                plugin.traders().make(villager, price, name);
                plugin.msg().send(sender, "trader.made", "price", Money.format(price));
            }
        }
    }

    private boolean check(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        plugin.msg().send(sender, "general.no-permission");
        return false;
    }

    private void playersOnly(CommandSender sender) {
        if (!(sender instanceof Player)) {
            plugin.msg().send(sender, "general.players-only");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("help", "where", "shop", "walkthrough", "planner"));
            if (sender.hasPermission("lumina.admin")) {
                subs.addAll(List.of("reload", "setstation", "network", "trips", "lag", "pos1", "pos2", "pos3", "pos", "city", "place", "district", "property", "gate", "fares", "pilot", "transport", "walkway", "update", "version", "job", "questreset", "exit", "entrance", "sign", "light", "tax", "trader", "gallery", "parkour", "zoo", "sports", "mart", "booth"));
            }
            return Cmd.filter(subs, args[0]);
        }
        if (!sender.hasPermission("lumina.admin")) {
            return List.of();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "setstation" -> plugin.network().network().completions(args[1]);
                case "property" -> Cmd.filter(args[1], "create", "delete", "price", "evict");
                case "gate", "gates" -> Cmd.filter(args[1], "place", "set", "remove", "rebuild", "list");
                case "sign", "signs", "signage" -> Cmd.filter(args[1], "place", "remove", "list");
                case "light", "lights" -> Cmd.filter(args[1], "place", "pillar", "give", "remove", "level", "list");
                case "lag", "tps", "lagfinder" -> Cmd.filter(args[1], "scan", "history", "tp", "guard", "datapacks");
                case "city" -> Cmd.filter(args[1], "set", "show", "info");
                case "pos", "positions" -> Cmd.filter(args[1], "done", "clear");
                case "place", "places" -> Cmd.filter(args[1], "add", "here", "remove", "list");
                case "exit", "exits", "entrance", "entrances" -> Cmd.filter(args[1], "add", "link", "unlink", "remove", "list", "missing");
                case "fares", "fare" -> Cmd.filter(args[1], "set");
                case "pilot" -> Cmd.filter(args[1], "status", "start", "extend", "stop", "price");
                case "transport" -> Cmd.filter(args[1], "status", "from", "spot");
                case "walkway", "walkways", "escalator", "escalators" -> Cmd.filter(args[1], "from", "to", "speed", "reverse", "remove", "list");
                case "walkthrough", "tour", "tutorial" -> Cmd.filter(args[1], "skip");
                case "district", "districts" -> Cmd.filter(args[1], "add", "remove", "list");
                case "trips", "job", "questreset" -> Cmd.filter(plugin.storage().knownNames(), args[1]);
                default -> List.of();
            };
        }
        if (sub.equals("transport") && args.length == 3 && args[1].equalsIgnoreCase("spot")) {
            return Cmd.filter(args[2], "add", "remove", "list");
        }
        if (sub.equals("transport") && args.length == 3 && args[1].equalsIgnoreCase("from")) {
            return Cmd.filter(args[2], "now", java.time.LocalDate.now(java.time.ZoneId.of("Europe/Amsterdam")).toString());
        }
        if (sub.equals("transport") && args.length == 4 && args[1].equalsIgnoreCase("spot") && args[2].equalsIgnoreCase("remove")) {
            return Cmd.filter(plugin.transport().spotNames(), args[3]);
        }
        if ((sub.equals("walkway") || sub.equals("walkways") || sub.equals("escalator") || sub.equals("escalators")) && args.length == 3
                && List.of("speed", "reverse", "remove").contains(args[1].toLowerCase(Locale.ROOT))) {
            return Cmd.filter(plugin.walkways().names(), args[2]);
        }
        boolean entranceSub = sub.equals("entrance") || sub.equals("entrances");
        if ((sub.equals("exit") || sub.equals("exits") || entranceSub) && args.length >= 3) {
            Network network = plugin.network().network();
            if (args.length == 3) {
                return network.completions(args[2]);
            }
            Station station = network.findStation(args[2]);
            String action = args[1].toLowerCase(Locale.ROOT);
            if (station != null && args.length == 4 && !action.equals("add")) {
                List<String> names = new ArrayList<>();
                for (Exit exit : entranceSub ? station.entrances() : station.exits()) {
                    names.add(exit.name());
                }
                return Cmd.filter(names, args[3]);
            }
            if (station != null && args.length >= 5 && (action.equals("link") || action.equals("unlink"))) {
                // Place names have spaces: complete the word being typed from the places at this station.
                String typed = Cmd.join(args, 4).toLowerCase(Locale.ROOT);
                List<String> words = new ArrayList<>();
                if (!entranceSub && args.length == 5) {
                    for (String lineCode : station.lineCodes()) {
                        if (lineCode.toLowerCase(Locale.ROOT).startsWith(typed)) {
                            words.add(lineCode); // exits can lead to a line too
                        }
                    }
                }
                for (Place place : network.placesAt(station)) {
                    if (place.name().toLowerCase(Locale.ROOT).startsWith(typed)) {
                        String[] parts = place.name().split(" ");
                        int at = args.length - 5;
                        if (at < parts.length) {
                            words.add(parts[at]);
                        }
                    }
                }
                return words;
            }
            return List.of();
        }
        boolean lagSub = sub.equals("lag") || sub.equals("tps") || sub.equals("lagfinder");
        boolean dpSub = args.length >= 3 && List.of("datapacks", "datapack", "dp", "functions")
                .contains(args[1].toLowerCase(Locale.ROOT));
        if (lagSub && args.length == 3 && dpSub) {
            return Cmd.filter(args[2], "reset", "normal", "allow", "protect", "guard");
        }
        if (lagSub && args.length == 4 && dpSub) {
            if (args[2].equalsIgnoreCase("guard")) {
                return Cmd.filter(args[3], "on", "off");
            }
            if (args[2].equalsIgnoreCase("normal") || args[2].equalsIgnoreCase("keep")
                    || args[2].equalsIgnoreCase("allow") || args[2].equalsIgnoreCase("protect")) {
                List<String> names = new ArrayList<>();
                for (DatapackTimer.Pack p : plugin.datapacks().timer().ranked()) {
                    names.add(p.name);
                }
                return Cmd.filter(names, args[3]);
            }
        }
        if (args.length == 3 && (sub.equals("place") || sub.equals("places"))) {
            if (args[1].equalsIgnoreCase("add")) {
                return plugin.network().network().completions(args[2]);
            }
            if (args[1].equalsIgnoreCase("remove") || args[1].equalsIgnoreCase("delete")
                    || args[1].equalsIgnoreCase("here")) {
                List<String> names = new ArrayList<>();
                for (Place place : plugin.network().network().places()) {
                    names.add(place.name().replace(' ', '-'));
                }
                return Cmd.filter(names, args[2]);
            }
        }
        if (args.length == 3 && sub.equals("trips")) {
            return Cmd.filter(args[2], "reset");
        }
        if (args.length == 3 && sub.equals("job")) {
            List<String> ids = new ArrayList<>(List.of("none"));
            for (JobManager.Role role : plugin.jobs().roles()) {
                ids.add(role.id());
            }
            return Cmd.filter(ids, args[2]);
        }
        if (args.length == 3 && (sub.equals("fares") || sub.equals("fare")) && args[1].equalsIgnoreCase("set")) {
            return Cmd.filter(args[2], FARE_KEYS.keySet().toArray(new String[0]));
        }
        if (args.length >= 3 && (sub.equals("gate") || sub.equals("gates")) && args[1].equalsIgnoreCase("place")) {
            List<String> options = new ArrayList<>(plugin.network().network().completions(args[args.length - 1]));
            if (args.length >= 4) {
                options.addAll(Cmd.filter(args[args.length - 1], "in", "out"));
            }
            return options;
        }
        if (args.length == 3 && (sub.equals("light") || sub.equals("lights"))) {
            if (args[1].equalsIgnoreCase("place") || args[1].equalsIgnoreCase("pillar") || args[1].equalsIgnoreCase("give")) {
                return Cmd.filter(new ArrayList<>(LightModel.TYPES.keySet()), args[2]);
            }
            if (args[1].equalsIgnoreCase("list")) {
                return Cmd.filter(args[2], "stations", "wood", "deco");
            }
            if (args[1].equalsIgnoreCase("remove")) {
                return Cmd.filter(args[2], "run");
            }
            if (args[1].equalsIgnoreCase("level")) {
                return Cmd.filter(args[2], "15", "12", "10", "8", "0");
            }
        }
        if (args.length == 4 && (sub.equals("light") || sub.equals("lights"))) {
            if (args[1].equalsIgnoreCase("place") || args[1].equalsIgnoreCase("pillar")) {
                return Cmd.filter(args[3], "default", "15", "12", "10", "8");
            }
            if (args[1].equalsIgnoreCase("level")) {
                return Cmd.filter(args[3], "run");
            }
        }
        if (args.length == 3 && (sub.equals("sign") || sub.equals("signs") || sub.equals("signage")) && args[1].equalsIgnoreCase("place")) {
            return Cmd.filter(new ArrayList<>(plugin.signs().designs().keySet()), args[2]);
        }
        if (args.length == 3 && (sub.equals("gate") || sub.equals("gates")) && args[1].equalsIgnoreCase("set")) {
            return Cmd.filter(args[2], "in", "out");
        }
        if (args.length == 3 && (sub.equals("district") || sub.equals("districts")) && args[1].equalsIgnoreCase("remove")) {
            List<String> names = new ArrayList<>();
            for (CityManager.District d : plugin.city().districts()) {
                names.add(d.name());
            }
            return Cmd.filter(names, args[2]);
        }
        if (args.length == 3 && sub.equals("questreset")) {
            List<String> ids = new ArrayList<>();
            plugin.quests().quests().forEach(q -> ids.add(q.id()));
            return Cmd.filter(ids, args[2]);
        }
        if (args.length == 3 && sub.equals("property") && !args[1].equalsIgnoreCase("create")) {
            List<String> ids = new ArrayList<>();
            plugin.properties().all().forEach(p -> ids.add(p.id()));
            return Cmd.filter(ids, args[2]);
        }
        return List.of();
    }
}
