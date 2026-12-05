package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.*;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.RailNetwork.*;

import java.util.*;

/** Plain Java tests of the railway: curves, finding the way, driving, stopping and keeping distance. */
public class RailTest {
    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) System.exit(1);
    }

    public static void main(String[] a) {
        rotations();
        curves();
        shuttle();
        loop();
        newTrains();
        screens();
        System.out.println("all railway tests passed");
    }

    static boolean near(Vec3 a, Vec3 b) {
        return a.distance(b) < 1e-6;
    }

    /** Models turn the same way entities do: yaw 90 faces west (-x), positive pitch tips the front down. */
    static void rotations() {
        check(near(Quat.euler(90, 0, 0).rotate(new Vec3(0, 0, 1)), new Vec3(-1, 0, 0)), "yaw 90 turns the front to -x");
        check(near(Quat.euler(0, 0, 0).rotate(new Vec3(1, 2, 3)), new Vec3(1, 2, 3)), "no turn keeps a point");
        Vec3 down = Quat.euler(0, 30, 0).rotate(new Vec3(0, 0, 1));
        check(Math.abs(down.y() + 0.5) < 1e-6 && Math.abs(down.z() - Math.sqrt(0.75)) < 1e-6, "pitch 30 tips the front down");
        Vec3 both = Quat.euler(90, 0, 0).mul(Quat.euler(180, 0, 0)).rotate(new Vec3(0, 0, 1));
        check(near(both, Quat.euler(270, 0, 0).rotate(new Vec3(0, 0, 1))), "turning twice adds up");
        check(near(Vec3.ofYaw(90), new Vec3(-1, 0, 0)) && Math.abs(new Vec3(-1, 0, 0).yaw() - 90) < 1e-9, "yaw of a direction and back");
        check(near(new Vec3(0, 0, 1).right(), new Vec3(-1, 0, 0)), "facing south, right is west");
    }

    static void curves() {
        RailCurve straight = new RailCurve(new Vec3(0, 64, 0), 90, new Vec3(100, 64, 0), 90);
        check(straight.isStraight() && Math.abs(straight.length() - 100) < 1e-6, "straight rail is 100 long");
        check(straight.pointAt(25).distance(new Vec3(25, 64, 0)) < 1e-6, "point 25 along a straight rail");
        RailCurve quarter = new RailCurve(new Vec3(100, 64, 0), 0, new Vec3(0, 64, 100), 90);
        double arc = Math.PI * 100 / 2;
        check(Math.abs(quarter.length() - arc) < 0.5, "quarter curve is about as long as a quarter circle (" + quarter.length() + ")");
        double worst = 0;
        for (double d = 0; d <= quarter.length(); d += 1) {
            Vec3 p = quarter.pointAt(d);
            worst = Math.max(worst, Math.abs(Math.hypot(p.x(), p.z()) - 100));
        }
        check(worst < 0.1, "quarter curve stays on the circle (off by " + worst + ")");
        check(quarter.minimumRadius() > 95 && quarter.minimumRadius() < 105, "quarter curve radius about 100");
        RailCurve slope = new RailCurve(new Vec3(0, 64, 0), 90, new Vec3(30, 74, 0), 90);
        check(Math.abs(slope.pointAt(slope.length() / 2).y() - 69) < 1e-6, "slope goes up evenly");
        Vec3 t = quarter.tangentAt(0);
        check(t.z() > 0.99, "curve leaves along the node's direction");
    }

    static TrainSpec spec() {
        TrainSpec s = TrainSpec.placeholder();
        s.cars = 3;
        s.carLength = 18;
        s.maxSpeedKmh = 80;
        return s;
    }

    /** A single line: siding, platform 1, a long way, platform 2. One train goes back and forth. */
    static void shuttle() {
        RailNetwork net = new RailNetwork();
        Node s0 = net.addNode("w", new Vec3(-160, 64, 0), 90);
        Node s1 = net.addNode("w", new Vec3(-80, 64, 0), 90);
        Node p1a = net.addNode("w", new Vec3(0, 64, 0), 90);
        Node p1b = net.addNode("w", new Vec3(80, 64, 0), 90);
        Node p2a = net.addNode("w", new Vec3(600, 64, 0), 90);
        Node p2b = net.addNode("w", new Vec3(680, 64, 0), 90);
        Rail siding = net.connect(s0, s1, RailType.SIDING, 40);
        net.connect(s1, p1a, RailType.NORMAL, 60);
        Rail plat1 = net.connect(p1a, p1b, RailType.PLATFORM, 60);
        net.connect(p1b, p2a, RailType.NORMAL, 80);
        Rail plat2 = net.connect(p2a, p2b, RailType.PLATFORM, 60);
        net.platform(plat1.id).station = "LM1";
        net.platform(plat2.id).station = "LM2";
        Route east = net.addRoute("east");
        east.platforms.add(plat1.id);
        east.platforms.add(plat2.id);
        Route west = net.addRoute("west");
        west.platforms.add(plat2.id);
        west.platforms.add(plat1.id);
        Depot depot = net.addDepot("depot");
        depot.routes.add(east.id);
        depot.routes.add(west.id);
        depot.headwaySeconds = 600;
        net.siding(siding.id).depotId = depot.id;

        TrainSpec spec = spec();
        Simulator sim = new Simulator(net, k -> spec);
        check(sim.check(depot) == null, "shuttle trip can be planned: " + sim.check(depot));
        List<String> log = new ArrayList<>();
        sim.setListener(new Simulator.Listener() {
            @Override
            public void arrived(Train train, Stop stop) {
                log.add(stop.isSiding() ? "siding" : stop.platform.station);
            }
        });
        check(sim.deploy(depot, 0) == 1, "one train in the siding");
        long now = 0;
        double maxSpeed = 0, onPlatform = 0;
        for (int i = 0; i < 20 * 400; i++) {
            now += 50;
            sim.tick(0.05, now);
            for (Train t : sim.trains()) {
                maxSpeed = Math.max(maxSpeed, t.speed());
                var run = t.currentRun();
                if (run.pieces.get(run.pieceIndex(t.head())).rail.type == RailType.PLATFORM) {
                    onPlatform = Math.max(onPlatform, t.speed());
                }
            }
        }
        check(onPlatform <= 60 / 3.6 + 0.2, "slows down for the 60 km/h platform in time (" + onPlatform * 3.6 + " km/h)");
        System.out.println("     stops: " + log);
        check(log.size() >= 4 && log.get(0).equals("LM1") && log.get(1).equals("LM2") && log.get(2).equals("LM2") == false,
                "train runs LM1, LM2 and back");
        check(log.contains("LM1") && Collections.frequency(log, "LM2") >= 2, "shuttle keeps going (repeat)");
        check(maxSpeed <= 80 / 3.6 + 1e-6, "never faster than the speed limit (" + maxSpeed * 3.6 + " km/h)");
        Train t = sim.trains().iterator().next();
        // stops exactly in the middle of the platform
        sim.setListener(new Simulator.Listener() {
            @Override
            public void arrived(Train train, Stop stop) {
                double len = train.spec.totalLength();
                Vec3 head = train.pointBehind(0), tail = train.pointBehind(len);
                double mid = (head.x() + tail.x()) / 2;
                double platMid = stop.platform.station.equals("LM1") ? 40 : 640;
                check(Math.abs(mid - platMid) < 0.05, "train stops centred on " + stop.platform.station + " (" + mid + ")");
            }
        });
        for (int i = 0; i < 20 * 200; i++) {
            now += 50;
            sim.tick(0.05, now);
        }
        List<Simulator.Arrival> arr = sim.arrivals(plat2.id, 3600, 5);
        check(!arr.isEmpty(), "LM2 has an arrival time: " + (arr.isEmpty() ? "-" : (int) arr.get(0).seconds() + " s"));
        // slow server: big steps still end on the mark
        for (int i = 0; i < 10 * 300; i++) {
            now += 100;
            sim.tick(0.1, now);
        }
        check(t.state() != null, "still running with 100 ms steps");
    }

    /**
     * Two depots with new trains, one at each end of a line with two tracks: every headway each
     * sends a new train, which runs its route once and is removed on the destroy track at the
     * other end.
     */
    static void newTrains() {
        RailNetwork net = new RailNetwork();
        // eastbound track (z 0): siding, LM1, LM2, destroy track
        Node[] e = new Node[8];
        double[] ex = {-160, -80, 0, 80, 600, 680, 760, 880};
        for (int i = 0; i < 8; i++) e[i] = net.addNode("w", new Vec3(ex[i], 64, 0), 90);
        Rail sidingE = net.connect(e[0], e[1], RailType.SIDING, 40);
        net.connect(e[1], e[2], RailType.NORMAL, 60);
        Rail lm1e = net.connect(e[2], e[3], RailType.PLATFORM, 60);
        net.connect(e[3], e[4], RailType.NORMAL, 80);
        Rail lm2e = net.connect(e[4], e[5], RailType.PLATFORM, 60);
        net.connect(e[5], e[6], RailType.NORMAL, 60);
        net.connect(e[6], e[7], RailType.DESTROY, 40);
        // westbound track (z 20): siding, LM2, LM1, destroy track
        Node[] w = new Node[8];
        double[] wx = {880, 760, 680, 600, 80, 0, -80, -160};
        for (int i = 0; i < 8; i++) w[i] = net.addNode("w", new Vec3(wx[i], 64, 20), 90);
        Rail sidingW = net.connect(w[0], w[1], RailType.SIDING, 40);
        net.connect(w[1], w[2], RailType.NORMAL, 60);
        Rail lm2w = net.connect(w[2], w[3], RailType.PLATFORM, 60);
        net.connect(w[3], w[4], RailType.NORMAL, 80);
        Rail lm1w = net.connect(w[4], w[5], RailType.PLATFORM, 60);
        net.connect(w[5], w[6], RailType.NORMAL, 60);
        net.connect(w[6], w[7], RailType.DESTROY, 40);
        net.platform(lm1e.id).station = "LM1";
        net.platform(lm2e.id).station = "LM2";
        net.platform(lm1w.id).station = "LM1";
        net.platform(lm2w.id).station = "LM2";
        Route east = net.addRoute("east");
        east.platforms.add(lm1e.id);
        east.platforms.add(lm2e.id);
        Route west = net.addRoute("west");
        west.platforms.add(lm2w.id);
        west.platforms.add(lm1w.id);
        // one depot at each start, each with its own siding and route
        Depot depotE = net.addDepot("west end");
        depotE.spawn = true;
        depotE.headwaySeconds = 50;
        depotE.routes.add(east.id);
        net.siding(sidingE.id).depotId = depotE.id;
        Depot depotW = net.addDepot("east end");
        depotW.spawn = true;
        depotW.headwaySeconds = 50;
        depotW.routes.add(west.id);
        net.siding(sidingW.id).depotId = depotW.id;

        TrainSpec spec = spec();
        Simulator sim = new Simulator(net, k -> spec);
        check(sim.check(depotE) == null && sim.check(depotW) == null,
                "new-train trips can be planned: " + sim.check(depotE) + " / " + sim.check(depotW));
        check(sim.deploy(depotE, 0) == 0, "nothing waits in the sidings");
        Set<Long> seen = new HashSet<>();
        int[] removedOk = {0, 0};
        sim.setListener(new Simulator.Listener() {
            @Override
            public void removed(Train t) {
                double len = t.spec.totalLength();
                var run = t.currentRun();
                RailType head = run.pieces.get(run.pieceIndex(t.head())).rail.type;
                RailType tail = run.pieces.get(run.pieceIndex(t.head() - len + 0.01)).rail.type;
                removedOk[head == RailType.DESTROY && tail == RailType.DESTROY ? 0 : 1]++;
            }
        });
        long now = 0;
        double closest = Double.MAX_VALUE;
        int most = 0;
        boolean predicted = false;
        for (int i = 0; i < 20 * 900; i++) {
            now += 50;
            sim.tick(0.05, now);
            List<Train> list = new ArrayList<>(sim.trains());
            most = Math.max(most, list.size());
            for (Train t : list) {
                seen.add(t.id);
            }
            for (int x = 0; x < list.size(); x++) {
                for (int y = x + 1; y < list.size(); y++) {
                    Train p = list.get(x), q = list.get(y);
                    double len = spec.totalLength();
                    for (double d = 0; d <= len; d += 2) {
                        for (double d2 = 0; d2 <= len; d2 += 2) {
                            closest = Math.min(closest, p.pointBehind(d).distance(q.pointBehind(d2)));
                        }
                    }
                }
            }
            if (i == 20 * 30) {
                for (Simulator.Arrival arr : sim.arrivals(lm2e.id, 3600, 10)) {
                    predicted |= arr.train() == null;
                }
            }
        }
        System.out.println("     " + seen.size() + " trains made, " + removedOk[0] + " removed on the destroy track, at most "
                + most + " at once");
        check(seen.size() >= 34 && seen.size() <= 38, "a new train every 50 s at each end (" + seen.size() + " in 900 s)");
        check(removedOk[0] >= 26 && removedOk[1] == 0, "trains are removed once fully on the destroy track");
        check(most <= 14, "trains don't pile up (" + most + " at most)");
        check(closest > 15, "trains never touch (closest " + Math.round(closest * 10) / 10.0 + " blocks, tracks 20 apart)");
        check(predicted, "PIDS also shows trains that haven't been made yet");
    }

    /** The live door screens: turned the right way, and every layout fits the screen and the displays. */
    static void screens() {
        Vec3 r = new Vec3(0, 0, -1), u = new Vec3(-0.70711, 0.70711, 0).normalize(), n = r.cross(u);
        Quat q = Quat.fromBasis(r, u, n);
        check(near(q.rotate(new Vec3(1, 0, 0)), r) && q.rotate(new Vec3(0, 1, 0)).distance(u) < 1e-6
                && q.rotate(new Vec3(0, 0, 1)).distance(n) < 1e-6, "text turned onto a tilted screen");
        DrmdLayout.Stn a = new DrmdLayout.Stn("LM1", "Tanjong Gateway");
        DrmdLayout.Stn b = new DrmdLayout.Stn("LM2", "Civic Skyline");
        b.changes.add(new String[]{"CTL", "CrossTown Line", "#0095DA"});
        b.changes.add(new String[]{"EWL", "East West Line", "#00953B"});
        b.places = "Civic Square, Skyline Plaza and a very long list of places nobody can read";
        DrmdLayout.Stn c = new DrmdLayout.Stn("LM3", "A Station With A Really Very Long Name Indeed");
        int most = 0;
        boolean fits = true;
        for (String state : new String[]{"map", "arriving", "open", "closing", "warning", "idle"}) {
            for (boolean left : new boolean[]{true, false}) {
                for (int v = 0; v < 3; v++) {
                    DrmdLayout.Data d = new DrmdLayout.Data();
                    d.state = state;
                    d.aheadLeft = left;
                    d.doorsHere = left;
                    d.lineCode = "LML";
                    d.lineName = "Lumina Line";
                    d.dest = c;
                    d.prev = v == 0 ? null : a;
                    d.next = b;
                    d.after = v == 2 ? null : c;
                    d.prev2 = v == 2 ? a : null;
                    List<DrmdLayout.El> els = DrmdLayout.layout(d);
                    most = Math.max(most, els.size());
                    for (DrmdLayout.El e : els) {
                        double w = e.rect ? e.w : e.k * e.u;
                        double y = e.rect ? e.y : e.base;
                        if (e.x < -0.5 || e.x + w > DrmdLayout.W + 0.5 || y < -0.5 || y > DrmdLayout.H) {
                            fits = false;
                            System.out.println("     off the screen: " + state + " " + e);
                        }
                    }
                }
            }
        }
        check(fits, "every screen layout stays on the screen");
        check(most <= 20, "a screen needs at most 20 displays (" + most + ")");
        int w = 0;
        for (char ch : "Civic Skyline".toCharArray()) {
            w += DrmdFont.advance(ch, true);
        }
        check(w == DrmdFont.width("Civic Skyline", true) && w > 200, "text widths in the DRMD font (" + w + " units)");
        // the Doors Closing title blinks slower than the arrows, only changes when they do, and
        // stays on once the bars move (5 s warning + 3 s closing, 2 runs, 1 run of warning, 1 s pause)
        TrainSpec sp = TrainSpec.placeholder();
        sp.doorWarnSeconds = 5;
        sp.doorMoveSeconds = 3;
        sp.closingRepeat = 2;
        sp.closingWarningRuns = 1;
        sp.closingPause = 1;
        boolean together = true, steady = true;
        int titleChanges = 0, arrowChanges = 0;
        for (int tick = 1; tick <= 160; tick++) {
            boolean a0 = sp.closingArrowsRed((tick - 1) / 20.0), a1 = sp.closingArrowsRed(tick / 20.0);
            boolean t0 = sp.closingTitleShown((tick - 1) / 20.0), t1 = sp.closingTitleShown(tick / 20.0);
            if (a0 != a1) {
                arrowChanges++;
            }
            if (t0 != t1 && tick < 100) {
                titleChanges++;
                together &= a0 != a1; // while blinking it changes with the arrows
            }
            if (tick >= 100) {
                steady &= t1;
            }
        }
        check(together && titleChanges >= 6 && steady && sp.closingTitleShown(0),
                "title blinks with every second flash of the arrows, then stays on (" + titleChanges + " changes)");
    }

    /** A circle with two platforms and three trains going round: they must keep their distance. */
    static void loop() {
        RailNetwork net = new RailNetwork();
        double r = 240;
        int n = 8;
        Node[] ring = new Node[n];
        for (int i = 0; i < n; i++) {
            double ang = 2 * Math.PI * i / n;
            Vec3 p = new Vec3(r * Math.cos(ang), 64, r * Math.sin(ang));
            Vec3 tangent = new Vec3(-Math.sin(ang), 0, Math.cos(ang));
            ring[i] = net.addNode("w", p, tangent.yaw());
        }
        Rail[] rails = new Rail[n];
        for (int i = 0; i < n; i++) {
            rails[i] = net.connect(ring[i], ring[(i + 1) % n], i == 2 || i == 6 ? RailType.PLATFORM : RailType.NORMAL, 80);
        }
        net.platform(rails[2].id).station = "CT1";
        net.platform(rails[6].id).station = "CT2";
        Depot depot = net.addDepot("ring");
        Route route = net.addRoute("round");
        route.platforms.add(rails[2].id);
        route.platforms.add(rails[6].id);
        depot.routes.add(route.id);
        depot.headwaySeconds = 20;
        // three sidings branching off node 0, coming from the side the ring arrives from
        for (int k = 0; k < 3; k++) {
            Node far = net.addNode("w", new Vec3(r + 10 + k * 6, 64, -190), 0);
            Node near = net.addNode("w", new Vec3(r + 10 + k * 6, 64, -100), 0);
            Rail sd = net.connect(far, near, RailType.SIDING, 30);
            net.connect(near, ring[0], RailType.NORMAL, 40);
            net.siding(sd.id).depotId = depot.id;
        }
        TrainSpec spec = spec();
        Simulator sim = new Simulator(net, k -> spec);
        String problem = sim.check(depot);
        check(problem == null, "ring trip can be planned: " + problem);
        check(sim.deploy(depot, 0) == 3, "three trains in the sidings");
        long now = 0;
        double closest = Double.MAX_VALUE;
        int stops = 0;
        final int[] count = {0};
        sim.setListener(new Simulator.Listener() {
            @Override
            public void arrived(Train train, Stop stop) {
                count[0]++;
            }
        });
        for (int i = 0; i < 20 * 900; i++) {
            now += 50;
            sim.tick(0.05, now);
            List<Train> ts = new ArrayList<>(sim.trains());
            for (int x = 0; x < ts.size(); x++) {
                for (int y = x + 1; y < ts.size(); y++) {
                    Train ta = ts.get(x), tb = ts.get(y);
                    if (ta.state() == Train.State.PARKED || tb.state() == Train.State.PARKED) continue;
                    double len = spec.totalLength();
                    for (double da = 0; da <= len; da += 6) {
                        for (double db = 0; db <= len; db += 6) {
                            double d = ta.pointBehind(da).distance(tb.pointBehind(db));
                            if (d < closest) {
                                closest = d;
                                if (d < 2) System.out.println("     close at " + now + ": " + ta.id + " " + ta.state() + " " + tb.id + " " + tb.state());
                            }
                        }
                    }
                }
            }
        }
        long running = sim.trains().stream().filter(t -> t.state() != Train.State.PARKED).count();
        check(running == 3, "all three trains left the depot");
        check(count[0] > 20, "trains keep stopping at the platforms (" + count[0] + " stops)");
        check(closest > 2, "trains never touch (closest " + String.format("%.1f", closest) + " blocks)");
        List<Simulator.Arrival> arr = sim.arrivals(rails[2].id, 3600, 5);
        check(arr.size() >= 2, "CT1 shows several next trains: " + arr.stream().map(x -> (int) x.seconds() + "s").toList());
    }
}
