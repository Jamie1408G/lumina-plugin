package nl.jamie1408g.lumina.rail.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What a train's door screen (DRMD) shows, worked out live from the stations, as a list of
 * rectangles and texts on a 768 x 103 canvas (the size of the pictures in the pack). The plugin
 * draws each with a text display on the screen, so names always match network.yml. Plain Java.
 */
public final class DrmdLayout {

    public static final int W = 768;
    public static final int H = 103;

    /** Depth layers, from the screen outwards. */
    public static final int BACK = 0, SHAPE = 1, PILL = 2, TEXT = 3;

    private static final int WHITE = 0xFFFFFF, DARK = 0x333333, MID = 0x515151, GREY = 0x8A8A8A, PASSED = 0xBDBDBD;
    private static final int GREEN = 0x00A04A, BOX_GREY = 0xE4E4E4;

    /** One thing to draw. Texts: x is the left edge, y the top of the capitals, cap their height. */
    public static final class El {
        public boolean rect;
        public double x, y, w, h;
        public String text = "";
        public int color = DARK;
        /** Background behind a text (0 = none), or the colour of a rectangle; 0xRRGGBB. */
        public int bg;
        public boolean bold;
        public double cap;
        public int layer = TEXT;
        /** Set on the parts that move with the train between two stations (the arrow, the grey line). */
        public String moving = "";
        /** For moving parts: where they are at progress 0 and 1 (x of the arrow, end of the grey line). */
        public double from, to;

        @Override
        public String toString() {
            return (rect ? "rect" : "text '" + text + "'") + " @" + Math.round(x) + "," + Math.round(y);
        }
    }

    /** A station as the screens show it. */
    public static final class Stn {
        public String code = "";
        public String name = "";
        /** Other lines here: code, name and colour each. */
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

        String label(String key, String def) {
            String s = labels.get(key);
            return s == null ? def : s;
        }
    }

    // ------------------------------------------------------------ text widths (Minecraft's font)

    /** Advance of the characters 32-126 in Minecraft's default font, in font pixels. */
    private static final int[] ADVANCE = {4, 2, 4, 6, 6, 6, 6, 2, 4, 4, 4, 6, 2, 6, 2, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 2, 2,
            5, 6, 5, 6, 7, 6, 6, 6, 6, 6, 6, 6, 6, 4, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 4, 6, 4, 6, 6, 3, 6,
            6, 6, 6, 6, 5, 6, 6, 2, 6, 5, 3, 6, 6, 6, 6, 6, 6, 6, 4, 6, 6, 6, 6, 6, 6, 4, 2, 4, 7};

