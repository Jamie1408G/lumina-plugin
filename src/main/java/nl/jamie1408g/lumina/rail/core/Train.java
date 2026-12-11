package nl.jamie1408g.lumina.rail.core;

import nl.jamie1408g.lumina.rail.core.Itinerary.Run;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;

/** One train: where it is on its trip, how fast it goes and what its doors are doing. */
public final class Train {

    public enum State {
        /** Waiting in its siding for the next departure. */
        PARKED,
        /** Driving to the next stop. */
        RUNNING,
        /** Standing at a stop (doors open and close). */
        STOPPED
    }

    /** What the doors of a stopped train are doing. */
    public enum DoorPhase { CLOSED, OPENING, OPEN, WARNING, CLOSING }

    /** Seconds a train stands still before the doors open, and after they shut. */
    public static final double SETTLE_SECONDS = 1.0;

    public final long id;
    public final TrainSpec spec;
    public final long sidingId;
    public final long depotId;

    Itinerary itinerary;
    int run;
    /** Head of the train on the current run's distance axis. */
    double s;
    /** Speed in blocks per second. */
    double v;
    /** Acceleration now (m/s², negative = braking): power and brakes change smoothly (brake blending). */
    double a;
    /** Braking for a stop or a lower speed limit ahead (until standing, or the way opens up). */
    boolean braking;
    State state = State.PARKED;
    int nextStop;
    /** Seconds since it stopped at the current stop. */
    double stopTimer;
    double dwell;
    /** How far the doors are open (0 shut, 1 open). */
    double doors;
    /** Cars the other way round (after turning round an odd number of times). */
    boolean flipped;
    /** Which way it faces while parked in its siding (true = towards node b of the siding). */
    boolean parkedForward = true;
    /** Held by staff: stays where it is (doors shut) until released. */
    boolean held;
    /** The "arriving" announcement for the next stop has been made. */
    boolean announcedArrival;
    /** Where it was waiting for track ahead (for the dashboard). */
    boolean blocked;
    /** Made by a depot with new trains: runs one route and is removed on a destroy track. */
    boolean spawned;

    Train(long id, TrainSpec spec, long sidingId, long depotId) {
        this.id = id;
        this.spec = spec;
        this.sidingId = sidingId;
        this.depotId = depotId;
    }

    public State state() {
        return state;
    }

    /** Acceleration now, m/s² (negative while braking). */
    public double acceleration() {
        return a;
    }

    public double speed() {
        return v;
    }

    public double doors() {
        return doors;
    }

    public boolean flipped() {
        return flipped;
    }

    public boolean held() {
        return held;
    }

    public boolean blocked() {
        return blocked;
    }

    public boolean spawned() {
        return spawned;
    }

    public Itinerary itinerary() {
        return itinerary;
    }

    public Run currentRun() {
        return itinerary == null || itinerary.runs.isEmpty() ? null : itinerary.runs.get(Math.min(run, itinerary.runs.size() - 1));
    }

    public double head() {
        return s;
    }

    /** The stop it is standing at (STOPPED) or driving to (RUNNING), or null. */
    public Stop stop() {
        Run r = currentRun();
        return r == null || nextStop >= r.stops.size() ? null : r.stops.get(nextStop);
    }

    /** The stop after the current one (on this run or the next), or null. */
    public Stop stopAfter() {
        Run r = currentRun();
        if (r == null) {
            return null;
        }
        if (nextStop + 1 < r.stops.size()) {
            return r.stops.get(nextStop + 1);
        }
        int nextRun = run + 1 < itinerary.runs.size() ? run + 1 : itinerary.loopFrom;
        if (nextRun < 0 || nextRun >= itinerary.runs.size()) {
            return null;
        }
        Run n = itinerary.runs.get(nextRun);
        return n.stops.isEmpty() ? null : n.stops.get(0);
    }

    public DoorPhase doorPhase() {
        if (state != State.STOPPED) {
            return DoorPhase.CLOSED;
        }
        double move = spec.doorMoveSeconds, warn = spec.doorWarnSeconds;
        double warning = dwell - SETTLE_SECONDS - move - warn;
        if (stopTimer < SETTLE_SECONDS) {
            return DoorPhase.CLOSED;
        }
        if (stopTimer < SETTLE_SECONDS + move) {
            return DoorPhase.OPENING;
        }
        if (stopTimer < warning) {
            return DoorPhase.OPEN;
        }
        if (stopTimer < warning + warn) {
            return DoorPhase.WARNING;
        }
        if (stopTimer < warning + warn + move) {
            return DoorPhase.CLOSING;
        }
        return DoorPhase.CLOSED;
    }

    /** Close to the next stop ("arriving at ..."). */
    public boolean arriving() {
        return state == State.RUNNING && announcedArrival;
    }

    /**
     * How far along the way to the next stop the train is: 0 just after leaving the last stop, 1 at
     * the next one. 0 while standing at a stop.
     */
    public double legProgress() {
        return legProgress(0);
    }

    /** Same, for a point some blocks ahead of the head (stays within 0-1). */
    public double legProgress(double ahead) {
        Run r = currentRun();
        Stop stop = stop();
        if (state != State.RUNNING || r == null || stop == null) {
            return 0;
        }
        double from = nextStop > 0 ? r.stops.get(nextStop - 1).at : r.startAt;
        double len = stop.at - from;
        return len <= 0 ? 0 : Math.max(0, Math.min(1, (s + ahead - from) / len));
    }

    /** How long the current stop lasts in total, in seconds. */
    public double dwellTime() {
        return dwell;
    }

    /** Seconds since the doors-closing warning started (negative before it). */
    public double secondsSinceWarning() {
        return stopTimer - (dwell - SETTLE_SECONDS - spec.doorMoveSeconds - spec.doorWarnSeconds);
    }

    /** Seconds it has been standing at the current stop. */
    public double stopTimer() {
        return stopTimer;
    }

    /** Point of the track a distance behind the head (0 = the head). */
    public Vec3 pointBehind(double behind) {
        Run r = currentRun();
        return r == null ? Vec3.ZERO : r.point(s - behind);
    }

    /** Direction of travel a distance behind the head. */
    public Vec3 directionBehind(double behind) {
        Run r = currentRun();
        return r == null ? new Vec3(0, 0, 1) : r.tangent(s - behind);
    }

    /**
     * Where car i (0 = the car at the head) is: the middle between its two bogies, and its direction
     * (pointing the way the train goes).
     */
    public Vec3[] car(int i) {
        double front = spec.carFront(i);
        Vec3 f = pointBehind(front + spec.bogieInset);
        Vec3 b = pointBehind(front + spec.lengthOf(i) - spec.bogieInset);
        Vec3 dir = f.sub(b);
        if (dir.length() < 1e-6) {
            dir = directionBehind(front + spec.lengthOf(i) / 2);
        }
        return new Vec3[]{f.lerp(b, 0.5), dir.normalize()};
    }

    public String world() {
        Run r = currentRun();
        return r == null || r.pieces.isEmpty() ? null : r.pieces.get(0).rail.world();
    }
}
