package nl.jamie1408g.lumina.lag;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Datapacks are often what makes a server lag: tick functions that look through every entity
 * (@e) or compare NBT run 20 times a second, for every player. The plugin API can't see them, so
 * this reaches into the server once (by reflection, nothing is patched or replaced on disk) and
 * puts a {@link DatapackTimer} in front of the list of #minecraft:tick functions. That shows per
 * datapack how much of every tick it costs (/lumina lag datapacks).
 *
 * The guard is always on after a (re)start (/lumina lag datapacks guard off turns it off until the
 * next restart). With the guard on, every 5 seconds
 * while the server can't keep up (MSPT above the limit) the datapacks that cost the most run their
 * tick functions less often (every 2nd tick, 3rd, ... up to the maximum), as many steps as it takes
 * to get under the limit. When it keeps up again, they go back. A lagging server slows everything
 * down for everyone (at 10 TPS everything runs at half speed); this slows down only the datapacks
 * that cause it. svm (the powers) is never slowed down, whatever the config says, so its cooldowns
 * and power speeds stay exact. Nothing else is changed: no datapack files, worlds or other plugins.
 * When Lumina stops, the server gets its own list back and everything runs every tick again.
 *
 * Only #minecraft:tick functions are timed. Functions started with /schedule and advancements that
 * test something every tick also cost time but can't be seen from here; spark shows those.
 */
public final class DatapackGuard {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int WINDOW_TICKS = 100; // 5 seconds; Paper's MSPT is over the last 100 ticks too
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int KEEP_CHANGES = 50;

    private final LuminaPlugin plugin;
    private final DatapackTimer timer = new DatapackTimer();
    private final Map<Class<?>, Method> idMethods = new HashMap<>();
    /** What the guard did, newest first: shown with /lumina lag guard (no chat or console messages). */
    private final Deque<String[]> changes = new ArrayDeque<>();

    private boolean timingEnabled = true;
    private final boolean guardEnabled = true; // always on after a (re)start
    private Boolean guardOverride; // set with /lumina lag datapacks guard on|off, until restart
    private DatapackTimer.Settings settings =
            new DatapackTimer.Settings(40, 30, 0.5, 5, Set.of(), Set.of());
    /** Datapacks staff protected: they always run every tick (kept in datapack-guard.yml, set in-game). */
    private final Set<String> alwaysEveryTick = new java.util.TreeSet<>();

    // The server's ServerFunctionManager and its list of tick functions.
    private Object functionManager;
    private Field tickingField;
    private DatapackTimer.TickList installed;
    private String unavailable;
    private boolean announcedInstall;
    private long installedAt;

    private BukkitTask watchTask;
    private BukkitTask windowTask;

    public DatapackGuard(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        strengthenOldSettings();
        dropOldGuardSwitch();
        FileConfiguration c = plugin.getConfig();
        timingEnabled = c.getBoolean("lag.datapacks.timing", true);
        double above = c.getDouble("lag.datapacks.slow-down-above-mspt", 40);
        double below = Math.min(above - 1, c.getDouble("lag.datapacks.speed-up-below-mspt", 30));
        Set<String> never = new HashSet<>();
        for (String s : c.getStringList("lag.datapacks.never-slow-down")) {
            never.add(s.toLowerCase(Locale.ROOT).trim());
        }
        loadAllowed();
        settings = new DatapackTimer.Settings(above, below,
                Math.max(0.1, c.getDouble("lag.datapacks.min-ms", 0.5)),
                Math.max(1, Math.min(20, c.getInt("lag.datapacks.max-interval", 5))), never, Set.copyOf(alwaysEveryTick));

        if (watchTask != null) {
            watchTask.cancel();
            windowTask.cancel();
            watchTask = null;
        }
        if (!timingEnabled) {
            uninstall();
            return;
        }
        timer.setTiming(true);
        if (!guardOn()) {
            putAllBack("guard off");
        } else {
            // svm and the datapacks on the never-slow-down list go back to every tick right away.
            for (DatapackTimer.Pack p : List.copyOf(timer.packs())) {
                if (DatapackTimer.isProtected(p.name, settings) && timer.runNormally(p.name)) {
                    log(p.name + " runs every tick again (never slowed down)");
                }
            }
        }
        // Checks every tick that the stand-in list is still in place (after /reload or
        // /datapack enable|disable the server makes a new list).
        watchTask = Bukkit.getScheduler().runTaskTimer(plugin, this::watch, 1L, 1L);
        windowTask = Bukkit.getScheduler().runTaskTimer(plugin, this::endWindow, WINDOW_TICKS, WINDOW_TICKS);
    }

