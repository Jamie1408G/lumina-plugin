package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.Quat;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.rail.core.Train.DoorPhase;
import nl.jamie1408g.lumina.rail.core.TrainSpec;
import nl.jamie1408g.lumina.rail.core.TrainSpec.Part;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Draws the trains for the players near them, with displays that only exist on their screens (see
 * {@link Fake}). Every car sits between its two bogies, so it follows curves and slopes like an MTR
 * train. All models of a car ride on one invisible carrier: on straight track only the carrier is
 * moved, and the client glides each move over the time until the next one.
 */
public final class TrainRenderer implements Listener {

    /** Within this many blocks of a car's middle it is always drawn (no sight lines checked). */
    static final double ALWAYS_SEEN = 7;
    /** Ticks between sight checks of a car (each car on its own tick). */
    static final int SIGHT_TICKS = 2;
    /** Checks in a row that find a car hidden before it is taken away (not on the first look). */
    static final int HIDDEN_CHECKS = 3;

    private final RailService rail;
    private final LiveScreens live;
    private final Map<Long, View> views = new HashMap<>();
    private long tick;
    private Set<String> screenModels = new HashSet<>();

    private static final class PartView {
        final Fake fake;
        final Part part;
        /** For a display drawn over a screen while the doors close; null for a normal part. */
        final TrainSpec.Overlay overlay;
        String model;
        /** The quarter second of the closing animation it was last sent for, and which run. */
        int segment = Integer.MIN_VALUE;
        int run = -1;

        PartView(Fake fake, Part part) {
            this(fake, part, null);
        }

        PartView(Fake fake, Part part, TrainSpec.Overlay overlay) {
            this.fake = fake;
            this.part = part;
            this.overlay = overlay;
            this.model = overlay == null ? part.model : overlay.model;
        }

        /** Part of the car's far look (role far), or of its full look; the lights are in both. */
        boolean far() {
            return overlay == null && "far".equals(part.role);
        }

        boolean inFar() {
            return far() || "light-front".equals(part.role) || "light-rear".equals(part.role);
        }
    }

    /**
     * How far above the rail line a car's carrier is (and so every model of the car, as far as the
     * game is concerned): inside the car, never in the blocks under the track, which made clients
     * and mods like Sodium or Entity Culling skip whole cars. The models are drawn that much lower.
     */
    static final double RISE = 0.5;
    private static final Vec3 DOWN = new Vec3(0, -RISE, 0);

    /** Ticks between the places sent for the closing animation; the client glides in between. */
    private static final int SEGMENT_TICKS = 5;

    private static final class CarView {
        final Fake carrier = Fake.carrier();
        final List<PartView> parts = new ArrayList<>();
        /** What rides on the carrier: the full look, the far look (null: the car has none). */
        int[] ids, farIds;
        /** The players who see this car's far look. */
        final Set<UUID> farViewers = new HashSet<>();
        /** Live screens (texts on the door screens), only for players close to this car. */
        final List<LiveScreens.Screen> screens = new ArrayList<>();
        Part screenPart;
        final Set<UUID> liveViewers = new HashSet<>();
        int[] allIds;
        Quat lastFrame;
        /** Where the car is now (set each tick). */
        CarPose pose;
        /** The players who can't see this car (solid blocks in every line to it): nothing is drawn for them. */
        final Set<UUID> unseen = new HashSet<>();
        /** How many checks in a row found the car hidden from a player. */
        final Map<UUID, Integer> blocked = new HashMap<>();
        /** The light where the car is (lamps, sky), looked up now and then; -1 = not yet. */
        int lightBlock = -1, lightSky = -1;
        long lightAt;

        Iterable<Fake> liveFakes() {
            List<Fake> all = new ArrayList<>();
            for (LiveScreens.Screen sc : screens) {
                all.addAll(List.of(sc.pool));
            }
            return all;
        }
    }

    private static final class View {
        final Train train;
        final CarView[] cars;
        String world;
        /** The doors closing on the live screens: which run and quarter second, where the bars go (0-1). */
        int closeRun = -1, closeSegment = Integer.MIN_VALUE, closeTicks;
        double closeAt;
        boolean closeMoved;

