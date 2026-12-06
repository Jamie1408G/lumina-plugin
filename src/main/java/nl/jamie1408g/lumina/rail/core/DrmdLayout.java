package nl.jamie1408g.lumina.rail.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What a train's door screen (DRMD) shows, worked out live from the stations, on a 768 x 103 canvas
 * (the size of the pictures in the pack). Everything is text in the pack's DRMD fonts (Noto Sans,
 * plus rounded pills and boxes, door icons, arrows and spaces as glyphs, see {@link DrmdFont}),
 * except plain rectangles; the plugin draws each with a text display. Plain Java.
 */
public final class DrmdLayout {

    public static final int W = 768;
    public static final int H = 103;

    /**
     * Depth layers, from the screen outwards. Things that overlap are never on the same layer: two
     * displays at the same depth flicker through each other (the grey over the line, a ring under the
     * line's pills). OVER: the grey of the line where the train has been; ARROW: the train's arrow.
     */
    public static final int BACK = 0, SHAPE = 1, OVER = 2, RING = 3, PILL = 4, ARROW = 5, TEXT = 6, COVER = 7, TOP = 8;

    private static final int WHITE = 0xFFFFFF, DARK = 0x222222, MID = 0x515151, GREY = 0x8A8A8A, PASSED = 0xBDBDBD;
    private static final int GREEN = 0x009E49, BOX_GREY = 0xECECEC, OTHER_TEXT = 0x666666;

    /** A piece of text in one colour and weight (may hold shape and space glyphs). */
    public record Run(String text, int color, boolean bold) {
    }

    /**
     * One thing to draw: a plain rectangle (x, y, w, h, bg), or a line of glyphs that starts at x
     * with its baseline at {@code base}, {@code u} canvas pixels per font unit, {@code k} units long.
     */
    public static final class El {
        public boolean rect;
        public double x, y, w, h;
        public int bg;
        public int layer = TEXT;
        public final List<Run> runs = new ArrayList<>();
        public double base, u;
        public int k;
        /** The parts that move with the train between two stations ("arrow", "grey"). */
        public String moving = "";
        /** Moving parts: the arrow's middle, or the grey line's end, at progress 0 and 1. */
        public double from, to;

