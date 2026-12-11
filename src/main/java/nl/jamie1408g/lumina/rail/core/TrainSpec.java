package nl.jamie1408g.lumina.rail.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A kind of train (like a vehicle in the MTR mod): how many cars, how long, how fast, where the doors
 * are and which models to draw. Read from railway.yml by the plugin.
 */
public final class TrainSpec {

    /**
     * One model on a car. Positions are in the car's frame, from the middle of the car at rail level:
     * x to the left, y up, z to the front (the front of a car is the end towards car 1's cab).
     *
     * A role makes a part move or show with what the train does:
     * door-left+ / door-left- / door-right+ / door-right- (door leaves that slide to +z or -z),
     * lamp-left / lamp-right (lit while those doors are open), closing-left / closing-right
     * (flash while those doors close), indicator (lit while any doors are open), light-front /
     * light-rear (only on the cab at the front or the back of the train), screen (its model is
     * filled in with the next station and destination).
     */
    public static final class Part {
        public String kind = "item";
        public String value = "structure_void";
        public String model = "";
        public int customModelData = -1;
        public String display = "head";
        public double x, y, z;
        public double sx = 1, sy = 1, sz = 1;
        public double yaw, pitch, roll;
        /** all, front, back, ends, middle, not-front, not-back. */
        public String cars = "all";
        public String role = "";
        public int brightness = -1;
        /** front-bogie or back-bogie: drawn at that bogie, turning with the track under it. */
        public String anchor = "";

        public static Part block(String material, double x, double y, double z, double sx, double sy, double sz, String cars) {
            Part p = new Part();
            p.kind = "block";
            p.value = material;
            p.x = x;
            p.y = y;
            p.z = z;
            p.sx = sx;
            p.sy = sy;
            p.sz = sz;
            p.cars = cars;
            return p;
        }

        public Part role(String role) {
            this.role = role;
            return this;
        }

        /** Whether this part is drawn on car index i of n (0 = front). */
        public boolean on(int i, int n) {
            return switch (cars) {
                case "front" -> i == 0;
                case "back" -> i == n - 1 && n > 1;
                case "ends" -> i == 0 || i == n - 1;
                case "middle" -> i > 0 && i < n - 1;
                case "not-front" -> i > 0;
                case "not-back" -> i < n - 1;
                case "all" -> true;
                default -> numbered(i);
            };
        }

        /** cars: "0" or "1,3": those cars by number (0 = front). */
        private boolean numbered(int i) {
            for (String s : cars.split("[,\\s\\[\\]]+")) {
                if (!s.isEmpty() && s.chars().allMatch(Character::isDigit) && Integer.parseInt(s) == i) {
                    return true;
                }
            }
            return !cars.matches(".*\\d.*");
        }

        public boolean isBlock() {
            return kind.equals("block");
        }
    }

    public final String id;
    public String name;
    public int cars = 4;
    public double carLength = 18;
    /** Per car (front first) when the cars differ in length, like an articulated tram; null: all carLength. */
    public double[] carLengths;
    /** Per car door positions (car frame z) when the cars differ; null: doors on every car. */
    public List<List<Double>> carDoors;
    /** Gap between two cars (the gangway), in blocks. */
    public double gap = 0.4;
    public double width = 3;
    public double height = 3.6;
    /** Height of the floor above the rails (platforms are usually one block above the rails). */
    public double floorHeight = 1.0;
    /** How far the bottom of the wheels is above the train's own rail line (blocks): the train is
     *  raised or lowered so its wheels stand on the heads of the drawn rails. */
    public double wheelHeight;
    /** The light inside the cars (0-15): the parts that take the light where they are are never darker than this. */
    public int interiorLight = 12;
    /** Distance from each car end to its bogie. */
    public double bogieInset = 3;
    public double maxSpeedKmh = 90;
    /** Acceleration and braking in blocks (metres) per second squared. */
    public double acceleration = 1.0;
    public double deceleration = 1.0;
    /**
     * Brake blending: how fast power and brakes build up and ease off (m/s per second per second).
     * Lower = smoother: a train doesn't jerk from full power to full brake.
     */
    public double jerk = 0.8;
    /** Flare-out: below this speed (km/h) the brakes ease off towards flareBrake, so the stop is soft. 0 = off. */
    public double flareSpeedKmh = 9;
    /** How hard it still brakes at the moment it stops (m/s²). */
    public double flareBrake = 0.3;
    /** The motor sound while powering (from a recording, cut by speed), or null for none. */
    public Motor motor;

