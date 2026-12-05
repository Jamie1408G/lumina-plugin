package nl.jamie1408g.lumina.rail.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything that is built: rail nodes, the rails between them, and what the rails are used for
 * (platforms, sidings), plus the depots and routes that run trains over them. Like the data of the
 * MTR mod's Railway Dashboard. Plain Java; saving and loading is done by the plugin.
 */
public final class RailNetwork {

    /** What a rail is for. DESTROY: a train that has run onto it with its whole length is removed. */
    public enum RailType { NORMAL, PLATFORM, SIDING, DESTROY }

    /** Which side of a platform rail (looking from node A to node B) the platform is on. */
    public enum Side {
        LEFT, RIGHT, BOTH;

        public boolean has(boolean right) {
            return this == BOTH || (right ? this == RIGHT : this == LEFT);
        }
    }

    /** A point the rails connect to. The yaw is its direction (a node has no front or back). */
    public static final class Node {
        public final long id;
        public final String world;
        public final Vec3 pos;
        public final double yaw;
        final List<Rail> rails = new ArrayList<>(4);

        public Node(long id, String world, Vec3 pos, double yaw) {
            this.id = id;
            this.world = world;
            this.pos = pos;
            this.yaw = ((yaw % 180) + 180) % 180; // a direction, not a facing
        }

        public List<Rail> rails() {
            return Collections.unmodifiableList(rails);
        }
    }

    /** A rail from node a to node b. */
    public static final class Rail {
        public final long id;
        public final Node a;
        public final Node b;
        public RailType type;
        /** Speed limit in km/h (blocks are metres). */
        public int speed;
        public final RailCurve curve;
        /** Which side of its node each end leaves from (+1 or -1), for joining rails at junctions. */
        final int sideA;
        final int sideB;

        Rail(long id, Node a, Node b, RailType type, int speed) {
            this.id = id;
            this.a = a;
            this.b = b;
            this.type = type;
            this.speed = speed;
            this.curve = new RailCurve(a.pos, a.yaw, b.pos, b.yaw);
            Vec3 axisA = Vec3.ofYaw(a.yaw);
            Vec3 axisB = Vec3.ofYaw(b.yaw);
            this.sideA = curve.directionAtA().dot(axisA) >= 0 ? 1 : -1;
            this.sideB = curve.directionAtB().mul(-1).dot(axisB) >= 0 ? 1 : -1;
        }

        public double length() {
            return curve.length();
        }

        public String world() {
            return a.world;
        }

        public Node other(Node n) {
            return n == a ? b : a;
        }

        /** Speed limit in blocks per second. */
        public double speedBps() {
            return speed / 3.6;
        }

        int sideAt(Node n) {
            return n == a ? sideA : sideB;
        }
    }

    /** A platform rail: trains stop here. Belongs to a station code from network.yml (LM2, CT1...). */
    public static final class Platform {
        public final long railId;
        public String station = "";
        public String name = "";
        public int dwellSeconds = 25;
        public Side side = Side.BOTH;
        public boolean psd;
        /** psd (full height screen doors) or apg (half height platform gates). */
        public String psdType = "psd";
        /** Distance from the middle of the track to the middle of the platform screen doors, in blocks. */
        public double psdOffset = 2.0;

        public Platform(long railId) {
            this.railId = railId;
        }
    }

    /** A siding rail: one train parks here and belongs to a depot. */
    public static final class Siding {
        public final long railId;
        public long depotId;

        public Siding(long railId) {
            this.railId = railId;
        }
    }

    /** A route: the platforms a train stops at, in order (one direction of a line). */
    public static final class Route {
        public final long id;
        public String name = "";
        /** Line code from network.yml (LML, CTL...), for its name and colour. */
        public String line = "";
        /** Shown on the train and the PIDS; empty = the station of the last platform. */
        public String destination = "";
        public final List<Long> platforms = new ArrayList<>();

        public Route(long id) {
            this.id = id;
        }
    }

    /** A depot: sends trains from its sidings over its routes, one every headway. */
    public static final class Depot {
        public final long id;
        public String name = "";
        public final List<Long> routes = new ArrayList<>();
        public int headwaySeconds = 180;
        public String trainType = "";
        public boolean enabled = true;
        /** Keep running the routes over and over instead of going back to the siding after each round. */
        public boolean repeat = true;
        /**
         * New trains: every headway a new train starts from a siding of the depot for each of its
         * routes, runs that route once and is removed on a destroy track after the last stop. No
         * trains wait in the sidings, so any headway works whatever the number of sidings.
         */
        public boolean spawn;

