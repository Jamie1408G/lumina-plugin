package nl.jamie1408g.lumina.rail.core;

import nl.jamie1408g.lumina.rail.core.Itinerary.Piece;
import nl.jamie1408g.lumina.rail.core.Itinerary.Run;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Depot;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Node;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.RailNetwork.RailType;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Finds the way over the rails. A train that comes into a node goes out on the other side of it
 * (where several rails leave that side, it's a junction and the shortest way is taken). Trains only
 * turn round where they stop (platforms and sidings), like in the MTR mod.
 */
public final class PathFinder {

    /** Extra cost for turning round, so a train only reverses when it has to. */
    private static final double REVERSE_PENALTY = 60;
    /** Track kept behind the train at the start of a run, on top of its length. */
    private static final double PREFIX_MARGIN = 4;
    private static final int MAX_STEPS = 200_000;

    private final RailNetwork net;

    public PathFinder(RailNetwork net) {
        this.net = net;
    }

    /** Where the head of a train of a given length stops on a platform or siding rail. */
    public static double stopPoint(Rail rail, boolean forward, double trainLength) {
        double len = rail.length();
        if (rail.type == RailType.SIDING || rail.type == RailType.DESTROY) {
            double margin = Math.min(0.5, len / 4);
            return forward ? len - margin : margin;
        }
        return forward ? Math.min(len, (len + trainLength) / 2) : Math.max(0, (len - trainLength) / 2);
    }

    /** A place on a rail, facing a direction. */
    public record Position(Rail rail, boolean forward, double at) {
    }

    private record State(Rail rail, boolean forward) {
        long key() {
            return rail.id * 2 + (forward ? 1 : 0);
        }
    }

    private static final class Entry implements Comparable<Entry> {
        final State state;
        final double cost;
        final boolean done; // reached the stop point on the target rail

        Entry(State state, double cost, boolean done) {
            this.state = state;
            this.cost = cost;
            this.done = done;
        }

        @Override
        public int compareTo(Entry o) {
            return Double.compare(cost, o.cost);
        }
    }

    /** The way from a position to the stop point on one of the target rails, or null if there is none. */
    public List<Piece> find(Position from, List<Rail> targets, double trainLength) {
        if (targets.isEmpty()) {
            return null;
        }
        // Straight ahead on the same rail?
        for (Rail t : targets) {
            if (t == from.rail()) {
                double stop = stopPoint(t, from.forward(), trainLength);
                if (from.forward() ? stop > from.at() + 0.01 : stop < from.at() - 0.01) {
                    List<Piece> one = new ArrayList<>();
                    one.add(new Piece(t, from.forward(), from.at(), stop));
                    return one;
                }
            }
        }
        Map<Long, Double> best = new HashMap<>();
        Map<Long, State> parent = new HashMap<>();
        PriorityQueue<Entry> queue = new PriorityQueue<>();
        State start = new State(from.rail(), from.forward());
        double toEnd = from.forward() ? from.rail().length() - from.at() : from.at();
        best.put(start.key(), toEnd);
        queue.add(new Entry(start, toEnd, false));
        int steps = 0;
        while (!queue.isEmpty() && steps++ < MAX_STEPS) {
            Entry e = queue.poll();
            if (e.done) {
                return build(from, e.state, parent, trainLength);
            }
            Double known = best.get(e.state.key());
            if (known != null && e.cost > known + 1e-9) {
                continue;
            }
            Rail r = e.state.rail();
            Node exit = e.state.forward() ? r.b : r.a;
            int arriveSide = r.sideAt(exit);
            for (Rail next : exit.rails) {
                if (next == r || next.sideAt(exit) != -arriveSide) {
                    continue;
                }
                boolean fwd = next.a == exit;
                State s = new State(next, fwd);
                if (targets.contains(next)) {
                    double stop = stopPoint(next, fwd, trainLength);
                    double into = fwd ? stop : next.length() - stop;
                    Entry done = new Entry(s, e.cost + into, true);
                    // remember how we got here (a separate key so it doesn't block passing through)
                    long doneKey = -1 - s.key();
                    Double prev = best.get(doneKey);
                    if (prev == null || done.cost < prev) {
                        best.put(doneKey, done.cost);
                        parent.put(doneKey, e.state);
                        queue.add(done);
                    }
                }
                double cost = e.cost + next.length();
                Double prev = best.get(s.key());
                if (prev == null || cost < prev - 1e-9) {
                    best.put(s.key(), cost);
                    parent.put(s.key(), e.state);
                    queue.add(new Entry(s, cost, false));
                }
            }
        }
        return null;
    }

    private List<Piece> build(Position from, State target, Map<Long, State> parent, double trainLength) {
        List<Piece> pieces = new ArrayList<>();
        double stop = stopPoint(target.rail(), target.forward(), trainLength);
        pieces.add(new Piece(target.rail(), target.forward(), target.forward() ? 0 : target.rail().length(), stop));
        State s = parent.get(-1 - target.key());
        State startState = new State(from.rail(), from.forward());
        int guard = 0;
        while (s != null && guard++ < 100_000) {
            if (s.key() == startState.key()) {
                double end = s.forward() ? s.rail().length() : 0;
                pieces.add(new Piece(s.rail(), s.forward(), from.at(), end));
                break;
            }
            pieces.add(new Piece(s.rail(), s.forward(), s.forward() ? 0 : s.rail().length(),
                    s.forward() ? s.rail().length() : 0));
            s = parent.get(s.key());
        }
        Collections.reverse(pieces);
        pieces.removeIf(p -> p.length() < 1e-6);
        return pieces;
    }

    // ------------------------------------------------------------ whole trips

    /** One place the train has to get to: a platform, the siding, or any of the destroy tracks. */
    private static final class Target {
        final Rail rail;
        final Platform platform;
        final Route route;
        final boolean terminus;
        Route departsAs;
        /** Rails that will all do (the destroy tracks); null = just {@link #rail}. */
        List<Rail> options;

        Target(Rail rail, Platform platform, Route route, boolean terminus) {
            this.rail = rail;
            this.platform = platform;
            this.route = route;
            this.terminus = terminus;
        }

        List<Rail> rails() {
            return options == null ? List.of(rail) : options;
        }

        String what() {
            if (options != null) {
                return "a destroy track";
            }
            return platform == null ? "the siding"
                    : "platform " + (platform.station.isEmpty() ? "#" + platform.railId : platform.station);
        }
    }

    /** Where planning has got to: the run being filled and where the head of the train is. */
    private final class Cursor {
        Itinerary it;
        Run run;
        Position at;
        double length;

        /** Drives on to each target in turn. Returns false (and sets the problem) if one can't be reached. */
        boolean visit(List<Target> list) {
            for (Target t : list) {
                Leg leg = leg(at, run, t.rails(), length);
                if (leg == null) {
                    it.problem = "no way from " + describe(at) + " to " + t.what();
                    return false;
                }
                if (leg.newRun != null) {
                    it.runs.add(leg.newRun);
                    run = leg.newRun;
                }
                for (Piece p : leg.pieces) {
                    run.add(p);
                }
                Piece last = run.pieces.get(run.pieces.size() - 1);
                Stop stop = new Stop(run.length(), t.platform, last.rail, last.forward, t.route, t.terminus);
                stop.departsAs = t.departsAs;
                run.stops.add(stop);
                at = new Position(last.rail, last.forward, last.to);
            }
            return true;
        }
    }

    /**
     * Plans the trip of a train parked in a siding: over the depot's routes, then back to the siding,
     * or (when the depot repeats) round the routes for ever. Where a route ends at the platform the
     * next one starts from, the train stops there once (and turns round if it has to).
     *
     * @param parked where the head of the parked train is and which way it faces
     */
    public Itinerary plan(Depot depot, Rail siding, Position parked, TrainSpec spec) {
        Itinerary it = new Itinerary();
        List<Target> targets = targets(depot.routes, it);
        if (targets == null) {
            return it;
        }
        boolean roundTrip = targets.size() > 1 && targets.get(0).rail == targets.get(targets.size() - 1).rail;
        Cursor c = new Cursor();
        c.it = it;
        c.length = spec.totalLength();
        c.at = parked;
        c.run = new Run();
        for (Piece p : underTrain(parked, c.length)) {
            c.run.add(p);
        }
        c.run.startAt = c.run.length();
        it.runs.add(c.run);
        if (!c.visit(targets)) {
            return it;
        }
        if (!depot.repeat) {
            c.visit(List.of(new Target(siding, null, null, false)));
            return it;
        }
        // Round again from here, for ever: a new run that starts at this stop, so the train can loop.
        List<Target> cycle = roundTrip ? targets.subList(1, targets.size()) : targets;
        if (roundTrip) {
            targets.get(targets.size() - 1).departsAs = targets.get(0).route;
            it.runs.get(it.runs.size() - 1).stops.get(it.runs.get(it.runs.size() - 1).stops.size() - 1).departsAs = targets.get(0).route;
        }
        Run loop = continueRun(c.run, c.length);
        it.loopFrom = it.runs.size();
        it.runs.add(loop);
        c.run = loop;
        if (!c.visit(cycle)) {
            return it;
        }
        if (loop.stops.isEmpty()) {
            // it turned round straight away: the loop starts with that run
            it.runs.remove(it.loopFrom);
        }
        return it;
    }

    /** The platforms of routes in order, as targets; null (with the problem set) when one is missing. */
    private List<Target> targets(List<Long> routeIds, Itinerary it) {
        List<Target> targets = new ArrayList<>();
        for (long routeId : routeIds) {
            Route route = net.route(routeId);
            if (route == null) {
                continue;
            }
            for (int i = 0; i < route.platforms.size(); i++) {
                Platform p = net.platform(route.platforms.get(i));
                Rail r = p == null ? null : net.rail(p.railId);
                if (r == null) {
                    it.problem = "route " + route.name + " has a platform that no longer exists";
                    return null;
                }
                Target t = new Target(r, p, route, i == route.platforms.size() - 1);
                Target prev = targets.isEmpty() ? null : targets.get(targets.size() - 1);
                if (prev != null && prev.rail == r) {
                    prev.departsAs = route; // the same platform twice in a row: one stop
                    continue;
                }
                targets.add(t);
            }
        }
        if (targets.isEmpty()) {
            it.problem = "the depot has no routes with platforms";
            return null;
        }
        return targets;
    }

    /**
     * Plans the trip of a new train (a depot with new trains): from where it starts in a siding over
     * one route, then on to the nearest destroy track, where it is removed.
     */
    public Itinerary planOneWay(Route route, Position start, TrainSpec spec) {
        Itinerary it = new Itinerary();
        List<Target> targets = targets(List.of(route.id), it);
        if (targets == null) {
            return it;
        }
        List<Rail> destroy = net.destroyRails(start.rail().world());
        if (destroy.isEmpty()) {
            it.problem = "there is no destroy track";
            return it;
        }
        Cursor c = new Cursor();
        c.it = it;
        c.length = spec.totalLength();
        c.at = start;
        c.run = new Run();
        for (Piece p : underTrain(start, c.length)) {
            c.run.add(p);
        }
        c.run.startAt = c.run.length();
        it.runs.add(c.run);
        if (!c.visit(targets)) {
            return it;
        }
        Target end = new Target(destroy.get(0), null, null, false);
        end.options = destroy;
        c.visit(List.of(end));
        return it;
    }

    /** A new run carrying on in the same direction from the end of a run. */
    private static Run continueRun(Run run, double length) {
        Run r = new Run();
        for (Piece p : run.slice(run.length() - length - PREFIX_MARGIN, run.length())) {
            r.add(p);
        }
        r.startAt = r.length();
        return r;
    }

    private record Leg(List<Piece> pieces, Run newRun) {
    }

    /**
     * The way from where the train stands (head at {@code at}) to the next stop. Goes on in the same
     * direction if it can; turns round (a new run) if that is shorter or the only way.
     */
    private Leg leg(Position at, Run run, List<Rail> targets, double length) {
        List<Piece> ahead = find(at, targets, length);
        double aheadCost = ahead == null ? Double.MAX_VALUE : total(ahead);
        // Turning round: the old back of the train becomes the head.
        List<Piece> body = run.slice(run.length() - length, run.length());
        Position tail;
        if (body.isEmpty()) {
            tail = new Position(at.rail(), !at.forward(), at.at());
        } else {
            Piece back = body.get(0);
            tail = new Position(back.rail, !back.forward, back.from);
        }
        List<Piece> behind = find(tail, targets, length);
        double behindCost = behind == null ? Double.MAX_VALUE : total(behind) + REVERSE_PENALTY;
        if (ahead == null && behind == null) {
            return null;
        }
        if (aheadCost <= behindCost) {
            return new Leg(ahead, null);
        }
        Run r = new Run();
        r.reversed = true;
        // The track under the train, the other way round: from the old head to the old back.
        for (Piece p : Itinerary.reverse(body)) {
            r.add(p);
        }
        // The head is now where the back of the train was; the way on starts there.
        r.startAt = r.length();
        return new Leg(behind, r);
    }

    private static double total(List<Piece> pieces) {
        double t = 0;
        for (Piece p : pieces) {
            t += p.length();
        }
        return t;
    }

    /** The track under a parked train (its head at the given position), as far as the rail goes. */
    private static List<Piece> underTrain(Position head, double length) {
        Rail r = head.rail();
        double back = head.forward() ? Math.max(0, head.at() - length - PREFIX_MARGIN)
                : Math.min(r.length(), head.at() + length + PREFIX_MARGIN);
        List<Piece> list = new ArrayList<>();
        if (Math.abs(back - head.at()) > 1e-6) {
            list.add(new Piece(r, head.forward(), back, head.at()));
        }
        return list;
    }

    private static String describe(Position p) {
        return switch (p.rail().type) {
            case SIDING -> "the siding";
            case PLATFORM -> "a platform";
            case DESTROY -> "a destroy track";
            default -> "the track";
        };
    }

    /**
     * Picks one platform per station so a train can run through them in order without turning round
     * (with two platforms at a station, one per direction, this picks the right one for the way the
     * route goes). Returns the platform rail ids, or null when there is no way through.
     */
    public List<Long> choosePlatforms(List<List<Platform>> stations, double trainLength) {
        int n = stations.size();
        if (n == 0) {
            return List.of();
        }
        // best cost to stand at a platform (going one way), and where we came from
        List<Map<String, Double>> cost = new ArrayList<>();
        List<Map<String, String>> from = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            cost.add(new HashMap<>());
            from.add(new HashMap<>());
        }
        for (Platform p : stations.get(0)) {
            for (boolean fwd : new boolean[]{true, false}) {
                cost.get(0).put(p.railId + ":" + fwd, 0.0);
            }
        }
        for (int i = 0; i + 1 < n; i++) {
            for (Map.Entry<String, Double> e : cost.get(i).entrySet()) {
                String[] k = e.getKey().split(":");
                Rail r = net.rail(Long.parseLong(k[0]));
                if (r == null) {
                    continue;
                }
                boolean fwd = Boolean.parseBoolean(k[1]);
                Position at = new Position(r, fwd, stopPoint(r, fwd, trainLength));
                for (Platform next : stations.get(i + 1)) {
                    Rail nr = net.rail(next.railId);
                    if (nr == null) {
                        continue;
                    }
                    List<Piece> way = find(at, List.of(nr), trainLength);
                    if (way == null || way.isEmpty()) {
                        continue;
                    }
                    Piece last = way.get(way.size() - 1);
                    String key = next.railId + ":" + last.forward;
                    double c = e.getValue() + total(way);
                    Double old = cost.get(i + 1).get(key);
                    if (old == null || c < old) {
                        cost.get(i + 1).put(key, c);
                        from.get(i + 1).put(key, e.getKey());
                    }
                }
            }
        }
        String best = null;
        double bestCost = Double.MAX_VALUE;
        for (Map.Entry<String, Double> e : cost.get(n - 1).entrySet()) {
            if (e.getValue() < bestCost) {
                bestCost = e.getValue();
                best = e.getKey();
            }
        }
        if (best == null) {
            return null;
        }
        List<Long> out = new ArrayList<>();
        String key = best;
        for (int i = n - 1; i >= 0 && key != null; i--) {
            out.add(Long.parseLong(key.split(":")[0]));
            key = from.get(i).get(key);
        }
        Collections.reverse(out);
        return out.size() == n ? out : null;
    }

    /** Where a train parks in a siding: head at the far end, facing that way. */
    public static Position parkedIn(Rail siding, boolean forward, double trainLength) {
        return new Position(siding, forward, stopPoint(siding, forward, trainLength));
    }
}
