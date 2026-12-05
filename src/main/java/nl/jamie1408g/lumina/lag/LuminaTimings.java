package nl.jamie1408g.lumina.lag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How long Lumina's own work takes on the server's main thread, per part (the railway, faregates,
 * the build tool...), so /lumina lag and lag.log can show whether Lumina itself is part of the lag.
 * Each run is measured with System.nanoTime around it; per window of the lag finder (10 s) this
 * becomes milliseconds per tick (and the longest single run). Main thread only.
 */
public final class LuminaTimings {

    private static final class Section {
        long nanos;
        long maxNanos;
        double msPerTick;
        double maxMs;
    }

    private static final Map<String, Section> SECTIONS = new LinkedHashMap<>();

    /** One part, averaged over the last window. */
    public record Entry(String name, double msPerTick, double maxMs) {
    }

    private LuminaTimings() {
    }

    public static long start() {
        return System.nanoTime();
    }

    /** Adds the time since {@code started} to a part. */
    public static void stop(String name, long started) {
        long took = System.nanoTime() - started;
        Section s = SECTIONS.computeIfAbsent(name, k -> new Section());
        s.nanos += took;
        s.maxNanos = Math.max(s.maxNanos, took);
    }

    /** Ends a window of this many server ticks: what was measured becomes the shown numbers. */
    public static void roll(int ticks) {
        for (Section s : SECTIONS.values()) {
            s.msPerTick = s.nanos / 1e6 / Math.max(1, ticks);
            s.maxMs = s.maxNanos / 1e6;
            s.nanos = 0;
            s.maxNanos = 0;
        }
    }

    /** The parts, most costly first (only those that did anything in the last window). */
    public static List<Entry> ranked() {
        List<Entry> out = new ArrayList<>();
        for (Map.Entry<String, Section> e : SECTIONS.entrySet()) {
            if (e.getValue().msPerTick > 0 || e.getValue().maxMs > 0) {
                out.add(new Entry(e.getKey(), e.getValue().msPerTick, e.getValue().maxMs));
            }
        }
        out.sort((a, b) -> Double.compare(b.msPerTick(), a.msPerTick()));
        return out;
    }

    /** Everything Lumina did per tick, in ms (the parts don't overlap). */
    public static double totalMsPerTick() {
        double total = 0;
        for (Section s : SECTIONS.values()) {
            total += s.msPerTick;
        }
        return total;
    }

    /** "railway: trains drawn 1.20 · faregates: crossing 0.10 ..." for the most costly parts. */
    public static String summary(int parts) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Entry e : ranked()) {
            if (n++ >= parts) {
                break;
            }
            sb.append(n == 1 ? "" : " · ").append(e.name()).append(' ').append(ms(e.msPerTick()));
        }
        return sb.toString();
    }

    public static String ms(double ms) {
        return String.format(Locale.ROOT, ms >= 10 ? "%.0f" : ms >= 1 ? "%.1f" : "%.2f", ms);
    }
}
