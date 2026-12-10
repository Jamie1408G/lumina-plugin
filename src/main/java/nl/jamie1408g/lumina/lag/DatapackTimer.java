package nl.jamie1408g.lumina.lag;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Function;

/**
 * Measures how long each datapack's tick functions (everything in #minecraft:tick) take, and can
 * let a datapack run them less often.
 *
 * It works by standing in for the server's list of tick functions. The server still runs every
 * function itself, in the same order and the same way; this list only notes the time between
 * handing out one function and the server asking for the next one (that is exactly how long the
 * function took, including everything it called), and on ticks a slowed-down datapack skips, its
 * functions are left out. All functions of one namespace are kept together (they run on the same
 * ticks), and every slowed-down datapack runs on the same ticks too, so datapacks that depend on
 * each other stay in step.
 *
 * No Bukkit or Minecraft classes in here, so it can be tested on its own. Only used from the
 * server thread.
 */
public final class DatapackTimer {

    /** One datapack namespace, e.g. "wasd" for wasd:tick. */
    public static final class Pack {
        public final String name;
        int interval = 1;
        boolean keepNormal;
        // this window
        long nanos;
        int runs;
        long lastRunTick = -1;
        final Map<String, Long> functionNanos = new HashMap<>();
        // results of the last window
        double perRunMs;
        double perTickMs;
        String topFunction;
        int functions;
        String source;

        Pack(String name) {
            this.name = name;
        }

        /** Runs once every this many ticks (1 = every tick). */
        public int interval() {
            return interval;
        }

        /** Time per run of all its tick functions together, last window. */
        public double perRunMs() {
            return perRunMs;
        }

        /** Time it costs the server per tick (per run divided by the interval), last window. */
        public double perTickMs() {
            return perTickMs;
        }

        /** The function that took the most time last window, e.g. "wasd:main/tick". */
        public String topFunction() {
            return topFunction;
        }

        /** How many of its functions are in #minecraft:tick. */
        public int functions() {
            return functions;
        }

        /** Staff said this one must keep running every tick. */
        public boolean keepNormal() {
            return keepNormal;
        }

        /** The datapack (zip or folder) it comes from, if known. */
        public String source() {
            return source;
        }

        public void setSource(String source) {
            this.source = source;
        }
    }

    /** A change the guard made: {@code pack} now runs every {@code to} ticks (was {@code from}). */
    public record Change(Pack pack, int from, int to) {
        public boolean slower() {
            return to > from;
        }
    }

    /** Settings for {@link #adjust}. */
    public record Settings(double slowDownAboveMs, double speedUpBelowMs, double minMs, int maxInterval,
                           Set<String> neverSlowDown, Set<String> maySlowDown) {
    }

    /**
     * The stand-in for the server's tick function list. Reading it (size, get) gives the original
     * functions; only walking through it with an iterator, which is what the server does every tick,
     * is timed.
     */
    public final class TickList extends AbstractList<Object> {
        final List<Object> original;
        final String[] ids;
        final Pack[] packs;
        final long[] nanos;

        TickList(List<Object> original, String[] ids, Pack[] packs) {
            this.original = original;
            this.ids = ids;
            this.packs = packs;
            this.nanos = new long[ids.length];
        }

        /** The list the server had before Lumina stood in for it. */
        public List<Object> original() {
            return original;
        }

        @Override
        public Object get(int index) {
            return original.get(index);
        }

        @Override
        public int size() {
            return original.size();
        }

        @Override
        public Iterator<Object> iterator() {
            if (!timing || original.size() != ids.length) {
                return original.iterator();
            }
            tick++;
            ticksInWindow++;
            return new Pass(this, tick);
        }
    }

    /** One walk through the tick functions (one server tick). */
    private final class Pass implements Iterator<Object> {
        private final TickList list;
        private final long passTick;
        private int next;
        private int current = -1;
        private long started;

        Pass(TickList list, long passTick) {
            this.list = list;
            this.passTick = passTick;
        }

        /** Books the time of the function that just ran. */
        private void finish() {
            if (current >= 0) {
                long took = System.nanoTime() - started;
                if (took > 0) {
                    list.nanos[current] += took;
                    list.packs[current].nanos += took;
                }
                current = -1;
            }
        }

        private void skipNotDue() {
            while (next < list.ids.length && !due(list.packs[next], passTick)) {
                next++;
            }
        }

        @Override
        public boolean hasNext() {
            finish();
            skipNotDue();
            return next < list.ids.length;
        }