        View(Train train) {
            this.train = train;
            TrainSpec spec = train.spec;
            cars = new CarView[spec.cars];
            for (int car = 0; car < spec.cars; car++) {
                CarView cv = new CarView();
                cv.carrier.setViewRange(4f);
                for (Part part : spec.parts) {
                    if (!part.on(car, spec.cars)) {
                        continue;
                    }
                    Fake f = make(part);
                    if (f != null) {
                        cv.parts.add(new PartView(f, part));
                    }
                    if ("screen".equals(part.role)) {
                        for (TrainSpec.Overlay o : spec.closingOverlays) {
                            Material m = Material.matchMaterial(part.value);
                            Fake of = Fake.item(Fake.modelItem(m == null ? Material.STRUCTURE_VOID : m, o.model, -1), context(part.display));
                            of.setBrightness(part.brightness);
                            of.setViewRange(4f);
                            of.setVisible(false);
                            cv.parts.add(new PartView(of, part, o));
                        }
                    }
                }
                cv.ids = cv.parts.stream().filter(pv -> !pv.far()).mapToInt(pv -> pv.fake.id).toArray();
                int[] far = cv.parts.stream().filter(PartView::inFar).mapToInt(pv -> pv.fake.id).toArray();
                cv.farIds = cv.parts.stream().anyMatch(PartView::far) ? far : null;
                if (spec.liveScreens) {
                    for (Part part : spec.parts) {
                        if ("screen".equals(part.role) && part.on(car, spec.cars)) {
                            cv.screenPart = part;
                            for (double[] g : spec.liveScreenPlaces) {
                                cv.screens.add(new LiveScreens.Screen(g));
                            }
                            break;
                        }
                    }
                }
                cv.allIds = cv.ids;
                if (!cv.screens.isEmpty()) {
                    List<Integer> all = new ArrayList<>();
                    for (int id : cv.ids) {
                        all.add(id);
                    }
                    for (Fake f : cv.liveFakes()) {
                        all.add(f.id);
                    }
                    cv.allIds = all.stream().mapToInt(Integer::intValue).toArray();
                }
                // the box the game checks to see whether a car is in sight holds the whole car
                double cullWidth = Math.max(spec.longestCar(), spec.width) + 3, cullHeight = spec.height + 1.5;
                cv.carrier.setCulling(cullWidth, cullHeight);
                for (PartView pv : cv.parts) {
                    pv.fake.setCulling(cullWidth, cullHeight);
                }
                for (Fake f : cv.liveFakes()) {
                    f.setCulling(cullWidth, cullHeight);
                }
                cars[car] = cv;
            }
        }

        /**
         * Shows the cars to a player: in full within the detail distance (and always the train they
         * ride), further away their far look (a box with pictures of the car: a few faces instead of
         * thousands). A car switches back a little closer than it switched away, so it doesn't flicker.
         */
        void show(Player p, boolean riding, double detail, boolean hideUnseen, long tick) {
            UUID id = p.getUniqueId();
            Occlusion sight = null;
            Vec3 eye = null;
            for (int ci = 0; ci < cars.length; ci++) {
                CarView cv = cars[ci];
                boolean seen = cv.carrier.seenBy(p);
                boolean wasFar = cv.farViewers.contains(id);
                double limit = seen && wasFar ? detail - 4 : detail;
                boolean far = cv.farIds != null && !riding && detail > 0 && !TrainRenderer.near(p, cv.carrier.pos(), limit);
                // Like the MTR mod: a car with solid blocks in every line from the player's eyes to it
                // (behind a wall, in a tunnel, under the ground) isn't drawn at all. Checked every few
                // ticks; hidden after a few checks in a row, shown again as soon as one line is clear.
                if (hideUnseen && !riding && !far && cv.pose != null && !TrainRenderer.near(p, cv.pose.center(), ALWAYS_SEEN)) {
                    boolean wasUnseen = cv.unseen.contains(id);
                    boolean firstLook = !seen && !wasUnseen;
                    if (firstLook || (tick + ci) % SIGHT_TICKS == 0) {
                        if (sight == null) {
                            sight = new Occlusion(p.getWorld());
                            org.bukkit.Location e = p.getEyeLocation();
                            eye = new Vec3(e.getX(), e.getY(), e.getZ());
                        }
                        if (sight.anyVisible(eye, lookAt(cv))) {
                            cv.unseen.remove(id);
                            cv.blocked.remove(id);
                        } else if (cv.blocked.merge(id, 1, Integer::sum) >= (firstLook ? 1 : HIDDEN_CHECKS)) {
                            cv.unseen.add(id);
                        }
                    }
                    if (cv.unseen.contains(id)) {
                        if (seen) {
                            hideCar(cv, p);
                        }
                        continue;
                    }
                } else {
                    cv.unseen.remove(id);
                    cv.blocked.remove(id);
                }
                if (seen && far == wasFar) {
                    continue;
                }
                if (!seen) {
                    cv.carrier.show(p);
                }
                for (PartView pv : cv.parts) {
                    boolean want = far ? pv.inFar() : !pv.far();
                    if (want && !pv.fake.seenBy(p)) {
                        pv.fake.spawnAt(cv.carrier.pos());
                        pv.fake.show(p);
                    } else if (!want) {
                        pv.fake.hide(p);
                    }
                }
                if (far) {
                    cv.farViewers.add(id);
                    if (cv.liveViewers.remove(id)) {
                        for (Fake f : cv.liveFakes()) {
                            f.hide(p);
                        }
                    }
                } else {
                    cv.farViewers.remove(id);
                }
                Fake.mount(p, cv.carrier.id, far ? cv.farIds : cv.liveViewers.contains(id) ? cv.allIds : cv.ids);
            }
        }

        void hide(Player p) {
            for (CarView cv : cars) {
                hideCar(cv, p);
                cv.unseen.remove(p.getUniqueId());
                cv.blocked.remove(p.getUniqueId());
            }
        }

