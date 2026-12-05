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

    /** A train that will be at a platform. */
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
            t.announcedArrival = false;
            t.state = Train.State.RUNNING;
            nextDeparture.put(depot.id, nowMillis + Math.max(10, depot.headwaySeconds) * 1000L);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------ simulation

    /** Moves everything on by a number of real seconds. */
    public void tick(double seconds, long nowMillis) {
        this.now = nowMillis;
        if (net.version() != planVersion) {
            // something was built or removed: trains whose track is gone go back to their siding
            for (Train t : new ArrayList<>(trains.values())) {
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
    }

    private void drive(Train t, double dt, Map<Long, List<Occupied>> occupied) {
        Run run = t.currentRun();
        Stop stop = t.stop();
        if (run == null || stop == null) {
            return;
        }
        TrainSpec spec = t.spec;
        double acc = spec.acceleration, dec = spec.deceleration;
        double len = spec.totalLength();
        double reach = t.v * t.v / (2 * dec) + SAFETY_MARGIN * 3 + 30;
        double limitPoint = stop.at;
        // --- moving block and reservations
        double obstacle = authority(t, run, reach, occupied);
        t.blocked = obstacle < limitPoint - 0.01;
        limitPoint = Math.min(limitPoint, obstacle);
        if (t.held) {
            limitPoint = Math.min(limitPoint, t.s);
        }
        // --- speed allowed here and for what's coming
        double allowed = spec.maxSpeedBps();
        for (Piece p : run.slice(t.s - len, t.s + 0.01)) {
            allowed = Math.min(allowed, p.rail.speedBps());
        }
        for (Piece p : run.slice(t.s, t.s + reach)) {
            double ahead = p.start - t.s;
            if (ahead > 0) {
                allowed = Math.min(allowed, Math.sqrt(p.rail.speedBps() * p.rail.speedBps() + 2 * dec * ahead));
            }
        }
        double gap = Math.max(0, limitPoint - t.s);
        allowed = Math.min(allowed, Math.sqrt(2 * dec * gap));
        if (t.v < allowed) {
            t.v = Math.min(allowed, t.v + acc * dt);
        } else {
            t.v = Math.max(allowed, t.v - dec * 1.5 * dt);
        }
        // creep the last bit into the stop so it ends exactly on the mark
        if (limitPoint == stop.at && gap < 0.6 && gap > 1e-4) {
            t.v = Math.max(t.v, Math.min(0.6, gap / dt));
        }
        t.s = Math.min(t.s + t.v * dt, limitPoint);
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
        double plain = driveTime(to - from, v0, vc, spec.acceleration, spec.deceleration);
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
            double[][] legs = legTimes(it, t.spec);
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
        list.sort((a, b) -> Double.compare(a.seconds(), b.seconds()));
        return list.size() > max ? new ArrayList<>(list.subList(0, max)) : list;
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