        public Depot(long id) {
            this.id = id;
        }
    }

    private final Map<Long, Node> nodes = new LinkedHashMap<>();
    private final Map<Long, Rail> rails = new LinkedHashMap<>();
    private final Map<Long, Platform> platforms = new LinkedHashMap<>();
    private final Map<Long, Siding> sidings = new LinkedHashMap<>();
    private final Map<Long, Route> routes = new LinkedHashMap<>();
    private final Map<Long, Depot> depots = new LinkedHashMap<>();
    private long nextId = 1;
    /** Goes up on every change, so caches (paths, PSDs) know when to rebuild. */
    private long version;

    public long version() {
        return version;
    }

    public void changed() {
        version++;
    }

    public long nextId() {
        return nextId;
    }

    public void setNextId(long nextId) {
        this.nextId = Math.max(this.nextId, nextId);
    }

    private long newId() {
        return nextId++;
    }

    // ------------------------------------------------------------ nodes and rails

    public Node addNode(String world, Vec3 pos, double yaw) {
        return putNode(newId(), world, pos, yaw);
    }

    public Node putNode(long id, String world, Vec3 pos, double yaw) {
        Node n = new Node(id, world, pos, yaw);
        nodes.put(id, n);
        setNextId(id + 1);
        changed();
        return n;
    }

    public Node node(long id) {
        return nodes.get(id);
    }

    public Collection<Node> nodes() {
        return Collections.unmodifiableCollection(nodes.values());
    }

    /** The node within maxDistance of a point (same world), or null. */
    public Node nodeNear(String world, Vec3 p, double maxDistance) {
        Node best = null;
        double bestD = maxDistance;
        for (Node n : nodes.values()) {
            if (!n.world.equals(world)) {
                continue;
            }
            double d = n.pos.distance(p);
            if (d <= bestD) {
                bestD = d;
                best = n;
            }
        }
        return best;
    }

    /** Joins two nodes. Returns null when they are the same, already joined, in different worlds or too close. */
    public Rail connect(Node a, Node b, RailType type, int speed) {
        if (a == null || b == null || a == b || !a.world.equals(b.world)) {
            return null;
        }
        if (railBetween(a, b) != null) {
            return null;
        }
        if (a.pos.sub(b.pos).horizontalLength() < 0.9) {
            return null;
        }
        return putRail(newId(), a, b, type, speed);
    }

    public Rail putRail(long id, Node a, Node b, RailType type, int speed) {
        Rail r = new Rail(id, a, b, type, speed);
        rails.put(id, r);
        a.rails.add(r);
        b.rails.add(r);
        setNextId(id + 1);
        if (type == RailType.PLATFORM) {
            platforms.computeIfAbsent(id, Platform::new);
        } else if (type == RailType.SIDING) {
            sidings.computeIfAbsent(id, Siding::new);
        }
        changed();
        return r;
    }

    public Rail rail(long id) {
        return rails.get(id);
    }

    public Collection<Rail> rails() {
        return Collections.unmodifiableCollection(rails.values());
    }

    public Rail railBetween(Node a, Node b) {
        for (Rail r : a.rails) {
            if (r.other(a) == b) {
                return r;
            }
        }
        return null;
    }

    public void removeRail(Rail r) {
        if (r == null || rails.remove(r.id) == null) {
            return;
        }
        r.a.rails.remove(r);
        r.b.rails.remove(r);
        platforms.remove(r.id);
        sidings.remove(r.id);
        for (Route route : routes.values()) {
            route.platforms.remove(r.id);
        }
        changed();
    }

    /** Removes a node and every rail on it. */
    public void removeNode(Node n) {
        if (n == null) {
            return;
        }
        for (Rail r : new ArrayList<>(n.rails)) {
            removeRail(r);
        }
        nodes.remove(n.id);
        changed();
    }

    /** Removes nodes with no rails left. */
    public int removeLooseNodes() {
        int removed = 0;
        for (Node n : new ArrayList<>(nodes.values())) {
            if (n.rails.isEmpty()) {
                nodes.remove(n.id);
                removed++;
            }
        }
        if (removed > 0) {
            changed();
        }
        return removed;
    }

    /** Changes a rail's use. Platforms and sidings get their settings; other settings are dropped. */
    public void setType(Rail r, RailType type) {
        r.type = type;
        if (type != RailType.PLATFORM) {
            platforms.remove(r.id);
            for (Route route : routes.values()) {
                route.platforms.remove(r.id);
            }
        } else {
            platforms.computeIfAbsent(r.id, Platform::new);
        }
        if (type != RailType.SIDING) {
            sidings.remove(r.id);
        } else {
            sidings.computeIfAbsent(r.id, Siding::new);
        }
        changed();
    }

