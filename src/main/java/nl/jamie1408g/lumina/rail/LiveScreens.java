package nl.jamie1408g.lumina.rail;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import nl.jamie1408g.lumina.rail.core.DrmdFont;
import nl.jamie1408g.lumina.rail.core.DrmdLayout;
import nl.jamie1408g.lumina.rail.core.DrmdLayout.El;
import nl.jamie1408g.lumina.rail.core.DrmdLayout.Stn;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.Quat;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Depot;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.rail.core.Train.DoorPhase;
import nl.jamie1408g.lumina.rail.core.TrainSpec;
import nl.jamie1408g.lumina.rail.core.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Live door screens (DRMDs): what {@link DrmdLayout} works out from the stations in network.yml,
 * drawn on each screen of a car with text displays: lines of glyphs in the pack's DRMD font (Noto
 * Sans text, rounded pills and boxes, door icons, arrows) and plain coloured rectangles (the font's
 * solid square, stretched). All of it is one font that fits one sheet, and no display has a
 * background, so the game draws all the screens in one go. They only exist for players close to
 * the car. The arrow and the grey line on the route map are slid by the client between updates, so
 * they move smoothly.
 */
final class LiveScreens {

    /** Text displays per screen (the most a screen needs, with room to spare). */
    static final int POOL = 24;
    /** Distance from the screen surface per depth layer (blocks). */
    /** How far the layers stand out from the screen (blocks): enough to keep their order up close, little
     *  enough that nothing stands out over the screen's frame. */
    private static final double BASE = 0.0003, LAYER = 0.0002;
    /** Ticks between the places sent for the moving arrow; the client glides in between. */
    static final int MOVE_TICKS = 10;
    private static final Key FONT = Key.key(DrmdFont.REGULAR);
    /** A plain rectangle: the font's solid square, stretched to the rectangle and coloured. */
    private static final String SOLID = String.valueOf(DrmdFont.SOLID);

    /** One screen on a car: where it is (in the screen part's display, turned like item models) and its displays. */
    static final class Screen {
        final Vec3 center, right, up, normal;
        final Quat basis;
        final Fake[] pool = new Fake[POOL];
        String signature = "";
        List<El> els = List.of();
        long moveStep = Long.MIN_VALUE;
        double progress;
        /** Whether the closing arrows were last drawn red (or pink). */
        boolean red = true;

        Screen(double[] g) {
            // item models are drawn turned round (180 degrees about y): x and z change sign
            center = new Vec3(-g[0], g[1], -g[2]);
            right = new Vec3(-g[3], g[4], -g[5]).normalize();
            up = new Vec3(-g[6], g[7], -g[8]).normalize();
            normal = right.cross(up).normalize();
            basis = Quat.fromBasis(right, up, normal);
            for (int i = 0; i < POOL; i++) {
                Fake f = Fake.text(Component.empty());
                f.setBrightness(15);
                f.setViewRange(0.5f);
                f.setTextStyle(0, 10000, false, 0);
                f.setVisible(false);
                pool[i] = f;
            }
        }
    }

    /** What the whole train shows now (the same for every screen, apart from left/right). */
    static final class State {
        String state = "idle";
        Route route;
        Platform next, prev, prev2, after;
        /** Doors that open at the stop: {left, right} of the physical front. */
        boolean[] doors = {false, false};
        boolean flash;
        double progress;
        String key = "";
    }

    private final RailService rail;
    private Map<String, String> labels = Map.of();

    LiveScreens(RailService rail) {
        this.rail = rail;
    }

    void loadLabels() {
        Map<String, String> m = new HashMap<>();
        for (String k : new String[]{"next-station", "this-station", "arriving-at", "alight-for", "doors-will-open", "this-side",
                "other-side", "doors-open-here", "doors-open-other", "change-here", "change-for", "doors-closing", "stand-clear",
                "not-in-service", "do-not-board", "to", "to-dest", "closing-soon"}) {
            m.put(k, nl.jamie1408g.lumina.util.Msg.strip(rail.t("drmd-" + k)));
        }
        labels = m;
    }

    // ------------------------------------------------------------ what the train shows

