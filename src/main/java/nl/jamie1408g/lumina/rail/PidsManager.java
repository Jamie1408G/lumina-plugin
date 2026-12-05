package nl.jamie1408g.lumina.rail;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import nl.jamie1408g.lumina.rail.core.DrmdLayout;
import nl.jamie1408g.lumina.rail.core.DrmdLayout.El;
import nl.jamie1408g.lumina.rail.core.Quat;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.Simulator.Arrival;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.io.File;
import java.io.IOException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Passenger information displays like the Joban Client Mod's PIDS, in the style of the train
 * screens: a board on a wall with the station, the clock and the next trains (line pill,
 * destination, minutes), live from the railway. A board shows one platform (one direction) or the
 * whole station. Drawn with text displays in the pack's DRMD fonts that only players nearby see.
 */
public final class PidsManager implements Listener {

    /** Text displays a board may use (8 rows need 15). */
    private static final int POOL = 20;
    /** Distance from the wall per depth layer (blocks). */
    private static final double BASE = 0.004, LAYER = 0.004;
    private static final Component SPACE = Component.text(" ");

    private final RailService rail;
    private final File file;
    private final List<Board> boards = new ArrayList<>();
    private int nextId = 1;
    private int background = 0x0A2540;
    private double viewDistance = 48;
    private ZoneId zone = ZoneId.systemDefault();
    private int defaultRows = 3;
    private double defaultWidth = 3.0;

    public static final class Board {
        public final int id;
        public final String world;
        /** The middle of the board, just in front of the wall. */
        public double x, y, z;
        public final float yaw;
        public String station;
        /** The platforms it shows (empty: the whole station). */
        public final List<Long> platforms = new ArrayList<>();
        public int rows;
        /** How wide it is, in blocks. */
        public double width;
        final List<Fake> fakes = new ArrayList<>();
        String signature = "";

        Board(int id, String world, double x, double y, double z, float yaw) {
            this.id = id;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
        }
    }

    public PidsManager(RailService rail) {
        this.rail = rail;
        this.file = new File(rail.plugin().getDataFolder(), "railway-pids.yml");
    }

    public void loadSettings(YamlConfiguration c) {
        background = (int) (Long.parseLong(c.getString("pids.background", "D00A2540"), 16) & 0xFFFFFF);
        viewDistance = c.getDouble("pids.view-distance", 48);
        defaultRows = c.getInt("pids.rows", 3);
        defaultWidth = c.getDouble("pids.width", 3.0);
        try {
            String z = c.getString("pids.time-zone", "");
            zone = z.isEmpty() ? ZoneId.systemDefault() : ZoneId.of(z);
        } catch (RuntimeException e) {
            zone = ZoneId.systemDefault();
        }
        for (Board b : boards) {
            b.signature = "";
        }
    }

    public void load() {
        boards.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        nextId = y.getInt("next-id", 1);
        ConfigurationSection s = y.getConfigurationSection("boards");
        if (s == null) {
            return;
        }
        boolean moved = false;
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            if (c == null) {
                continue;
            }
            Board b = new Board(Integer.parseInt(k), c.getString("world", "world"), c.getDouble("x"), c.getDouble("y"),
                    c.getDouble("z"), (float) c.getDouble("yaw"));
            b.station = c.getString("station", "");
            b.platforms.addAll(c.getLongList("platforms"));
            b.rows = c.getInt("rows", 3);
            if (c.contains("width")) {
                b.width = c.getDouble("width");
            } else {
                // a board from before: it had a text size and stood on the bottom of the block
                b.width = Math.max(1.5, Math.min(6, c.getDouble("scale", 0.6) * 5));
                b.y += 0.45;
                moved = true;
            }
            boards.add(b);
            nextId = Math.max(nextId, b.id + 1);
        }
        if (moved) {
            save();
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-id", nextId);
        for (Board b : boards) {
            String k = "boards." + b.id + ".";
            y.set(k + "world", b.world);
            y.set(k + "x", b.x);
            y.set(k + "y", b.y);
            y.set(k + "z", b.z);
            y.set(k + "yaw", b.yaw);
            y.set(k + "station", b.station);
            y.set(k + "platforms", new ArrayList<>(b.platforms));
            y.set(k + "rows", b.rows);
            y.set(k + "width", b.width);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            rail.plugin().getLogger().warning("Could not save railway-pids.yml: " + e.getMessage());
        }
    }

    public List<Board> boards() {
        return boards;
    }

    /**
     * Puts a board on the face of a block for a station (code like LM2), for one platform (one
     * direction) or, with platform null, the whole station. rows/width 0: the defaults.
     */
    public Board add(Block block, BlockFace face, String station, Platform platform, int rows, double width) {
        double x = block.getX() + 0.5 + face.getModX() * 0.52;
        double y = block.getY() + 0.5;
        double z = block.getZ() + 0.5 + face.getModZ() * 0.52;
        float yaw = switch (face) {
            case NORTH -> 180f;
            case EAST -> -90f;
            case WEST -> 90f;
            default -> 0f;
        };
        Board b = new Board(nextId++, block.getWorld().getName(), x, y, z, yaw);
        b.station = station.toUpperCase(Locale.ROOT);
        if (platform != null) {
            b.platforms.add(platform.railId);
        }
        b.rows = rows <= 0 ? defaultRows : Math.min(8, rows);
        b.width = width <= 0 ? defaultWidth : Math.max(1.5, Math.min(6, width));
        boards.add(b);
        save();
        return b;
    }

