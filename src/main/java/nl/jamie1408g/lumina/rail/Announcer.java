package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.SoundCategory;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What riders see and hear: a bar at the top of the screen with the next station, and the recorded
 * announcements from the resource pack ("next station", "arriving at", "terminus", "doors closing"),
 * heard on board and by everyone close to the train, like the TrainCarts sound signs did.
 */
public final class Announcer {

    private final RailService rail;
    private final Map<Long, BossBar> bars = new HashMap<>();
    private final Map<UUID, Long> barOf = new HashMap<>();
    private boolean enabled = true;
    private float volume = 1f;
    private double radius = 16;
    private final Map<String, Map<String, String>> lines = new HashMap<>();
    private Map<String, String> defaults = new HashMap<>();
    private Set<String> known = new HashSet<>();
    private boolean bar = true;

    public Announcer(RailService rail) {
        this.rail = rail;
    }

    public void load(YamlConfiguration c) {
        enabled = c.getBoolean("announcements.enabled", true);
        volume = (float) c.getDouble("announcements.volume", 1.0);
        radius = c.getDouble("announcements.radius", 16);
        bar = c.getBoolean("announcements.next-station-bar", true);
        lines.clear();
        ConfigurationSection l = c.getConfigurationSection("announcements.lines");
        if (l != null) {
            for (String line : l.getKeys(false)) {
                lines.put(line.toUpperCase(Locale.ROOT), strings(l.getConfigurationSection(line)));
            }
        }
        defaults = strings(c.getConfigurationSection("announcements.default"));
        known = new HashSet<>(c.getStringList("announcements.sounds"));
    }

    private static Map<String, String> strings(ConfigurationSection s) {
        Map<String, String> m = new HashMap<>();
        if (s != null) {
            for (String k : s.getKeys(false)) {
                m.put(k, s.getString(k, ""));
            }
        }
        return m;
    }

    /** The sound for an event at a station, or null. {n} = number in the code, {code} = the code. */
    private String sound(Route route, String event, String stationCode) {
        Map<String, String> m = route == null ? null : lines.get(route.line.toUpperCase(Locale.ROOT));
        String template = m != null && m.containsKey(event) ? m.get(event) : defaults.get(event);
        if (template == null || template.isEmpty()) {
            return null;
        }
        String code = stationCode == null ? "" : stationCode.toLowerCase(Locale.ROOT);
        String number = code.replaceAll("[^0-9]", "");
        String s = template.replace("{code}", code).replace("{n}", number);
        if (s.contains("{") || (!known.isEmpty() && !known.contains(s))) {
            return null; // not in the pack: say nothing rather than a missing sound
        }
        return s;
    }

    private void play(Train t, String sound) {
        if (!enabled || sound == null) {
            return;
        }
        Set<Player> to = new HashSet<>(rail.rides().ridersOf(t));
        String world = t.world();
        if (radius > 0 && world != null) {
            double len = t.spec.totalLength();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!p.getWorld().getName().equals(world)) {
                    continue;
                }
                for (double d = 0; d <= len; d += Math.max(4, radius)) {
                    if (TrainRenderer.near(p, t.pointBehind(d), radius)) {
                        to.add(p);
                        break;
                    }
                }
            }
        }
        for (Player p : to) {
            p.playSound(p, sound, SoundCategory.VOICE, volume, 1f);
        }
    }

    // ------------------------------------------------------------ events

    public void departed(Train t, Stop from) {
        Stop next = t.stop();
        if (next != null && next.platform != null) {
            play(t, sound(rail.shownRoute(t), "next", next.platform.station));
        }
    }

    public void approaching(Train t, Stop stop) {
        if (stop.platform == null) {
            return;
        }
        boolean terminus = stop.terminus && stop.departsAs == null;
        String event = terminus || stop.terminus ? "terminus" : "arriving";
        play(t, sound(stop.route, event, stop.platform.station));
    }

    public void arrived(Train t, Stop stop) {
    }

    public void doorsOpening(Train t, Stop stop) {
    }

    public void doorsClosing(Train t, Stop stop) {
        play(t, sound(stop.route, "doors-closing", stop.platform == null ? "" : stop.platform.station));
        // the end of the line, and the train goes back to the depot: everyone off
        if (stop.terminus && stop.departsAs == null) {
            Stop after = t.stopAfter();
            if (after == null || after.isSiding()) {
                rail.rides().emptyTrain(t);
            }
        }
    }

    // ------------------------------------------------------------ the bar on screen

    public void boarded(Player p, Train t) {
        if (!bar || rail.plugin().guide().isGuiding(p)) {
            return;
        }
        BossBar b = bars.computeIfAbsent(t.id, k -> Bukkit.createBossBar("", BarColor.BLUE, BarStyle.SOLID));
        b.addPlayer(p);
        barOf.put(p.getUniqueId(), t.id);
    }

    public void alighted(Player p) {
        Long id = barOf.remove(p.getUniqueId());
        if (id != null) {
            BossBar b = bars.get(id);
            if (b != null) {
                b.removePlayer(p);
            }
        }
    }

    /** Every tick: keeps the bars up to date. */
    public void update() {
        for (Map.Entry<Long, BossBar> e : new HashMap<>(bars).entrySet()) {
            Train t = rail.simulator().train(e.getKey());
            BossBar b = e.getValue();
            if (t == null || b.getPlayers().isEmpty()) {
                b.removeAll();
                bars.remove(e.getKey());
                continue;
            }
            Stop stop = t.stop();
            Route route = rail.shownRoute(t);
            String line = route == null ? "" : rail.lineColor(route) + (route.line.isEmpty() ? "" : route.line.toUpperCase(Locale.ROOT) + " ");
            String title;
            if (stop == null || stop.platform == null) {
                title = rail.t("bar-not-in-service");
            } else if (t.state() == Train.State.STOPPED) {
                boolean end = stop.terminus && stop.departsAs == null;
                title = rail.t(end ? "bar-terminus" : "bar-here", "line", line, "station", rail.platformLabel(stop.platform),
                        "destination", rail.destination(route));
            } else {
                title = rail.t(t.arriving() ? "bar-arriving" : "bar-next", "line", line, "station", rail.platformLabel(stop.platform),
                        "destination", rail.destination(route));
            }
            b.setTitle(Msg.color(title));
            b.setColor(color(route));
            double speed = t.speed() * 3.6;
            b.setProgress(Math.max(0, Math.min(1, speed / Math.max(1, t.spec.maxSpeedKmh))));
        }
    }

    private BarColor color(Route route) {
        String c = route == null ? "" : rail.lineColor(route).toLowerCase(Locale.ROOT);
        return switch (c.length() > 1 ? c.charAt(1) : 'f') {
            case 'c', '4' -> BarColor.RED;
            case 'a', '2' -> BarColor.GREEN;
            case 'e', '6' -> BarColor.YELLOW;
            case 'd', '5' -> BarColor.PINK;
            case '9', '1', 'b', '3' -> BarColor.BLUE;
            case '8', '7', '0' -> BarColor.WHITE;
            default -> BarColor.WHITE;
        };
    }

    public void clear() {
        for (BossBar b : bars.values()) {
            b.removeAll();
        }
        bars.clear();
        barOf.clear();
    }

    /** For the dashboard: sounds that would be used on a line. */
    public List<String> preview(Route route, String station) {
        return java.util.Arrays.asList(sound(route, "next", station), sound(route, "arriving", station),
                sound(route, "terminus", station), sound(route, "doors-closing", station));
    }
}
