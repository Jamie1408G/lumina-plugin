package nl.jamie1408g.lumina.rail.core;

import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Where one train goes: from its siding over the depot's routes (and back, or round and round).
 *
 * The trip is cut into runs. Inside a run the train only goes forwards; a new run starts where it
 * reverses (at a terminus) or where the routes start over. Every run has its own distance axis: the
 * first part of a run (the prefix) is the track under the train when the run starts.
 */
public final class Itinerary {

    /** A stretch of one rail, travelled from {@code from} to {@code to} (distances along the rail). */
    public static final class Piece {
        public final Rail rail;
        public final boolean forward;
        public final double from;
        public final double to;
        /** Where this piece starts on the run's distance axis. */
        public double start;

        public Piece(Rail rail, boolean forward, double from, double to) {
            this.rail = rail;
            this.forward = forward;
            this.from = from;
            this.to = to;
        }

        public double length() {
            return Math.abs(to - from);
        }

        public double end() {
            return start + length();
        }

        /** Distance along the rail for a distance on the run axis. */
        public double local(double s) {
            double into = s - start;
            return forward ? from + into : from - into;
        }

        public Piece reversed() {
            return new Piece(rail, !forward, to, from);
        }

        public Piece cut(double fromLocal, double toLocal) {
            return new Piece(rail, forward, fromLocal, toLocal);
        }
    }

    /** A stop: the head of the train stands still at {@code at} (run axis). */
    public static final class Stop {
        public final double at;
        public final Platform platform; // null when this is the siding at the end
        public final Rail rail;
        public final boolean forward;
        public final Route route;
        /** Last stop of its route (the train terminates here). */
        public final boolean terminus;
        /** The route it carries on as from here (where one route ends and the next starts), or null. */
        public Route departsAs;

        Stop(double at, Platform platform, Rail rail, boolean forward, Route route, boolean terminus) {
            this.at = at;
            this.platform = platform;
            this.rail = rail;
            this.forward = forward;
            this.route = route;
            this.terminus = terminus;
        }

        /** Not a platform: the siding at the end, or a destroy track. */
        public boolean isSiding() {
            return platform == null;
        }

        /** The destroy track at the end: the train is removed there. */
        public boolean isDestroy() {
            return platform == null && rail.type == RailNetwork.RailType.DESTROY;
        }
    }

    public static final class Run {
        public final List<Piece> pieces = new ArrayList<>();
        public final List<Stop> stops = new ArrayList<>();
        /** Where the head of the train is when the run starts. */
        public double startAt;
        /** The train turned round at the start of this run (its cars are the other way round now). */
        public boolean reversed;

        public double length() {
            return pieces.isEmpty() ? 0 : pieces.get(pieces.size() - 1).end();
        }

        void add(Piece p) {
            p.start = length();
            pieces.add(p);
        }

        /** The piece under a distance on the run axis (the first or last one when outside). */
        public int pieceIndex(double s) {
            int lo = 0, hi = pieces.size() - 1;
            while (lo < hi) {
                int mid = (lo + hi + 1) >>> 1;
                if (pieces.get(mid).start <= s) {
                    lo = mid;
                } else {
                    hi = mid - 1;
                }
            }
            return lo;
        }

        /** The point of the track at a distance on the run axis (straight on past either end). */
        public Vec3 point(double s) {
            if (pieces.isEmpty()) {
                return Vec3.ZERO;
            }
            Piece first = pieces.get(0);
            Piece last = pieces.get(pieces.size() - 1);
            if (s < 0) {
                return at(first, 0).sub(tangent(0).mul(-s));
            }
            if (s > last.end()) {
                return at(last, last.end()).add(tangent(last.end()).mul(s - last.end()));
            }
            return at(pieces.get(pieceIndex(s)), s);
        }

        private static Vec3 at(Piece p, double s) {
            return p.rail.curve.pointAt(p.local(Math.max(p.start, Math.min(p.end(), s))));
        }

        /** Direction of travel at a distance on the run axis. */
        public Vec3 tangent(double s) {
            if (pieces.isEmpty()) {
                return new Vec3(0, 0, 1);
            }
            Piece p = pieces.get(pieceIndex(Math.max(0, Math.min(length(), s))));
            Vec3 t = p.rail.curve.tangentAt(p.local(Math.max(p.start, Math.min(p.end(), s))));
            return p.forward ? t : t.mul(-1);
        }

        /** Speed limit (blocks/s) at a distance on the run axis. */
        public double speedLimit(double s) {
            if (pieces.isEmpty()) {
                return 10;
            }
            return pieces.get(pieceIndex(Math.max(0, Math.min(length(), s)))).rail.speedBps();
        }

        /** Index of the first stop at or after a distance (stops.size() if none). */
        public int stopAfter(double s) {
            for (int i = 0; i < stops.size(); i++) {
                if (stops.get(i).at >= s - 0.01) {
                    return i;
                }
            }
            return stops.size();
        }

        /**
         * The track from a to b (run axis) as pieces, in the order they are travelled. Their start is
         * on this run's axis (adding them to another run sets it again).
         */
        public List<Piece> slice(double a, double b) {
            List<Piece> out = new ArrayList<>();
            if (pieces.isEmpty() || b <= a) {
                return out;
            }
            a = Math.max(0, a);
            b = Math.min(length(), b);
            for (int i = pieceIndex(a); i < pieces.size(); i++) {
                Piece p = pieces.get(i);
                if (p.start >= b) {
                    break;
                }
                double s1 = Math.max(a, p.start), s2 = Math.min(b, p.end());
                if (s2 - s1 > 1e-6) {
                    Piece c = p.cut(p.local(s1), p.local(s2));
                    c.start = s1;
                    out.add(c);
                }
            }
            return out;
        }
    }

    public final List<Run> runs = new ArrayList<>();
    /** Run to go to after the last one (-1 = park in the siding). */
    public int loopFrom = -1;
    /** Why the trip could not be planned, or null when it is fine. */
    public String problem;

    public boolean ok() {
        return problem == null && !runs.isEmpty();
    }

    public static List<Piece> reverse(List<Piece> pieces) {
        List<Piece> out = new ArrayList<>(pieces.size());
        for (Piece p : pieces) {
            out.add(p.reversed());
        }
        Collections.reverse(out);
        return out;
    }
}