        /** Takes a car (all its parts and screen texts) away for a player. */
        void hideCar(CarView cv, Player p) {
            cv.farViewers.remove(p.getUniqueId());
            cv.carrier.hide(p);
            for (PartView pv : cv.parts) {
                pv.fake.hide(p);
            }
            if (cv.liveViewers.remove(p.getUniqueId())) {
                for (Fake f : cv.liveFakes()) {
                    f.hide(p);
                }
            }
        }

        /** The points of a car the sight lines go to: its middle, and the corners and middles of its sides. */
        List<Vec3> lookAt(CarView cv) {
            TrainSpec spec = train.spec;
            double hw = spec.width / 2 + 0.2, hl = spec.longestCar() / 2 + 0.2;
            double low = Math.max(0.3, spec.floorHeight - 0.5), high = spec.height + 0.2, mid = (low + high) / 2;
            CarPose c = cv.pose;
            List<Vec3> out = new ArrayList<>(13);
            out.add(c.at(0, mid, 0));
            for (double x : new double[]{hw, -hw}) {
                out.add(c.at(x, mid, 0));
            }
            for (double z : new double[]{hl, -hl, 0}) {
                for (double x : new double[]{hw, -hw}) {
                    for (double y : new double[]{high, low}) {
                        if (z == 0 && y == low) {
                            continue;
                        }
                        out.add(c.at(x, y, z));
                    }
                }
            }
            return out;
        }

        void flush(Collection<? extends Player> online) {
            for (CarView cv : cars) {
                cv.carrier.flush(online);
                for (PartView pv : cv.parts) {
                    pv.fake.flush(online);
                }
                if (!cv.liveViewers.isEmpty()) {
                    for (Fake f : cv.liveFakes()) {
                        f.flush(online);
                    }
                }
            }
        }

        void destroy(Collection<? extends Player> online) {
            for (CarView cv : cars) {
                cv.carrier.destroy(online);
                for (PartView pv : cv.parts) {
                    pv.fake.destroy(online);
                }
                for (Fake f : cv.liveFakes()) {
                    f.destroy(online);
                }
                cv.liveViewers.clear();
                cv.farViewers.clear();
            }
        }

        void forget(UUID player) {
            for (CarView cv : cars) {
                cv.carrier.forget(player);
                for (PartView pv : cv.parts) {
                    pv.fake.forget(player);
                }
                cv.liveViewers.remove(player);
                cv.farViewers.remove(player);
                for (Fake f : cv.liveFakes()) {
                    f.forget(player);
                }
            }
        }

        /** Shows the screen texts of the cars a player is close to, and takes them away further off. */
        void liveVisibility(List<Player> near) {
            for (CarView cv : cars) {
                if (cv.screens.isEmpty()) {
                    continue;
                }
                double distance = train.spec.liveScreenDistance;
                for (Player p : near) {
                    boolean close = !cv.farViewers.contains(p.getUniqueId()) && !cv.unseen.contains(p.getUniqueId())
                            && TrainRenderer.near(p, cv.carrier.pos(), distance);
                    boolean has = cv.liveViewers.contains(p.getUniqueId());
                    if (close && !has) {
                        for (Fake f : cv.liveFakes()) {
                            f.spawnAt(cv.carrier.pos());
                            f.show(p);
                        }
                        Fake.mount(p, cv.carrier.id, cv.allIds);
                        cv.liveViewers.add(p.getUniqueId());
                    } else if (!close && has) {
                        for (Fake f : cv.liveFakes()) {
                            f.hide(p);
                        }
                        Fake.mount(p, cv.carrier.id, cv.ids);
                        cv.liveViewers.remove(p.getUniqueId());
                    }
                }
            }
        }
    }

    /** Screen colour of a line (RGB), as the train screens use it. */
    public int lineRgb(String line) {
        return live.color(rail.spec(""), line == null ? "" : line);
    }

    public TrainRenderer(RailService rail) {
        this.rail = rail;
        this.live = new LiveScreens(rail);
    }

    public void load(YamlConfiguration config) {
        live.loadLabels();
        for (View v : views.values()) {
            for (CarView cv : v.cars) {
                for (LiveScreens.Screen sc : cv.screens) {
                    sc.signature = ""; // draw again with the new texts
                }
            }
        }
        screenModels = new HashSet<>();
        for (String entry : config.getStringList("screen-models")) {
            expand(entry, screenModels);
        }
    }

    /** Model names from a pattern: {a,b} is each of a and b, {0..9} each number from 0 to 9. */
    static void expand(String pattern, Set<String> out) {
        int open = pattern.indexOf('{');
        int close = open < 0 ? -1 : pattern.indexOf('}', open);
        if (close < 0) {
            out.add(pattern);
            return;
        }
        String head = pattern.substring(0, open), body = pattern.substring(open + 1, close), tail = pattern.substring(close + 1);
        int dots = body.indexOf("..");
        if (dots > 0 && body.indexOf(',') < 0) {
            try {
                int from = Integer.parseInt(body.substring(0, dots).trim()), to = Integer.parseInt(body.substring(dots + 2).trim());
                for (int i = from; i <= to && i - from < 10000; i++) {
                    expand(head + i + tail, out);
                }
                return;
            } catch (NumberFormatException ignored) {
                // not a range: treat it as a list
            }
        }
        for (String option : body.split(",", -1)) {
            expand(head + option.trim() + tail, out);
        }
    }

