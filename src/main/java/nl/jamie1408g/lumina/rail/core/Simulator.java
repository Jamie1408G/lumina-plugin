package nl.jamie1408g.lumina.rail.core;

import nl.jamie1408g.lumina.rail.core.Itinerary.Piece;
import nl.jamie1408g.lumina.rail.core.Itinerary.Run;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Depot;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Siding;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Runs the trains, like the MTR mod's Transport Simulation Core: every train moves by real time (so a
 * server at 10 TPS doesn't make them slow), depots send trains out every headway, and trains keep a
 * safe distance with moving-block signalling (CBTC): a train never drives further than the back of
 * the train ahead minus a margin, and junctions are reserved so two trains can't meet there.
 *
 * Plain Java: the plugin calls {@link #tick(double)} every server tick and draws what it sees.
 */
public final class Simulator {

    /** Things the plugin reacts to (announcements, PSDs, riders). All default to doing nothing. */
    public interface Listener {
        default void departed(Train train, Stop from) {
        }

        /** Close to the next stop (once per stop). */
        default void approaching(Train train, Stop stop) {
        }

        default void arrived(Train train, Stop stop) {
        }

        default void doorsOpening(Train train, Stop stop) {
        }

        default void doorsClosing(Train train, Stop stop) {
        }

        default void removed(Train train) {
        }
    }

    /** A train that will be at a platform (train is null for a new train that hasn't been made yet). */
    public record Arrival(Train train, Platform platform, Route route, double seconds, boolean terminates,
                          boolean here) {
    }

    private static final double SETTLE_SECONDS = Train.SETTLE_SECONDS;
    private static final double MIN_DWELL = 8;
    /** Distance kept to the train ahead, in blocks. */
    private static final double SAFETY_MARGIN = 4;
    private static final double APPROACH_SECONDS = 12;

    private final RailNetwork net;
    private final PathFinder finder;
    private final Function<String, TrainSpec> specs;
    private final Map<Long, Train> trains = new LinkedHashMap<>();
    private final Map<Long, Long> nextDeparture = new HashMap<>();
    private final Map<Long, Long> reservedBy = new HashMap<>();
    private final Map<Itinerary, double[][]> legTimes = new IdentityHashMap<>();
    private final Map<Long, String> depotProblems = new HashMap<>();
    private final Map<String, Itinerary> planCache = new HashMap<>();
    /** When the next new train of a depot's route starts (depots with new trains), by "depot:route". */
    private final Map<String, Long> spawnDue = new HashMap<>();
    /** Trains that ran fully onto a destroy track this step: removed after it. */
    private final List<Train> finished = new ArrayList<>();
    private long planVersion = -1;
    private long nextTrainId = 1;
    private Listener listener = new Listener() {
    };
    private long now;

    public Simulator(RailNetwork net, Function<String, TrainSpec> specs) {
        this.net = net;
        this.finder = new PathFinder(net);
        this.specs = specs;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public RailNetwork network() {
        return net;
    }

    public Collection<Train> trains() {
        return Collections.unmodifiableCollection(trains.values());
    }

    public Train train(long id) {
        return trains.get(id);
    }

    /** Why the depot can't send trains (null when it's fine). */
    public String problem(Depot depot) {
        return depotProblems.get(depot.id);
    }

    public TrainSpec spec(Depot depot) {
        TrainSpec spec = specs.apply(depot.trainType);
        return spec == null ? specs.apply("") : spec;
    }

    // ------------------------------------------------------------ depots

    /** Puts a train in every empty siding of a depot. Returns how many were added. */
    public int deploy(Depot depot, long nowMillis) {
        if (depot.spawn) {
            return 0; // new trains are made when they leave
        }
        int added = 0;
        TrainSpec spec = spec(depot);
        for (Siding siding : net.sidingsOf(depot.id)) {
            Rail rail = net.rail(siding.railId);
            if (rail == null || trainIn(siding.railId) != null) {
                continue;
            }
            Train t = new Train(nextTrainId++, spec, siding.railId, depot.id);
            park(t, rail, true);
            trains.put(t.id, t);
            added++;
        }
        nextDeparture.putIfAbsent(depot.id, nowMillis + 2000);
        return added;
    }

    /** Takes every train of a depot off the rails (riders are let off by the plugin). */
    public int clear(Depot depot) {
        int removed = 0;
        for (Train t : new ArrayList<>(trains.values())) {
            if (t.depotId == depot.id) {
                remove(t);
                removed++;
            }
        }
        nextDeparture.remove(depot.id);
        spawnDue.keySet().removeIf(k -> k.startsWith(depot.id + ":"));
        return removed;
    }

    public void remove(Train t) {
        if (trains.remove(t.id) != null) {
            reservedBy.values().removeIf(id -> id == t.id);
            listener.removed(t);
        }
    }

    public Train trainIn(long sidingRailId) {
        for (Train t : trains.values()) {
            if (t.sidingId == sidingRailId) {
                return t;
            }
        }
        return null;
    }

    public void setHeld(Train t, boolean held) {
        t.held = held;
    }

    /** Sends the next train of a depot right away. */
    public boolean dispatchNow(Depot depot, long nowMillis) {
        if (depot.spawn) {
            boolean any = false;
            for (long routeId : depot.routes) {
                Route route = net.route(routeId);
                if (route != null && spawn(depot, route) != null) {
                    spawnDue.put(depot.id + ":" + routeId, nowMillis + Math.max(10, depot.headwaySeconds) * 1000L);
                    any = true;
                }
            }
            return any;
        }
        nextDeparture.put(depot.id, nowMillis);
        return trySend(depot, nowMillis);
    }

    public long nextDeparture(Depot depot) {
        return nextDeparture.getOrDefault(depot.id, 0L);
    }

    private void park(Train t, Rail siding, boolean forward) {
        t.state = Train.State.PARKED;
        t.parkedForward = forward;
        t.v = 0;
            t.a = 0;
        t.doors = 0;
        t.run = 0;
        t.nextStop = 0;
        Itinerary parked = new Itinerary();
        Run r = new Run();
        double len = t.spec.totalLength();
        double head = PathFinder.stopPoint(siding, forward, len);
        double back = forward ? Math.max(0, head - len - 4) : Math.min(siding.length(), head + len + 4);
        Piece p = new Piece(siding, forward, back, head);
        r.add(p);
        r.startAt = r.length();
        parked.runs.add(r);
        t.itinerary = parked;
        t.s = r.startAt;
    }

    private Itinerary plan(Train t) {
        Depot depot = net.depot(t.depotId);
        Rail siding = net.rail(t.sidingId);
        if (depot == null || siding == null) {
            Itinerary it = new Itinerary();
            it.problem = "the depot or siding was removed";
            return it;
        }
        refreshCaches();
        String key = depot.id + ":" + t.sidingId + ":" + t.parkedForward + ":" + t.spec.id;
        Itinerary it = planCache.get(key);
        if (it == null) {
            it = finder.plan(depot, siding, PathFinder.parkedIn(siding, t.parkedForward, t.spec.totalLength()), t.spec);
            planCache.put(key, it);
        }
        return it;
    }

    /** Plans a depot's trip again (after changes) and reports a problem, or null when it works. */
    public String check(Depot depot) {
        planCache.clear();
        legTimes.clear();
        List<Siding> sidings = net.sidingsOf(depot.id);
        if (sidings.isEmpty()) {
            return "the depot has no sidings";
        }
        if (depot.spawn) {
            String problem = depot.routes.isEmpty() ? "the depot has no routes" : null;
            for (long routeId : depot.routes) {
                Route route = net.route(routeId);
                if (route == null) {
                    continue;
                }
                Start start = bestStart(depot, route, spec(depot), false);
                if (start.plan == null) {
                    problem = "route " + (route.name.isEmpty() ? "#" + route.id : route.name) + ": " + start.problem;
                    break;
                }
            }
            if (problem == null) {
                depotProblems.remove(depot.id);
            } else {
                depotProblems.put(depot.id, problem);
            }
            return problem;
        }
        Rail rail = net.rail(sidings.get(0).railId);
        TrainSpec spec = spec(depot);
        Itinerary it = finder.plan(depot, rail, PathFinder.parkedIn(rail, true, spec.totalLength()), spec);
        String problem = it.ok() ? null : (it.problem == null ? "no route" : it.problem);
        if (problem == null) {
            depotProblems.remove(depot.id);
        } else {
            depotProblems.put(depot.id, problem);
        }
        return problem;
    }

    private boolean trySend(Depot depot, long nowMillis) {
        for (Train t : trains.values()) {
            if (t.depotId != depot.id || t.state != Train.State.PARKED || t.held) {
                continue;
            }
            Itinerary it = plan(t);
            if (!it.ok()) {
                depotProblems.put(depot.id, it.problem == null ? "no route" : it.problem);
                continue;
            }
            depotProblems.remove(depot.id);
            t.itinerary = it;
            t.run = 0;
            t.nextStop = 0;
            t.s = it.runs.get(0).startAt;
            t.v = 0;
            t.a = 0;
            t.braking = false;
            t.announcedArrival = false;
            t.state = Train.State.RUNNING;
            nextDeparture.put(depot.id, nowMillis + Math.max(10, depot.headwaySeconds) * 1000L);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------ new trains (depots with spawn)

    /** Where a new train of a route starts: a siding and the way it faces, with its trip (or why not). */
    private record Start(Rail siding, boolean forward, Itinerary plan, String problem) {
    }

    /** The rails trains are on now. */
    private java.util.Set<Long> occupiedRails() {
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (Train t : trains.values()) {
            Run r = t.currentRun();
            if (r == null) {
                continue;
            }
            for (Piece p : r.slice(t.s - t.spec.totalLength(), t.s)) {
                out.add(p.rail.id);
            }
        }
        return out;
    }

    /**
     * The best siding of a depot to start a new train of a route from: the shortest way to the
     * route's first stop without turning round. With {@code onlyFree}, sidings with a train on them
     * are skipped (the last train hasn't left yet).
     */
    private Start bestStart(Depot depot, Route route, TrainSpec spec, boolean onlyFree) {
        refreshCaches();
        java.util.Set<Long> busy = onlyFree ? occupiedRails() : java.util.Set.of();
        Start best = null;
        String problem = net.sidingsOf(depot.id).isEmpty() ? "the depot has no sidings" : "no way from a siding";
        double bestCost = Double.MAX_VALUE;
        for (Siding sd : net.sidingsOf(depot.id)) {
            Rail rail = net.rail(sd.railId);
            if (rail == null) {
                continue;
            }
            for (boolean fwd : new boolean[]{true, false}) {
                String key = "spawn:" + route.id + ":" + rail.id + ":" + fwd + ":" + spec.id;
                Itinerary it = planCache.computeIfAbsent(key,
                        k -> finder.planOneWay(route, PathFinder.parkedIn(rail, fwd, spec.totalLength()), spec));
                if (!it.ok() || it.runs.get(0).stops.isEmpty()) {
                    if (it.problem != null) {
                        problem = it.problem;
                    }
                    continue; // can't get there, or has to turn round in the siding first
                }
                if (busy.contains(rail.id)) {
                    problem = null;
                    continue;
                }
                Run first = it.runs.get(0);
                double cost = first.stops.get(0).at - first.startAt;
                if (cost < bestCost) {
                    bestCost = cost;
                    best = new Start(rail, fwd, it, null);
                }
            }
        }
        return best != null ? best : new Start(null, true, null, problem);
    }

    /** Makes a new train of a route in a free siding and sends it off; null when it can't now. */
    private Train spawn(Depot depot, Route route) {
        TrainSpec spec = spec(depot);
        Start start = bestStart(depot, route, spec, true);
        if (start.plan == null) {
            if (start.problem != null) {
                depotProblems.put(depot.id, start.problem);
            }
            return null;
        }
        depotProblems.remove(depot.id);
        Train t = new Train(nextTrainId++, spec, start.siding.id, depot.id);
        t.spawned = true;
        t.parkedForward = start.forward;
        t.itinerary = start.plan;
        t.run = 0;
        t.nextStop = 0;
        t.s = start.plan.runs.get(0).startAt;
        t.v = 0;
            t.a = 0;
        t.announcedArrival = false;
        t.state = Train.State.RUNNING;
        trains.put(t.id, t);
        return t;
    }

    /** Starts the new trains that are due, keeping to the timetable (one every headway per route). */
    private void spawnDue(Depot depot, long nowMillis) {
        long headway = Math.max(10, depot.headwaySeconds) * 1000L;
        for (long routeId : depot.routes) {
            Route route = net.route(routeId);
            if (route == null) {
                continue;
            }
            String key = depot.id + ":" + routeId;
            long due = spawnDue.computeIfAbsent(key, k -> nowMillis + 2000);
            if (nowMillis >= due && spawn(depot, route) != null) {
                long next = due + headway;
                spawnDue.put(key, next < nowMillis ? nowMillis + headway : next);
            }
        }
    }

    /** Seconds until the next new train of a depot's route starts (depots with new trains). */
    public double secondsToSpawn(Depot depot, Route route) {
        Long due = spawnDue.get(depot.id + ":" + route.id);
        return due == null ? 0 : Math.max(0, (due - now) / 1000.0);
    }

    // ------------------------------------------------------------ simulation

    /** Moves everything on by a number of real seconds. */
    public void tick(double seconds, long nowMillis) {
        this.now = nowMillis;
        if (net.version() != planVersion) {
            // something was built or removed: trains whose track is gone go back to their siding
            for (Train t : new ArrayList<>(trains.values())) {
                if (t.spawned) {
                    if (!trackExists(t)) {
                        remove(t); // its way was changed: new trains follow the new track
                    }
                    continue;
                }
                if (net.rail(t.sidingId) == null || net.siding(t.sidingId) == null) {
                    remove(t);
                } else if (!trackExists(t)) {
                    park(t, net.rail(t.sidingId), t.parkedForward);
                }
            }
            refreshCaches();
        }
        for (Depot depot : net.depots()) {
            if (!depot.enabled) {
                continue;
            }
            if (depot.spawn) {
                spawnDue(depot, nowMillis);
                continue;
            }
            Long next = nextDeparture.get(depot.id);
            if (next != null && nowMillis >= next) {
                trySend(depot, nowMillis);
            }
        }
        double left = Math.min(seconds, 2.0); // after a freeze, don't jump half the line at once
        while (left > 1e-6) {
            double dt = Math.min(0.05, left);
            step(dt);
            left -= dt;
        }
    }

    private boolean trackExists(Train t) {
        if (t.itinerary == null) {
            return false;
        }
        for (Run r : t.itinerary.runs) {
            for (Piece p : r.pieces) {
                if (net.rail(p.rail.id) != p.rail) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Trains drive differently now (speeding up, braking, top speed): plan and predict again. */
    public void speedsChanged() {
        planCache.clear();
        legTimes.clear();
    }

    private void refreshCaches() {
        if (planVersion != net.version()) {
            planCache.clear();
            legTimes.clear();
            planVersion = net.version();
        }
    }

    private record Occupied(Train train, double lo, double hi, boolean forward) {
    }

    private void step(double dt) {
        // Where every train is, rail by rail.
        Map<Long, List<Occupied>> occupied = new HashMap<>();
        for (Train t : trains.values()) {
            Run r = t.currentRun();
            if (r == null) {
                continue;
            }
            for (Piece p : r.slice(t.s - t.spec.totalLength(), t.s)) {
                occupied.computeIfAbsent(p.rail.id, k -> new ArrayList<>(2))
                        .add(new Occupied(t, Math.min(p.from, p.to), Math.max(p.from, p.to), p.forward));
            }
        }
        for (Train t : trains.values()) {
            switch (t.state) {
                case RUNNING -> drive(t, dt, occupied);
                case STOPPED -> dwell(t, dt);
                default -> {
                }
            }
        }
        if (!finished.isEmpty()) {
            for (Train t : finished) {
                remove(t);
            }
            finished.clear();
        }
    }

    private void drive(Train t, double dt, Map<Long, List<Occupied>> occupied) {
        Run run = t.currentRun();
        Stop stop = t.stop();
        if (run == null || stop == null) {
            return;
        }
        TrainSpec spec = t.spec;
        double acc = spec.acceleration, dec = spec.deceleration;
        double jerk = Math.max(0.05, spec.jerk);
        double len = spec.totalLength();
        // brake blending: the brakes take a moment to build up from what the train does now
        double lead = brakingDistance(spec, t.v, t.a, dec, jerk, 0) - spec.stopDistance(t.v);
        double reach = spec.stopDistance(t.v) + Math.max(0, lead) + SAFETY_MARGIN * 3 + 30;
        double limitPoint = stop.at;
        // --- moving block and reservations
        double obstacle = authority(t, run, reach, occupied);
        t.blocked = obstacle < limitPoint - 0.01;
        limitPoint = Math.min(limitPoint, obstacle);
        if (t.held) {
            limitPoint = Math.min(limitPoint, t.s);
        }
        // --- speed allowed here, and the braking curves for what's coming
        double here = spec.maxSpeedBps();
        for (Piece p : run.slice(t.s - len, t.s + 0.01)) {
            here = Math.min(here, p.rail.speedBps());
        }
        // --- how hard it has to brake for what's coming (like an automatic train, worked out every
        // moment): to be down to a lower speed limit where it starts, and to stand exactly on the
        // mark (the stop, or behind the train ahead), easing off below the flare speed
        double gap = Math.max(0, limitPoint - t.s);
        // worked out with the brakes still to build up from what the train does now (brake blending)
        // (soon: the same a few moments from now, so it never starts braking too late)
        double soonBy = 3 * t.v * dt;
        double forLimit = 0, soon = 0;
        for (Piece p : run.slice(t.s, t.s + reach)) {
            double ahead = p.start - t.s;
            double limit = p.rail.speedBps();
            if (ahead > 0 && limit < t.v) {
                forLimit = Math.max(forLimit, brakeLevel(spec, t.v, t.a, jerk, ahead, limit));
                if (!t.braking) {
                    soon = Math.max(soon, brakeLevel(spec, t.v, t.a, jerk, ahead - soonBy, limit));
                }
            }
        }
        double forStop = brakeLevel(spec, t.v, t.a, jerk, gap, 0);
        if (!t.braking) {
            // start braking just in time: when the service brake is about what it takes
            soon = Math.max(soon, brakeLevel(spec, t.v, t.a, jerk, gap - soonBy, 0));
            t.braking = soon >= dec * 0.95;
        } else if (forStop < dec * 0.25 && forLimit < dec * 0.25
                && (t.v < 0.05 || gap > spec.stopDistance(t.v) + Math.max(0, lead) + 5)) {
            // the way opened up (the train ahead moved on), it got down to the speed limit, or it
            // stood still short of the mark (it then just drives on to it)
            t.braking = false;
        }
        double want;
        if (t.braking) {
            // brake exactly as hard as needed: starting a little early just means braking a little softer
            want = forStop >= forLimit ? -spec.brakeAt(t.v, forStop) : -forLimit;
        } else {
            // ease up to the speed allowed, easing off the power in time to reach it without a jolt
            double room = here - t.v;
            want = room > 0 ? Math.sqrt(2 * 0.8 * jerk * room) : 0.6 * room;
        }
        want = Math.max(-1.5 * dec, Math.min(acc, want));
        // power and brakes change smoothly; faster only when it has to brake harder than planned
        boolean urgent = t.braking && -want > dec * 1.1 && want < t.a - dec * 0.3;
        double rate = jerk * (urgent ? 3 : 1) * dt;
        t.a += Math.max(-rate, Math.min(rate, want - t.a));
        t.v = Math.max(0, t.v + t.a * dt);
        if (t.v > here) {
            t.v = here;                 // never faster than allowed; the power still eases off smoothly
        }
        if (t.v == 0 && t.a < 0) {
            t.a = 0;
        }
        // creep the last few centimetres into the stop so it ends exactly on the mark
        if (limitPoint == stop.at && gap < 0.1 && gap > 1e-4) {
            t.v = Math.max(t.v, Math.min(0.1, gap / dt));
        }
        t.s = Math.min(t.s + t.v * dt, limitPoint);
        if (stop.isDestroy()) {
            // the destroy track is the last bit of this run: gone once the whole train is on it
            Piece last = run.pieces.get(run.pieces.size() - 1);
            if (t.s - len >= last.start - 1e-6 || stop.at - t.s < 1e-3) {
                finished.add(t);
                return;
            }
        }
        if (!t.announcedArrival && stop.platform != null) {
            double remaining = stop.at - t.s;
            if (remaining < Math.max(40, t.v * APPROACH_SECONDS)) {
                t.announcedArrival = true;
                listener.approaching(t, stop);
            }
        }
        if (stop.at - t.s < 1e-3) {
            t.s = stop.at;
            t.v = 0;
            t.a = 0;
            t.braking = false;
            arrive(t, stop);
        }
    }

    /** How far the train may go: up to the back of the train ahead, or a junction someone else holds. */
    private double authority(Train t, Run run, double reach, Map<Long, List<Occupied>> occupied) {
        reservedBy.values().removeIf(id -> id == t.id);
        double len = t.spec.totalLength();
        for (Piece p : run.slice(t.s - len, t.s)) {
            reservedBy.putIfAbsent(p.rail.id, t.id);
        }
        double limit = Double.MAX_VALUE;
        for (Piece p : run.slice(t.s, t.s + reach)) {
            // trains on this rail in front of us
            List<Occupied> occ = occupied.get(p.rail.id);
            boolean followOnly = true;
            if (occ != null) {
                for (Occupied o : occ) {
                    if (o.train == t) {
                        continue;
                    }
                    // first point of the other train we would run into, on our axis
                    double contact = p.forward ? p.start + (o.lo - p.from) : p.start + (p.from - o.hi);
                    double far = p.forward ? p.start + (o.hi - p.from) : p.start + (p.from - o.lo);
                    if (far < t.s - 0.05) {
                        continue; // behind us
                    }
                    if (o.forward != p.forward) {
                        followOnly = false;
                    }
                    limit = Math.min(limit, Math.max(t.s, contact - SAFETY_MARGIN));
                }
            }
            if (limit < Double.MAX_VALUE && limit <= p.start) {
                break; // stopped by a train before this rail: don't hold it
            }
            Long holder = reservedBy.get(p.rail.id);
            if (holder != null && holder != t.id) {
                boolean following = false;
                if (occ != null) {
                    for (Occupied o : occ) {
                        if (o.train.id == holder && o.forward == p.forward) {
                            following = true;
                            break;
                        }
                    }
                }
                if (!following || !followOnly) {
                    limit = Math.min(limit, Math.max(t.s, p.start - SAFETY_MARGIN));
                    break;
                }
            } else {
                reservedBy.put(p.rail.id, t.id);
            }
        }
        return limit;
    }

    private void arrive(Train t, Stop stop) {
        if (stop.isSiding()) {
            Rail siding = net.rail(t.sidingId);
            if (siding != null) {
                park(t, siding, stop.forward);
                // keep it the same way round as it came in
                t.parkedForward = stop.forward;
            }
            listener.arrived(t, stop);
            return;
        }
        t.state = Train.State.STOPPED;
        t.stopTimer = 0;
        t.dwell = Math.max(Math.max(MIN_DWELL, minDwell(t.spec)), stop.platform.dwellSeconds);
        listener.arrived(t, stop);
    }

    private void dwell(Train t, double dt) {
        Stop stop = t.stop();
        if (stop == null) {
            return;
        }
        double move = t.spec.doorMoveSeconds, warn = t.spec.doorWarnSeconds;
        double before = t.stopTimer;
        double open = SETTLE_SECONDS;
        double warning = t.dwell - SETTLE_SECONDS - move - warn;
        double closing = warning + warn;
        if (!t.held || t.stopTimer < warning - 0.01) {
            t.stopTimer += dt;
        }
        if (t.held && t.stopTimer > warning - 0.01) {
            t.stopTimer = Math.max(before, Math.min(t.stopTimer, warning - 0.01)); // doors stay open while held
        }
        if (before < open && t.stopTimer >= open) {
            listener.doorsOpening(t, stop);
        }
        if (before < warning && t.stopTimer >= warning) {
            listener.doorsClosing(t, stop);
        }
        double timer = t.stopTimer;
        // Eased like the T251's TrainCarts animation: opening fast then slowing down, closing
        // slowly at first and then shutting.
        if (timer < open) {
            t.doors = 0;
        } else if (timer < open + move) {
            t.doors = Math.sin((timer - open) / move * Math.PI / 2);
        } else if (timer < closing) {
            t.doors = 1;
        } else if (timer < closing + move) {
            t.doors = Math.cos((timer - closing) / move * Math.PI / 2);
        } else {
            t.doors = 0;
        }
        if (timer >= t.dwell && !t.held) {
            depart(t, stop);
        }
    }

    /** Seconds of a stop with the doors fully open, warning, closing and the settle times. */
    static double minDwell(TrainSpec spec) {
        return SETTLE_SECONDS * 2 + spec.doorMoveSeconds * 2 + spec.doorWarnSeconds + 2;
    }

    private void depart(Train t, Stop stop) {
        t.doors = 0;
        Run run = t.currentRun();
        if (t.nextStop + 1 < run.stops.size()) {
            t.nextStop++;
        } else {
            int next = t.run + 1 < t.itinerary.runs.size() ? t.run + 1 : t.itinerary.loopFrom;
            if (next < 0) {
                // nowhere to go (should not happen: the last stop is the siding)
                Rail siding = net.rail(t.sidingId);
                if (siding != null) {
                    park(t, siding, t.parkedForward);
                }
                return;
            }
            Run nr = t.itinerary.runs.get(next);
            if (nr.reversed) {
                t.flipped = !t.flipped;
            }
            t.run = next;
            t.nextStop = 0;
            t.s = nr.startAt;
        }
        t.state = Train.State.RUNNING;
        t.announcedArrival = false;
        listener.departed(t, stop);
    }

    /**
     * How far a train goes from now until it is down to vEnd (0: standing on the mark) if it starts
     * braking at a level now: the brakes build up from acceleration a at the jerk limit, then it
     * brakes at that level (easing off below the flare speed when it stops).
     */
    static double brakingDistance(TrainSpec spec, double v, double a, double level, double jerk, double vEnd) {
        if (v <= vEnd) {
            return 0;
        }
        double target = vEnd <= 0 ? spec.brakeAt(v, level) : level;
        double ramp = Math.max(0, (a + target) / jerk);
        double v1 = v + a * ramp - jerk * ramp * ramp / 2;
        if (v1 <= vEnd + 1e-9) {
            // down to that speed before the brakes are fully on
            double tau = (a + Math.sqrt(Math.max(0, a * a + 2 * jerk * (v - vEnd)))) / jerk;
            return v * tau + a * tau * tau / 2 - jerk * tau * tau * tau / 6;
        }
        double d1 = v * ramp + a * ramp * ramp / 2 - jerk * ramp * ramp * ramp / 6;
        return d1 + (vEnd <= 0 ? spec.stopDistance(v1, level) : (v1 * v1 - vEnd * vEnd) / (2 * level));
    }

    /**
     * How hard to brake (the level, before easing off below the flare speed) to be down to vEnd
     * exactly within a distance, the brakes building up from acceleration a: what an automatic train
     * works out every moment. 10 when even that won't do.
     */
    static double brakeLevel(TrainSpec spec, double v, double a, double jerk, double distance, double vEnd) {
        if (v <= vEnd) {
            return 0;
        }
        double lo = 0.01, hi = 10;
        if (brakingDistance(spec, v, a, hi, jerk, vEnd) > distance) {
            return hi;
        }
        if (brakingDistance(spec, v, a, lo, jerk, vEnd) < distance) {
            return lo;
        }
        for (int i = 0; i < 30; i++) {
            double mid = Math.sqrt(lo * hi);
            if (brakingDistance(spec, v, a, mid, jerk, vEnd) > distance) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return hi;
    }

    // ------------------------------------------------------------ arrival times

    /** Seconds to drive a distance from a speed to a standstill, with a top speed. */
    static double driveTime(double distance, double v0, double vmax, double acc, double dec) {
        if (distance <= 0) {
            return 0;
        }
        vmax = Math.max(vmax, 0.5);
        v0 = Math.min(v0, vmax);
        double accelDist = (vmax * vmax - v0 * v0) / (2 * acc);
        double brakeDist = vmax * vmax / (2 * dec);
        if (accelDist + brakeDist <= distance) {
            return (vmax - v0) / acc + (distance - accelDist - brakeDist) / vmax + vmax / dec;
        }
        // never reaches top speed: peak where accelerating meets braking
        double peak = Math.sqrt((2 * acc * dec * distance + dec * v0 * v0) / (acc + dec));
        peak = Math.max(peak, v0);
        return (peak - v0) / acc + peak / dec;
    }

    /** Seconds from a point on a run to a stop on it, driving normally from a speed. */
    private static double legTime(Run run, double from, double to, double v0, TrainSpec spec) {
        double cruiseTime = 0;
        double vc = 0;
        for (Piece p : run.slice(from, to)) {
            double lim = Math.min(spec.maxSpeedBps(), p.rail.speedBps());
            cruiseTime += p.length() / Math.max(0.5, lim);
            vc = Math.max(vc, lim);
        }
        double plain = driveTime(to - from, v0, vc, spec.acceleration, spec.deceleration) + spec.smoothingSeconds();
        // the slowest of the two: limits along the way, or speeding up and slowing down
        return Math.max(plain, cruiseTime + Math.max(0, vc - v0) / (2 * spec.acceleration) + vc / (2 * spec.deceleration));
    }

    private double[][] legTimes(Itinerary it, TrainSpec spec) {
        return legTimes.computeIfAbsent(it, k -> {
            double[][] out = new double[it.runs.size()][];
            for (int i = 0; i < it.runs.size(); i++) {
                Run r = it.runs.get(i);
                out[i] = new double[r.stops.size()];
                double from = r.startAt;
                for (int j = 0; j < r.stops.size(); j++) {
                    out[i][j] = legTime(r, from, r.stops.get(j).at, 0, spec);
                    from = r.stops.get(j).at;
                }
            }
            return out;
        });
    }

    /**
     * The next trains at a platform within a time, soonest first. A train standing at the platform
     * counts with 0 seconds ({@code here}).
     */
    public List<Arrival> arrivals(long platformRailId, double horizonSeconds, int max) {
        List<Arrival> list = new ArrayList<>();
        Map<Long, Integer> parkedQueue = new HashMap<>();
        for (Train t : trains.values()) {
            Itinerary it = t.itinerary;
            double clock;
            int run, stopIndex;
            if (t.state == Train.State.PARKED) {
                Depot depot = net.depot(t.depotId);
                if (depot == null || !depot.enabled || t.held) {
                    continue;
                }
                it = plan(t);
                if (!it.ok()) {
                    continue;
                }
                int queue = parkedQueue.merge(depot.id, 1, Integer::sum) - 1;
                long next = nextDeparture.getOrDefault(depot.id, now);
                clock = Math.max(0, (next - now) / 1000.0) + queue * Math.max(10, depot.headwaySeconds);
                run = 0;
                stopIndex = 0;
                clock += legTimes(it, t.spec)[0].length > 0 ? legTimes(it, t.spec)[0][0] : 0;
            } else {
                if (it == null || !it.ok()) {
                    continue;
                }
                run = t.run;
                stopIndex = t.nextStop;
                Run r = t.currentRun();
                Stop s = t.stop();
                if (s == null) {
                    continue;
                }
                if (t.state == Train.State.STOPPED) {
                    clock = 0;
                    if (s.platform != null && s.platform.railId == platformRailId) {
                        list.add(new Arrival(t, s.platform, s.route, 0, s.terminus, true));
                    }
                    clock = Math.max(0, t.dwell - t.stopTimer);
                    // move on to the next stop
                    int[] nx = advance(it, run, stopIndex);
                    if (nx == null) {
                        continue;
                    }
                    run = nx[0];
                    stopIndex = nx[1];
                    clock += legTimes(it, t.spec)[run][stopIndex];
                } else {
                    clock = legTime(r, t.s, s.at, t.v, t.spec);
                }
            }
            walk(list, t, it, t.spec, run, stopIndex, clock, platformRailId, horizonSeconds);
        }
        // new trains that haven't been made yet (depots with new trains), one every headway
        for (Depot depot : net.depots()) {
            if (!depot.enabled || !depot.spawn) {
                continue;
            }
            TrainSpec spec = spec(depot);
            for (long routeId : depot.routes) {
                Route route = net.route(routeId);
                if (route == null) {
                    continue;
                }
                Start start = bestStart(depot, route, spec, false);
                if (start.plan == null || start.plan.runs.get(0).stops.isEmpty()) {
                    continue;
                }
                double first = secondsToSpawn(depot, route);
                double firstLeg = legTimes(start.plan, spec)[0][0];
                for (int k = 0; k < 6; k++) {
                    double clock = first + k * Math.max(10, depot.headwaySeconds) + firstLeg;
                    if (clock > horizonSeconds) {
                        break;
                    }
                    walk(list, null, start.plan, spec, 0, 0, clock, platformRailId, horizonSeconds);
                }
            }
        }
        list.sort((a, b) -> Double.compare(a.seconds(), b.seconds()));
        return list.size() > max ? new ArrayList<>(list.subList(0, max)) : list;
    }

    /** Follows a trip from a stop on and notes when it reaches the platform (once). */
    private void walk(List<Arrival> list, Train t, Itinerary it, TrainSpec spec, int run, int stopIndex, double clock,
                      long platformRailId, double horizonSeconds) {
        double[][] legs = legTimes(it, spec);
        int guard = 0;
        while (clock <= horizonSeconds && guard++ < 400) {
            Stop s = it.runs.get(run).stops.get(stopIndex);
            if (s.isSiding()) {
                break;
            }
            if (s.platform.railId == platformRailId) {
                list.add(new Arrival(t, s.platform, s.route, clock, s.terminus, false));
                break; // only the next visit of each train
            }
            clock += Math.max(MIN_DWELL, s.platform.dwellSeconds);
            int[] nx = advance(it, run, stopIndex);
            if (nx == null) {
                break;
            }
            run = nx[0];
            stopIndex = nx[1];
            clock += legs[run][stopIndex];
        }
    }

    private static int[] advance(Itinerary it, int run, int stop) {
        if (stop + 1 < it.runs.get(run).stops.size()) {
            return new int[]{run, stop + 1};
        }
        int next = run + 1 < it.runs.size() ? run + 1 : it.loopFrom;
        if (next < 0 || it.runs.get(next).stops.isEmpty()) {
            return null;
        }
        return new int[]{next, 0};
    }

    /** Seconds until the next train of a route leaves a platform, or -1 if none is coming. */
    public double nextDepartureSeconds(long platformRailId, long routeId, double horizon) {
        for (Arrival a : arrivals(platformRailId, horizon, 20)) {
            if (a.route() != null && a.route().id == routeId && !a.terminates()) {
                return a.seconds();
            }
        }
        return -1;
    }
}