    public void remove(Board b) {
        for (Fake f : b.fakes) {
            f.destroy(Bukkit.getOnlinePlayers());
        }
        b.fakes.clear();
        boards.remove(b);
        save();
    }

    /** Something about a board changed (rows, width, what it shows): draw it again and save. */
    public void changed(Board b) {
        b.signature = "";
        save();
    }

    /** The board nearest to a player (within a distance), or null. */
    public Board nearest(Player p, double max) {
        Board best = null;
        double bestD = max * max;
        for (Board b : boards) {
            if (!b.world.equals(p.getWorld().getName())) {
                continue;
            }
            double d = p.getLocation().distanceSquared(new org.bukkit.Location(p.getWorld(), b.x, b.y, b.z));
            if (d <= bestD) {
                bestD = d;
                best = b;
            }
        }
        return best;
    }

    // ------------------------------------------------------------ what a board shows

    /** The platforms a board shows: its own, or every platform of its station. */
    public List<Platform> platformsOf(Board b) {
        List<Platform> list = new ArrayList<>();
        for (long id : b.platforms) {
            Platform p = rail.network().platform(id);
            if (p != null) {
                list.add(p);
            }
        }
        if (list.isEmpty()) {
            list.addAll(rail.network().platformsOf(b.station));
        }
        return list;
    }

    /** Where trains from a platform go: the destinations of the routes that stop there and go on. */
    public String towards(Platform p) {
        java.util.LinkedHashSet<String> dests = new java.util.LinkedHashSet<>();
        for (Route r : rail.network().routes()) {
            int i = r.platforms.indexOf(p.railId);
            if (i >= 0 && i < r.platforms.size() - 1) {
                dests.add(plain(rail.destination(r)));
            }
        }
        return String.join(" / ", dests);
    }

    /** "Platform A · To Bukit Simei" for a board of one platform, or "" for a whole station. */
    public String describe(Board b) {
        List<String> parts = new ArrayList<>();
        for (long id : b.platforms) {
            Platform p = rail.network().platform(id);
            if (p == null) {
                continue;
            }
            String to = towards(p);
            String label = p.name.isEmpty() ? "" : plain(rail.t("pids-platform", "name", p.name));
            String towards = to.isEmpty() ? "" : plain(rail.t("pids-towards", "dest", to));
            parts.add(label.isEmpty() ? towards : towards.isEmpty() ? label : label + " \u00b7 " + towards);
        }
        return String.join("  ", parts);
    }

    private DrmdLayout.Board data(Board b, String clock) {
        DrmdLayout.Board d = new DrmdLayout.Board();
        d.code = b.station;
        d.name = plain(rail.stationName(b.station));
        d.clock = clock;
        d.rows = b.rows;
        d.subtitle = describe(b);
        d.none = plain(rail.t("pids-no-trains"));
        List<Platform> platforms = platformsOf(b);
        java.util.Set<String> lines = new java.util.HashSet<>();
        List<Arrival> all = new ArrayList<>();
        for (Platform p : platforms) {
            all.addAll(rail.simulator().arrivals(p.railId, 3600, b.rows + 2));
            for (Route r : rail.network().routes()) {
                if (r.platforms.contains(p.railId) && !r.line.isEmpty()) {
                    lines.add(r.line.toUpperCase(Locale.ROOT));
                }
            }
        }
        d.color = lines.size() == 1 ? rail.renderer().lineRgb(lines.iterator().next()) : background;
        all.sort((x, y) -> Double.compare(x.seconds(), y.seconds()));
        for (Arrival a : all) {
            if (d.departures.size() >= b.rows) {
                break;
            }
            String line = a.route() == null || a.route().line.isEmpty() ? "" : a.route().line.toUpperCase(Locale.ROOT);
            String dest = a.terminates() ? plain(rail.t("pids-terminates")) : plain(rail.destination(a.route()));
            d.departures.add(new DrmdLayout.Departure(line, line.isEmpty() ? background : rail.renderer().lineRgb(line),
                    dest, a.terminates(), when(a), a.here()));
        }
        return d;
    }

    // ------------------------------------------------------------ drawing