    /** Motor sound settings: sound events {sound}.ramp.N (by speed up to loopSpeed) and {sound}.loop.N. */
    public static final class Motor {
        public String sound;
        public int rampGrains = 96;
        public int loopGrains = 5;
        public double loopSpeed = 50;
        public double topSpeed = 80;
        public double topPitch = 1.6;
        public double volume = 1.0;
        public double insideVolume = 0.8;
        public double distance = 40;
        public boolean brake = true;
        public double brakeVolume = 0.8;
        public double brakeEnd = 8;
    }

    /** The air conditioning hum, or null for none. */
    public Aircon aircon;

    public static final class Aircon {
        public String sound;
        public int everyTicks = 90;
        public double volume = 0.25;
        public double insideVolume = 1.4;
        public double distance = 12;
    }
    /** Door centres measured from the middle of each car, and the width of a door opening. */
    public final List<Double> doors = new ArrayList<>();
    public double doorWidth = 1.6;
    /** Open gangways: riders can walk from car to car. */
    public boolean gangways = true;
    public final List<Part> parts = new ArrayList<>();
    /** How far each door leaf slides when open. */
    public double doorSlide = 0.75;
    /**
     * Plug doors (like the MTR mod's PLUG doors): how far each door leaf first moves out of the body
     * before it slides (blocks; 0 = the leaves only slide), and how far into the slide (0-1) it is
     * all the way out. Closing does the same backwards: the leaves slide shut, then pull in.
     */
    public double doorPlug = 0;
    public double doorPlugAt = 0.08;

    /** How far out of the body a plug door leaf is when the doors are this far open (0-1). */
    public double plugOut(double open) {
        if (doorPlug <= 0 || open <= 0) {
            return 0;
        }
        return doorPlug * Math.min(1, open / Math.max(0.001, doorPlugAt));
    }

    /** Seconds the doors take to open or close. */
    public double doorMoveSeconds = 3;
    /** Seconds between the "doors closing" warning and the doors starting to close. */
    public double doorWarnSeconds = 3;
    /** Screen models by what the train does ({dest}, {next}, {here}, {side}, {frame}, {progress} filled in). */
    public String screenRunning = "";
    public String screenArriving = "";
    public String screenOpen = "";
    public String screenClosing = "";
    public String screenOff = "";
    public int screenClosingFrames = 6;
    /**
     * Displays drawn over the screens while the doors close (the door bars and the covers beside
     * them). The plugin only sends where they should be every quarter second; the client slides
     * and stretches them in between, so they move smoothly at the player's frame rate.
     */
    public final List<Overlay> closingOverlays = new ArrayList<>();
    /** How far (blocks) the bars move from the warning until the doors are shut. */
    public double closingTravel;
    /** How far along that travel (0-1) they are, at equal steps over one run. */
    public double[] closingCurve = {0, 1};
    /** How many times the bars close in that time (each run as long as the others). */
    public int closingRepeat = 1;
    /** Seconds the bars wait at the start of each run before they move. */
    public double closingPause;
    /** The first runs are a warning: the bars stay open and only their red arrows flash. */
    public int closingWarningRuns;
    /** Ticks per flash of the arrows (red, then pink). */
    public int closingFlashTicks = 7;

    /** Whether the arrows are red (not pink) now, this many seconds after the door warning started. */
    public boolean closingArrowsRed(double elapsed) {
        return ((long) Math.floor(elapsed * 20 / Math.max(1, closingFlashTicks))) % 2 == 0;
    }


    /** Whether it is still the warning, this many seconds after the door warning started. */
    public boolean closingWarning(double elapsed) {
        double window = Math.max(0.5, doorWarnSeconds + doorMoveSeconds);
        return closingWarningRuns > 0 && elapsed < closingWarningRuns * window / Math.max(1, closingRepeat);
    }

    /** One display over the screens: slid along the screen (move), or stretched from an edge (pivot). */
    public static final class Overlay {
        public String model = "";
        /** Swapped with model every closingFlashTicks (the red arrows flashing pink), or empty. */
        public String flashModel = "";
        /** +1 or -1: slides that way along the screen (the model's z), by the travel. */
        public double move;
        /** Model z (blocks) of the screen edge it is stretched from; NaN = it slides instead. */
        public double pivot = Double.NaN;
        /** Its width (blocks) from that edge at the start. */
        public double width = 1;
    }

