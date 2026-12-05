package nl.jamie1408g.lumina.rail;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
 * Passenger information displays like the Joban Client Mod's PIDS: a board on a wall that shows the
 * next trains at a station (line, destination and minutes), live from the railway. Drawn as a text
 * display only players nearby see.
 */
public final class PidsManager implements Listener {

    private final RailService rail;
    private final File file;
    private final List<Board> boards = new ArrayList<>();
    private int nextId = 1;
    private int background = 0xD00A2540;
    private double viewDistance = 48;
    private ZoneId zone = ZoneId.systemDefault();
    private int defaultRows = 3;

    public static final class Board {
        public final int id;
        public final String world;
        public final double x, y, z;
        public final float yaw;
        public String station;
        public final List<Long> platforms = new ArrayList<>();
        public int rows;
        public double scale;
        Fake fake;
        String last = "";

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
        background = (int) Long.parseLong(c.getString("pids.background", "D00A2540"), 16);
        viewDistance = c.getDouble("pids.view-distance", 48);
        defaultRows = c.getInt("pids.rows", 3);
        try {
            String z = c.getString("pids.time-zone", "");
            zone = z.isEmpty() ? ZoneId.systemDefault() : ZoneId.of(z);
        } catch (RuntimeException e) {
            zone = ZoneId.systemDefault();
        }
        for (Board b : boards) {
            b.last = "";
            if (b.fake != null) {
                b.fake.setTextStyle(background, 400, false, 1);
            }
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
            b.scale = c.getDouble("scale", 0.6);
            boards.add(b);
            nextId = Math.max(nextId, b.id + 1);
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
            y.set(k + "scale", b.scale);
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

    /** Puts a board on the face of a block for a station (code like LM2). */
    public Board add(Block block, BlockFace face, String station, int rows, double scale) {
        double x = block.getX() + 0.5 + face.getModX() * 0.52;
        double y = block.getY() + 0.05;
        double z = block.getZ() + 0.5 + face.getModZ() * 0.52;
        float yaw = switch (face) {
            case NORTH -> 180f;
            case EAST -> -90f;
            case WEST -> 90f;
            default -> 0f;
        };
        Board b = new Board(nextId++, block.getWorld().getName(), x, y, z, yaw);
        b.station = station.toUpperCase(Locale.ROOT);
        b.rows = rows <= 0 ? defaultRows : Math.min(8, rows);
        b.scale = scale <= 0 ? 0.6 : scale;
        boards.add(b);
        save();
        return b;
    }

    public void remove(Board b) {
        if (b.fake != null) {
            b.fake.destroy(Bukkit.getOnlinePlayers());
        }
        boards.remove(b);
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
            if (near.isEmpty() && b.fake == null) {
                continue;
            }
            Component text = text(b, clock);
            String plain = text.toString();
            if (b.fake == null) {
                b.fake = Fake.text(text);
                b.fake.setTextStyle(background, 400, false, 1);
                b.fake.setTransform(Vec3.ZERO, new Vec3(b.scale, b.scale, b.scale));
                b.fake.spawnAt(new Vec3(b.x, b.y, b.z));
                b.fake.moveTo(new Vec3(b.x, b.y, b.z), b.yaw, 0);
                b.fake.setViewRange(1f);
                b.fake.setBrightness(15);
                b.last = plain;
            } else if (!plain.equals(b.last)) {
                b.last = plain;
                b.fake.setText(text);
            }
            for (Player p : online) {
                if (near.contains(p)) {
                    b.fake.show(p);
                } else {
                    b.fake.hide(p);
                }
            }
            b.fake.flush(online);
        }
    }

    private List<Platform> platformsOf(Board b) {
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

    private Component text(Board b, String clock) {
        String name = rail.stationName(b.station);
        TextComponent.Builder out = Component.text();
        out.append(Component.text(" " + b.station + " ", NamedTextColor.WHITE).decorate(TextDecoration.BOLD))
                .append(Component.text(name.equalsIgnoreCase(b.station) ? "" : name, NamedTextColor.WHITE))
                .append(Component.text("   " + clock + " ", NamedTextColor.GRAY));
        List<Arrival> all = new ArrayList<>();
        for (Platform p : platformsOf(b)) {
            all.addAll(rail.simulator().arrivals(p.railId, 3600, b.rows + 2));
        }
        all.sort((x, y) -> Double.compare(x.seconds(), y.seconds()));
        int shown = 0;
        for (Arrival a : all) {
            if (shown >= b.rows) {
                break;
            }
            Route route = a.terminates() && a.here() ? null : a.route();
            out.append(Component.newline());
            TextColor color = color(rail.lineColor(a.route()));
            String line = a.route() == null || a.route().line.isEmpty() ? "" : a.route().line.toUpperCase(Locale.ROOT);
            out.append(Component.text(" ▌", color)).append(Component.text(line + " ", color).decorate(TextDecoration.BOLD));
            String dest = a.terminates() ? rail.t("pids-terminates") : rail.destination(route == null ? a.route() : route);
            out.append(Component.text(plain(dest) + "  ", NamedTextColor.WHITE));
            out.append(Component.text(when(a) + " ", NamedTextColor.GOLD));
            shown++;
        }
        if (shown == 0) {
            out.append(Component.newline()).append(Component.text(" " + plain(rail.t("pids-no-trains")) + " ", NamedTextColor.GRAY));
        }
        return out.build();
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
            if (b.fake != null) {
                b.fake.destroy(Bukkit.getOnlinePlayers());
                b.fake = null;
            }
        }
    }

    private void forget(UUID p) {
        for (Board b : boards) {
            if (b.fake != null) {
                b.fake.forget(p);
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