    /**
     * Splits a rail at a distance from its node a, putting a new node there (pointing along the rail).
     * Returns the new node, or null if the point is too close to an end.
     */
    public Node split(Rail r, double d) {
        if (d < 1 || d > r.length() - 1) {
            return null;
        }
        Vec3 p = r.curve.pointAt(d);
        Vec3 t = r.curve.tangentAt(d);
        Node mid = addNode(r.world(), p, new Vec3(t.x(), 0, t.z()).yaw());
        RailType type = r.type;
        int speed = r.speed;
        removeRail(r);
        putRail(newId(), r.a, mid, type == RailType.NORMAL ? type : RailType.NORMAL, speed);
        putRail(newId(), mid, r.b, type == RailType.NORMAL ? type : RailType.NORMAL, speed);
        return mid;
    }

    /** The rail passing closest to a point (within maxDistance), with the distance along it. */
    public record Hit(Rail rail, double along, double distance) {
    }

    public Hit railNear(String world, Vec3 p, double maxDistance) {
        Hit best = null;
        for (Rail r : rails.values()) {
            if (!r.world().equals(world)) {
                continue;
            }
            // quick reject with the bounding box of the end points plus the curve's bulge
            double len = r.length();
            Vec3 mid = r.curve.pointAt(len / 2);
            if (mid.distance(p) > len / 2 + maxDistance + len * 0.3) {
                continue;
            }
            double step = Math.max(0.25, Math.min(1, len / 64));
            for (double d = 0; d <= len + 1e-9; d += step) {
                double dist = r.curve.pointAt(d).distance(p);
                if (dist <= maxDistance && (best == null || dist < best.distance)) {
                    best = new Hit(r, d, dist);
                }
            }
        }
        return best;
    }

    // ------------------------------------------------------------ platforms, sidings, routes, depots

    public Platform platform(long railId) {
        return platforms.get(railId);
    }

    public Collection<Platform> platforms() {
        return Collections.unmodifiableCollection(platforms.values());
    }

    public void putPlatform(Platform p) {
        platforms.put(p.railId, p);
    }

    /** Platforms of a station code (LM2), in the order they were made. */
    public List<Platform> platformsOf(String stationCode) {
        List<Platform> list = new ArrayList<>();
        for (Platform p : platforms.values()) {
            if (p.station.equalsIgnoreCase(stationCode)) {
                list.add(p);
            }
        }
        return list;
    }

    /** The destroy tracks in a world. */
    public List<Rail> destroyRails(String world) {
        List<Rail> out = new ArrayList<>();
        for (Rail r : rails.values()) {
            if (r.type == RailType.DESTROY && r.world().equals(world)) {
                out.add(r);
            }
        }
        return out;
    }

    public Siding siding(long railId) {
        return sidings.get(railId);
    }

    public Collection<Siding> sidings() {
        return Collections.unmodifiableCollection(sidings.values());
    }

    public void putSiding(Siding s) {
        sidings.put(s.railId, s);
    }

    public List<Siding> sidingsOf(long depotId) {
        List<Siding> list = new ArrayList<>();
        for (Siding s : sidings.values()) {
            if (s.depotId == depotId) {
                list.add(s);
            }
        }
        return list;
    }

    public Route addRoute(String name) {
        Route r = new Route(newId());
        r.name = name;
        routes.put(r.id, r);
        changed();
        return r;
    }

    public void putRoute(Route r) {
        routes.put(r.id, r);
        setNextId(r.id + 1);
    }

    public Route route(long id) {
        return routes.get(id);
    }

    public Collection<Route> routes() {
        return Collections.unmodifiableCollection(routes.values());
    }

    public void removeRoute(Route r) {
        routes.remove(r.id);
        for (Depot d : depots.values()) {
            d.routes.remove(r.id);
        }
        changed();
    }

    public Depot addDepot(String name) {
        Depot d = new Depot(newId());
        d.name = name;
        depots.put(d.id, d);
        changed();
        return d;
    }

    public void putDepot(Depot d) {
        depots.put(d.id, d);
        setNextId(d.id + 1);
    }

    public Depot depot(long id) {
        return depots.get(id);
    }

    public Collection<Depot> depots() {
        return Collections.unmodifiableCollection(depots.values());
    }

    public void removeDepot(Depot d) {
        depots.remove(d.id);
        for (Siding s : sidings.values()) {
            if (s.depotId == d.id) {
                s.depotId = 0;
            }
        }
        changed();
    }
}