    public void update() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        String clock = LocalTime.now(zone).format(DateTimeFormatter.ofPattern("HH:mm"));
        for (Board b : boards) {
            List<Player> near = new ArrayList<>();
            for (Player p : online) {
                if (p.getWorld().getName().equals(b.world) && TrainRenderer.near(p, new Vec3(b.x, b.y, b.z), viewDistance)) {
                    near.add(p);
                }
            }
            if (near.isEmpty() && b.fakes.isEmpty()) {
                continue;
            }
            if (!near.isEmpty()) {
                List<El> els = DrmdLayout.board(data(b, clock));
                String signature = b.width + "|" + signature(els);
                if (!signature.equals(b.signature)) {
                    b.signature = signature;
                    draw(b, els, near);
                }
            }
            for (Fake f : b.fakes) {
                for (Player p : online) {
                    if (near.contains(p)) {
                        f.show(p);
                    } else {
                        f.hide(p);
                    }
                }
                f.flush(online);
            }
        }
    }

    /** Everything about the elements that shows: places, sizes, texts and colours. */
    private static String signature(List<El> els) {
        StringBuilder sb = new StringBuilder();
        for (El e : els) {
            sb.append(e).append(e.rect ? "/" + e.bg + "/" + e.w + "x" + e.h : "/" + e.u).append(';');
            for (DrmdLayout.Run r : e.runs) {
                sb.append(r.color()).append(r.bold() ? 'b' : 'r');
            }
        }
        return sb.toString();
    }

    /** Puts a board's displays where its layout says (more are made when it needs them). */
    private void draw(Board b, List<El> els, List<Player> near) {
        int h = DrmdLayout.boardHeight(b.rows);
        double px = b.width / DrmdLayout.W;
        Vec3 at = new Vec3(b.x, b.y, b.z);
        while (b.fakes.size() < Math.min(POOL, els.size())) {
            Fake f = Fake.text(Component.empty());
            f.setBrightness(15);
            f.setViewRange(1f);
            f.setTextStyle(0, 10000, false, 0);
            f.spawnAt(at);
            f.moveTo(at, b.yaw, 0);
            b.fakes.add(f);
        }
        for (int i = 0; i < b.fakes.size(); i++) {
            Fake f = b.fakes.get(i);
            if (i >= els.size()) {
                f.setVisible(false);
                continue;
            }
            El e = els.get(i);
            if (e.rect) {
                f.setText(SPACE);
                f.setTextStyle(0xFF000000 | e.bg, 10000, false, 0);
                place(f, e.x + 2 * e.w / 5, e.y + e.h, e.layer, new Vec3(Math.max(1e-4, e.w * px / 0.125), e.h * px / 0.275, 1), px, h);
            } else {
                double s = e.u * px / 0.025;
                f.setText(LiveScreens.component(e));
                f.setTextStyle(0, 10000, false, 0);
                // the display centres its line: the pen starts at (1 - k/2) units, the baseline is
                // 7 units under the top of the 10 unit high line, whose bottom is the origin
                place(f, e.x - (1 - e.k / 2.0) * e.u, e.base + 3 * e.u, e.layer, new Vec3(s, s, s), px, h);
            }
            f.setVisible(true);
        }
    }

    /** A display's origin at a canvas point (from the top left of the board), on its layer. */
    private static void place(Fake f, double cx, double cy, int layer, Vec3 scale, double px, int h) {
        double a = (cx - DrmdLayout.W / 2.0) * px;
        double b = -(cy - h / 2.0) * px;
        f.setTransform(new Vec3(a, b, BASE + layer * LAYER), Quat.IDENTITY, scale);
    }

    private String when(Arrival a) {
        if (a.here()) {
            return plain(rail.t("pids-boarding"));
        }
        if (a.seconds() < 30) {
            return plain(rail.t("pids-arriving"));
        }
        long min = Math.max(1, Math.round(a.seconds() / 60.0));
        return plain(rail.t("pids-minutes", "minutes", min));
    }

    private static String plain(String s) {
        return nl.jamie1408g.lumina.util.Msg.strip(s);
    }

    /** "&b" to a text colour. */
    static TextColor color(String code) {
        char c = code.length() > 1 ? Character.toLowerCase(code.charAt(1)) : 'f';
        return switch (c) {
            case '0' -> NamedTextColor.BLACK;
            case '1' -> NamedTextColor.DARK_BLUE;
            case '2' -> NamedTextColor.DARK_GREEN;
            case '3' -> NamedTextColor.DARK_AQUA;
            case '4' -> NamedTextColor.DARK_RED;
            case '5' -> NamedTextColor.DARK_PURPLE;
            case '6' -> NamedTextColor.GOLD;
            case '7' -> NamedTextColor.GRAY;
            case '8' -> NamedTextColor.DARK_GRAY;
            case '9' -> NamedTextColor.BLUE;
            case 'a' -> NamedTextColor.GREEN;
            case 'b' -> NamedTextColor.AQUA;
            case 'c' -> NamedTextColor.RED;
            case 'd' -> NamedTextColor.LIGHT_PURPLE;
            case 'e' -> NamedTextColor.YELLOW;
            default -> NamedTextColor.WHITE;
        };
    }

    public void clear() {
        for (Board b : boards) {
            for (Fake f : b.fakes) {
                f.destroy(Bukkit.getOnlinePlayers());
            }
            b.fakes.clear();
            b.signature = "";
        }
    }

    private void forget(UUID p) {
        for (Board b : boards) {
            for (Fake f : b.fakes) {
                f.forget(p);
            }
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