    static Fake make(Part part) {
        Material m = Material.matchMaterial(part.value);
        if (m == null) {
            return null;
        }
        Fake f;
        if (part.isBlock()) {
            if (!m.isBlock()) {
                return null;
            }
            f = Fake.block(Bukkit.createBlockData(m));
        } else {
            f = Fake.item(Fake.modelItem(m, part.model.contains("{") ? "" : part.model, part.customModelData), context(part.display));
        }
        f.setBrightness(part.brightness);
        f.setViewRange(4f);
        return f;
    }

    static byte context(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "thirdperson_lefthand" -> 1;
            case "thirdperson_righthand" -> 2;
            case "firstperson_lefthand" -> 3;
            case "firstperson_righthand" -> 4;
            case "head" -> 5;
            case "gui" -> 6;
            case "ground" -> 7;
            case "fixed" -> 8;
            default -> 0;
        };
    }

    /**
     * Places a model in a frame: {@code base} is where the frame's origin is (from the carrier) and
     * {@code frame} its rotation; the part's own offset (plus dx and dz along the frame), turn and size come on top.
     */
    static void place(Fake f, Part part, Vec3 base, Quat frame, double dz) {
        place(f, part, base, frame, 0, dz);
    }

    static void place(Fake f, Part part, Vec3 base, Quat frame, double dx, double dz) {
        Quat rot = frame.mul(Quat.euler(part.yaw, part.pitch, part.roll));
        Vec3 t = base.add(frame.rotate(new Vec3(part.x + dx, part.y, part.z + dz)));
        if (part.isBlock()) {
            t = t.sub(rot.rotate(new Vec3(part.sx / 2, 0, part.sz / 2)));
        }
        f.setTransform(t, rot, new Vec3(part.sx, part.sy, part.sz));
    }

    /** Where a car is and which way its front points (the physical front, which flips when turning round). */
    public record CarPose(Vec3 center, Vec3 forward, float yaw, float pitch) {
        /** A point in the car's frame: x to the left, y up from the rails, z to the front. */
        public Vec3 at(double x, double y, double z) {
            Vec3 flat = new Vec3(forward.x(), 0, forward.z()).normalize();
            Vec3 left = flat.right().mul(-1);
            return center.add(flat.mul(z)).add(left.mul(x)).add(new Vec3(0, y, 0));
        }
    }

    /** Logical index (0 = head of the train) of a physical car. */
    static int logical(Train t, int physicalCar) {
        return t.flipped() ? t.spec.cars - 1 - physicalCar : physicalCar;
    }

    /** Pose of a physical car of a train. */
    public static CarPose pose(Train t, int physicalCar) {
        Vec3[] c = t.car(logical(t, physicalCar));
        Vec3 fwd = t.flipped() ? c[1].mul(-1) : c[1];
        return new CarPose(c[0].add(new Vec3(0, lift(t.spec), 0)), fwd, (float) fwd.yaw(), (float) fwd.pitch());
    }

    /** Height of the drawn rail heads above the rail line (blocks); NaN when no track is drawn. */
    static volatile double railHeads = Double.NaN;

    /** How far a train is raised (or lowered) so its wheels stand on the drawn rails. */
    public static double lift(TrainSpec spec) {
        double heads = railHeads;
        return Double.isNaN(heads) ? 0 : heads - spec.wheelHeight;
    }

    /** Which sides of a train open at a stop: {left, right} of the physical front. */
    public static boolean[] sidesAt(Train t, Stop s) {
        if (s == null || s.platform == null) {
            return new boolean[]{false, false};
        }
        boolean railLeft = s.platform.side.has(false);
        boolean railRight = s.platform.side.has(true);
        boolean travelLeft = s.forward ? railLeft : railRight;
        boolean travelRight = s.forward ? railRight : railLeft;
        return t.flipped() ? new boolean[]{travelRight, travelLeft} : new boolean[]{travelLeft, travelRight};
    }

    /** Which sides of a stopped train have their doors open: {left, right} of the physical front. */
    public static boolean[] openSides(Train t) {
        if (t.state() != Train.State.STOPPED) {
            return new boolean[]{false, false};
        }
        return sidesAt(t, t.stop());
    }

    public void update(int interp) {
        tick++;
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        Set<Long> alive = new HashSet<>();
        long now = System.currentTimeMillis();
        for (Train t : rail.simulator().trains()) {
            String world = t.world();
            if (world == null) {
                continue;
            }
            alive.add(t.id);
            View v = views.computeIfAbsent(t.id, k -> new View(t));
            if (v.world != null && !v.world.equals(world)) {
                v.destroy(online);
            }
            v.world = world;
            double len = t.spec.totalLength();
            Vec3 mid = t.pointBehind(len / 2);
            List<Player> near = new ArrayList<>();
            for (Player p : online) {
                if (p.getWorld().getName().equals(world) && near(p, mid, len / 2 + range(p))) {
                    near.add(p);
                } else {
                    v.hide(p);
                }
            }
            if (near.isEmpty()) {
                continue; // nobody sees it: nothing to work out or send
            }
            animate(v, interp, now);
            double detail = rail.detailDistance();
            boolean hideUnseen = rail.hideUnseenTrains();
            for (Player p : near) {
                v.show(p, rail.rides().trainOf(p) == t, lowDetail(p) ? LOW_DETAIL : detail, hideUnseen, tick);
            }
            v.liveVisibility(near);
            v.flush(online);
        }
        for (Long id : new ArrayList<>(views.keySet())) {
            if (!alive.contains(id)) {
                views.remove(id).destroy(online);
            }
        }
    }

    private void animate(View v, int interp, long now) {
        Train t = v.train;
        TrainSpec spec = t.spec;
        int n = spec.cars;
        boolean[] open = openSides(t);
        DoorPhase phase = t.doorPhase();
        double slide = spec.doorSlide * t.doors();
        double slideLeft = open[0] ? slide : 0, slideRight = open[1] ? slide : 0;
        // plug doors: the leaves first move out of the body (to the car's left on the left, +x)
        double plug = spec.plugOut(t.doors());
        double outLeft = open[0] ? plug : 0, outRight = open[1] ? -plug : 0;
        boolean anyOpen = phase != DoorPhase.CLOSED && (open[0] || open[1]);
        boolean lampsLit = phase == DoorPhase.OPENING || phase == DoorPhase.OPEN;
        // parts with role night (e.g. Christmas lights) are on from sunset to sunrise, role day the rest
        org.bukkit.World tw = t.world() == null ? null : Bukkit.getWorld(t.world());
        long tod = tw == null ? 6000 : tw.getTime() % 24000;
        boolean night = tod >= 12542 && tod <= 23460;
        boolean flashing = phase == DoorPhase.WARNING ? (now / 500) % 2 == 0
                : phase == DoorPhase.CLOSING && (now / 125) % 2 == 0;
        String screen = screenModel(t);
        // the door bars on the screens while the doors close (from the warning until they're shut)
        // (live screens: whenever the screen says Doors Closing, whatever the stations; pictures:
        // only when there is a picture for this stop)
        boolean closingNow = t.state() == Train.State.STOPPED && (phase == DoorPhase.WARNING || phase == DoorPhase.CLOSING)
                && t.stop() != null && t.stop().platform != null && rail.shownRoute(t) != null;
        boolean closingShown = !spec.closingOverlays.isEmpty() && closingNow
                && (spec.liveScreens || (screen != null && !screen.equals(spec.screenOff)));
        double window = Math.max(0.5, spec.doorWarnSeconds + spec.doorMoveSeconds);
        double elapsed = Math.max(0, t.secondsSinceWarning());
        // live screens draw the closing bars themselves (text displays); the pictures' overlays stay hidden
        boolean overlaysShown = closingShown && !spec.liveScreens;
        boolean red = closeBars(v, spec, spec.liveScreens && closingNow, elapsed, window);
        LiveScreens.State liveState = null;
        for (int car = 0; car < n; car++) {
            CarView cv = v.cars[car];
            CarPose pose = pose(t, car);
            cv.pose = pose;
            cv.carrier.moveTo(pose.center().sub(DOWN), 0, 0);
            cv.carrier.setTeleportTicks(interp);
            Quat frame = Quat.euler(pose.yaw(), pose.pitch(), 0);
            boolean leading = (car == 0 && !t.flipped()) || (car == n - 1 && t.flipped());
            boolean trailing = (car == n - 1 && !t.flipped()) || (car == 0 && t.flipped());
            boolean relit = light(cv, t, pose, now);
            for (PartView pv : cv.parts) {
                if (pv.overlay != null) {
                    overlay(pv, frame, spec, overlaysShown, elapsed, window);
                    continue;
                }
                if (relit && pv.part.brightness < 0) {
                    // the car's own lights: never darker inside than the interior light
                    pv.fake.setLight(Math.max(cv.lightBlock, spec.interiorLight), cv.lightSky);
                }
                Part part = pv.part;
                double dx = 0, dz = 0;
                boolean visible = true;
                switch (part.role) {
                    case "door-left+" -> {
                        dx = outLeft;
                        dz = slideLeft;
                    }
                    case "door-left-" -> {
                        dx = outLeft;
                        dz = -slideLeft;
                    }
                    case "door-right+" -> {
                        dx = outRight;
                        dz = slideRight;
                    }
                    case "door-right-" -> {
                        dx = outRight;
                        dz = -slideRight;
                    }
                    case "lamp-left" -> visible = open[0] && lampsLit;
                    case "lamp-right" -> visible = open[1] && lampsLit;
                    case "closing-left" -> visible = open[0] && flashing;
                    case "closing-right" -> visible = open[1] && flashing;
                    case "indicator" -> visible = anyOpen;
                    case "night" -> visible = night;
                    case "day" -> visible = !night;
                    case "light-front" -> visible = leading;
                    case "light-rear" -> visible = trailing;
                    case "screen" -> {
                        visible = screen != null && cv.screens.isEmpty();
                        if (screen != null && !screen.equals(pv.model)) {
                            pv.model = screen;
                            Material m = Material.matchMaterial(part.value);
                            pv.fake.setItem(Fake.modelItem(m == null ? Material.STRUCTURE_VOID : m, screen, -1));
                        }
                    }
                    default -> {
                    }
                }
                pv.fake.setVisible(visible);
                pv.fake.setTransformTicks(interp);
                if (part.anchor.isEmpty()) {
                    place(pv.fake, part, DOWN, frame, dx, dz);
                } else {
                    // a bogie: at its own point of the track, turning with it
                    boolean front = part.anchor.startsWith("front");
                    int logical = logical(t, car);
                    boolean logicalFront = front != t.flipped();
                    double behind = spec.carFront(logical) + (logicalFront ? spec.bogieInset : spec.lengthOf(logical) - spec.bogieInset);
                    Vec3 point = t.pointBehind(behind).add(new Vec3(0, lift(spec), 0));
                    Vec3 dir = t.directionBehind(behind);
                    if (t.flipped()) {
                        dir = dir.mul(-1);
                    }
                    place(pv.fake, part, point.sub(pose.center()).add(DOWN), Quat.euler(dir.yaw(), dir.pitch(), 0), dx, dz);
                }
            }
            if (!cv.screens.isEmpty() && !cv.liveViewers.isEmpty()) {
                if (liveState == null) {
                    liveState = live.state(t);
                }
                drawLive(cv, t, liveState, frame, interp, now, v, red);
            }
        }
    }

    /**
     * Looks up the light inside a car (twice a second): the parts that take the light where they are
     * would otherwise take it from where the car is fixed to the track, which can be in the ground,
     * so whole cars went dark. Returns whether it changed.
     */
    private static boolean light(CarView cv, Train t, CarPose pose, long now) {
        if (cv.lightBlock >= 0 && now - cv.lightAt < 500) {
            return false;
        }
        cv.lightAt = now;
        org.bukkit.World w = Bukkit.getWorld(t.world());
        if (w == null) {
            return false;
        }
        Vec3 in = pose.at(0, t.spec.floorHeight + 1, 0);
        int x = (int) Math.floor(in.x()), y = (int) Math.floor(in.y()), z = (int) Math.floor(in.z());
        if (y < w.getMinHeight() || y >= w.getMaxHeight() || !w.isChunkLoaded(x >> 4, z >> 4)) {
            return false;
        }
        org.bukkit.block.Block b = w.getBlockAt(x, y, z);
        int block = b.getLightFromBlocks(), sky = b.getLightFromSky();
        if (block == cv.lightBlock && sky == cv.lightSky) {
            return false;
        }
        cv.lightBlock = block;
        cv.lightSky = sky;
        return true;
    }

    /**
     * Where the closing bars on the live screens go, sent each quarter second with the time to get
     * there (the client glides): the same runs, pause and easing as the pictures' bars. Returns
     * whether the arrows are red (or pink, flashing during the warning).
     */
    private static boolean closeBars(View v, TrainSpec spec, boolean closing, double elapsed, double window) {
        v.closeMoved = false;
        if (!closing) {
            if (v.closeSegment != Integer.MIN_VALUE || v.closeRun != -1 || v.closeAt != 0) {
                v.closeAt = 0;
                v.closeTicks = 0;
                v.closeMoved = true;
            }
            v.closeRun = -1;
            v.closeSegment = Integer.MIN_VALUE;
            return true;
        }
        double cycle = window / spec.closingRepeat;
        int run = (int) Math.min(spec.closingRepeat - 1, Math.floor(elapsed / cycle));
        if (spec.closingWarning(elapsed)) {
            // the warning: the bars wait open at the edges, only their arrows flash
            if (v.closeSegment != -2) {
                v.closeSegment = -2;
                v.closeAt = 0;
                v.closeTicks = 0;
                v.closeMoved = true;
            }
            v.closeRun = -1;
        } else if (v.closeRun >= 0 && run != v.closeRun) {
            // the next run: back to the edges at once, sliding on from there next tick
            v.closeRun = run;
            v.closeSegment = Integer.MIN_VALUE;
            v.closeAt = 0;
            v.closeTicks = 0;
            v.closeMoved = true;
        } else {
            v.closeRun = run;
            double local = elapsed - run * cycle;
            int segment = (int) Math.floor(local * 20 / SEGMENT_TICKS);
            if (segment != v.closeSegment) {
                v.closeSegment = segment;
                double target = Math.min(cycle, (segment + 1) * SEGMENT_TICKS / 20.0);
                double pause = Math.min(spec.closingPause, cycle * 0.9);
                v.closeAt = spec.closingAt(Math.max(0, target - pause) / (cycle - pause));
                v.closeTicks = (int) Math.max(1, Math.round((target - local) * 20));
                v.closeMoved = true;
            }
        }
        return spec.closingArrowsRed(elapsed);
    }

    private void drawLive(CarView cv, Train t, LiveScreens.State state, Quat frame, int interp, long now, View v, boolean red) {
        TrainSpec spec = t.spec;
        Part sp = cv.screenPart;
        Quat partTurn = Quat.euler(sp.yaw, sp.pitch, sp.roll);
        Quat rot = frame.mul(partTurn);
        Vec3 base = frame.rotate(new Vec3(sp.x, sp.y, sp.z)).add(DOWN);
        boolean turned = cv.lastFrame == null || !cv.lastFrame.near(frame, 1e-12);
        cv.lastFrame = frame;
        long step = now / (LiveScreens.MOVE_TICKS * 50L);
        String key = state.key + "|" + t.flipped();
        for (LiveScreens.Screen sc : cv.screens) {
            boolean fresh = !key.equals(sc.signature);
            if (fresh) {
                sc.signature = key;
                sc.els = nl.jamie1408g.lumina.rail.core.DrmdLayout.layout(live.data(state, spec, sc, partTurn, t.flipped()));
            }
            boolean moveNow = fresh || step != sc.moveStep;
            if (moveNow) {
                sc.moveStep = step;
                sc.progress = state.progress;
            }
            boolean flashed = red != sc.red;
            sc.red = red;
            if (fresh || moveNow || turned || v.closeMoved || flashed) {
                // a new layout appears at once (the displays it reuses don't glide over from elsewhere)
                live.apply(sc, spec, base, rot, sc.progress, fresh ? 0 : interp, fresh ? 0 : LiveScreens.MOVE_TICKS,
                        v.closeAt, fresh ? 0 : v.closeTicks, red);
            }
        }
    }

    /**
     * A display over the screens while the doors close. It is sent where it has to be at the end of
     * each quarter second, with the time to get there, and the client slides it there smoothly.
     */
    private static void overlay(PartView pv, Quat frame, TrainSpec spec, boolean shown, double elapsed, double window) {
        TrainSpec.Overlay o = pv.overlay;
        if (!o.flashModel.isEmpty()) {
            // the arrows flash red and pink on the server's clock, so the title can flash with them
            String model = !shown || spec.closingArrowsRed(elapsed) ? o.model : o.flashModel;
            if (!model.equals(pv.model)) {
                pv.model = model;
                Material m = Material.matchMaterial(pv.part.value);
                pv.fake.setItem(Fake.modelItem(m == null ? Material.STRUCTURE_VOID : m, model, -1));
            }
        }
        if (!shown) {
            // waits, hidden, where the animation starts
            pv.run = -1;
            pv.segment = Integer.MIN_VALUE;
            pv.fake.setVisible(false);
            pv.fake.setTransformTicks(0);
            placeOverlay(pv, frame, spec, 0);
            return;
        }
        // the bars can close more than once in that time (repeat), each run as long
        double cycle = window / spec.closingRepeat;
        int run = (int) Math.min(spec.closingRepeat - 1, Math.floor(elapsed / cycle));
        if (spec.closingWarning(elapsed)) {
            // the warning: the bars stay open at the edges and only their red arrows flash
            // (the arrows' texture flashes by itself)
            pv.run = -1;
            pv.segment = Integer.MIN_VALUE;
            pv.fake.setTransformTicks(0);
            placeOverlay(pv, frame, spec, 0);
            pv.fake.setVisible(true);
            return;
        }
        double local = elapsed - run * cycle;
        if (pv.run >= 0 && run != pv.run) {
            // the next run starts: jump back to the start now, slide on from there next tick
            pv.run = run;
            pv.segment = Integer.MIN_VALUE;
            pv.fake.setTransformTicks(0);
            placeOverlay(pv, frame, spec, 0);
            return;
        }
        pv.run = run;
        int segment = (int) Math.floor(local * 20 / SEGMENT_TICKS);
        if (segment == pv.segment) {
            return;
        }
        pv.segment = segment;
        double target = Math.min(cycle, (segment + 1) * SEGMENT_TICKS / 20.0);
        int ticks = (int) Math.max(1, Math.round((target - local) * 20));
        // each run waits a moment (pause) with the bars open, then they close in the rest of it
        double pause = Math.min(spec.closingPause, cycle * 0.9);
        double moving = Math.max(0, target - pause) / (cycle - pause);
        placeOverlay(pv, frame, spec, spec.closingAt(moving));
        pv.fake.setTransformTicks(ticks);
        pv.fake.setVisible(true);
    }

    /**
     * Places an overlay {@code along} (0-1) of the way: slid along the screen, or stretched from a
     * screen edge. Item models are drawn turned round, so the model's z is the display's -z.
     */
    private static void placeOverlay(PartView pv, Quat frame, TrainSpec spec, double along) {
        Part part = pv.part;
        TrainSpec.Overlay o = pv.overlay;
        Quat rot = frame.mul(Quat.euler(part.yaw, part.pitch, part.roll));
        Vec3 t = frame.rotate(new Vec3(part.x, part.y, part.z)).add(DOWN);
        double travel = spec.closingTravel * along;
        Vec3 scale = new Vec3(part.sx, part.sy, part.sz);
        if (Double.isNaN(o.pivot)) {
            t = t.add(rot.rotate(new Vec3(0, 0, -o.move * travel * part.sz)));
        } else {
            double s = (o.width + travel) / o.width;
            double pivot = -o.pivot * part.sz;
            t = t.add(rot.rotate(new Vec3(0, 0, pivot * (1 - s))));
            scale = new Vec3(part.sx, part.sy, part.sz * s);
        }
        pv.fake.setTransform(t, rot, scale);
    }

    /** The screen model a train shows now, or null for none. */
    private String screenModel(Train t) {
        TrainSpec spec = t.spec;
        if (spec.screenRunning.isEmpty()) {
            return null;
        }
        Stop stop = t.stop();
        Route route = rail.shownRoute(t);
        String template;
        String side = "";
        String here = "", next = "";
        int frame = 0;
        int progress = 0;
        if (t.state() == Train.State.PARKED || stop == null || route == null) {
            template = spec.screenOff;
        } else if (t.state() == Train.State.STOPPED) {
            here = code(spec, stop.platform);
            boolean[] s = openSides(t);
            side = s[0] ? "left" : "right";
            DoorPhase phase = t.doorPhase();
            if (phase == DoorPhase.WARNING || phase == DoorPhase.CLOSING) {
                template = spec.screenClosing;
                // the closing animation runs from the warning until the doors are shut
                double window = Math.max(0.5, spec.doorWarnSeconds + spec.doorMoveSeconds);
                frame = (int) Math.min(spec.screenClosingFrames - 1,
                        Math.max(0, Math.floor(t.secondsSinceWarning() / window * spec.screenClosingFrames)));
            } else if (phase == DoorPhase.CLOSED && t.stopTimer() > 3) {
                if (stop.terminus && stop.departsAs == null) {
                    template = spec.screenOff;
                } else {
                    Stop after = t.stopAfter();
                    next = after == null ? "" : code(spec, after.platform);
                    template = spec.screenRunning;
                }
            } else {
                template = spec.screenOpen;
            }
        } else {
            next = code(spec, stop.platform);
            boolean[] s = sidesAt(t, stop);
            side = s[0] ? "left" : "right";
            template = t.arriving() ? spec.screenArriving : spec.screenRunning;
            // the train arrow on the route map moves with the train between the two stations
            int steps = Math.max(1, spec.screenProgressSteps);
            progress = (int) Math.min(steps - 1, Math.floor(t.legProgress() * steps));
        }
        Platform last = route == null || route.platforms.isEmpty() ? null
                : rail.network().platform(route.platforms.get(route.platforms.size() - 1));
        String model = template.replace("{dest}", code(spec, last)).replace("{next}", next).replace("{here}", here)
                .replace("{side}", side).replace("{frame}", String.valueOf(frame))
                .replace("{progress}", String.valueOf(progress));
        if (!screenModels.isEmpty() && !screenModels.contains(model)) {
            return spec.screenOff.isEmpty() ? null : spec.screenOff;
        }
        return model.isEmpty() ? null : model;
    }

    private static String code(TrainSpec spec, Platform p) {
        if (p == null) {
            return "";
        }
        String c = spec.screenCodes.get(p.station.toUpperCase(Locale.ROOT));
        return c == null ? p.station.toLowerCase(Locale.ROOT) : c;
    }

    /** How far a player can see trains: the set distance, but not past their loaded chunks (and
     *  not past LOW_RANGE for a player in low detail mode). */
    private double range(Player p) {
        int chunks = Math.min(p.getWorld().getViewDistance(), Math.max(2, p.getClientViewDistance()));
        double r = Math.min(rail.viewDistance(), chunks * 16.0 - 8);
        return lowDetail(p) ? Math.min(r, LOW_RANGE) : r;
    }

    /** Low detail mode (/lowdetail, for slow computers): trains are their far look (a box with
     *  pictures, a few faces) until LOW_DETAIL blocks away or ridden, and aren't drawn past LOW_RANGE. */
    public static final double LOW_DETAIL = 10, LOW_RANGE = 96;
    private static final org.bukkit.NamespacedKey LOW_KEY = java.util.Objects.requireNonNull(org.bukkit.NamespacedKey.fromString("lumina:low_detail"));

    public static boolean lowDetail(Player p) {
        Byte b = p.getPersistentDataContainer().get(LOW_KEY, org.bukkit.persistence.PersistentDataType.BYTE);
        return b != null && b != 0;
    }

    public static void setLowDetail(Player p, boolean on) {
        if (on) {
            p.getPersistentDataContainer().set(LOW_KEY, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        } else {
            p.getPersistentDataContainer().remove(LOW_KEY);
        }
    }

    static boolean near(Player p, Vec3 point, double distance) {
        double dx = p.getLocation().getX() - point.x();
        double dy = p.getLocation().getY() - point.y();
        double dz = p.getLocation().getZ() - point.z();
        return dx * dx + dy * dy + dz * dz <= distance * distance;
    }

    public void remove(Train t) {
        View v = views.remove(t.id);
        if (v != null) {
            v.destroy(Bukkit.getOnlinePlayers());
        }
    }

    public void clear() {
        for (View v : views.values()) {
            v.destroy(Bukkit.getOnlinePlayers());
        }
        views.clear();
    }

    private void forget(UUID player) {
        for (View v : views.values()) {
            v.forget(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        forget(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        forget(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        forget(e.getPlayer().getUniqueId());
    }
}