    /** How far along (0-1) the closing animation is, at a fraction of the time (0-1). */
    public double closingAt(double fraction) {
        double[] c = closingCurve;
        double x = Math.max(0, Math.min(1, fraction)) * (c.length - 1);
        int i = Math.min((int) x, c.length - 2);
        return c[i] + (c[i + 1] - c[i]) * (x - i);
    }

    /**
     * Live screens: the door screens show the stations from network.yml with text displays
     * instead of the pictures in the pack. Each entry is one screen on the "screen" part: its middle,
     * its right and its up direction, in the part's model (blocks, as in the pack's model file).
     */
    public boolean liveScreens;
    public final List<double[]> liveScreenPlaces = new ArrayList<>();
    /** Width of a screen in blocks (its 768 pixels). */
    public double liveScreenWidth = 1.4;
    /** How close a player has to be to a car to see its screen texts. */
    public double liveScreenDistance = 8;
    /** Screen colours of lines, by line code ("#7B00B5"); others come from network.yml. */
    public final Map<String, String> lineColors = new HashMap<>();

    /** How many places the train arrow has on the route map between two stations ({progress}). */
    public int screenProgressSteps = 10;
    /** Short names of stations for screen models, by station code (LM1: tg). */
    public final Map<String, String> screenCodes = new HashMap<>();

    public TrainSpec(String id) {
        this.id = id;
        this.name = id;
    }

    public double totalLength() {
        if (carLengths == null) {
            return cars * carLength + (cars - 1) * gap;
        }
        double sum = 0;
        for (int i = 0; i < cars; i++) {
            sum += lengthOf(i);
        }
        return sum + (cars - 1) * gap;
    }

    /** The length of car i (front = 0). */
    public double lengthOf(int i) {
        return carLengths != null && i >= 0 && i < carLengths.length ? carLengths[i] : carLength;
    }

    /** The longest car. */
    public double longestCar() {
        double m = carLength;
        if (carLengths != null) {
            m = 0;
            for (double d : carLengths) {
                m = Math.max(m, d);
            }
        }
        return m;
    }

    /** The door positions of car i (car frame z). */
    public List<Double> doorsOf(int i) {
        return carDoors != null && i >= 0 && i < carDoors.size() ? carDoors.get(i) : doors;
    }

    // ------------------------------------------------------------ braking curve (flare-out)

    private double flareMin(double level) {
        return Math.max(0.05, Math.min(flareBrake, level));
    }

    private boolean flares(double level) {
        return flareSpeedKmh > 0 && flareMin(level) < level - 1e-6;
    }

    /** The last bit of speed (m/s) it sheds on the flare brake alone, so it settles onto the mark. */
    private double settleSpeed() {
        return Math.min(0.3, 0.2 * flareSpeedKmh / 3.6);
    }

    /**
     * The speed (m/s) below which the brakes ease off, for a brake level: the flare speed, or higher
     * when easing off from a strong brake would be quicker than the brake blending (jerk) allows.
     */
    public double flareSpeedFor(double level) {
        double vf = flareSpeedKmh / 3.6;
        if (vf <= 0) {
            return 0;
        }
        double dmin = flareMin(level);
        return Math.max(vf, (level * level - dmin * dmin) / (2 * 0.9 * Math.max(0.05, jerk)) + settleSpeed());
    }

    /** How fast the brakes ease off while flaring out (m/s³): steadily, from the level down to the flare brake. */
    private double flareRate(double level) {
        double dmin = flareMin(level);
        return (level * level - dmin * dmin) / (2 * (flareSpeedFor(level) - settleSpeed()));
    }

    /** The braking a stop asks for at a speed: the full service brake, easing off below the flare speed. */
    public double brakeAt(double v) {
        return brakeAt(v, deceleration);
    }

    /**
     * The same for a stop braked at another level: that level, easing off steadily below the flare
     * speed down to the flare brake, which brings it to a stand. A stronger level never brakes softer
     * at any speed, so the stopping distance only gets shorter.
     */
    public double brakeAt(double v, double level) {
        if (!flares(level)) {
            return level;
        }
        double dmin = flareMin(level);
        double over = Math.max(0, v - settleSpeed());
        return Math.min(level, Math.sqrt(dmin * dmin + 2 * flareRate(level) * over));
    }

    /** How far it takes to stop from a speed, braking that way. */
    public double stopDistance(double v) {
        return stopDistance(v, deceleration);
    }