        @Override
        public Object next() {
            finish();
            skipNotDue();
            if (next >= list.ids.length) {
                throw new NoSuchElementException();
            }
            current = next++;
            Pack pack = list.packs[current];
            if (pack.lastRunTick != passTick) {
                pack.lastRunTick = passTick;
                pack.runs++;
            }
            Object function = list.original.get(current);
            started = System.nanoTime();
            return function;
        }
    }

    private final Map<String, Pack> packs = new LinkedHashMap<>();
    private boolean timing = true;
    private long tick;
    private int ticksInWindow;
    private double lastTotalMs;
    private int lastWindowTicks;
    private TickList current;

    private static boolean due(Pack pack, long tick) {
        return pack.interval <= 1 || tick % pack.interval == 0;
    }

    /** Namespace of a function id: "wasd" for "wasd:main/tick". */
    public static String namespace(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? "minecraft" : id.substring(0, colon);
    }

    /**
     * Makes the stand-in list for the server's tick functions. {@code idOf} gives a function's id
     * ("namespace:path"); if it can't, the function is filed under "unknown".
     */
    public TickList wrap(List<?> original, Function<Object, String> idOf) {
        @SuppressWarnings("unchecked")
        List<Object> functions = (List<Object>) original;
        String[] ids = new String[functions.size()];
        Pack[] owners = new Pack[functions.size()];
        Map<Object, String> seen = new IdentityHashMap<>();
        for (Pack p : packs.values()) {
            p.functions = 0;
        }
        for (int i = 0; i < ids.length; i++) {
            Object fn = functions.get(i);
            String id = seen.get(fn);
            if (id == null) {
                try {
                    id = idOf.apply(fn);
                } catch (RuntimeException e) {
                    id = null;
                }
                if (id == null || id.isEmpty()) {
                    id = "unknown:" + i;
                }
                seen.put(fn, id);
            }
            ids[i] = id;
            owners[i] = packs.computeIfAbsent(namespace(id), Pack::new);
            owners[i].functions++;
        }
        current = new TickList(functions, ids, owners);
        return current;
    }

    public void setTiming(boolean timing) {
        this.timing = timing;
    }

    public boolean timing() {
        return timing;
    }

    /** Server ticks in which the tick functions were walked through, since the timer started. */
    public long ticks() {
        return tick;
    }

    /**
     * Closes the measuring window: works out each datapack's time per run and per tick, and starts
     * a new window. Returns how many ticks were in the window.
     */
    public int endWindow() {
        int ticks = ticksInWindow;
        ticksInWindow = 0;
        lastWindowTicks = ticks;
        if (current != null) {
            for (int i = 0; i < current.ids.length; i++) {
                if (current.nanos[i] > 0) {
                    current.packs[i].functionNanos.merge(current.ids[i], current.nanos[i], Long::sum);
                    current.nanos[i] = 0;
                }
            }
        }
        double total = 0;
        for (Pack p : packs.values()) {
            p.perRunMs = p.runs > 0 ? p.nanos / (double) p.runs / 1_000_000.0 : 0;
            p.perTickMs = ticks > 0 ? p.nanos / (double) ticks / 1_000_000.0 : 0;
            total += p.perTickMs;
            String top = null;
            long most = -1;
            for (Map.Entry<String, Long> e : p.functionNanos.entrySet()) {
                if (e.getValue() > most) {
                    most = e.getValue();
                    top = e.getKey();
                }
            }
            if (top != null) {
                p.topFunction = top;
            }
            p.functionNanos.clear();
            p.nanos = 0;
            p.runs = 0;
        }
        lastTotalMs = total;
        return ticks;
    }

    /** All datapack tick functions together, ms per tick, last window. */
    public double totalMs() {
        return lastTotalMs;
    }

    /** Ticks in the last window. */
    public int lastWindowTicks() {
        return lastWindowTicks;
    }

    /** Datapacks with tick functions (or still slowed down), most expensive first. */
    public List<Pack> ranked() {
        List<Pack> list = new ArrayList<>();
        for (Pack p : packs.values()) {
            if (p.functions > 0 || p.interval > 1) {
                list.add(p);
            }
        }
        list.sort((a, b) -> Double.compare(b.perTickMs, a.perTickMs));
        return list;
    }

    public Pack pack(String name) {
        return packs.get(name);
    }

    public Collection<Pack> packs() {
        return packs.values();
    }

    public int slowedDown() {
        int n = 0;
        for (Pack p : packs.values()) {
            if (p.interval > 1) {
                n++;
            }
        }
        return n;
    }