    /** Width of a text in font pixels (what the text display uses), bold adds one per character. */
    public static int width(String s, boolean bold) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int a = c >= 32 && c <= 126 ? ADVANCE[c - 32] : 8;
            w += a + (bold && c != ' ' ? 1 : 0);
        }
        return w;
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

    /**
     * A text: align -1 left (x is the left edge), 0 centred on x, 1 right (x is the right edge).
     * Made smaller to fit maxWidth (pixels; 0 = any width). Returns it, or null for an empty text.
     */
    private El text(String s, double x, double y, double cap, int color, boolean bold, int align, double maxWidth) {
        if (s == null || s.isBlank()) {
            return null;
        }
        El e = new El();
        e.text = s;
        e.bold = bold;
        e.color = color;
        double unit = cap / 7.0;
        double w = width(s, bold) * unit;
        if (maxWidth > 0 && w > maxWidth) {
            unit = maxWidth / width(s, bold);
            w = maxWidth;
        }
        e.cap = unit * 7;
        e.x = align < 0 ? x : align == 0 ? x - w / 2 : x - w;
        e.y = y + (cap - e.cap) / 2; // a smaller text stays centred on the same line
        out.add(e);
        return e;
    }

    /** Width a text takes on the canvas at a capital height. */
    private static double px(String s, boolean bold, double cap) {
        return width(s, bold) * cap / 7.0;
    }

    /** A code in a coloured box ("LM2"); x as for text. Returns the box's right edge. */
    private double pill(String code, double x, double y, double cap, int fg, int bg, int align) {
        if (code == null || code.isBlank()) {
            return x;
        }
        String s = " " + code + " ";
        El e = text(s, x, y, cap, fg, true, align, 0);
        e.bg = bg;
        e.layer = TEXT;
        return e.x + px(s, true, e.cap);
    }

    private double pillWidth(String code, double cap) {
        return code == null || code.isBlank() ? 0 : px(" " + code + " ", true, cap);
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
            default -> l.idle(d);
        }
        return l.out;
    }

    private void background() {
        rect(0, 0, W, H, WHITE, BACK);
    }

    /** The purple panel on the left with a code, a label and a big station name. */
    private void panel(Data d, Stn s, String label) {
        rect(0, 0, 235, H, d.line, SHAPE);
        if (s != null) {
            pill(s.code, 10, 9, 11, d.line, WHITE, -1);
            text(label, 11, 37, 8, WHITE, false, -1, 214);
            text(s.name, 10, 57, 22, WHITE, true, -1, 215);
        }
    }

    /** "to [LM3] Bukit Simei" over a line. */
    private void header(Data d) {
        double x = 14;
        El to = text(d.label("to", "to"), x, 9, 9, DARK, false, -1, 0);
        if (to != null) {
            x += px(d.label("to", "to"), false, 9) + 6;
        }
        if (d.dest != null) {
            x = pill(d.dest.code, x, 8, 10, WHITE, d.line, -1) + 6;
            text(d.dest.name, x, 9, 10, DARK, true, -1, 754 - x);
        }
        rect(10, 29, 748, 2, d.line, SHAPE);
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
        if (d.aheadLeft) {
            text("\u25C0 " + to, 248, 8, 9, MID, true, -1, 300);
            text(d.lineName, 760, 8, 9, MID, true, 1, 200);
        } else {
            text(to + " \u25B6", 760, 8, 9, MID, true, 1, 300);
            text(d.lineName, 248, 8, 9, MID, true, -1, 200);
        }
        // the line, grey where the train has already been
        double start = atBehind != null ? behindX : atMiddle != null ? middle : aheadX;
        rect(Math.min(start, aheadX), 59, Math.abs(aheadX - start), 10, d.line, SHAPE);
        double lastX = end ? middle : behindX;  // the station it left
        double nextX = end ? aheadX : middle;   // the station it goes to
        if (end && atBehind != null) {
            rect(Math.min(behindX, middle), 59, Math.abs(middle - behindX), 10, PASSED, PILL);
        }
        if (d.prev != null) {
            // the plugin stretches this grey line and slides the arrow as the train runs
            El grey = rect(Math.min(lastX, nextX), 59, 0, 10, PASSED, PILL);
            grey.moving = "grey";
            grey.from = lastX;
            grey.to = nextX;
            El arrow = text(d.aheadLeft ? "\u25C0" : "\u25B6", lastX, 59.5, 9, WHITE, false, 0, 0);
            arrow.moving = "arrow";
            arrow.from = lastX;
            arrow.to = nextX;
        }
        station(d, atAhead, aheadX, d.aheadLeft ? -1 : 1, DARK, end, false);
        station(d, atMiddle, middle, 0, end ? PASSED : DARK, !end, end);
        station(d, atBehind, behindX, d.aheadLeft ? 1 : -1, PASSED, false, true);
    }

    /** A station on the map: its name over the line and its code (and changes) on it. */
    private void station(Data d, Stn s, double x, int align, int nameColor, boolean highlight, boolean passed) {
        if (s == null) {
            return;
        }
        double nameX = align < 0 ? 248 : align > 0 ? 760 : x;
        text(s.name, nameX, 38, highlight ? 10 : 9, nameColor, highlight, align, 165);
        // the codes: this line's, then the lines you can change to
        double cap = 8;
        double total = pillWidth(s.code, cap);
        for (String[] c : s.changes) {
            total += pillWidth(c[0], cap);
        }
        double own = pillWidth(s.code, cap);
        double px = align < 0 ? x - own / 2 : align > 0 ? x + own / 2 - total : x - total / 2;
        if (highlight) {
            rect(px - 3, 55, total + 6, 18, lighter(d.line), SHAPE);
        }
        px = pill(s.code, px, 60, cap, WHITE, passed ? PASSED : d.line, -1);
        for (String[] c : s.changes) {
            px = pill(c[0], px, 60, cap, WHITE, passed ? PASSED : parse(c[2]), -1);
        }
    }

    /** A pale version of a colour (for the ring round the next station). */
    static int lighter(int rgb) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        r = r + (255 - r) * 7 / 10;
        g = g + (255 - g) * 7 / 10;
        b = b + (255 - b) * 7 / 10;
        return (r << 16) | (g << 8) | b;
    }

    private void arriving(Data d) {
        background();
        header(d);
        Stn s = d.next;
        if (s == null) {
            return;
        }
        text(d.label("arriving-at", "Arriving at"), 20, 39, 8, MID, false, -1, 0);
        double x = pill(s.code, 20, 58, 12, WHITE, d.line, -1) + 5;
        for (String[] c : s.changes) {
            x = pill(c[0], x, 58, 12, WHITE, parse(c[2]), -1) + 5;
        }
        text(s.name, x + 3, 56, 18, DARK, true, -1, 520 - x);
        if (!s.places.isBlank()) {
            text(d.label("alight-for", "Alight here for") + "  " + s.places, 20, 89, 6, MID, false, -1, 500);
        }
        // which side the doors open
        rect(533, 46, 222, 30, d.doorsHere ? GREEN : BOX_GREY, SHAPE);
        int fg = d.doorsHere ? WHITE : GREY;
        text(d.label("doors-will-open", "Doors will open on"), 545, 51, 6, fg, false, -1, 200);
        text(d.doorsHere ? d.label("this-side", "this side") : d.label("other-side", "the other side"), 545, 62, 9, fg, true, -1, 200);
        double y = 86;
        for (String[] c : s.changes) {
            pill(d.label("change-for", "Change for") + " " + c[0] + "  " + c[1], 755, y, 6, WHITE, parse(c[2]), 1);
            y -= 11;
            break;
        }
    }

    private void open(Data d) {
        background();
        panel(d, d.next, d.label("this-station", "This station"));
        rect(247, 8, 266, 87, d.doorsHere ? GREEN : BOX_GREY, SHAPE);
        int fg = d.doorsHere ? WHITE : GREY;
        text(d.doorsHere ? d.label("doors-open-here", "Doors open on this side") : d.label("doors-open-other", "Doors open on the other side"),
                380, 46, 11, fg, true, 0, 250);
        Stn s = d.next;
        if (s == null) {
            return;
        }
        double y = 10;
        if (!s.changes.isEmpty()) {
            text(d.label("change-here", "Change here for"), 528, y, 7, MID, false, -1, 230);
            y += 14;
            for (String[] c : s.changes) {
                pill(c[0] + "  " + c[1], 528, y, 8, WHITE, parse(c[2]), -1);
                y += 16;
                if (y > 60) {
                    break;
                }
            }
            y += 4;
        }
        if (!s.places.isBlank()) {
            text(d.label("alight-for", "Alight here for"), 528, y, 7, MID, false, -1, 230);
            text(s.places, 528, y + 14, 10, DARK, true, -1, 232);
        }
    }

    private void closing(Data d) {
        background();
        header(d);
        text(d.label("doors-closing", "Doors Closing"), 384, 45, 20, DARK, true, 0, 560);
        text(d.label("stand-clear", "Please stand clear of the doors"), 384, 76, 8, GREY, false, 0, 560);
    }

    private void idle(Data d) {
        background();
        rect(0, 0, 235, H, d.line, SHAPE);
        text(d.lineCode, 117, 40, 22, WHITE, true, 0, 210);
        text(d.label("not-in-service", "Not in service"), 260, 34, 14, MID, true, -1, 490);
        text(d.label("do-not-board", "Please do not board this train"), 260, 62, 9, GREY, false, -1, 490);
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
}