    /** How far it takes to stop from a speed, braking at a level (and flaring out). */
    public double stopDistance(double v, double level) {
        if (level <= 0) {
            return v > 0 ? Double.MAX_VALUE : 0;
        }
        if (!flares(level)) {
            return v * v / (2 * level);
        }
        double vf = flareSpeedFor(level), dmin = flareMin(level), v0 = settleSpeed();
        double u = Math.min(Math.max(0, v), v0);
        double s = u * u / (2 * dmin);
        if (v > v0) {
            double y = Math.min(v, vf) - v0;
            double w = Math.sqrt(dmin * dmin + 2 * flareRate(level) * y);
            s += 2 * y * y * (w + 2 * dmin) / (3 * (w + dmin) * (w + dmin)) + 2 * v0 * y / (w + dmin);
        }
        if (v > vf) {
            s += (v * v - vf * vf) / (2 * level);
        }
        return s;
    }

    /** The highest speed from which it can still stop within a distance, braking that way. */
    public double stopSpeed(double gap) {
        if (gap <= 0) {
            return 0;
        }
        if (!flares(deceleration)) {
            return Math.sqrt(2 * deceleration * gap);
        }
        double vf = flareSpeedFor(deceleration);
        double sf = stopDistance(vf);
        if (gap >= sf) {
            return Math.sqrt(vf * vf + 2 * deceleration * (gap - sf));
        }
        double lo = 0, hi = vf;
        for (int i = 0; i < 40; i++) {
            double mid = (lo + hi) / 2;
            if (stopDistance(mid) > gap) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
        return lo;
    }

    /** Seconds a run takes longer than with instant power and brakes: building up, easing off, flaring. */
    public double smoothingSeconds() {
        double j = Math.max(0.05, jerk);
        double extra = acceleration / (2 * j) + deceleration / (2 * j);
        if (flares(deceleration)) {
            double vf = flareSpeedFor(deceleration), dmin = flareMin(deceleration), v0 = settleSpeed();
            extra += 2 * (vf - v0) / (deceleration + dmin) + v0 / dmin - vf / deceleration;
        }
        return extra;
    }

    public double maxSpeedBps() {
        return maxSpeedKmh / 3.6;
    }

    /** Distance from the head of the train back to the front of car i. */
    public double carFront(int i) {
        if (carLengths == null) {
            return i * (carLength + gap);
        }
        double s = 0;
        for (int j = 0; j < i; j++) {
            s += lengthOf(j) + gap;
        }
        return s;
    }

    /** A plain metro train drawn with blocks, used until models are set up. */
    public static TrainSpec placeholder() {
        TrainSpec s = new TrainSpec("placeholder");
        s.name = "Placeholder train";
        s.cars = 4;
        s.carLength = 18;
        s.doors.addAll(List.of(-6.0, -2.0, 2.0, 6.0));
        double len = s.carLength - 0.1;
        s.parts.add(Part.block("white_concrete", 0, 0.15, 0, 2.9, 2.55, len, "all"));
        s.parts.add(Part.block("light_blue_stained_glass", 0, 1.45, 0, 2.94, 0.8, len - 0.9, "all"));
        s.parts.add(Part.block("light_gray_concrete", 0, 2.7, 0, 2.6, 0.2, len - 0.3, "all"));
        s.parts.add(Part.block("black_concrete", 0, 1.2, len / 2, 2.4, 1.1, 0.3, "front"));
        s.parts.add(Part.block("black_concrete", 0, 1.2, -len / 2, 2.4, 1.1, 0.3, "back"));
        s.parts.add(Part.block("white_concrete", 0, 1.0, len / 2 + 0.1, 0.5, 0.3, 0.1, "front").role("light-front"));
        s.parts.add(Part.block("red_concrete", 0, 1.0, len / 2 + 0.1, 0.5, 0.3, 0.1, "front").role("light-rear"));
        s.parts.add(Part.block("white_concrete", 0, 1.0, -len / 2 - 0.1, 0.5, 0.3, 0.1, "back").role("light-front"));
        s.parts.add(Part.block("red_concrete", 0, 1.0, -len / 2 - 0.1, 0.5, 0.3, 0.1, "back").role("light-rear"));
        for (double d : s.doors) {
            for (int side = 0; side < 2; side++) {
                String name = side == 0 ? "left" : "right";
                double x = (side == 0 ? 1 : -1) * 1.5;
                s.parts.add(Part.block("gray_concrete", x, 0.3, d + 0.4, 0.06, 2.1, 0.8, "all").role("door-" + name + "+"));
                s.parts.add(Part.block("gray_concrete", x, 0.3, d - 0.4, 0.06, 2.1, 0.8, "all").role("door-" + name + "-"));
            }
        }
        s.doorSlide = 0.8;
        return s;
    }
}
