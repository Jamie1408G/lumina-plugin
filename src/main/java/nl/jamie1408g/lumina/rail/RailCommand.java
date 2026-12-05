package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.RailNetwork.Depot;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.Train;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * /railway: opens the Railway Dashboard. Staff only; riding needs no commands at all.
 * A few things are easier typed: names, PIDS boards and deploying everything at once.
 */
public final class RailCommand implements TabExecutor {

    private final RailService rail;

    public RailCommand(RailService rail) {
        this.rail = rail;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("lumina.admin.rail")) {
            rail.plugin().msg().send(sender, "general.no-permission");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" -> {
                if (sender instanceof Player p) {
                    rail.dashboard().open(p);
                } else {
                    status(sender);
                }
            }
            case "tool" -> {
                if (sender instanceof Player p) {
                    rail.tool().give(p);
                }
            }
            case "status" -> status(sender);
            case "trains" -> trains(sender);
            case "selftest" -> selftest(sender, args);
            case "pids" -> pids(sender, args);
            case "rename" -> rename(sender, args);
            case "destination" -> destination(sender, args);
            case "deploy", "clear" -> deployOrClear(sender, sub.equals("deploy"), args);
            case "save" -> {
                rail.save();
                rail.plugin().msg().send(sender, "rail.saved");
            }
            case "reload" -> {
                rail.load();
                rail.plugin().msg().send(sender, "rail.reloaded");
            }
            default -> rail.plugin().msg().line(sender, "rail.help");
        }
        return true;
    }

    private void trains(CommandSender s) {
        for (Train t : rail.simulator().trains()) {
            var stop = t.stop();
            rail.plugin().msg().line(s, "rail.train-entry", "id", t.id, "state", t.state().name().toLowerCase(Locale.ROOT),
                    "next", stop == null || stop.platform == null ? "-" : stop.platform.station,
                    "speed", Math.round(t.speed() * 3.6), "doors", Math.round(t.doors() * 100));
        }
    }

    /**
     * Builds a small test line (two platforms 220 blocks apart, a siding, a depot, PSDs on the first
     * platform) at a spot, and puts a train on it. For trying things out on a test server.
     */
    private void selftest(CommandSender s, String[] args) {
        org.bukkit.World w = sender(s);
        if (w == null) {
            return;
        }
        double x = args.length > 1 ? parseD(args[1], 0) : 0;
        double y = args.length > 2 ? parseD(args[2], 64) : 64;
        double z = args.length > 3 ? parseD(args[3], 0) : 0;
        var net = rail.network();
        String world = w.getName();
        java.util.function.Function<Double, nl.jamie1408g.lumina.rail.core.RailNetwork.Node> node =
                dx -> net.addNode(world, new nl.jamie1408g.lumina.rail.core.Vec3(x + dx + 0.5, y, z + 0.5), 90);
        var s0 = node.apply(-100.0);
        var s1 = node.apply(-20.0);
        var p1a = node.apply(0.0);
        var p1b = node.apply(80.0);
        var p2a = node.apply(300.0);
        var p2b = node.apply(380.0);
        var siding = net.connect(s0, s1, nl.jamie1408g.lumina.rail.core.RailNetwork.RailType.SIDING, 40);
        net.connect(s1, p1a, nl.jamie1408g.lumina.rail.core.RailNetwork.RailType.NORMAL, 60);
        var plat1 = net.connect(p1a, p1b, nl.jamie1408g.lumina.rail.core.RailNetwork.RailType.PLATFORM, 60);
        net.connect(p1b, p2a, nl.jamie1408g.lumina.rail.core.RailNetwork.RailType.NORMAL, 80);
        var plat2 = net.connect(p2a, p2b, nl.jamie1408g.lumina.rail.core.RailNetwork.RailType.PLATFORM, 60);
        if (siding == null || plat1 == null || plat2 == null) {
            rail.plugin().msg().send(s, "rail.not-found");
            return;
        }
        var a = net.platform(plat1.id);
        a.station = "LM1";
        a.side = nl.jamie1408g.lumina.rail.core.RailNetwork.Side.RIGHT;
        a.psd = true;
        var b = net.platform(plat2.id);
        b.station = "LM3";
        b.side = nl.jamie1408g.lumina.rail.core.RailNetwork.Side.RIGHT;
        Route there = net.addRoute("test there");
        there.line = "LML";
        there.platforms.add(plat1.id);
        there.platforms.add(plat2.id);
        Route back = net.addRoute("test back");
        back.line = "LML";
        back.platforms.add(plat2.id);
        back.platforms.add(plat1.id);
        Depot d = net.addDepot("Test depot");
        d.routes.add(there.id);
        d.routes.add(back.id);
        d.trainType = rail.defaultSpecId();
        d.headwaySeconds = 120;
        net.siding(siding.id).depotId = d.id;
        rail.changed();
        String problem = rail.simulator().check(d);
        int n = rail.simulator().deploy(d, System.currentTimeMillis());
        rail.simulator().dispatchNow(d, System.currentTimeMillis());
        rail.plugin().msg().send(s, "rail.selftest", "count", n, "problem", problem == null ? "none" : problem,
                "length", Math.round(rail.simulator().spec(d).totalLength()));
    }

    private static org.bukkit.World sender(CommandSender s) {
        if (s instanceof Player p) {
            return p.getWorld();
        }
        return org.bukkit.Bukkit.getWorlds().isEmpty() ? null : org.bukkit.Bukkit.getWorlds().get(0);
    }

    private void status(CommandSender s) {
        long running = rail.simulator().trains().stream().filter(t -> t.state() != Train.State.PARKED).count();
        rail.plugin().msg().send(s, "rail.status", "nodes", rail.network().nodes().size(), "rails", rail.network().rails().size(),
                "platforms", rail.network().platforms().size(), "routes", rail.network().routes().size(),
                "depots", rail.network().depots().size(), "running", running,
                "parked", rail.simulator().trains().size() - running, "riders", rail.rides().all().size(),
                "barriers", rail.psds().barrierCount());
        for (Depot d : rail.network().depots()) {
            String problem = rail.simulator().problem(d);
            rail.plugin().msg().line(s, "rail.status-depot", "id", d.id, "depot", d.name,
                    "state", problem == null ? (d.enabled ? "&aOK" : "&7off") : "&c" + problem);
        }
    }

    private void pids(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) {
            return;
        }
        String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (what) {
            case "add" -> {
                RayTraceResult hit = p.rayTraceBlocks(8);
                if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null) {
                    rail.plugin().msg().send(p, "rail.pids-look-at-wall");
                    return;
                }
                Block b = hit.getHitBlock();
                BlockFace face = hit.getHitBlockFace();
                if (face == BlockFace.UP || face == BlockFace.DOWN) {
                    rail.plugin().msg().send(p, "rail.pids-look-at-wall");
                    return;
                }
                // without a station: for the nearest platform (one direction); with one: the whole station
                var wall = new nl.jamie1408g.lumina.rail.core.Vec3(b.getX() + 0.5 + face.getModX() * 0.52, b.getY() + 0.5,
                        b.getZ() + 0.5 + face.getModZ() * 0.52);
                var platform = args.length > 2 ? null : rail.nearestPlatform(p.getWorld().getName(), wall, 12);
                String station = args.length > 2 ? args[2]
                        : platform != null && !platform.station.isEmpty() ? platform.station : nearestStation(p);
                if (station == null) {
                    rail.plugin().msg().send(p, "rail.pids-which-station");
                    return;
                }
                int rows = args.length > 3 ? parse(args[3], 3) : 0;
                double width = args.length > 4 ? parseD(args[4], 3) : 0;
                var board = rail.pids().add(b, face, station, platform, rows, width);
                rail.plugin().msg().send(p, "rail.pids-added", "id", board.id, "station", board.station);
                rail.dashboard().openBoard(p, board);
            }
            case "remove" -> {
                var board = rail.pids().nearest(p, 6);
                if (board == null) {
                    rail.plugin().msg().send(p, "rail.pids-none-near");
                    return;
                }
                rail.pids().remove(board);
                rail.plugin().msg().send(p, "rail.pids-removed", "id", board.id);
            }
            case "list" -> {
                for (var b : rail.pids().boards()) {
                    rail.plugin().msg().line(p, "rail.pids-entry", "id", b.id, "station", b.station,
                            "x", Math.round(b.x), "y", Math.round(b.y), "z", Math.round(b.z));
                }
            }
            default -> rail.plugin().msg().send(p, "rail.pids-usage");
        }
    }

    private String nearestStation(Player p) {
        String best = null;
        double bestD = 60;
        for (var pl : rail.network().platforms()) {
            var r = rail.network().rail(pl.railId);
            if (r == null || pl.station.isEmpty() || !r.world().equals(p.getWorld().getName())) {
                continue;
            }
            var mid = r.curve.pointAt(r.length() / 2);
            double d = Math.hypot(mid.x() - p.getLocation().getX(), mid.z() - p.getLocation().getZ());
            if (d < bestD) {
                bestD = d;
                best = pl.station;
            }
        }
        return best;
    }

    private void rename(CommandSender s, String[] args) {
        if (args.length < 4) {
            rail.plugin().msg().send(s, "rail.rename-usage");
            return;
        }
        long id = parse(args[2], -1);
        String name = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
        if (args[1].equalsIgnoreCase("depot")) {
            Depot d = rail.network().depot(id);
            if (d == null) {
                rail.plugin().msg().send(s, "rail.not-found");
                return;
            }
            d.name = name;
        } else {
            Route r = rail.network().route(id);
            if (r == null) {
                rail.plugin().msg().send(s, "rail.not-found");
                return;
            }
            r.name = name;
        }
        rail.changed();
        rail.plugin().msg().send(s, "rail.renamed", "name", name);
    }

    private void destination(CommandSender s, String[] args) {
        if (args.length < 2) {
            rail.plugin().msg().send(s, "rail.destination-usage");
            return;
        }
        Route r = rail.network().route(parse(args[1], -1));
        if (r == null) {
            rail.plugin().msg().send(s, "rail.not-found");
            return;
        }
        r.destination = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "";
        rail.changed();
        rail.plugin().msg().send(s, "rail.destination-set", "destination", rail.destination(r));
    }

    private void deployOrClear(CommandSender s, boolean deploy, String[] args) {
        String which = args.length > 1 ? args[1] : "all";
        int n = 0;
        for (Depot d : new ArrayList<>(rail.network().depots())) {
            if (!which.equalsIgnoreCase("all") && !String.valueOf(d.id).equals(which) && !d.name.equalsIgnoreCase(which)) {
                continue;
            }
            n += deploy ? rail.simulator().deploy(d, System.currentTimeMillis()) : rail.simulator().clear(d);
        }
        rail.plugin().msg().send(s, deploy ? "rail.deployed" : "rail.cleared", "count", n, "depot", which);
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static double parseD(String s, double def) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("lumina.admin.rail")) {
            return List.of();
        }
        List<String> options = switch (args.length) {
            case 1 -> List.of("tool", "status", "trains", "pids", "rename", "destination", "deploy", "clear", "save", "reload");
            case 2 -> switch (args[0].toLowerCase(Locale.ROOT)) {
                case "pids" -> List.of("add", "remove", "list");
                case "rename" -> List.of("depot", "route");
                case "deploy", "clear" -> {
                    List<String> l = new ArrayList<>(List.of("all"));
                    for (Depot d : rail.network().depots()) {
                        l.add(String.valueOf(d.id));
                    }
                    yield l;
                }
                default -> List.of();
            };
            default -> List.of();
        };
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(last)) {
                out.add(o);
            }
        }
        return out;
    }
}
