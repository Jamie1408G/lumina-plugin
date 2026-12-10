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
        marking();
        doorSides();
        wuhanParts();
        plugDoors();
        sight();
        boards();
        smoothStops();
        System.out.println("all railway tests passed");
    }

    /**
     * Lines of sight through blocks (cars behind walls aren't drawn): a wall in between hides, a gap
     * in it doesn't, the blocks the eye and the car are in don't count, and lines that just pass a
     * corner aren't blocked by the blocks beside them.
     */
    static void sight() {
        // a wall at x = 5 (y 0-9, z -10 to 10) with a 1-block hole at y 2, z 0
        Sight.Blocks wall = (x, y, z) -> x == 5 && y >= 0 && y < 10 && z >= -10 && z <= 10 && !(y == 2 && z == 0);
        Vec3 eye = new Vec3(0.5, 2.5, 0.5);
        check(!Sight.clear(eye, new Vec3(10.5, 4.5, 3.5), wall), "a wall between the eye and a car hides it");
        check(Sight.clear(eye, new Vec3(10.5, 2.5, 0.5), wall), "a line through the hole in the wall sees it");
        check(Sight.clear(eye, new Vec3(-10.5, 6.5, -8.5), wall), "nothing in the way the other side");
        check(Sight.clear(eye, new Vec3(10.5, 30.5, 0.5), wall), "over the top of the wall (a line rising past it)");
        check(Sight.clear(new Vec3(5.5, 5.5, 5.5), new Vec3(5.5, 6.5, 5.5), wall), "the blocks the ends are in don't count");
        check(!Sight.clear(new Vec3(4.5, 5.5, 5.5), new Vec3(6.5, 5.5, 5.5), wall), "one solid block in between hides");
        // a line along a row of blocks just beside it (y 3 solid; line at y 2.9) isn't blocked
        Sight.Blocks floor = (x, y, z) -> y == 3;
        check(Sight.clear(new Vec3(0.2, 2.9, 0.2), new Vec3(30.7, 2.9, 7.3), floor), "a line just under a ceiling isn't blocked by it");
        check(!Sight.clear(new Vec3(0.2, 2.5, 0.2), new Vec3(30.7, 4.5, 7.3), floor), "a line through the ceiling is");
        // the same answer both ways
        java.util.Random rnd = new java.util.Random(7);
        Sight.Blocks noise = (x, y, z) -> ((x * 73856093) ^ (y * 19349663) ^ (z * 83492791)) % 11 == 0;
        int same = 0;
        for (int i = 0; i < 2000; i++) {
            Vec3 a = new Vec3(rnd.nextDouble() * 40 - 20, rnd.nextDouble() * 20, rnd.nextDouble() * 40 - 20);
            Vec3 b = new Vec3(rnd.nextDouble() * 40 - 20, rnd.nextDouble() * 20, rnd.nextDouble() * 40 - 20);
            if (Sight.clear(a, b, noise) == Sight.clear(b, a, noise)) {
                same++;
            }
        }
        check(same >= 1990, "a line is seen the same both ways (" + same + " of 2000)");
    }

    /** Marking a platform across pieces of track: one line of track is joined into one rail first. */
    static void marking() {
        RailNetwork net = new RailNetwork();
        Node n0 = net.addNode("w", new Vec3(0, 64, 0), 90);
        Node n1 = net.addNode("w", new Vec3(30, 64, 0), 90);
        Node n2 = net.addNode("w", new Vec3(60, 64, 0), 90);
        Rail r1 = net.connect(n0, n1, RailType.NORMAL, 80);
        Rail r2 = net.connect(n2, n1, RailType.NORMAL, 60); // laid the other way round
        Stretch s = net.stretch(r1, r2, 64);
        check(s != null && s.rails().size() == 2 && s.start() == n0 && s.end() == n2, "two pieces of a straight track are one stretch");
        check(Math.abs(s.length() - 60) < 1e-6, "the stretch is 60 long");
        check(Math.abs(s.position(r2, 10) - 50) < 1e-6 && Math.abs(s.position(r1, 10) - 10) < 1e-6, "positions along the stretch");
        Rail one = net.join(s, 0.2);
        check(one != null && Math.abs(one.length() - 60) < 1e-6 && net.rails().size() == 1 && net.nodes().size() == 2,
                "a straight track in pieces becomes one rail");
        check(one.speed == 60, "the joined rail keeps the lowest speed limit");
        Hit h = net.nearestOn(one, new Vec3(42.3, 64.2, 0.4));
        check(Math.abs(h.along() - 42.3) < 0.11, "nearest point on a rail (" + h.along() + ")");

        // a curve laid in two pieces joins up again
        RailNetwork net2 = new RailNetwork();
        Node c0 = net2.addNode("w", new Vec3(100, 64, 0), 0);
        Node c1 = net2.addNode("w", new Vec3(0, 64, 100), 90);
        Rail quarter = net2.connect(c0, c1, RailType.NORMAL, 80);
        double before = quarter.length();
        net2.split(quarter, before / 2);
        Rail any = net2.rails().iterator().next();
        Rail other = null;
        for (Rail r : net2.rails()) {
            if (r != any) other = r;
        }
        Stretch cs = net2.stretch(any, other, 64);
        check(cs != null && cs.rails().size() == 2, "a curve in two pieces is one stretch");
        Rail curve = net2.join(cs, 0.2);
        check(curve != null && Math.abs(curve.length() - before) < 0.05, "a curve in two pieces becomes one rail again");

        // a straight part and then a bend can't become one rail: nothing changes
        RailNetwork net3 = new RailNetwork();
        Node b0 = net3.addNode("w", new Vec3(0, 64, 0), 90);
        Node b1 = net3.addNode("w", new Vec3(40, 64, 0), 90);
        Node b2 = net3.addNode("w", new Vec3(70, 64, 30), 0);
        Rail st = net3.connect(b0, b1, RailType.NORMAL, 80);
        Rail bend = net3.connect(b1, b2, RailType.NORMAL, 80);
        Stretch bs = net3.stretch(st, bend, 64);
        check(bs != null && net3.join(bs, 0.2) == null && net3.rails().size() == 2 && net3.nodes().size() == 3,
                "straight then bend stays two rails");
        // with a switch in between it isn't one stretch
        Node sw = net3.addNode("w", new Vec3(70, 64, -30), 0);
        net3.connect(b1, sw, RailType.NORMAL, 80);
        check(net3.stretch(st, bend, 64) == null, "no stretch through a switch");

        // two rails leaving a node the same way (a V) aren't one line
        RailNetwork net4 = new RailNetwork();
        Node v = net4.addNode("w", new Vec3(0, 64, 0), 90);
        Node va = net4.addNode("w", new Vec3(-40, 64, 10), 90);
        Node vb = net4.addNode("w", new Vec3(-40, 64, -10), 90);
        Rail ra = net4.connect(v, va, RailType.NORMAL, 80);
        Rail rb = net4.connect(v, vb, RailType.NORMAL, 80);
        check(net4.stretch(ra, rb, 64) == null, "a V is not one line of track");
    }

    /**
     * Every T251 door leaf and door lamp in railway.yml has the role of the side it ends up on in the
     * train: the side in its model's name (door_<front|rear>_<left|right>_<a|b>, lamps_..._left), the
     * other side when the part is turned round (yaw 180); and a door leaf slides the way its name says
     * (a: to the front, +; b: to the back, -).
     */
    static void doorSides() {
        String yml;
        try {
            yml = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/main/resources/railway.yml")));
        } catch (java.io.IOException e) {
            check(false, "read railway.yml: " + e);
            return;
        }
        java.util.regex.Pattern line = java.util.regex.Pattern.compile(
                "model: \"smrt_t251:t251/mtr/(door_(?:front|rear)_(left|right)_([ab])|lamps_(?:closing|lit)_(left))\",[^}]*?role: (door|lamp|closing)-(left|right)([+-]?)");
        Map<String, Integer> checked = new HashMap<>();
        for (String l : yml.split("\n")) {
            java.util.regex.Matcher m = line.matcher(l);
            if (!m.find()) {
                continue;
            }
            String model = m.group(1);
            boolean door = m.group(2) != null;
            boolean modelLeft = (door ? m.group(2) : m.group(4)).equals("left");
            boolean turned = l.contains("yaw: 180");
            boolean left = modelLeft != turned;
            String cars = l.replaceAll(".*cars: (\\w+).*", "$1");
            String where = cars + " car, " + model + (turned ? " turned round" : "") + ": " + l.trim().replaceAll("\\s*#.*", "");
            check(m.group(6).equals(left ? "left" : "right"), where + " is on the train's " + (left ? "left" : "right"));
            check(door == m.group(5).equals("door"), where + ": a door leaf's role is door-..., a lamp's is not");
            if (door) {
                check(m.group(7).equals(m.group(3).equals("a") != turned ? "+" : "-"), where + " slides the way its name says");
            }
            checked.merge(cars, 1, Integer::sum);
        }
        // 8 door leaves and 8 lamps (lit, flashing) per car
        check(checked.getOrDefault("front", 0) == 16 && checked.getOrDefault("middle", 0) == 16 && checked.getOrDefault("back", 0) == 16,
                "door leaves and lamps of every car checked " + checked);
    }

    /**
     * The Wuhan trains (lumina_wuhan pack): a door leaf <car>_door_<left|right>_<pos|neg> has role
     * door-<left|right><+|->, a door lamp <car>_lamp_<side>[_lit] role lamp-<side>, every car has the DRMD screens and
     * the T251's door lamps (lamp-/closing-<side> at both doors, yaw 180 on the right) and indicator, head and tail lights
     * light-front / light-rear, the far look role far; every part is on the car its name says, made at a
     * quarter size (scale 4, y 1.75).
     */
    static void wuhanParts() {
        String yml;
        try {
            yml = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/main/resources/railway.yml")));
        } catch (java.io.IOException e) {
            check(false, "read railway.yml: " + e);
            return;
        }
        java.util.regex.Pattern line = java.util.regex.Pattern.compile(
                "model: \"lumina_wuhan:(e11s|l11s)/(front|middle|back)_(\\w+)\", cars: (\\w+)(?:, role: ([\\w+-]+))?");
        Map<String, Integer> doors = new HashMap<>();
        for (String l : yml.split("\n")) {
            java.util.regex.Matcher m = line.matcher(l);
            if (!m.find()) {
                continue;
            }
            String train = m.group(1), car = m.group(2), name = m.group(3), role = m.group(5) == null ? "" : m.group(5);
            String where = train + " " + car + "_" + name;
            check(car.equals(m.group(4)), where + " is on the " + car + " car");
            check(l.contains("scale: 4, y: 1.75"), where + " is made at a quarter size");
            String want;
            java.util.regex.Matcher d = java.util.regex.Pattern.compile("door_(left|right)_(pos|neg)").matcher(name);
            java.util.regex.Matcher lamp = java.util.regex.Pattern.compile("lamp_(left|right)(_lit)?").matcher(name);
            if (d.matches()) {
                want = "door-" + d.group(1) + (d.group(2).equals("pos") ? "+" : "-");
                doors.merge(train + " " + car, 1, Integer::sum);
            } else if (lamp.matches()) {
                want = "lamp-" + lamp.group(1);
            } else if (name.equals("light_front_lit")) {
                want = "light-front";
            } else if (name.equals("light_rear_lit")) {
                want = "light-rear";
            } else if (name.equals("far")) {
                want = "far";
            } else {
                want = "";
            }
            check(role.equals(want), where + " has role " + (want.isEmpty() ? "(none)" : want) + ", not " + role);
        }
        for (String t : new String[] {"e11s", "l11s"}) {
            for (String c : new String[] {"front", "middle", "back"}) {
                check(doors.getOrDefault(t + " " + c, 0) == 4, t + " " + c + " car has its 4 door leaf models " + doors);
                check(yml.contains("{item: structure_void, model: screen, role: screen, cars: " + c + ", brightness: 15}  # drmd screens (live)"),
                        t + " " + c + " car has the DRMD screens");
                for (String z : new String[] {"2.5", "-2.5"}) {
                    for (String side : new String[] {"left", "right"}) {
                        String yaw = side.equals("right") ? ", yaw: 180" : "";
                        check(yml.contains("model: \"lumina_wuhan:" + t + "/door_lamps_lit\", cars: " + c + ", z: " + z + yaw + ", role: lamp-" + side + ",")
                                && yml.contains("model: \"lumina_wuhan:" + t + "/door_lamps_closing\", cars: " + c + ", z: " + z + yaw + ", role: closing-" + side + ","),
                                t + " " + c + " car has the T251's door lamps at " + z + " " + side);
                    }
                }
                check(yml.contains("model: \"lumina_wuhan:" + t + "/indicator\", cars: " + c + ", role: indicator,"), t + " " + c + " car has the indicator");
            }
        }
    }

    /** Plug doors: out of the body at the start of the slide, all the way out from door-plug-at, never with 0. */
    static void plugDoors() {
        TrainSpec s = new TrainSpec("plug");
        check(s.plugOut(0.5) == 0, "no door-plug: the leaves only slide");
        s.doorPlug = 0.066;
        s.doorPlugAt = 0.08;
        check(s.plugOut(0) == 0, "shut: in the body");
        check(Math.abs(s.plugOut(0.04) - 0.033) < 1e-9, "half way out at half of door-plug-at (" + s.plugOut(0.04) + ")");
        check(s.plugOut(0.08) == 0.066 && s.plugOut(1) == 0.066, "all the way out from door-plug-at on");
    }

    /** Text displays per train screen (LiveScreens.POOL). */
    static final int LIVE_POOL = 24;

    /** A board of 8 rows, all with a train, a subtitle and a station pill: the most it draws. */
    static DrmdLayout.Board fullBoard() {
        DrmdLayout.Board b = new DrmdLayout.Board();
        b.code = "LM2";
        b.name = "Civic Skyline";
        b.subtitle = "Platform A";
        b.clock = "12:00";
        b.rows = 8;
        for (int i = 0; i < 8; i++) {
            b.departures.add(new DrmdLayout.Departure("LML", 0x7B00B5, "Bukit Simei", false, i + " min", false));
        }
        return b;
    }

    /** Departure boards: everything on the board, few displays, long names cut short. */
    static void boards() {
        DrmdLayout.Board b = new DrmdLayout.Board();
        b.code = "LM2";
        b.name = "Civic Skyline";
        b.color = 0x7B00B5;
        b.clock = "23:17";
        b.subtitle = "Platform A \u00b7 To Bukit Simei";
        b.rows = 4;
        b.departures.add(new DrmdLayout.Departure("LML", 0x7B00B5, "Bukit Simei", false, "Boarding", true));
        b.departures.add(new DrmdLayout.Departure("CTL", 0xF08C00, "A very long destination name that does not fit on the board at all", false, "12 min", false));
        b.departures.add(new DrmdLayout.Departure("LML", 0x7B00B5, "Terminates here", true, "4 min", false));
        List<DrmdLayout.El> els = DrmdLayout.board(b);
        int h = DrmdLayout.boardHeight(4);
        check(els.size() <= 18, "a board of 4 rows is at most 18 displays (" + els.size() + ")");
        int max = DrmdLayout.board(fullBoard()).size();
        check(max <= 32, "a full board (8 rows) fits its 32 displays (" + max + ")");
        boolean inside = true, cut = false;
        for (DrmdLayout.El e : els) {
            double right = e.rect ? e.x + e.w : e.x + e.k * e.u;
            double bottom = e.rect ? e.y + e.h : e.base;
            inside &= e.x >= -0.01 && right <= DrmdLayout.W + 0.01 && bottom <= h + 0.01;
            cut |= e.text().contains("\u2026");
        }
        check(inside, "everything on the board is on its canvas");
        check(cut, "a destination too long is cut short");
        b.departures.clear();
        boolean none = false;
        for (DrmdLayout.El e : DrmdLayout.board(b)) {
            none |= e.text().contains(b.none);
        }
        check(none, "an empty board says no trains are coming");
    }

    /**
     * Brake blending and flare-out: power and brakes change no faster than the jerk limit (three
     * times that only when it has to brake harder than planned), the brakes ease off before the
     * train stops, it never brakes harder than 1.5 times the service brake, and it still stops
     * exactly on its mark.
     */
    static void smoothStops() {
        TrainSpec spec = spec();
        check(Math.abs(spec.stopDistance(spec.stopSpeed(37.5)) - 37.5) < 0.01, "stopping speed and distance match");
        check(spec.stopDistance(2.5) > 2.5 * 2.5 / (2 * spec.deceleration), "flaring takes a bit longer to stop");
        check(Math.abs(spec.brakeAt(0) - spec.flareBrake) < 1e-9 && spec.brakeAt(20) == spec.deceleration, "brakes ease off when slow");
        boolean shorter = true;
        for (double level = 0.2; level < 6; level += 0.1) {
            for (double v = 0.5; v < 25; v += 0.5) {
                shorter &= spec.stopDistance(v, level + 0.1) <= spec.stopDistance(v, level) + 1e-9;
            }
        }
        check(shorter, "braking harder always stops sooner");
        smoothRun(spec, true);
        // whatever speeds are set in the menu: no stopping short and crawling, no jolts
        double[][] rates = {{1.1, 1.2, 0.8}, {1.5, 1.5, 0.8}, {1.2, 2.0, 0.8}, {2.0, 1.0, 0.8}, {1.0, 3.0, 0.8},
                {3.0, 3.0, 0.8}, {0.5, 0.4, 0.2}, {1.0, 1.0, 0.3}, {2.0, 2.0, 0.3}, {1.0, 1.0, 3.0}, {3.0, 3.0, 3.0}};
        for (double[] r : rates) {
            TrainSpec other = spec();
            other.acceleration = r[0];
            other.deceleration = r[1];
            other.jerk = r[2];
            smoothRun(other, false);
        }
    }

    /** A train from the depot to two platforms: how smoothly it drives and stops. */
    static void smoothRun(TrainSpec spec, boolean verbose) {
        RailNetwork net = new RailNetwork();
        Node s0 = net.addNode("w", new Vec3(-160, 64, 0), 90);
        Node s1 = net.addNode("w", new Vec3(-80, 64, 0), 90);
        Node p1a = net.addNode("w", new Vec3(0, 64, 0), 90);
        Node p1b = net.addNode("w", new Vec3(80, 64, 0), 90);
        Node p2a = net.addNode("w", new Vec3(700, 64, 0), 90);
        Node p2b = net.addNode("w", new Vec3(780, 64, 0), 90);
        Rail siding = net.connect(s0, s1, RailType.SIDING, 40);
        net.connect(s1, p1a, RailType.NORMAL, 80);
        Rail plat1 = net.connect(p1a, p1b, RailType.PLATFORM, 80);
        net.connect(p1b, p2a, RailType.NORMAL, 80);
        Rail plat2 = net.connect(p2a, p2b, RailType.PLATFORM, 80);
        net.platform(plat1.id).station = "LM1";
        net.platform(plat2.id).station = "LM2";
        Route east = net.addRoute("east");
        east.platforms.add(plat1.id);
        east.platforms.add(plat2.id);
        Depot depot = net.addDepot("depot");
        depot.routes.add(east.id);
        depot.headwaySeconds = 600;
        net.siding(siding.id).depotId = depot.id;
        Simulator sim = new Simulator(net, k -> spec);
        List<double[]> stopsAt = new ArrayList<>();
        sim.setListener(new Simulator.Listener() {
            @Override
            public void arrived(Train train, Stop stop) {
                if (!stop.isSiding()) {
                    stopsAt.add(new double[]{train.head(), stop.at});
                }
            }
        });
        sim.deploy(depot, 0);
        long now = 0;
        double lastA = 0, lastV = 0, worstJerk = 0, hardest = 0, lastBrake = 0, top = 0, slow = 0, slowest = 0;
        int over = 0, steps = 0, halts = 0;
        boolean wasRunning = false;
        for (int i = 0; i < 20 * 150; i++) {
            now += 50;
            sim.tick(0.05, now);
            Train t = sim.trains().iterator().next();
            boolean running = t.state() == Train.State.RUNNING;
            if (running && wasRunning) {
                double jerk = Math.abs(t.acceleration() - lastA) / 0.05;
                worstJerk = Math.max(worstJerk, jerk);
                if (jerk > spec.jerk * 1.01) {
                    over++;
                }
                steps++;
                hardest = Math.min(hardest, t.acceleration());
                if (t.speed() < 0.4 && t.speed() < lastV && t.acceleration() < 0) {
                    lastBrake = t.acceleration();
                }
                if (t.speed() == 0 && lastV > 0) {
                    halts++;
                }
            }
            slow = running && t.speed() < 1 ? slow + 0.05 : 0;
            slowest = Math.max(slowest, slow);
            top = Math.max(top, t.speed());
            lastA = t.acceleration();
            lastV = t.speed();
            wasRunning = running;
        }
        String rates = verbose ? "" : String.format(" [%.1f up, %.1f down, jerk %.1f]", spec.acceleration, spec.deceleration, spec.jerk);
        check(stopsAt.size() >= 2, "the train stops at both platforms (" + stopsAt.size() + ")" + rates);
        boolean exact = true;
        for (double[] a : stopsAt) {
            exact &= Math.abs(a[0] - a[1]) < 1e-3;
        }
        check(exact && halts == 0, "and exactly on its marks, without standing still before them" + rates);
        check(slowest < 4, "no crawling up to the mark (" + String.format("%.1f", slowest) + " s below 1 m/s)" + rates);
        check(top > (spec.acceleration >= 1 ? 70 : 55) / 3.6, "it gets up to speed on the long stretch (" + Math.round(top * 3.6) + " km/h)" + rates);
        check(worstJerk <= spec.jerk * 3 + 0.01, "power and brakes never change faster than 3x the jerk limit ("
                + String.format("%.2f", worstJerk) + " m/s3)" + rates);
        check(over <= steps / 50, "and nearly always within it (" + over + " of " + steps + " steps over)" + rates);
        check(hardest >= -1.1 * spec.deceleration, "brakes no harder than the service brake, give or take 10% ("
                + String.format("%.2f", hardest) + ")" + rates);
        check(lastBrake > -(spec.flareBrake + 0.15), "the brakes have eased off when it stops ("
                + String.format("%.2f", lastBrake) + " m/s2)" + rates);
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
        check(closest > 5, "trains never touch (closest " + Math.round(closest * 10) / 10.0 + " blocks; 4 blocks kept behind a train)");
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
                        double l0 = e.x, r0 = e.x + (e.rect ? e.w : e.k * e.u);
                        double y = e.rect ? e.y : e.base;
                        if (e.moving.equals("cover-w")) {
                            r0 = e.x + Math.max(e.from, e.to);     // stretched from its left edge
                        } else if (e.moving.equals("cover-r")) {
                            l0 = Math.min(e.from, e.to);            // its left edge moves, the right stays
                            r0 = e.w;
                        }
                        if (l0 < -0.5 || r0 > DrmdLayout.W + 0.5 || y < -0.5 || y > DrmdLayout.H) {
                            fits = false;
                            System.out.println("     off the screen: " + state + " " + e);
                        }
                    }
                }
            }
        }
        check(fits, "every screen layout stays on the screen");
        check(most <= LIVE_POOL, "a screen needs at most " + LIVE_POOL + " displays (" + most + ")");
        int w = 0;
        for (char ch : "Civic Skyline".toCharArray()) {
            w += DrmdFont.advance(ch, true);
        }
        check(w == DrmdFont.width("Civic Skyline", true) && w > 200, "text widths in the DRMD font (" + w + " units)");
        // bold text is on its own characters in the one font: every letter moves, shapes and spaces don't
        String bd = DrmdFont.bold("Civic Skyline 2" + DrmdFont.PILL_LEFT + DrmdFont.BACK);
        boolean moved = bd.length() == 17 && bd.charAt(15) == DrmdFont.PILL_LEFT && bd.charAt(16) == DrmdFont.BACK;
        for (int i = 0; i < 15; i++) {
            moved &= bd.charAt(i) >= '\uE200' && bd.charAt(i) <= '\uE2FF';
        }
        check(moved && DrmdFont.bold("Ab").charAt(0) != DrmdFont.bold("Ab").charAt(1), "bold letters have their own characters in the DRMD font");
        check(DrmdFont.advance(DrmdFont.SOLID, false) == 11, "the solid square is 10 wide (advance 11)");
        // the door arrows flash red / pink every 7 ticks, starting red
        TrainSpec sp = TrainSpec.placeholder();
        check(sp.closingArrowsRed(0) && !sp.closingArrowsRed(7 / 20.0) && sp.closingArrowsRed(14 / 20.0), "door arrows flash red and pink");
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