    /** Mirrors the picture screens: map while driving, arriving, doors open, closing, or not in service. */
    State state(Train t) {
        State s = new State();
        Stop stop = t.stop();
        Route route = rail.shownRoute(t);
        s.route = route != null ? route : firstRoute(t);
        if (t.state() == Train.State.PARKED || stop == null || route == null || stop.platform == null) {
            s.state = "idle";
        } else if (t.state() == Train.State.STOPPED) {
            DoorPhase phase = t.doorPhase();
            s.doors = TrainRenderer.openSides(t);
            if (phase == DoorPhase.WARNING || phase == DoorPhase.CLOSING) {
                s.state = "closing";
            } else if (phase == DoorPhase.CLOSED && t.stopTimer() > 3) {
                Stop after = t.stopAfter();
                if ((stop.terminus && stop.departsAs == null) || after == null || after.platform == null) {
                    s.state = "idle";
                } else {
                    s.state = "map";
                    window(s, route, after.platform, stop.platform);
                }
            } else {
                s.state = "open";
                s.next = stop.platform;
            }
        } else {
            s.doors = TrainRenderer.sidesAt(t, stop);
            if (t.arriving()) {
                s.state = "arriving";
                s.next = stop.platform;
            } else {
                s.state = "map";
                Stop before = previousStop(t);
                window(s, route, stop.platform, before == null ? null : before.platform);
                // a little ahead: the client glides there over the next half second
                s.progress = t.legProgress(t.speed() * MOVE_TICKS / 20.0);
            }
        }
        s.key = s.state + "|" + (s.route == null ? "" : s.route.id) + "|" + id(s.next) + "|" + id(s.prev) + "|" + id(s.prev2)
                + "|" + id(s.after) + "|" + s.doors[0] + s.doors[1] + "|" + s.flash;
        return s;
    }