    /**
     * Datapacks that are never slowed down, whatever the config says: svm (the powers), so its
     * cooldowns and power speeds always run every tick. Matches the namespace and anything that
     * starts with it (svm, svm_core, ...).
     */
    public static final List<String> ALWAYS_EVERY_TICK = List.of("svm");

    /** Whether this datapack must always run every tick (built in, or on never-slow-down). */
    public static boolean isProtected(String name, Settings s) {
        if (s.neverSlowDown().contains(name)) {
            return true;
        }
        // Opt-in: only datapacks staff allowed (/lumina lag datapacks allow <name>) are ever slowed
        // down. Slowing a datapack down slows its timers too (item abilities, charge-ups, armour
        // effects), so everything else always runs every tick.
        if (!s.maySlowDown().contains(name)) {
            return true;
        }
        for (String prefix : ALWAYS_EVERY_TICK) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** What letting this datapack run one tick less often saves per tick. */
    private static double saving(Pack p) {
        return p.perRunMs * (1.0 / p.interval - 1.0 / (p.interval + 1));
    }

    /**
     * The guard, after a window. Server above {@code slowDownAboveMs} per tick: the datapacks that
     * save the most run less often, one step at a time, until the expected time per tick is
     * halfway between the two limits (or nothing more can be slowed down). Only datapacks that take
     * at least {@code minMs} per run, never protected ones (svm, never-slow-down, kept normal by
     * staff). Server below {@code speedUpBelowMs}: slowed-down datapacks run more often again,
     * cheapest first, as long as the server would stay under that same halfway line. Returns one
     * change per datapack that changed (from its old to its new interval), possibly none.
     */
    public List<Change> adjust(double mspt, Settings s) {
        Map<Pack, Integer> was = new LinkedHashMap<>();
        double halfway = (s.slowDownAboveMs() + s.speedUpBelowMs()) / 2.0;
        int maxSteps = Math.max(1, packs.size() * s.maxInterval());
        if (mspt > s.slowDownAboveMs()) {
            double expected = mspt;
            for (int step = 0; step < maxSteps && expected > halfway; step++) {
                Pack best = null;
                for (Pack p : packs.values()) {
                    if (p.keepNormal || isProtected(p.name, s) || p.functions == 0
                            || p.interval >= s.maxInterval() || p.perRunMs < s.minMs()) {
                        continue;
                    }
                    if (best == null || saving(p) > saving(best)) {
                        best = p;
                    }
                }
                if (best == null) {
                    break;
                }
                was.putIfAbsent(best, best.interval);
                expected -= saving(best);
                best.interval++;
            }
        } else if (mspt < s.speedUpBelowMs()) {
            double expected = mspt;
            for (int step = 0; step < maxSteps; step++) {
                Pack best = null;
                double bestExtra = Double.MAX_VALUE;
                for (Pack p : packs.values()) {
                    if (p.interval <= 1) {
                        continue;
                    }
                    double extra = p.functions == 0 ? 0 // its datapack is gone: just reset it
                            : p.perRunMs * (1.0 / (p.interval - 1) - 1.0 / p.interval);
                    if (expected + extra < halfway && extra < bestExtra) {
                        best = p;
                        bestExtra = extra;
                    }
                }
                if (best == null) {
                    break;
                }
                was.putIfAbsent(best, best.interval);
                expected += bestExtra;
                best.interval--;
            }
        }
        List<Change> changes = new ArrayList<>();
        for (Map.Entry<Pack, Integer> e : was.entrySet()) {
            if (e.getKey().interval != e.getValue()) {
                changes.add(new Change(e.getKey(), e.getValue(), e.getKey().interval));
            }
        }
        return changes;
    }

    /** Lets every datapack run every tick again; returns the ones that were slowed down. */
    public List<Pack> resetAll() {
        List<Pack> changed = new ArrayList<>();
        for (Pack p : packs.values()) {
            if (p.interval > 1) {
                p.interval = 1;
                changed.add(p);
            }
        }
        return changed;
    }

    /** This datapack runs every tick again (it can be slowed down later). True if it was slowed down. */
    public boolean runNormally(String name) {
        Pack p = packs.get(name);
        if (p == null || p.interval <= 1) {
            return false;
        }
        p.interval = 1;
        return true;
    }

    /** This datapack runs every tick again and isn't slowed down any more (until a restart). */
    public Pack keepNormal(String name) {
        Pack p = packs.get(name);
        if (p != null) {
            p.interval = 1;
            p.keepNormal = true;
        }
        return p;
    }
}