        /** The text, all runs together. */
        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Run r : runs) {
                sb.append(r.text);
            }
            return sb.toString();
        }

        @Override
        public String toString() {
            return (rect ? "rect" : "text '" + text() + "'") + " @" + Math.round(x) + "," + Math.round(rect ? y : base);
        }
    }

    /** A station as the screens show it. */
    public static final class Stn {
        public String code;
        public String name;
        /** Other lines here: code, name and colour ("#0095DA") each. */
        public final List<String[]> changes = new ArrayList<>();
        /** "Alight here for" places, or empty. */
        public String places = "";

        public Stn(String code, String name) {
            this.code = code;
            this.name = name;
        }
    }

    /** Everything one screen needs. */
    public static final class Data {
        /** map, arriving, open, closing or idle. */
        public String state = "idle";
        public int line = 0x7B00B5;
        public String lineCode = "";
        public String lineName = "";
        public Stn dest;
        /** The station it drives to (map, arriving) or stands at (open). */
        public Stn next;
        public Stn prev;
        public Stn prev2;
        public Stn after;
        /** The train goes to the left of this screen (as you look at it). */
        public boolean aheadLeft = true;
        /** The doors open on this screen's side. */
        public boolean doorsHere = true;
        /** Labels from messages.yml (next-station, this-station...). */
        public Map<String, String> labels = Map.of();
        /** The warning box's flash: on or off. */
        public boolean flash;

        String label(String key, String def) {
            String s = labels.get(key);
            return s == null ? def : s;
        }
    }

    // ------------------------------------------------------------ glyph strings

    /** Spaces that move the pen by n units (negative = back). */
    static String move(int n) {
        StringBuilder sb = new StringBuilder();
        char base = n < 0 ? DrmdFont.BACK : DrmdFont.ON;
        int m = Math.abs(n);
        for (int i = 9; i >= 0; i--) {
            while (m >= (1 << i)) {
                sb.append((char) (base + i));
                m -= 1 << i;
            }
        }
        return sb.toString();
    }

    /** A shape glyph followed by a step back of one unit, so shapes join up. */
    private static String shape(char c) {
        return "" + c + DrmdFont.BACK;
    }

    /**
     * Fill glyphs (from a family's first fill) making a solid bar n units wide. Each fill is drawn a
     * unit wider than it steps on, so they overlap and no hairline shows between them.
     */
    private static String fill(char first, int n) {
        StringBuilder sb = new StringBuilder();
        int m = Math.max(0, n);
        for (int i = DrmdFont.FILLS.length - 1; i >= 0; i--) {
            while (m >= DrmdFont.FILLS[i]) {
                sb.append((char) (first + i)).append((char) (DrmdFont.BACK + 1));
                m -= DrmdFont.FILLS[i];
            }
        }
        return sb.toString();
    }

    private static int width(String s, boolean bold) {
        return DrmdFont.width(s, bold);
    }

    // ------------------------------------------------------------ building blocks

    private final List<El> out = new ArrayList<>();

    private El rect(double x, double y, double w, double h, int color, int layer) {
        El e = new El();
        e.rect = true;
        e.x = x;
        e.y = y;
        e.w = w;
        e.h = h;
        e.bg = color;
        e.layer = layer;
        out.add(e);
        return e;
    }

    /** A glyph line: runs at a scale, placed with its pen start at x and baseline at base. */
    private El glyphs(List<Run> runs, double x, double base, double u, int layer) {
        El e = new El();
        e.runs.addAll(runs);
        e.x = x;
        e.base = base;
        e.u = u;
        e.layer = layer;
        int k = 0;
        for (Run r : runs) {
            k += width(r.text, r.bold);
        }
        e.k = k;
        out.add(e);
        return e;
    }

    /**
     * A text: capitals {@code cap} pixels high with their top at {@code top}; align -1 left (x is
     * the left edge), 0 centred on x, 1 right (x is the right edge). Made smaller (staying centred
     * on the same line) to fit maxWidth when given. Returns the right edge, or x for an empty text.
     */
    private double text(String s, double x, double top, double cap, int color, boolean bold, int align, double maxWidth) {
        if (s == null || s.isBlank()) {
            return x;
        }
        double u = cap / DrmdFont.CAP;
        double w = width(s, bold) * u;
        if (maxWidth > 0 && w > maxWidth) {
            u = maxWidth / width(s, bold);
            w = maxWidth;
        }
        double real = u * DrmdFont.CAP;
        double base = top + cap / 2 + real / 2;
        double left = align < 0 ? x : align == 0 ? x - w / 2 : x - w;
        glyphs(List.of(new Run(s, color, bold)), left, base, u, TEXT);
        return left + w;
    }

    /** One coloured part of a pill: its runs and background colour. */
    private record Seg(List<Run> runs, int bg) {
        static Seg of(String text, int fg, boolean bold, int bg) {
            return new Seg(List.of(new Run(text, fg, bold)), bg);
        }

        int textWidth() {
            int t = 0;
            for (Run r : runs) {
                t += DrmdFont.width(r.text, r.bold);
            }
            return t;
        }

        int size() {
            return Math.max(textWidth() + 2 * PAD, DrmdFont.PILL_R + 6);
        }
    }

    /** Room (units) between the text and the ends of a pill, so the round ends have space. */
    private static final int PAD = 15;

    private static int pillWidth(List<Seg> segs) {
        int total = 0;
        for (Seg s : segs) {
            total += s.size();
        }
        return Math.max(total, 2 * DrmdFont.PILL_R);
    }

    /**
     * A pill with rounded ends, one or more coloured parts side by side ("LM2 | CTL"), the text of
     * each in its middle, capitals {@code cap} high. With a ring colour (not -1), a pale ring round it.
     * {@code centreY} is the middle of the pill. align as for text. Returns {left, right} of the pill.
     */
    private double[] pill(List<Seg> segs, double x, double centreY, double cap, int align, int ring) {
        double u = cap / DrmdFont.CAP;
        int total = pillWidth(segs);
        int grow = ring == -1 ? 0 : DrmdFont.RING_R - DrmdFont.PILL_R;
        double width = total * u;
        double left = align < 0 ? x : align == 0 ? x - width / 2 : x - width;
        // the pill reaches PILL_A units above the baseline and PILL_H - PILL_A below it
        double base = centreY + (DrmdFont.PILL_A - DrmdFont.PILL_H / 2.0) * u;
        // ring, pill and its text each on their own display and depth: glyphs that overlap in one
        // display flicker through each other (the game draws them a font page at a time)
        if (ring != -1) {
            int rw = total + 2 * grow;
            glyphs(List.of(new Run(shape(DrmdFont.RING_LEFT) + fill(DrmdFont.RING_FILL, rw - 2 * DrmdFont.RING_R)
                    + shape(DrmdFont.RING_RIGHT), ring, false)), left - grow * u, base, u, RING);
        }
        List<Run> shapes = new ArrayList<>(), texts = new ArrayList<>();
        pillRuns(segs, shapes, texts);
        glyphs(shapes, left, base, u, PILL);
        glyphs(texts, left, base, u, TEXT);
        return new double[]{left, left + width};
    }

    /**
     * The glyphs of a pill: its shapes added to runs and its texts to texts, each from the same pen
     * start to the pill's right end (to be drawn as two displays, the text in front). Returns its
     * width in units. The text sits on the baseline the pill is drawn for, which is CAP / 2 units
     * under its middle, as for a line of text.
     */
    private static int pillRuns(List<Seg> segs, List<Run> runs, List<Run> texts) {
        int total = pillWidth(segs);
        for (int i = 0; i < segs.size(); i++) {
            int middle = segs.get(i).size();
            StringBuilder sb = new StringBuilder();
            if (i == 0) {
                sb.append(shape(DrmdFont.PILL_LEFT));
                middle -= DrmdFont.PILL_R;
            }
            if (i == segs.size() - 1) {
                middle -= DrmdFont.PILL_R;
            }
            sb.append(fill(DrmdFont.PILL_FILL, middle));
            if (i == segs.size() - 1) {
                sb.append(shape(DrmdFont.PILL_RIGHT));
            }
            runs.add(new Run(sb.toString(), segs.get(i).bg, false));
        }
        for (Seg s : segs) {
            int spare = s.size() - s.textWidth();
            texts.add(new Run(move(spare / 2), WHITE, false));
            texts.addAll(s.runs);
            texts.add(new Run(move(spare - spare / 2), WHITE, false));
        }
        return total;
    }

    /** A box with rounded corners. */
    private void box(double x, double y, double w, double h, int color) {
        double u = h / DrmdFont.BOX_H;
        int units = (int) Math.round(w / u);
        String s = shape(DrmdFont.BOX_LEFT) + fill(DrmdFont.BOX_FILL, units - 2 * DrmdFont.BOX_R) + shape(DrmdFont.BOX_RIGHT);
        glyphs(List.of(new Run(s, color, false)), x, y + DrmdFont.BOX_A * u, u, SHAPE);
    }

    /** One glyph (an icon), its top at y, {@code height} pixels high for a glyph of glyphHeight units. */
    private El icon(char c, double x, double y, double height, int glyphHeight, int ascent, int color) {
        double u = height / glyphHeight;
        return glyphs(List.of(new Run(String.valueOf(c), color, false)), x, y + ascent * u, u, TEXT);
    }

    // ------------------------------------------------------------ the screens

    /** The things to draw for a screen. */
    public static List<El> layout(Data d) {
        DrmdLayout l = new DrmdLayout();
        switch (d.state) {
            case "map" -> l.map(d);
            case "arriving" -> l.arriving(d);
            case "open" -> l.open(d);
            case "closing" -> l.closing(d);
            case "warning" -> l.warning(d);
            default -> l.idle(d);
        }
        return l.out;
    }

    private void background() {
        rect(0, 0, W, H, WHITE, BACK);
    }

    /** The coloured panel on the left with the station's code, a label and its name. */
    private void panel(Data d, Stn s, String label) {
        rect(0, 0, 235, H, d.line, SHAPE);
        if (s != null) {
            pill(List.of(Seg.of(s.code, d.line, true, WHITE)), 10, 18.5, 9.5, -1, -1);
            text(label, 11, 37, 8, WHITE, false, -1, 214);
            text(s.name, 10, 58, 21, WHITE, true, -1, 215);
        }
    }

    /** "to [LM3] Bukit Simei" over a line. */
    private void header(Data d) {
        double x = text(d.label("to", "to"), 14, 11, 9, DARK, false, -1, 0) + 7;
        if (d.dest != null) {
            double[] p = pill(List.of(Seg.of(d.dest.code, WHITE, true, d.line)), x, 15.5, 7.5, -1, -1);
            text(d.dest.name, p[1] + 7, 10.5, 10, DARK, true, -1, 754 - p[1] - 7);
        }
        rect(10, 29, 748, 2, d.line, SHAPE);
    }

    /** The parts of a station's pill: its own code, then the lines you can change to. */
    private static List<Seg> codes(Data d, Stn s, boolean passed) {
        List<Seg> segs = new ArrayList<>();
        segs.add(Seg.of(s.code, WHITE, true, passed ? PASSED : d.line));
        for (String[] c : s.changes) {
            segs.add(Seg.of(c[0], WHITE, true, passed ? PASSED : parse(c[2])));
        }
        return segs;
    }

    private void map(Data d) {
        background();
        panel(d, d.next, d.label("next-station", "Next station"));
        // three places on the line: the far end ahead, the middle, the near end behind. Usually
        // [after the next | next | last]; on the way to the end of the route [end | last | one before].
        boolean end = d.after == null;
        double left = 275, middle = 502, right = 728;
        double aheadX = d.aheadLeft ? left : right, behindX = d.aheadLeft ? right : left;
        Stn atAhead = end ? d.next : d.after;
        Stn atMiddle = end ? d.prev : d.next;
        Stn atBehind = end ? d.prev2 : d.prev;
        // header: "< To Bukit Simei" on the side it goes to, the line's name on the other side
        String to = d.label("to-dest", "To") + " " + (d.dest == null ? "" : d.dest.name);
        double u = 9 / DrmdFont.CAP;
        if (d.aheadLeft) {
            String tri = shape(DrmdFont.TRI_LEFT) + move(10);
            glyphs(List.of(new Run(tri, MID, false), new Run(to, MID, true)), 248, 18, u, TEXT);
            text(d.lineName, 760, 9, 9, MID, true, 1, 200);
        } else {
            String tri = move(10) + shape(DrmdFont.TRI_RIGHT);
            int k = width(to, true) + width(tri, false);
            glyphs(List.of(new Run(to, MID, true), new Run(tri, MID, false)), 760 - k * u, 18, u, TEXT);
            text(d.lineName, 248, 9, 9, MID, true, -1, 200);
        }
        // the line, grey where the train has already been
        double start = atBehind != null ? behindX : atMiddle != null ? middle : aheadX;
        rect(Math.min(start, aheadX), 59, Math.abs(aheadX - start), 10, d.line, SHAPE);
        double lastX = end ? middle : behindX;  // the station it left
        double nextX = end ? aheadX : middle;   // the station it goes to
        if (end && atBehind != null) {
            rect(Math.min(behindX, middle), 59, Math.abs(middle - behindX), 10, PASSED, OVER);
        }
        if (d.prev != null) {
            // the plugin stretches this grey line and slides the arrow as the train runs
            El grey = rect(Math.min(lastX, nextX), 59, 0, 10, PASSED, OVER);
            grey.moving = "grey";
            grey.from = lastX;
            grey.to = nextX;
            double au = 18.0 / DrmdFont.PILL_H;
            El arrow = icon(d.aheadLeft ? DrmdFont.ARROW_LEFT : DrmdFont.ARROW_RIGHT, lastX, 55, 18, DrmdFont.PILL_H, DrmdFont.PILL_A, WHITE);
            arrow.layer = ARROW;
            arrow.moving = "arrow";
            arrow.from = lastX;
            arrow.to = nextX;
            arrow.x = lastX - DrmdFont.ARROW_W * au / 2;
        }
        station(d, atAhead, aheadX, d.aheadLeft ? -1 : 1, DARK, end, false);
        station(d, atMiddle, middle, 0, end ? PASSED : DARK, !end, end);
        station(d, atBehind, behindX, d.aheadLeft ? 1 : -1, PASSED, false, true);
    }

    /** A station on the map: its name over the line and its pill on it. */
    private void station(Data d, Stn s, double x, int align, int nameColor, boolean highlight, boolean passed) {
        if (s == null) {
            return;
        }
        double nameX = align < 0 ? 248 : align > 0 ? 760 : x;
        text(s.name, nameX, highlight ? 38 : 39, highlight ? 10 : 9, nameColor, highlight, align, 165);
        // its own code sits on the spot; the lines you can change to follow it (kept on the screen)
        List<Seg> segs = codes(d, s, passed);
        double cap = 7.5;
        double u = cap / DrmdFont.CAP;
        double left = x - segs.get(0).size() * u / 2;
        left = Math.max(250, Math.min(left, 758 - pillWidth(segs) * u));
        pill(segs, left, 64, cap, -1, highlight ? lighter(d.line) : -1);
    }

    private void arriving(Data d) {
        background();
        header(d);
        Stn s = d.next;
        if (s == null) {
            return;
        }
        text(d.label("arriving-at", "Arriving at"), 20, 40, 8, MID, false, -1, 0);
        double[] p = pill(codes(d, s, false), 20, 67, 10.5, -1, -1);
        text(s.name, p[1] + 10, 57, 20, DARK, true, -1, 515 - p[1]);
        if (!s.places.isBlank()) {
            String a = d.label("alight-for", "Alight here for") + "  ";
            double u = 6 / DrmdFont.CAP;
            double max = 500;
            int k = width(a, false) + width(s.places, false);
            if (k * u > max) {
                u = max / k;
            }
            glyphs(List.of(new Run(a, MID, false), new Run(s.places, MID, false)), 20, 92, u, TEXT);
        }
        // which side the doors open
        box(534, 46, 219, 31, d.doorsHere ? GREEN : BOX_GREY);
        icon(d.doorsHere ? DrmdFont.DOOR_SMALL_HERE : DrmdFont.DOOR_SMALL_OTHER, 542, 50, 24, DrmdFont.DOOR_SMALL_H,
                DrmdFont.DOOR_SMALL_A, WHITE);
        int fg = d.doorsHere ? WHITE : OTHER_TEXT;
        text(d.label("doors-will-open", "Doors will open on"), 573, 51, 6, fg, false, -1, 175);
        text(d.doorsHere ? d.label("this-side", "this side") : d.label("other-side", "the other side"), 573, 62, 10, fg, true, -1, 175);
        if (!s.changes.isEmpty()) {
            String[] c = s.changes.get(0);
            List<Run> runs = List.of(new Run(d.label("change-for", "Change for") + "  ", WHITE, true), new Run(c[0], WHITE, true),
                    new Run("  " + c[1], WHITE, true));
            pill(List.of(new Seg(runs, parse(c[2]))), 753, 91, 6, 1, -1);
        }
    }

    private void open(Data d) {
        background();
        panel(d, d.next, d.label("this-station", "This station"));
        box(248, 12, 265, 80, d.doorsHere ? GREEN : BOX_GREY);
        icon(d.doorsHere ? DrmdFont.DOOR_BIG_HERE : DrmdFont.DOOR_BIG_OTHER, 255, 23, 57, DrmdFont.DOOR_BIG_H, DrmdFont.DOOR_BIG_A, WHITE);
        int fg = d.doorsHere ? WHITE : OTHER_TEXT;
        text(d.doorsHere ? d.label("doors-open-here", "Doors open on this side") : d.label("doors-open-other", "Doors open on the other side"),
                412, 46, 11, fg, true, 0, 188);
        Stn s = d.next;
        if (s == null) {
            return;
        }
        double y = 11;
        if (!s.changes.isEmpty()) {
            text(d.label("change-here", "Change here for"), 529, y, 7, MID, false, -1, 230);
            y += 17;
            for (String[] c : s.changes) {
                List<Run> runs = List.of(new Run(c[0], WHITE, true), new Run("  " + c[1], WHITE, true));
                pill(List.of(new Seg(runs, parse(c[2]))), 528, y + 5, 7, -1, -1);
                y += 18;
                if (y > 60) {
                    break;
                }
            }
            y += 3;
        }
        if (!s.places.isBlank()) {
            text(d.label("alight-for", "Alight here for"), 529, y, 7, MID, false, -1, 230);
            text(s.places, 528, y + 14, 11, DARK, true, -1, 232);
        }
    }

    private void closing(Data d) {
        background();
        header(d);
        text(d.label("doors-closing", "Doors Closing"), 384, 44, 21, DARK, true, 0, 560);
        text(d.label("stand-clear", "Please stand clear of the doors"), 384, 76, 8, GREY, false, 0, 560);
        // the doors closing: the original animation's strips (a dark bar with its red arrow on white)
        // come in from the edges to meet in the middle, white over everything outside them, as the
        // pictures' masks did. moving: "close-strip" x goes from -> to (and it flashes pink),
        // "cover-w" the width of a white cover from its left edge, "cover-r" its left edge with the
        // right edge (in w) staying put. The covers are text (white glyphs stretched sideways), not
        // display backgrounds: the game draws text pulled towards the viewer, so text under a
        // background showed through it; text over text keeps its order. Everything stays 4 pixels
        // inside the screen's edges, or (standing out from the screen) it showed over its frame.
        double top = DrmdFont.CLOSE_TOP, h = DrmdFont.CLOSE_BOTTOM - top, sw = DrmdFont.CLOSE_W / 2.0;
        double l0 = CLOSE_L0 - STRIP_BAR, l1 = CLOSE_L1 - STRIP_BAR;
        cover(4, top, h, "cover-w", l0 + 1 - 4, l1 + 1 - 4, 0);
        cover(CLOSE_R0 + sw - 1, top, h, "cover-r", CLOSE_R0 + sw - 1, CLOSE_R1 + sw - 1, W - 4);
        double u = 0.5; // the strips are drawn at twice the size: CLOSE_H units for CLOSE_H / 2 pixels
        moving(glyphs(List.of(new Run(shape(DrmdFont.CLOSE_LEFT), WHITE, false)), l0, DrmdFont.CLOSE_BOTTOM, u, TOP),
                "close-strip", l0, l1);
        moving(glyphs(List.of(new Run(shape(DrmdFont.CLOSE_RIGHT), WHITE, false)), CLOSE_R0, DrmdFont.CLOSE_BOTTOM, u, TOP),
                "close-strip", CLOSE_R0, CLOSE_R1);
    }

    /**
     * Where the closing bars are: the left one from x 52 to 381, the right one from 713 to 384 (3
     * wide); the left strip's bar is its last 3 columns, the right strip's its first 3.
     */
    public static final double CLOSE_L0 = 52, CLOSE_L1 = 381, CLOSE_R0 = 713, CLOSE_R1 = 384;
    private static final double STRIP_BAR = 27;

    /** Glyph units of a cover's white fill (stretched sideways to the width needed). */
    public static final int COVER_UNITS = 128;

    private void cover(double x, double top, double h, String how, double from, double to, double right) {
        double u = h / DrmdFont.BOX_H;
        El e = glyphs(List.of(new Run(fill(DrmdFont.BOX_FILL, COVER_UNITS), WHITE, false)), x, top + DrmdFont.BOX_A * u, u, COVER);
        e.w = right;
        moving(e, how, from, to);
    }

    private static void moving(El e, String how, double from, double to) {
        e.moving = how;
        e.from = from;
        e.to = to;
    }

    /** Before the doors move: a flashing warning to stand clear. */
    private void warning(Data d) {
        background();
        header(d);
        box(20, 40, 728, 56, d.flash ? 0xFFB300 : 0xFFD54F);
        icon(DrmdFont.WARNING, 44, 46, 43, DrmdFont.WARNING_H, DrmdFont.WARNING_A, WHITE);
        text(d.label("closing-soon", "Doors closing soon"), 112, 50, 19, DARK, true, -1, 620);
        text(d.label("stand-clear", "Please stand clear of the doors"), 113, 79, 8, 0x3A3A3A, false, -1, 620);
    }

    private void idle(Data d) {
        background();
        rect(0, 0, 235, H, d.line, SHAPE);
        text(d.lineCode, 117, 41, 22, WHITE, true, 0, 210);
        text(d.label("not-in-service", "Not in service"), 260, 34, 15, MID, true, -1, 490);
        text(d.label("do-not-board", "Please do not board this train"), 260, 62, 10, GREY, false, -1, 490);
    }

    /** A pale version of a colour (for the ring round the next station). */
    static int lighter(int rgb) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        r = r + (255 - r) * 7 / 10;
        g = g + (255 - g) * 7 / 10;
        b = b + (255 - b) * 7 / 10;
        return (r << 16) | (g << 8) | b;
    }

    /** "#7B00B5" or "7B00B5" to a colour; purple when it can't be read. */
    public static int parse(String hex) {
        if (hex == null) {
            return 0x7B00B5;
        }
        String h = hex.startsWith("#") ? hex.substring(1) : hex;
        try {
            return Integer.parseInt(h, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return 0x7B00B5;
        }
    }

    // ------------------------------------------------------------ departure boards (PIDS)

    /** A departure board at a station, in the same style as the train screens. */
    public static final class Board {
        public String code = "";
        public String name = "";
        /** The header colour: the line's, or Lumina blue for a board with several lines. */
        public int color = 0x0A2540;
        /** Under the name, for a board of one platform: "Platform A · To Bukit Simei"; or "". */
        public String subtitle = "";
        public String clock = "";
        public int rows = 3;
        public final List<Departure> departures = new ArrayList<>();
        /** Shown when no train is coming. */
        public String none = "No trains at the moment";
    }

    /** One train on a board: its line (code and colour), where it goes, and when ("3 min"). */
    public record Departure(String line, int color, String dest, boolean terminates, String when, boolean now) {
    }

    public static final int BOARD_HEAD = 66, BOARD_ROW = 50, BOARD_FOOT = 6;
    private static final int STRIPE = 0xEEF2F7, SUBTITLE = 0xDCE6F2, NOW = 0x009E49;

    /** How high a board with this many rows is, on its 768 wide canvas. */
    public static int boardHeight(int rows) {
        return BOARD_HEAD + Math.max(1, rows) * BOARD_ROW + BOARD_FOOT;
    }

    /** The things to draw for a departure board (canvas 768 x boardHeight(rows)). */
    public static List<El> board(Board b) {
        DrmdLayout l = new DrmdLayout();
        int rows = Math.max(1, b.rows);
        int h = boardHeight(rows);
        l.rect(0, 0, W, h, WHITE, BACK);
        l.rect(0, 0, W, BOARD_HEAD, b.color, SHAPE);
        // the station: its code in a white pill, its name, and the clock on the right
        double x = 18;
        if (!b.code.isBlank()) {
            x = l.pill(List.of(Seg.of(b.code, b.color, true, WHITE)), 18, BOARD_HEAD / 2.0, 12, -1, -1)[1] + 14;
        }
        double clockW = b.clock.isBlank() ? 0 : width(b.clock, true) * (18.0 / DrmdFont.CAP);
        double room = W - 18 - clockW - 24 - x;
        if (b.subtitle.isBlank()) {
            l.text(b.name, x, BOARD_HEAD / 2.0 - 10, 20, WHITE, true, -1, room);
        } else {
            l.text(b.name, x, 12, 18, WHITE, true, -1, room);
            l.text(b.subtitle, x, 40, 10, SUBTITLE, false, -1, room);
        }
        l.text(b.clock, W - 18, BOARD_HEAD / 2.0 - 9, 18, WHITE, true, 1, 0);
        for (int i = 1; i < rows && !b.departures.isEmpty(); i += 2) {
            l.rect(0, BOARD_HEAD + i * BOARD_ROW, W, BOARD_ROW, STRIPE, SHAPE);
        }
        int shown = 0;
        for (Departure d : b.departures) {
            if (shown >= rows) {
                break;
            }
            l.departure(d, BOARD_HEAD + shown * BOARD_ROW + BOARD_ROW / 2.0);
            shown++;
        }
        if (shown == 0) {
            l.text(b.none, W / 2.0, BOARD_HEAD + rows * BOARD_ROW / 2.0 - 7, 14, GREY, false, 0, W - 40);
        }
        l.rect(0, h - BOARD_FOOT, W, BOARD_FOOT, b.color, SHAPE);
        return l.out;
    }

    /** A row: the line's pill, where it goes and when, as one line of glyphs centred on cy. */
    private void departure(Departure d, double cy) {
        double cap = 15, u = cap / DrmdFont.CAP;
        double left = 18;
        List<Run> shapes = new ArrayList<>(), runs = new ArrayList<>();
        int pen = d.line.isBlank() ? 0 : pillRuns(List.of(Seg.of(d.line, WHITE, true, d.color)), shapes, runs);
        if (!shapes.isEmpty()) {
            glyphs(shapes, left, cy + cap / 2, u, PILL);
        }
        int destAt = (int) Math.round(Math.max(130 - left, pen * u + 16) / u);
        boolean destBold = !d.terminates;
        String when = d.when == null ? "" : d.when;
        int whenW = width(when, true);
        int whenAt = (int) Math.round((W - 18 - left) / u) - whenW;
        String dest = fit(d.dest == null ? "" : d.dest, destBold, whenAt - destAt - (int) Math.round(20 / u));
        runs.add(new Run(move(destAt - pen), WHITE, false));
        runs.add(new Run(dest, d.terminates ? GREY : DARK, destBold));
        pen = destAt + width(dest, destBold);
        runs.add(new Run(move(whenAt - pen), WHITE, false));
        runs.add(new Run(when, d.now ? NOW : DARK, true));
        glyphs(runs, left, cy + cap / 2, u, TEXT);
    }

    /** A text cut short with "…" to fit a width in units. */
    static String fit(String s, boolean bold, int units) {
        if (width(s, bold) <= units) {
            return s;
        }
        String cut = s;
        while (!cut.isEmpty() && width(cut + "…", bold) > units) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut.isEmpty() ? "" : cut.stripTrailing() + "…";
    }
}
