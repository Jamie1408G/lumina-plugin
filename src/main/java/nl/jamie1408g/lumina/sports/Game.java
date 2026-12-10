package nl.jamie1408g.lumina.sports;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One game being played at a venue. */
abstract class Game {

    final Sports sports;
    final LuminaPlugin plugin;
    final Venue venue;
    final List<Player> players = new ArrayList<>();
    final List<Entity> spawned = new ArrayList<>();
    final Map<UUID, Meter> meters = new HashMap<>();
    final Map<UUID, Scoreboard> boards = new HashMap<>();
    long ticks;
    boolean over;

    Game(Sports sports, Venue venue, List<Player> players) {
        this.sports = sports;
        this.plugin = sports.plugin;
        this.venue = venue;
        this.players.addAll(players);
    }

    /** The key used for items, texts and daily rewards: bowling, golf... */
    String sport() {
        return venue.type().name().toLowerCase(java.util.Locale.ROOT);
    }

    abstract void start();

    abstract void tick();

    /** Right-click with the sport item. */
    void use(Player p) {
    }

    /** Left-click (a swing) with the sport item. */
    void swing(Player p) {
    }

    /** A player left (quit, walked away, /sports leave): by default the game ends. */
    void quit(Player p) {
        end("sports.ended-left", "player", p.getName());
    }

    final void end(String key, Object... args) {
        if (over) {
            return;
        }
        over = true;
        for (Player p : players) {
            if (p.isOnline() && key != null) {
                plugin.msg().send(p, key, args);
            }
        }
        sports.finished(this);
    }

    /** Clean up: entities and scoreboards. */
    void cleanup() {
        for (Entity e : spawned) {
            e.remove();
        }
        spawned.clear();
        for (Player p : players) {
            if (p.isOnline() && boards.containsKey(p.getUniqueId())) {
                p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
        }
    }

    void bar(Player p, String key, Object... args) {
        plugin.msg().actionBar(p, key, args);
    }

    void tell(String key, Object... args) {
        for (Player p : players) {
            plugin.msg().send(p, key, args);
        }
    }

    void sound(Sound s, float pitch) {
        for (Player p : players) {
            p.playSound(p.getLocation(), s, 0.8f, pitch);
        }
    }

    /** A meter that runs while the player aims; the second right-click reads it. */
    Double meterClick(Player p, int period) {
        Meter m = meters.remove(p.getUniqueId());
        if (m == null) {
            meters.put(p.getUniqueId(), new Meter(ticks, period));
            return null;
        }
        return m.value(ticks);
    }

    void showMeters() {
        for (Player p : players) {
            Meter m = meters.get(p.getUniqueId());
            if (m != null) {
                plugin.msg().actionBar(p, "sports.meter", "bar", Meter.bar(m.value(ticks)));
            }
        }
    }

    /** A sidebar score card for this player (title + up to 15 lines, top to bottom). */
    void sidebar(Player p, String title, List<String> lines) {
        Scoreboard sb = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective o = sb.registerNewObjective("lumina_sport", Criteria.DUMMY, title);
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        int score = lines.size();
        List<String> used = new ArrayList<>();
        for (String line : lines) {
            String l = line;
            while (used.contains(l)) {
                l = l + ChatColor.RESET; // lines must differ
            }
            used.add(l);
            o.getScore(l.length() > 40 ? l.substring(0, 40) : l).setScore(score--);
            if (score < 0) {
                break;
            }
        }
        p.setScoreboard(sb);
        boards.put(p.getUniqueId(), sb);
    }
}