    private Route firstRoute(Train t) {
        Depot d = rail.network().depot(t.depotId);
        if (d == null) {
            return null;
        }
        for (long id : d.routes) {
            Route r = rail.network().route(id);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static long id(Platform p) {
        return p == null ? -1 : p.railId;
    }

    /** The stop the train left last (on this run or the one before), or null. */
    private static Stop previousStop(Train t) {
        var it = t.itinerary();
        if (it == null) {
            return null;
        }
        int run = Math.min(it.runs.indexOf(t.currentRun()), it.runs.size() - 1);
        Stop now = t.stop();
        if (run < 0 || now == null) {
            return null;
        }
        var stops = it.runs.get(run).stops;
        int i = stops.indexOf(now);
        if (i > 0) {
            return stops.get(i - 1);
        }
        for (int r = run - 1; r >= 0; r--) {
            var st = it.runs.get(r).stops;
            if (!st.isEmpty()) {
                return st.get(st.size() - 1);
            }
        }
        return null;
    }

    /** The stations round the next one on the route: two before, one after. */
    private void window(State s, Route route, Platform next, Platform last) {
        s.next = next;
        s.prev = last;
        List<Long> ids = route.platforms;
        int at = -1;
        for (int i = 0; i < ids.size() && at < 0; i++) {
            if (ids.get(i) == next.railId && last != null && i > 0 && ids.get(i - 1) == last.railId) {
                at = i; // the visit that comes after the station it left
            }
        }
        for (int i = 0; i < ids.size() && at < 0; i++) {
            if (ids.get(i) == next.railId) {
                at = i;
            }
        }
        if (at < 0) {
            return;
        }
        if (s.prev == null && at > 0) {
            s.prev = rail.network().platform(ids.get(at - 1));
        }
        if (at > 1) {
            s.prev2 = rail.network().platform(ids.get(at - 2));
        }
        if (at + 1 < ids.size()) {
            s.after = rail.network().platform(ids.get(at + 1));
        }
    }

    // ------------------------------------------------------------ per screen

    /** The layout data for one screen of a car. */
    DrmdLayout.Data data(State s, TrainSpec spec, Screen sc, Quat partTurn, boolean trainFlipped) {
        DrmdLayout.Data d = new DrmdLayout.Data();
        d.state = s.state;
        d.labels = labels;
        d.flash = s.flash;
        Route r = s.route;
        String line = r == null ? "" : r.line.toUpperCase(Locale.ROOT);
        d.lineCode = line;
        var l = rail.line(line);
        d.lineName = l == null ? line : l.name();
        d.line = color(spec, line);
        d.next = stn(s.next, line, spec);
        d.prev = stn(s.prev, line, spec);
        d.prev2 = stn(s.prev2, line, spec);
        d.after = stn(s.after, line, spec);
        if (r != null && !r.platforms.isEmpty()) {
            Platform last = rail.network().platform(r.platforms.get(r.platforms.size() - 1));
            d.dest = new Stn(last == null ? "" : last.station.toUpperCase(Locale.ROOT), rail.destination(r));
        }
        // which wall the screen is on, and which way it faces, in the car (x to the left, z to the front)
        Vec3 c = partTurn.rotate(sc.center);
        Vec3 right = partTurn.rotate(sc.right);
        d.doorsHere = c.x() > 0 ? s.doors[0] : s.doors[1];
        double travel = trainFlipped ? -1 : 1;
        d.aheadLeft = right.z() * travel < 0;
        return d;
    }

    private Stn stn(Platform p, String line, TrainSpec spec) {
        if (p == null || p.station.isEmpty()) {
            return null;
        }
        String code = p.station.toUpperCase(Locale.ROOT);
        Stn s = new Stn(code, rail.stationName(code));
        var station = rail.station(code);
        if (station != null) {
            for (String other : station.lineCodes()) {
                if (other.equalsIgnoreCase(line)) {
                    continue;
                }
                var l = rail.line(other);
                s.changes.add(new String[]{other.toUpperCase(Locale.ROOT), l == null ? other : l.name(),
                        String.format("#%06X", color(spec, other))});
            }
            s.places = station.info() == null ? "" : station.info();
        }
        return s;
    }

    /** Screen colour of a line: from railway.yml, else from its colour in network.yml. */
    int color(TrainSpec spec, String line) {
        String hex = spec.lineColors.get(line.toUpperCase(Locale.ROOT));
        if (hex != null && !hex.isBlank()) {
            return DrmdLayout.parse(hex);
        }
        var l = rail.line(line);
        String c = l == null ? "" : l.color();
        if (c.startsWith("#")) {
            return DrmdLayout.parse(c);
        }
        char k = c.length() > 1 ? Character.toLowerCase(c.charAt(1)) : '5';
        return switch (k) {
            case '0' -> 0x000000;
            case '1' -> 0x0000AA;
            case '2' -> 0x00AA00;
            case '3' -> 0x00AAAA;
            case '4' -> 0xAA0000;
            case '6' -> 0xFFAA00;
            case '7' -> 0xAAAAAA;
            case '8' -> 0x555555;
            case '9' -> 0x5555FF;
            case 'a' -> 0x55FF55;
            case 'b' -> 0x55FFFF;
            case 'c' -> 0xFF5555;
            case 'd' -> 0xFF55FF;
            case 'e' -> 0xFFFF55;
            case 'f' -> 0xFFFFFF;
            default -> 0x7B00B5;
        };
    }

    // ------------------------------------------------------------ drawing

    /**
     * Puts a screen's displays where its layout says. {@code base}/{@code rot}: where the screen
     * part is in the car (from the carrier). Moving parts get the train's progress, glided over
     * {@code moveTicks}; everything else uses {@code ticks} like the other parts of the car.
     */
    void apply(Screen sc, TrainSpec spec, Vec3 base, Quat rot, double progress, int ticks, int moveTicks,
               double close, int closeTicks, boolean red) {
        double px = spec.liveScreenWidth / DrmdLayout.W;
        for (int i = 0; i < POOL; i++) {
            Fake f = sc.pool[i];
            if (i >= sc.els.size()) {
                f.setVisible(false);
                continue;
            }
            El e = sc.els.get(i);
            boolean moving = !e.moving.isEmpty();
            boolean closing = e.moving.startsWith("close") || e.moving.startsWith("cover");
            double at = e.from + (e.to - e.from) * close; // where a closing part is now
            if (e.rect) {
                double x = e.x, w = e.w;
                if (e.moving.equals("grey")) {
                    double a = e.from, b = e.from + (e.to - e.from) * progress;
                    x = Math.min(a, b);
                    w = Math.abs(b - a);
                } else if (e.moving.equals("close")) {
                    x = at;
                } else if (e.moving.equals("close-w")) {
                    w = at;
                } else if (e.moving.equals("close-r")) {
                    x = at;
                    w = DrmdLayout.W - at;
                }
                place(f, sc, base, rot, x + 0.45 * w, e.y + e.h, e.layer, rectScale(w, e.h, px), px);
                f.setText(solid(e.bg));
                f.setTextStyle(0, 10000, false, 0);
            } else {
                double u = e.u;
                double x = e.x;
                if (e.moving.equals("arrow")) {
                    x = e.from + (e.to - e.from) * progress - DrmdFont.ARROW_W * u / 2;
                } else if (closing) {
                    x = at;
                }
                double s = u * px / 0.025;
                f.setText(e.moving.equals("close-strip") ? strip(e, red) : component(e));
                f.setTextStyle(0, 10000, false, 0);
                if (e.moving.startsWith("cover")) {
                    // a white cover: its fill stretched sideways from its left edge to the width needed
                    boolean fromLeft = e.moving.equals("cover-w");
                    double left = fromLeft ? e.x : at, width = fromLeft ? at : e.w - at;
                    double fx = Math.max(1e-4, width / (DrmdLayout.COVER_UNITS * u));
                    place(f, sc, base, rot, left - (1 - e.k / 2.0) * u * fx, e.base + 3 * u, e.layer, new Vec3(s * fx, s, s), px);
                    f.setTransformTicks(closeTicks);
                    f.setVisible(true);
                    continue;
                }
                // the display centres its line: the pen starts at (1 - k/2) units, the baseline is
                // 7 units under the top of the 10 unit high line, whose bottom is the origin
                place(f, sc, base, rot, x - (1 - e.k / 2.0) * u, e.base + 3 * u, e.layer, new Vec3(s, s, s), px);
            }
            f.setTransformTicks(closing ? closeTicks : moving ? moveTicks : ticks);
            f.setVisible(true);
        }
    }

    /** The glyph runs of an element as one text, each run in its colour and font. */
    static Component component(El e) {
        return component(e, -1);
    }

    static Component component(El e, int color) {
        // everything in the one DRMD font (bold on its own characters), so the game draws a whole
        // screen in one go instead of once per font sheet
        TextComponent.Builder b = Component.text();
        for (DrmdLayout.Run r : e.runs) {
            b.append(Component.text(r.bold() ? DrmdFont.bold(r.text()) : r.text(), TextColor.color(color < 0 ? r.color() : color)).font(FONT));
        }
        return b.build();
    }

    /**
     * A plain rectangle in a colour: the font's solid square (the whole 10 unit line high, 10 wide,
     * advance 11). Placed with {@link #rectScale} at the rectangle's left edge + 0.45 of its width
     * and its bottom: the pen starts at 1 - 11/2 = -4.5 units, the line's bottom is the origin.
     */
    static Component solid(int rgb) {
        return Component.text(SOLID, TextColor.color(rgb & 0xFFFFFF)).font(FONT);
    }

    /** How much to stretch the solid square to w x h canvas pixels (px blocks each). */
    static Vec3 rectScale(double w, double h, double px) {
        return new Vec3(Math.max(1e-4, w * px / 0.25), Math.max(1e-4, h * px / 0.25), 1);
    }

    /** A doors-closing strip, red or (the glyph after it) pink. */
    static Component strip(El e, boolean red) {
        DrmdLayout.Run r = e.runs.get(0);
        String text = red ? r.text() : (char) (r.text().charAt(0) + 1) + r.text().substring(1);
        return Component.text(text, TextColor.color(0xFFFFFF)).font(FONT);
    }

    /** A display's origin at a canvas point (pixels from the top left), on its layer. */
    private static void place(Fake f, Screen sc, Vec3 base, Quat rot, double cx, double cy, int layer, Vec3 scale, double px) {
        double a = (cx - DrmdLayout.W / 2.0) * px;
        double b = -(cy - DrmdLayout.H / 2.0) * px;
        double n = BASE + layer * LAYER;
        Vec3 p = sc.center.add(sc.right.mul(a)).add(sc.up.mul(b)).add(sc.normal.mul(n));
        f.setTransform(base.add(rot.rotate(p)), rot.mul(sc.basis), scale);
    }
}
