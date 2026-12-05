package nl.jamie1408g.lumina.guide;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.api.TripCompletedEvent;
import nl.jamie1408g.lumina.network.Exit;
import nl.jamie1408g.lumina.network.Line;
import nl.jamie1408g.lumina.network.Network;
import nl.jamie1408g.lumina.network.Place;
import nl.jamie1408g.lumina.network.Route;
import nl.jamie1408g.lumina.network.Station;
import nl.jamie1408g.lumina.network.StationLocation;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Guides a player along a planned journey, every step of it, so nobody needs to know the network:
 *
 *  0. From outside an MRT station with entrances (/lumina entrance add, ground level): WALK to an
 *     entrance, the one linked to the place you start from or else the nearest ("Enter Tanjong
 *     Gateway at Entrance B"), until you reach it or tap in.
 *  1. WALK to the platform of the first line ("Go to Tanjong Gateway, Lumina Line platform").
 *  2. RIDE: "Board the Lumina Line towards Bukit Simei"; while riding the bar counts the stops left,
 *     and near the station to get off at it says "Next stop: Civic Skyline - get off here".
 *  3. At a change: if getting off an MRT line where an exit is linked to the next line (/lumina exit
 *     link LM2 B CTL), WALK to that exit first; then WALK to the next line's platform (its own spot
 *     from /lumina setstation CT2, else the station's), then RIDE again.
 *  4. At the end, getting off an MRT line, if the place has an exit at this station (/lumina exit
 *     link, platform level): WALK to that exit ("Take Exit A for Awards Center"); once there, "tap
 *     out"; tapping out (or walking well away) moves on.
 *  5. WALK to the place, or just "You've arrived".
 *
 * While walking the spot is highlighted: a bar with the distance and an arrow that follows where
 * they look, a particle trail, a light column on the spot, and the compass needle (the Journey
 * Planner) points at it; while riding the needle points at the station to get off at. Players who
 * turned it on get the place as a Xaero's Minimap waypoint. It ends at the destination, with
 * /route stop, or after a while.
 */
public final class JourneyGuide implements Listener {

    private enum Kind { WALK, RIDE }

    /**
     * One phase. WALK: to target (what: "entrance", "start", "transfer", "change", "exit" or "place";
     * for an entrance or exit, targetName is its name, and for an exit placeName the place it leads
     * to; for an entrance or transfer, lineCode is the line to board next). RIDE: on line towards towards, getting
     * off at the station (stops: the stations of this ride in order, from the boarding station to the
     * one to get off at).
     */
    private record Phase(Kind kind, String what, StationLocation target, String targetName,
                         String lineCode, String lineName, String towards,
                         String stationKey, String stationName, List<String> stops, int rideStops,
                         String placeName) {
    }

    private static final class Guide {
        final List<Phase> phases;
        final BossBar bar;
        int index;
        long since = System.currentTimeMillis();
        double startDistance = 1;
        boolean warnedGetOff;
        boolean passedExit;

        Guide(List<Phase> phases, BossBar bar) {
            this.phases = phases;
            this.bar = bar;
        }

        Phase phase() {
            return phases.get(index);
        }
    }

    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
    private static final Particle.DustOptions TRAIL = new Particle.DustOptions(Color.fromRGB(0x55, 0xFF, 0x55), 1.2f);
    /** Exits get a yellow trail, like the exit signs. */
    private static final Particle.DustOptions EXIT_TRAIL = new Particle.DustOptions(Color.fromRGB(0xFF, 0xD2, 0x1F), 1.3f);
    /** An exit counts as reached this close (in 3D, so an exit right above the platform doesn't count from below). */
    private static final double EXIT_RADIUS = 4;
    /**
     * Closer than this to the first platform (in 3D), and closer to it than to any entrance: they're
     * inside the station already, so no entrance.
     */
    private static final double INSIDE_RADIUS = 32;

    private final LuminaPlugin plugin;
    private final Map<UUID, Guide> guides = new HashMap<>();
    private BukkitTask task;

    private boolean enabled = true;
    private boolean showBar = true;
    private boolean trail = true;
    private boolean pointCompass = true;
    private double stationRadius = 48;
    private double arriveRadius = 8;
    private double platformRadius = 12;
    private long waitingMillis = 45 * 60_000L;
    private long guidingMillis = 10 * 60_000L;
    private int xaeroColor = 11;

    public JourneyGuide(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        FileConfiguration c = plugin.getConfig();
        enabled = c.getBoolean("guide.enabled", true);
        showBar = c.getBoolean("guide.bossbar", true);
        trail = c.getBoolean("guide.trail", true);
        pointCompass = c.getBoolean("guide.point-compass", true);
        stationRadius = Math.max(4, c.getDouble("guide.station-radius", 48));
        arriveRadius = Math.max(2, c.getDouble("guide.arrive-radius", 8));
        platformRadius = Math.max(2, c.getDouble("guide.platform-radius", 12));
        waitingMillis = Math.max(1, c.getLong("guide.waiting-minutes", 45)) * 60_000L;
        guidingMillis = Math.max(1, c.getLong("guide.guiding-minutes", 10)) * 60_000L;
        xaeroColor = Math.max(0, Math.min(15, c.getInt("guide.xaero-color", 11)));
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long t = nl.jamie1408g.lumina.lag.LuminaTimings.start();
            tick();
            nl.jamie1408g.lumina.lag.LuminaTimings.stop("journey guide", t);
        }, 10L, 10L);
        }
    }

    public boolean enabled() {
        return enabled;
    }

    // ------------------------------------------------------------ starting and stopping

    /**
     * Called after /route (and the Journey Planner menu). Makes the phases: walk to the first
     * platform, ride, walk to the next platform at each change, ride, and walk to the place if it has
     * a spot. alreadyThere: an empty route (the place is at this station). False if there's nothing
     * to guide.
     */
    public boolean plan(Player player, Route route, Place place, boolean alreadyThere) {
        return plan(player, route, null, place, alreadyThere);
    }

    /** As above; fromPlace: the place the trip starts at (its exit is the entrance to use), or null. */
    public boolean plan(Player player, Route route, Place fromPlace, Place place, boolean alreadyThere) {
        if (!enabled) {
            return false;
        }
        List<Phase> phases = new ArrayList<>();
        List<Route.Leg> legs = route.legs();
        for (int i = 0; i < legs.size(); i++) {
            Route.Leg leg = legs.get(i);
            Line line = leg.line();
            String lineName = line.color() + line.name();
            // Walk to this line's platform (at a change: from the platform you got off at).
            StationLocation platform = leg.from().locationOn(line.code());
            if (i == 0) {
                Exit entrance = line.isLrt() ? null : entrance(player, leg.from(), platform, fromPlace);
                if (entrance != null) {
                    phases.add(new Phase(Kind.WALK, "entrance", entrance.location(), entrance.name(),
                            line.code(), lineName, leg.towards(), leg.from().key(), leg.from().name(), List.of(), 0, null));
                }
            } else if (!legs.get(i - 1).line().isLrt()) {
                // Changing lines: through the exit linked to the next line, off an MRT platform.
                Exit via = leg.from().exitForLine(line.code());
                if (via != null && via.location() != null) {
                    phases.add(new Phase(Kind.WALK, "transfer", via.location(), via.name(),
                            line.code(), lineName, leg.towards(), leg.from().key(), leg.from().name(), List.of(), 0, null));
                }
            }
            phases.add(new Phase(Kind.WALK, i == 0 ? "start" : "change", platform, leg.from().name(),
                    line.code(), lineName, leg.towards(), leg.from().key(), leg.from().name(), List.of(), 0, null));
            phases.add(new Phase(Kind.RIDE, "ride", null, leg.to().name(), line.code(), lineName, leg.towards(),
                    leg.to().key(), leg.to().name(), stopsOf(line, leg.from(), leg.to(), leg.stops()), leg.stops(), null));
        }
        if (place != null) {
            // The exit for the place, after getting off. When the place is at the station they're at
            // already, only if they're still inside the gates there.
            Station end = route.to();
            boolean mrt = end != null && (legs.isEmpty() ? end.hasMrt(plugin.network().network())
                    : !legs.get(legs.size() - 1).line().isLrt());
            Exit exit = mrt ? end.exitFor(place) : null;
            boolean inside = !alreadyThere || end.key().equals(plugin.data(player).tappedIn());
            if (exit != null && exit.location() != null && inside) {
                phases.add(new Phase(Kind.WALK, "exit", exit.location(), exit.name(), null, null, null,
                        end.key(), end.name(), List.of(), 0, place.name()));
            }
        }
        if (place != null && place.location() != null) {
            phases.add(new Phase(Kind.WALK, "place", place.location(), place.name(), null, null, null,
                    route.to().key(), route.to().name(), List.of(), 0, place.name()));
        }
        if (phases.isEmpty()) {
            return false;
        }
        stop(player.getUniqueId());
        BossBar bar = showBar ? Bukkit.createBossBar("", BarColor.BLUE, BarStyle.SOLID) : null;
        if (bar != null) {
            bar.addPlayer(player);
        }
        Guide guide = new Guide(phases, bar);
        guides.put(player.getUniqueId(), guide);
        enter(player, guide);
        return true;
    }

    /**
     * The entrance to send someone to before the first platform, or null: none when they're inside the
     * gates already (tapped in), when the station has no exits, or when they're in the station already
     * (close to the platform and closer to it than to any entrance). Starting from a place: the exit
     * linked to it; else the nearest exit.
     */
    private Exit entrance(Player player, Station station, StationLocation platform, Place fromPlace) {
        if (plugin.data(player).tappedIn() != null) {
            return null;
        }
        Location l = player.getLocation();
        Exit best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Exit exit : station.entrances()) {
            double d = distance3d(l, exit.location());
            if (d >= 0 && d < bestDistance) {
                best = exit;
                bestDistance = d;
            }
        }
        if (best == null) {
            return null;
        }
        double toPlatform = distance3d(l, platform);
        if (toPlatform >= 0 && toPlatform < INSIDE_RADIUS && toPlatform < bestDistance) {
            return null;
        }
        Exit linked = station.entranceFor(fromPlace);
        return linked != null && linked.location() != null ? linked : best;
    }

    /** Distance in 3D, or -1 in another world or without a spot. */
    private static double distance3d(Location l, StationLocation target) {
        if (target == null || l.getWorld() == null || !l.getWorld().getName().equals(target.world())) {
            return -1;
        }
        double dx = l.getX() - target.x();
        double dy = l.getY() - target.y();
        double dz = l.getZ() - target.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * The platform a WALK phase is about (its target, or for an entrance or transfer exit the
     * platform of the line to board next), or null.
     */
    private StationLocation platformOf(Phase phase) {
        if (!"entrance".equals(phase.what()) && !"transfer".equals(phase.what())) {
            return phase.target();
        }
        Station station = plugin.network().network().byKey(phase.stationKey());
        return station == null ? null : station.locationOn(phase.lineCode());
    }

    /** Exits and entrances: yellow, and reached in 3D. */
    private static boolean door(Phase phase) {
        return "exit".equals(phase.what()) || "entrance".equals(phase.what()) || "transfer".equals(phase.what());
    }

    /** The stations of one ride in order (boarding station first), or empty if that can't be worked out. */
    private static List<String> stopsOf(Line line, Station from, Station to, int stops) {
        List<Station> all = line.stations();
        int a = all.indexOf(from), b = all.indexOf(to);
        if (a < 0 || b < 0) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        int n = all.size();
        boolean forward = line.isLoop() ? Math.floorMod(b - a, n) == stops : b > a;
        for (int i = 0, at = a; i <= stops && i <= n; i++, at = Math.floorMod(at + (forward ? 1 : -1), n)) {
            if (!line.isLoop() && (at < 0 || at >= n)) {
                break;
            }
            keys.add(all.get(at).key());
            if (at == b) {
                break;
            }
        }
        return keys;
    }

    /** /route stop. False if nothing was running. */
    public boolean stop(UUID id) {
        Guide guide = guides.remove(id);
        if (guide == null) {
            return false;
        }
        if (guide.bar != null) {
            guide.bar.removeAll();
        }
        Player player = Bukkit.getPlayer(id);
        if (player != null && pointCompass) {
            player.setCompassTarget(player.getWorld().getSpawnLocation()); // the needle goes back to normal
        }
        return true;
    }

    public void stopAll() {
        for (UUID id : new ArrayList<>(guides.keySet())) {
            stop(id);
        }
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    // ------------------------------------------------------------ the phases

    /** Starts the current phase: bar, message, compass. */
    private void enter(Player player, Guide guide) {
        Phase phase = guide.phase();
        guide.since = System.currentTimeMillis();
        guide.warnedGetOff = false;
        guide.passedExit = false;
        if (phase.kind() == Kind.RIDE) {
            point(player, stationSpot(phase));
            int count = Math.max(1, phase.rideStops());
            plugin.msg().send(player, count == 1 ? "guide.board-one" : "guide.board", "line", phase.lineName(),
                    "towards", phase.towards(), "station", phase.stationName(), "stops", count);
            rideBar(player, guide);
            return;
        }
        // WALK
        if (phase.target() == null) {
            // No spot for this platform: say where to go and carry on.
            plugin.msg().send(player, "guide.go-to-station", "station", phase.targetName(), "line", phase.lineName());
            next(player, guide);
            return;
        }
        double distance = distance(player.getLocation(), phase.target());
        if (reached(player.getLocation(), phase, distance)) {
            arrive(player, guide, true); // already there
            return;
        }
        guide.startDistance = Math.max(1, distance);
        point(player, phase.target());
        if (guide.bar != null) {
            guide.bar.setColor(door(phase) ? BarColor.YELLOW : BarColor.GREEN);
            guide.bar.setProgress(0);
        }
        String direction = distance < 0 ? "?" : compass(player.getLocation(), phase.target());
        switch (phase.what()) {
            case "entrance" -> {
                plugin.msg().send(player, "guide.start-entrance", "station", phase.stationName(), "exit", phase.targetName(),
                        "line", phase.lineName(), "distance", Math.round(Math.max(0, distance)), "direction", direction);
                player.sendTitle(plugin.msg().get("guide.entrance-title", "station", phase.stationName()),
                        plugin.msg().get("guide.entrance-subtitle", "exit", phase.targetName()), 5, 50, 10);
            }
            case "transfer" -> {
                plugin.msg().send(player, "guide.start-transfer", "exit", phase.targetName(), "line", phase.lineName(),
                        "towards", phase.towards(), "distance", Math.round(Math.max(0, distance)), "direction", direction);
                player.sendTitle(plugin.msg().get("guide.transfer-title", "exit", phase.targetName()),
                        plugin.msg().get("guide.transfer-subtitle", "line", phase.lineName()), 5, 50, 10);
            }
            case "start" -> plugin.msg().send(player, "guide.start-walk", "station", phase.targetName(), "line", phase.lineName(),
                    "distance", Math.round(Math.max(0, distance)), "direction", direction);
            case "change" -> plugin.msg().send(player, "guide.start-change", "line", phase.lineName(), "towards", phase.towards(),
                    "distance", Math.round(Math.max(0, distance)), "direction", direction);
            case "exit" -> {
                plugin.msg().send(player, "guide.start-exit", "exit", phase.targetName(), "place", phase.placeName(),
                        "distance", Math.round(Math.max(0, distance)), "direction", direction);
                player.sendTitle(plugin.msg().get("guide.exit-title", "exit", phase.targetName()),
                        plugin.msg().get("guide.exit-subtitle", "place", phase.placeName()), 5, 50, 10);
            }
            default -> {
                if (guide.index > 0 && "exit".equals(guide.phases.get(guide.index - 1).what())) {
                    // Just tapped out: now the place itself.
                    player.sendTitle(plugin.msg().get("guide.place-title", "place", phase.targetName()),
                            plugin.msg().get("guide.place-subtitle", "distance", Math.round(Math.max(0, distance)),
                                    "direction", direction), 5, 50, 10);
                }
                plugin.msg().send(player, "guide.start", "place", phase.targetName(),
                        "distance", Math.round(Math.max(0, distance)), "direction", direction);
                if (plugin.data(player).xaeroWaypoints()) {
                    sendXaeroWaypoint(player, phase.targetName(), phase.target());
                }
            }
        }
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.4f);
    }

    /** How close counts as there: the platform, or the place. */
    private double radius(Phase phase) {
        return "place".equals(phase.what()) ? arriveRadius : platformRadius;
    }

    /**
     * Whether the spot of a WALK phase is reached (distance: horizontal, already worked out). Exits
     * count in 3D and close by: the exit is often right above the platform.
     */
    private boolean reached(Location l, Phase phase, double distance) {
        if (distance < 0) {
            return false;
        }
        if (door(phase)) {
            double dy = l.getY() - phase.target().y();
            return Math.sqrt(distance * distance + dy * dy) <= EXIT_RADIUS;
        }
        return distance <= radius(phase);
    }

    /** Reached the spot of a WALK phase (title: say which train to take; not when already on it). */
    private void arrive(Player player, Guide guide, boolean title) {
        Phase phase = guide.phase();
        if ("exit".equals(phase.what())) {
            // At the exit (platform level): now through the gates; tapping out moves on to the place.
            if (!guide.passedExit) {
                guide.passedExit = true;
                plugin.msg().actionBar(player, "guide.exit-reached-bar", "place", phase.placeName());
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.6f);
            }
            return;
        }
        if ("entrance".equals(phase.what()) || "transfer".equals(phase.what())) {
            next(player, guide); // in, or through: on to the platform
            return;
        }
        if ("place".equals(phase.what())) {
            stop(player.getUniqueId());
            player.sendTitle(plugin.msg().get("guide.arrived-title", "place", phase.targetName()),
                    plugin.msg().get("guide.arrived-subtitle", "place", phase.targetName()), 10, 50, 15);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 2f);
            return;
        }
        // On the platform: which train to take.
        if (title) {
            player.sendTitle(plugin.msg().get("guide.platform-title", "line", phase.lineName()),
                    plugin.msg().get("guide.platform-subtitle", "towards", phase.towards()), 5, 50, 10);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.8f);
        }
        next(player, guide);
    }

    /** Got off at the station of a RIDE phase. */
    private void gotOff(Player player, Guide guide) {
        Phase phase = guide.phase();
        boolean last = guide.index == guide.phases.size() - 1;
        if (last) {
            // The destination is this station.
            stop(player.getUniqueId());
            player.sendTitle(plugin.msg().get("guide.arrived-title", "place", phase.stationName()),
                    plugin.msg().get("guide.arrived-station-subtitle"), 10, 50, 15);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 2f);
            return;
        }
        next(player, guide);
    }

    /** Tapped out (or reached the exit): on to the place, or arrived when the place has no spot. */
    private void outThroughExit(Player player, Guide guide) {
        Phase phase = guide.phase();
        if (guide.index == guide.phases.size() - 1) {
            stop(player.getUniqueId());
            player.sendTitle(plugin.msg().get("guide.arrived-title", "place", phase.placeName()),
                    plugin.msg().get("guide.arrived-exit-subtitle", "exit", phase.targetName()), 10, 50, 15);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 2f);
            return;
        }
        next(player, guide);
    }

    /** On to the next phase, or done. */
    private void next(Player player, Guide guide) {
        guide.index++;
        if (guide.index >= guide.phases.size()) {
            stop(player.getUniqueId());
            return;
        }
        enter(player, guide);
    }

    /** Where the train of a RIDE phase stops at the station to get off at. */
    private StationLocation stationSpot(Phase phase) {
        Station station = plugin.network().network().byKey(phase.stationKey());
        return station == null ? null : station.locationOn(phase.lineCode());
    }

    /** Points the compass needle (the Journey Planner) at a spot. */
    private void point(Player player, StationLocation at) {
        if (!pointCompass || at == null) {
            return;
        }
        World world = Bukkit.getWorld(at.world());
        if (world != null) {
            player.setCompassTarget(new Location(world, at.x(), at.y(), at.z()));
        }
    }

    // ------------------------------------------------------------ getting off

    /** Someone tapped in at a faregate: on the way to an entrance of this station, they're in now. */
    public void tappedIn(Player player, Station station) {
        Guide guide = guides.get(player.getUniqueId());
        if (guide != null && station != null && guide.phase().kind() == Kind.WALK
                && "entrance".equals(guide.phase().what()) && station.key().equals(guide.phase().stationKey())) {
            next(player, guide);
        }
    }

    /**
     * Someone went out through a faregate (any tap-out, also without a tap-in). Getting off at the
     * station of the ride counts, and on the way to an exit of this station it means they're out:
     * on to the place.
     */
    public void tappedOut(Player player, Station station) {
        Guide guide = guides.get(player.getUniqueId());
        if (guide == null || station == null) {
            return;
        }
        if (guide.phase().kind() == Kind.RIDE && station.key().equals(guide.phase().stationKey())) {
            gotOff(player, guide);
            guide = guides.get(player.getUniqueId());
            if (guide == null) {
                return;
            }
        }
        Phase phase = guide.phase();
        if (phase.kind() == Kind.WALK && "exit".equals(phase.what()) && station.key().equals(phase.stationKey())) {
            outThroughExit(player, guide);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTapOut(TripCompletedEvent event) {
        Guide guide = guides.get(event.getPlayer().getUniqueId());
        if (guide != null && guide.phase().kind() == Kind.RIDE && event.getTo() != null
                && event.getTo().key().equals(guide.phase().stationKey())) {
            gotOff(event.getPlayer(), guide);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGetOff(VehicleExitEvent event) {
        if (!(event.getExited() instanceof Player player)) {
            return;
        }
        Guide guide = guides.get(player.getUniqueId());
        if (guide == null || guide.phase().kind() != Kind.RIDE) {
            return;
        }
        StationLocation stop = stationSpot(guide.phase());
        if (stop == null) {
            return; // no location for the station: tapping out there still counts
        }
        Location at = event.getVehicle().getLocation();
        double away = at.getWorld() == null ? -1 : stop.horizontalDistance(at.getWorld().getName(), at.getX(), at.getZ());
        if (away >= 0 && away <= stationRadius) {
            gotOff(player, guide);
        }
    }

    /**
     * Called by Lumina Railway when someone steps off a train (its seats aren't vehicles, so there is
     * no VehicleExitEvent): counts as getting off when it's at the station of this ride.
     */
    public void gotOffTrain(Player player, Location at) {
        Guide guide = guides.get(player.getUniqueId());
        if (guide == null || guide.phase().kind() != Kind.RIDE) {
            return;
        }
        StationLocation stop = stationSpot(guide.phase());
        if (stop == null || at.getWorld() == null) {
            return;
        }
        double away = stop.horizontalDistance(at.getWorld().getName(), at.getX(), at.getZ());
        if (away >= 0 && away <= stationRadius) {
            gotOff(player, guide);
        }
    }

    /** Whether a player is being guided on a journey right now. */
    public boolean isGuiding(Player player) {
        return guides.containsKey(player.getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ every half second

    private void tick() {
        long now = System.currentTimeMillis();
        // A copy, as arriving removes the guide while we go through them.
        for (Map.Entry<UUID, Guide> entry : new ArrayList<>(guides.entrySet())) {
            Guide guide = entry.getValue();
            Player player = Bukkit.getPlayer(entry.getKey());
            // Riding and getting to the first station can take a while; a change or the last walk can't.
            Phase phase = guide.phase();
            long limit = phase.kind() == Kind.RIDE || "start".equals(phase.what()) ? waitingMillis : guidingMillis;
            if (player == null || now - guide.since > limit) {
                stop(entry.getKey());
                if (player != null) {
                    plugin.msg().send(player, "guide.timeout");
                }
                continue;
            }
            if (guide.phase().kind() == Kind.WALK) {
                walkStep(player, guide);
            } else {
                rideBar(player, guide);
            }
        }
    }

    /** While riding: which line, where to get off, how many stops are left, and "get off here". */
    private void rideBar(Player player, Guide guide) {
        Phase phase = guide.phase();
        StationLocation getOff = stationSpot(phase);
        Location l = player.getLocation();
        double toGetOff = getOff == null ? -1 : distance(l, getOff);
        int left = stopsLeft(player, phase);
        // Pulling into the station to get off at (not while still waiting at the one before it).
        boolean arriving = player.isInsideVehicle() && toGetOff >= 0 && toGetOff <= stationRadius + 32;
        boolean nextIsIt = left == 1 || arriving;
        if (guide.bar != null) {
            guide.bar.setColor(arriving ? BarColor.RED : nextIsIt ? BarColor.YELLOW : BarColor.BLUE);
            int total = Math.max(1, phase.rideStops());
            guide.bar.setProgress(arriving ? 1 : left < 0 ? 0 : Math.max(0, Math.min(1, 1 - (double) left / total)));
            String title;
            if (arriving) {
                title = plugin.msg().get("guide.bar-get-off", "station", phase.stationName());
            } else if (nextIsIt) {
                title = plugin.msg().get("guide.bar-next-stop", "station", phase.stationName(), "line", phase.lineName());
            } else {
                title = plugin.msg().get("guide.bar-ride", "line", phase.lineName(), "towards", phase.towards(),
                        "station", phase.stationName(), "left", left < 0
                                ? plugin.msg().get("guide.stops-unknown")
                                : plugin.msg().get("guide.stops-left", "count", left));
            }
            guide.bar.setTitle(title);
        }
        if (arriving && !guide.warnedGetOff) {
            guide.warnedGetOff = true;
            Phase after = guide.index + 1 < guide.phases.size() ? guide.phases.get(guide.index + 1) : null;
            player.sendTitle(plugin.msg().get("guide.get-off-title"), after != null
                    && ("exit".equals(after.what()) || "transfer".equals(after.what()))
                    ? plugin.msg().get("guide.get-off-subtitle-exit", "station", phase.stationName(), "exit", after.targetName())
                    : plugin.msg().get("guide.get-off-subtitle", "station", phase.stationName()), 5, 60, 10);
            player.playSound(l, Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.2f);
        }
        // Got off near the station without the event noticing (or no train involved): carry on.
        if (!player.isInsideVehicle() && toGetOff >= 0 && toGetOff <= Math.min(stationRadius, 24)
                && System.currentTimeMillis() - guide.since > 5000) {
            gotOff(player, guide);
        }
    }

    /** Stops left on this ride, from the station the player is nearest to (within 100 blocks), or -1. */
    private int stopsLeft(Player player, Phase phase) {
        List<String> stops = phase.stops();
        if (stops.size() < 2) {
            return -1;
        }
        Network network = plugin.network().network();
        Location l = player.getLocation();
        int nearest = -1;
        double best = 100;
        for (int i = 0; i < stops.size(); i++) {
            Station s = network.byKey(stops.get(i));
            StationLocation at = s == null ? null : s.locationOn(phase.lineCode());
            double d = at == null ? -1 : distance(l, at);
            if (d >= 0 && d < best) {
                best = d;
                nearest = i;
            }
        }
        if (nearest < 0) {
            return -1;
        }
        // Near a station we've just left counts as heading to the next one.
        return Math.max(1, stops.size() - 1 - nearest);
    }

    private void walkStep(Player player, Guide guide) {
        Phase phase = guide.phase();
        StationLocation target = phase.target();
        Location l = player.getLocation();
        double distance = distance(l, target);
        if (distance < 0) {
            if (guide.bar != null) {
                guide.bar.setTitle(plugin.msg().get("guide.bar-other-world", "place", phase.targetName()));
            }
            return;
        }
        if (guide.passedExit) {
            // Past the exit: waiting for the tap-out. Walked well away without one (no gates?): out.
            if (guide.bar != null) {
                guide.bar.setColor(BarColor.YELLOW);
                guide.bar.setProgress(1);
                guide.bar.setTitle(plugin.msg().get("guide.bar-tap-out", "place", phase.placeName()));
            }
            if (distance > stationRadius) {
                outThroughExit(player, guide);
            }
            return;
        }
        if (reached(l, phase, distance)) {
            arrive(player, guide, true);
            return;
        }
        if (("entrance".equals(phase.what()) || "start".equals(phase.what()) || "transfer".equals(phase.what())
                || "change".equals(phase.what())) && player.isInsideVehicle()) {
            StationLocation platform = platformOf(phase);
            double toPlatform = platform == null ? -1 : distance(l, platform);
            if (toPlatform >= 0 && toPlatform <= stationRadius) {
                arrive(player, guide, false); // already on the train at this station
                return;
            }
        }
        if (guide.bar != null) {
            String key = switch (phase.what()) {
                case "start" -> "guide.bar-to-station";
                case "change" -> "guide.bar-to-platform";
                case "exit" -> "guide.bar-exit";
                case "entrance" -> "guide.bar-entrance";
                case "transfer" -> "guide.bar-transfer";
                default -> "guide.bar";
            };
            guide.bar.setColor(door(phase) ? BarColor.YELLOW : BarColor.GREEN);
            guide.bar.setTitle(plugin.msg().get(key, "place", "exit".equals(phase.what()) ? phase.placeName() : phase.targetName(),
                    "station", "entrance".equals(phase.what()) ? phase.stationName() : phase.targetName(), "exit", phase.targetName(),
                    "line", phase.lineName(), "towards", phase.towards(),
                    "distance", Math.round(distance), "arrow", arrow(l, target)));
            guide.bar.setProgress(Math.max(0, Math.min(1, 1 - distance / guide.startDistance)));
        }
        double dx = target.x() - l.getX();
        double dz = target.z() - l.getZ();
        double length = Math.hypot(dx, dz);
        Particle.DustOptions colour = door(phase) ? EXIT_TRAIL : TRAIL;
        if (trail && length > 0) {
            // Dots on the ground, from just ahead of the player towards the spot.
            double ux = dx / length;
            double uz = dz / length;
            double y = l.getY() + 0.25;
            for (double s = 1.5; s <= Math.min(12, length); s += 1) {
                player.spawnParticle(Particle.DUST, l.getX() + ux * s, y, l.getZ() + uz * s, 1, 0, 0, 0, 0, colour);
            }
        }
        if (door(phase) && distance <= 48) {
            // The exit itself: a yellow ring around the spot, so it stands out from the place's column.
            for (int i = 0; i < 16; i++) {
                double angle = Math.PI * 2 * i / 16;
                player.spawnParticle(Particle.DUST, target.x() + Math.cos(angle) * 1.5, target.y() + 0.3,
                        target.z() + Math.sin(angle) * 1.5, 1, 0, 0, 0, 0, EXIT_TRAIL);
            }
        }
        if (distance <= 48) {
            // A column of light on the spot.
            for (double h = 0; h < 12; h += 0.5) {
                player.spawnParticle(Particle.END_ROD, target.x(), target.y() + h, target.z(), 1, 0, 0, 0, 0);
            }
        }
    }

    // ------------------------------------------------------------ Xaero's Minimap

    /**
     * Xaero's Minimap turns chat lines in its share format into a waypoint the player can add with
     * one click: xaero-waypoint:name:initials:x:y:z:colour:false:0:Internal-dimension. Only sent to
     * players who turned it on (/route xaero), as other players would just see the raw line.
     */
    private void sendXaeroWaypoint(Player player, String placeName, StationLocation target) {
        String name = placeName.replace(':', ' ').trim();
        String line = "xaero-waypoint:" + name + ":" + initials(name) + ":"
                + (int) Math.floor(target.x()) + ":" + (int) Math.floor(target.y()) + ":"
                + (int) Math.floor(target.z()) + ":" + xaeroColor + ":false:0:Internal-" + dimension(target.world());
        plugin.msg().send(player, "guide.xaero-intro", "place", placeName);
        player.sendMessage("<Lumina> " + line);
    }

    static String initials(String name) {
        StringBuilder out = new StringBuilder();
        for (String word : name.split("\\s+")) {
            if (!word.isEmpty() && Character.isLetterOrDigit(word.charAt(0)) && out.length() < 2) {
                out.append(Character.toUpperCase(word.charAt(0)));
            }
        }
        return out.length() == 0 ? "L" : out.toString();
    }

    private static String dimension(String worldName) {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return "overworld";
        }
        return switch (world.getEnvironment()) {
            case NETHER -> "the_nether";
            case THE_END -> "the_end";
            default -> "overworld";
        };
    }

    // ------------------------------------------------------------ maths

    /** Horizontal distance from l to the target, or -1 in another world. */
    private static double distance(Location l, StationLocation target) {
        return l.getWorld() == null ? -1 : target.horizontalDistance(l.getWorld().getName(), l.getX(), l.getZ());
    }

    /** Arrow pointing at the target, as seen from where the player is looking. */
    static String arrow(Location l, StationLocation target) {
        return arrow(l.getYaw(), target.x() - l.getX(), target.z() - l.getZ());
    }

    /** Minecraft yaw: 0 = south (+z), 90 = west (-x); turning right makes it bigger. */
    static String arrow(float yaw, double dx, double dz) {
        double towards = Math.toDegrees(Math.atan2(-dx, dz));
        double relative = ((towards - yaw) % 360 + 540) % 360 - 180; // -180 .. 180, 0 = straight ahead
        int index = (int) Math.round(relative / 45);
        return ARROWS[((index % 8) + 8) % 8];
    }

    private static String compass(Location l, StationLocation target) {
        double angle = Math.toDegrees(Math.atan2(target.x() - l.getX(), -(target.z() - l.getZ())));
        if (angle < 0) {
            angle += 360;
        }
        String[] names = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        return names[(int) Math.round(angle / 45) % 8].toLowerCase(Locale.ROOT);
    }
}