    public void stop() {
        if (watchTask != null) {
            watchTask.cancel();
            windowTask.cancel();
            watchTask = null;
        }
        uninstall();
    }

    // ------------------------------------------------------------ reaching the server's list

    private boolean findList() {
        if (tickingField != null) {
            return true;
        }
        if (unavailable != null) {
            return false;
        }
        try {
            Object craftServer = Bukkit.getServer();
            Object server = craftServer.getClass().getMethod("getServer").invoke(craftServer);
            Object manager = server.getClass().getMethod("getFunctions").invoke(server);
            Field field = null;
            Field onlyList = null;
            int lists = 0;
            for (Class<?> k = manager.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
                for (Field f : k.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || !List.class.isAssignableFrom(f.getType())) {
                        continue;
                    }
                    lists++;
                    onlyList = f;
                    if (f.getName().equals("ticking")) {
                        field = f;
                    }
                }
            }
            if (field == null && lists == 1) {
                field = onlyList;
            }
            if (field == null) {
                throw new NoSuchFieldException("no list of tick functions in " + manager.getClass().getName());
            }
            if (Modifier.isFinal(field.getModifiers())) {
                throw new IllegalStateException("the list of tick functions can't be replaced on this version");
            }
            field.setAccessible(true);
            if (!(field.get(manager) instanceof List<?>)) {
                throw new IllegalStateException("the list of tick functions isn't a list on this version");
            }
            functionManager = manager;
            tickingField = field;
            return true;
        } catch (Throwable t) {
            unavailable = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
            plugin.getLogger().info("Datapack timing isn't available on this server (" + unavailable
                    + "). The rest of Lumina works as normal.");
            return false;
        }
    }

    /** Puts the stand-in list in place if the server has a new list. Every tick. */
    private void watch() {
        if (!timingEnabled || !findList()) {
            return;
        }
        try {
            Object current = tickingField.get(functionManager);
            if (current == installed || !(current instanceof List<?> list)) {
                return;
            }
            if (list.getClass().getName().equals(DatapackTimer.TickList.class.getName())) {
                return; // another copy of Lumina is in front already (should not happen)
            }
            DatapackTimer.TickList stand = timer.wrap(list, this::idOf);
            tickingField.set(functionManager, stand);
            installed = stand;
            if (installedAt == 0) {
                installedAt = System.currentTimeMillis();
            }
            if (!announcedInstall) {
                announcedInstall = true;
                plugin.getLogger().info("Timing datapack tick functions: " + list.size()
                        + " in #minecraft:tick (see /lumina lag datapacks)."
                        + (guardOn() ? " Guard on: datapacks that make the server lag get slowed down." : ""));
            }
        } catch (Throwable t) {
            unavailable = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
            plugin.getLogger().warning("Stopped timing datapacks: " + unavailable);
            timingEnabled = false;
            uninstall();
        }
    }

    /** Gives the server its own list back. */
    private void uninstall() {
        if (tickingField == null || installed == null) {
            installed = null;
            return;
        }
        try {
            if (tickingField.get(functionManager) == installed) {
                tickingField.set(functionManager, installed.original());
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not give the server its tick functions back: " + t);
        }
        installed = null;
        timer.resetAll();
    }

    /** The function's id object (a ResourceLocation / Identifier), or null. */
    private Object idObject(Object function) {
        try {
            Method m = idMethods.get(function.getClass());
            if (m == null) {
                m = function.getClass().getMethod("id");
                m.setAccessible(true);
                idMethods.put(function.getClass(), m);
            }
            return m.invoke(function);
        } catch (Throwable t) {
            return null;
        }
    }

    /** "namespace:path" of a function. */
    private String idOf(Object function) {
        Object id = idObject(function);
        return id == null ? null : id.toString();
    }

    // ------------------------------------------------------------ every 5 seconds

    private void endWindow() {
        if (installed == null) {
            return;
        }
        int ticks = timer.endWindow();
        if (ticks == 0 || !guardOn()) {
            return;
        }
        // Not in the first minute: worlds are still loading and everything is slow.
        if (System.currentTimeMillis() - installedAt < 60_000L) {
            return;
        }
        double mspt = plugin.lag().mspt();
        if (mspt < 0) {
            double tps = plugin.lag().tps(5);
            mspt = tps < 19.5 ? 1000.0 / Math.max(1, tps) : 0;
        }
        for (DatapackTimer.Change change : timer.adjust(mspt, settings)) {
            announce(change, mspt);
        }
    }

    /**
     * A config.yml with exactly the guard numbers that were the defaults before (45 / 35 ms, 2.0 ms,
     * every 3 ticks at most) gets the stronger ones (40 / 30 ms, 0.5 ms, every 5 ticks at most).
     * Only those four lines change; numbers someone set themselves are left alone.
     */
    private void strengthenOldSettings() {
        File file = new File(plugin.getDataFolder(), "config.yml");
        if (!file.isFile()) {
            return;
        }
        String[][] lines = {
                {"slow-down-above-mspt: 45", "slow-down-above-mspt: 40"},
                {"speed-up-below-mspt: 35", "speed-up-below-mspt: 30"},
                {"min-ms: 2.0", "min-ms: 0.5"},
                {"max-interval: 3", "max-interval: 5"},
        };
        try {
            String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            for (String[] line : lines) {
                if (!pattern(line[0]).matcher(text).find()) {
                    return;
                }
            }
            for (String[] line : lines) {
                text = pattern(line[0]).matcher(text).replaceAll("$1" + Matcher.quoteReplacement(line[1]) + "$2");
            }
            text = text.replace("(3 = about 7 times a second instead of 20)", "(5 = 4 times a second instead of 20)");
            Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
            plugin.reloadConfig();
            plugin.getLogger().info("Datapack guard: config.yml had the old guard settings; now the stronger ones"
                    + " (slows down above 40 ms per tick, back below 30, datapacks from 0.5 ms, at most every 5 ticks).");
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Could not update the datapack guard settings in config.yml: " + e.getMessage());
        }
    }

    /**
     * The guard used to be switched on and off in config.yml (guard: false by default). Now it is
     * always on after a (re)start, so that line goes, and its explanation with it.
     */
    private void dropOldGuardSwitch() {
        File file = new File(plugin.getDataFolder(), "config.yml");
        if (!file.isFile()) {
            return;
        }
        try {
            String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            String updated = Pattern.compile("(?m)^    guard: (true|false)[ \\t]*\\r?\\n").matcher(text).replaceAll("")
                    .replace("# The guard is off until you turn it on (guard: true). With the guard on, every 5 seconds while",
                            "# The guard is always on after a (re)start (/lumina lag datapacks guard off turns it off until\n"
                                    + "  # the next restart). With the guard on, every 5 seconds while");
            if (!updated.equals(text)) {
                Files.writeString(file.toPath(), updated, StandardCharsets.UTF_8);
                plugin.reloadConfig();
                plugin.getLogger().info("Datapack guard: always on after a restart now (the guard: line in config.yml is gone).");
            }
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Could not update the datapack guard line in config.yml: " + e.getMessage());
        }
    }

    /** The whole line "    <setting>" (4 spaces, under lag.datapacks), whatever the line ending. */
    private static Pattern pattern(String setting) {
        return Pattern.compile("(?m)^(    )" + Pattern.quote(setting) + "([ \\t]*\\r?)$");
    }

    /** Remembers a change for /lumina lag guard and writes it to lag.log. Nothing goes to chat or the console. */
    private void announce(DatapackTimer.Change change, double mspt) {
        DatapackTimer.Pack p = change.pack();
        String name = label(p);
        String text;
        if (change.slower()) {
            text = plugin.msg().get("lag.guard-slowed", "name", name, "n", change.to(), "ms", ms(p.perRunMs()),
                    "mspt", ms(mspt));
        } else if (change.to() <= 1) {
            text = plugin.msg().get("lag.guard-normal", "name", name, "mspt", ms(mspt));
        } else {
            text = plugin.msg().get("lag.guard-faster", "name", name, "n", change.to(), "mspt", ms(mspt));
        }
        changes.addFirst(new String[]{LocalDateTime.now().format(CLOCK), text});
        while (changes.size() > KEEP_CHANGES) {
            changes.removeLast();
        }
        log(ChatColor.stripColor(text) + (p.topFunction() == null ? "" : " (top function: " + p.topFunction() + ")"));
    }

    /** What the guard did since the server started, newest first: {time, text}. */
    public List<String[]> recentChanges() {
        return new ArrayList<>(changes);
    }

    private void putAllBack(String why) {
        List<DatapackTimer.Pack> changed = timer.resetAll();
        if (!changed.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (DatapackTimer.Pack p : changed) {
                names.append(names.length() == 0 ? "" : ", ").append(p.name);
            }
            log("All datapacks run every tick again (" + why + "): " + names);
        }
    }

    private void log(String line) {
        File file = new File(plugin.getDataFolder(), "lag.log");
        try (PrintWriter out = new PrintWriter(new FileWriter(file, true))) {
            out.println(LocalDateTime.now().format(TIME) + "  [datapacks] " + line);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write lag.log: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ for /lumina lag datapacks

    public boolean timingEnabled() {
        return timingEnabled;
    }

    /** Why timing doesn't work here, or null. */
    public String unavailable() {
        return unavailable;
    }

    public boolean active() {
        return installed != null;
    }

    public boolean guardOn() {
        return guardOverride != null ? guardOverride : guardEnabled;
    }

    public void setGuard(boolean on) {
        guardOverride = on;
        if (!on) {
            putAllBack("guard turned off by staff");
        }
    }

    public DatapackTimer.Settings settings() {
        return settings;
    }

    public DatapackTimer timer() {
        return timer;
    }

    /** All datapack tick functions together, ms per tick (last 5 s), or -1 when not measured. */
    public double totalMs() {
        return installed == null || timer.lastWindowTicks() == 0 ? -1 : timer.totalMs();
    }

    public List<DatapackTimer.Pack> ranked() {
        List<DatapackTimer.Pack> list = timer.ranked();
        for (DatapackTimer.Pack p : list) {
            if (p.source() == null) {
                p.setSource(findSource(p));
            }
        }
        return list;
    }

    public void resetAll() {
        putAllBack("reset by staff");
    }

    // ------------------------------------------------------------ which datapacks may be slowed down

    private File allowedFile() {
        return new File(plugin.getDataFolder(), "datapack-guard.yml");
    }

    private void loadAllowed() {
        alwaysEveryTick.clear();
        File f = allowedFile();
        if (f.isFile()) {
            for (String s : org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(f).getStringList("always-every-tick")) {
                alwaysEveryTick.add(s.toLowerCase(Locale.ROOT).trim());
            }
        }
    }

    private void saveAllowed() {
        org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
        y.options().setHeader(List.of("Datapacks that always run every tick (set in-game with /lumina lag datapacks protect|allow).",
                "Every other datapack (except svm, which is never slowed down) may be slowed down while the server lags."));
        y.set("always-every-tick", new ArrayList<>(alwaysEveryTick));
        try {
            y.save(allowedFile());
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save datapack-guard.yml: " + e.getMessage());
        }
    }

    private void refreshSettings() {
        settings = new DatapackTimer.Settings(settings.slowDownAboveMs(), settings.speedUpBelowMs(), settings.minMs(),
                settings.maxInterval(), settings.neverSlowDown(), Set.copyOf(alwaysEveryTick));
    }

    /** The datapacks staff protected (always every tick). */
    public Set<String> protectedPacks() {
        return java.util.Collections.unmodifiableSet(alwaysEveryTick);
    }

    /** Lets the guard slow this datapack down when the server lags (kept over restarts). */
    public void allow(String name) {
        alwaysEveryTick.remove(name.toLowerCase(Locale.ROOT).trim());
        saveAllowed();
        refreshSettings();
        log(name + " may be slowed down when the server lags (staff)");
    }

    /** This datapack always runs every tick (kept over restarts); back to every tick right away. */
    public boolean protect(String name) {
        String n = name.toLowerCase(Locale.ROOT).trim();
        boolean was = alwaysEveryTick.add(n);
        saveAllowed();
        refreshSettings();
        timer.runNormally(n);
        log(n + " always runs every tick (staff)");
        return was;
    }

    /** Back to every tick, and not slowed down again until the server restarts. */
    public DatapackTimer.Pack keepNormal(String name) {
        DatapackTimer.Pack p = timer.keepNormal(name.toLowerCase(Locale.ROOT));
        if (p != null) {
            log(p.name + " runs every tick again and won't be slowed down (staff)");
        }
        return p;
    }

    /** "wasd (WASD Moar Swords)" or just "wasd". */
    public String label(DatapackTimer.Pack p) {
        if (p.source() == null) {
            p.setSource(findSource(p));
        }
        return p.source() == null || p.source().isEmpty() ? p.name : p.name + " (" + p.source() + ")";
    }

    /**
     * Which datapack a namespace's tick function comes from, e.g. "WASD Moar Swords V4.7.5 MC_1.21.11"
     * for file/WASD Moar Swords V4.7.5 MC_1.21.11.zip. Best effort: "" when it can't be found.
     */
    private String findSource(DatapackTimer.Pack p) {
        if (installed == null) {
            return "";
        }
        try {
            String id = null;
            Object idObject = null;
            for (int i = 0; i < installed.ids.length; i++) {
                if (installed.packs[i] == p) {
                    id = installed.ids[i];
                    idObject = idObject(installed.original().get(i));
                    break;
                }
            }
            if (id == null || idObject == null) {
                return "";
            }
            String ns = DatapackTimer.namespace(id);
            String path = id.substring(id.indexOf(':') + 1);
            Class<?> idClass = idObject.getClass();
            Method make = idClass.getMethod("fromNamespaceAndPath", String.class, String.class);
            make.setAccessible(true);
            Object file = make.invoke(null, ns, "function/" + path + ".mcfunction");
            Object craftServer = Bukkit.getServer();
            Object server = craftServer.getClass().getMethod("getServer").invoke(craftServer);
            Method rm = server.getClass().getMethod("getResourceManager");
            rm.setAccessible(true);
            Object resources = rm.invoke(server);
            Method stack = null;
            for (Method m : resources.getClass().getMethods()) {
                if (m.getName().equals("getResourceStack") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isAssignableFrom(idClass)) {
                    stack = m;
                    break;
                }
            }
            if (stack == null) {
                return "";
            }
            stack.setAccessible(true);
            List<?> found = (List<?>) stack.invoke(resources, file);
            if (found == null || found.isEmpty()) {
                return "";
            }
            Object resource = found.get(found.size() - 1);
            Method source = resource.getClass().getMethod("sourcePackId");
            source.setAccessible(true);
            Object packId = source.invoke(resource);
            String name = packId == null ? "" : packId.toString();
            if (name.startsWith("file/")) {
                name = name.substring(5);
            }
            if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                name = name.substring(0, name.length() - 4);
            }
            return name;
        } catch (Throwable t) {
            return "";
        }
    }

    public static String ms(double ms) {
        return String.format(Locale.ROOT, ms >= 10 ? "%.0f" : "%.1f", ms);
    }
}
