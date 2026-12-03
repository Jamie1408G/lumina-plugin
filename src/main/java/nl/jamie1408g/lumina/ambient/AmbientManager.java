package nl.jamie1408g.lumina.ambient;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Aero speakers: a glossy orb (block displays, see {@link AmbientModel}) that plays music around
 * it on a loop. Every player within a speaker's radius hears the sound coming from the orb, getting
 * quieter further away; walking out of range stops it. The sound itself (by default
 * lumina:ambient.frutiger_aero) is in the Lumina_MLRT_aero resource pack, so players need that pack.
 * Saved in ambient.yml; the displays are kept by the world.
 */
public final class AmbientManager implements Listener {

    public static final String TAG = "lumina_ambient";
    public static final double MIN_RADIUS = 4;
    public static final double MAX_RADIUS = 128;
    /** How far away the nearest speaker can be for /lumina ambient remove. */
    public static final double REMOVE_REACH = 8;
    /** Extra blocks before someone who is listening counts as gone (no stopping and starting at the edge). */
    private static final double LEAVE_MARGIN = 4;

    private final LuminaPlugin plugin;
    private final File file;
    private final NamespacedKey key;
    private final List<Speaker> speakers = new ArrayList<>();
    /** Who hears which speaker right now, and since when (to start the loop again). */
    private final Map<UUID, Listening> listening = new HashMap<>();
    private int nextId = 1;
    private BukkitTask task;

    private boolean enabled = true;
    private String sound = "lumina:ambient.frutiger_aero";
    private long lengthMillis = 205_000;
    private SoundCategory category = SoundCategory.AMBIENT;
    private double packRange = 24;
    private double defaultRadius = 24;
    private double defaultVolume = 0.8;
    private int lightLevel = 9;

    /** One placed speaker: its block, how far it reaches and how loud it is, and its model parts. */
    public record Speaker(int id, String world, int x, int y, int z, double radius, double volume, List<UUID> parts) {
        /** Where the sound comes from: the middle of the orb. */
        public Location source(World w) {
            return new Location(w, x + 0.5, y + AmbientModel.ORB_CENTER_Y, z + 0.5);
        }
    }

    private record Listening(int speaker, long since) {
    }

    /** A message key with its placeholders. */
    public record Result(String key, Object... args) {
    }

    public AmbientManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "ambient.yml");
        this.key = new NamespacedKey(plugin, "ambient");
    }

    /** Reads the settings and the placed speakers, and (re)starts playing. */
    public void load() {
        stopAll();
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("ambient");
        enabled = c == null || c.getBoolean("enabled", true);
        sound = c == null ? "lumina:ambient.frutiger_aero" : c.getString("sound", "lumina:ambient.frutiger_aero");
        lengthMillis = Math.round(1000 * Math.max(1.0, c == null ? 205 : c.getDouble("length-seconds", 205)));
        packRange = Math.max(1, c == null ? 24 : c.getDouble("pack-range", 24));
        defaultRadius = clampRadius(c == null ? 24 : c.getDouble("default-radius", 24));
        defaultVolume = clampVolume(c == null ? 0.8 : c.getDouble("default-volume", 0.8));
        lightLevel = Math.max(0, Math.min(15, c == null ? 9 : c.getInt("light-level", 9)));
        String cat = c == null ? "ambient" : c.getString("category", "ambient");
        try {
            category = SoundCategory.valueOf(cat.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("ambient.category '" + cat + "' is not a sound category; using ambient.");
            category = SoundCategory.AMBIENT;
        }

        speakers.clear();
        nextId = 1;
        if (file.exists()) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
            nextId = Math.max(1, yml.getInt("next-id", 1));
            ConfigurationSection section = yml.getConfigurationSection("speakers");
            if (section != null) {
                for (String id : section.getKeys(false)) {
                    ConfigurationSection s = section.getConfigurationSection(id);
                    if (s == null) {
                        continue;
                    }
                    try {
                        List<UUID> parts = new ArrayList<>();
                        for (String u : s.getStringList("parts")) {
                            parts.add(UUID.fromString(u));
                        }
                        int n = Integer.parseInt(id);
                        speakers.add(new Speaker(n, s.getString("world", "world"), s.getInt("x"), s.getInt("y"), s.getInt("z"),
                                clampRadius(s.getDouble("radius", defaultRadius)), clampVolume(s.getDouble("volume", defaultVolume)),
                                parts));
                        nextId = Math.max(nextId, n + 1);
                    } catch (RuntimeException e) {
                        plugin.getLogger().warning("Skipping a damaged speaker in ambient.yml (" + id + ")");
                    }
                }
            }
        }
        plugin.getLogger().info("Aero speakers: " + speakers.size() + " placed" + (enabled ? "." : " (turned off in config.yml)."));

        if (task != null) {
            task.cancel();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    /** Stops playing (plugin shutting down). */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        stopAll();
    }

    public List<Speaker> speakers() {
        return Collections.unmodifiableList(speakers);
    }

    public boolean enabled() {
        return enabled;
    }

    public String sound() {
        return sound;
    }

    public long lengthSeconds() {
        return Math.round(lengthMillis / 1000.0);
    }

    public double defaultRadius() {
        return defaultRadius;
    }

    public double defaultVolume() {
        return defaultVolume;
    }

    public static boolean validRadius(double radius) {
        return radius >= MIN_RADIUS && radius <= MAX_RADIUS;
    }

    public static boolean validVolume(double volume) {
        return volume >= 0.05 && volume <= 1.0;
    }

    private static double clampRadius(double r) {
        return Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, r));
    }

    private static double clampVolume(double v) {
        return Math.max(0.05, Math.min(1.0, v));
    }

    private static boolean free(Block b) {
        Material m = b.getType();
        return m == Material.AIR || m == Material.CAVE_AIR || m == Material.LIGHT;
    }

    /** Puts a speaker in this (empty) block. */
    public Result place(Block spot, double radius, double volume) {
        if (!validRadius(radius) || !validVolume(volume)) {
            return new Result("ambient.bad-number", "min", fmt(MIN_RADIUS), "max", fmt(MAX_RADIUS));
        }
        if (at(spot) != null) {
            return new Result("ambient.taken", "x", spot.getX(), "y", spot.getY(), "z", spot.getZ());
        }
        if (!free(spot) || plugin.lights().at(spot, null) != null) {
            String what = plugin.lights().at(spot, null) != null ? "a Lumina light"
                    : spot.getType().getKey().getKey().replace('_', ' ');
            return new Result("ambient.blocked", "x", spot.getX(), "y", spot.getY(), "z", spot.getZ(), "what", what);
        }
        World world = spot.getWorld();
        int id = nextId++;
        List<UUID> parts = new ArrayList<>();
        for (AmbientModel.Part part : AmbientModel.PARTS) {
            Material material = Material.matchMaterial(part.material());
            if (material == null) {
                continue;
            }
            BlockDisplay display = world.spawn(spot.getLocation(), BlockDisplay.class, d -> {
                d.setBlock(material.createBlockData());
                d.setTransformation(new Transformation(
                        new Vector3f((float) part.x0(), (float) part.y0(), (float) part.z0()), new AxisAngle4f(),
                        new Vector3f((float) (part.x1() - part.x0()), (float) (part.y1() - part.y0()), (float) (part.z1() - part.z0())),
                        new AxisAngle4f()));
                if (part.glow()) {
                    d.setBrightness(new Display.Brightness(15, 15));
                }
                d.setShadowRadius(0f);
                d.setShadowStrength(0f);
                d.setPersistent(true);
                d.addScoreboardTag(TAG);
                d.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, id);
            });
            parts.add(display.getUniqueId());
        }
        if (lightLevel > 0) {
            BlockData data = Material.LIGHT.createBlockData();
            if (data instanceof Levelled levelled) {
                levelled.setLevel(lightLevel);
            }
            spot.setBlockData(data, false);
        }
        Speaker speaker = new Speaker(id, world.getName(), spot.getX(), spot.getY(), spot.getZ(), radius, volume, parts);
        speakers.add(speaker);
        save();
        return new Result("ambient.placed", "id", id, "x", spot.getX(), "y", spot.getY(), "z", spot.getZ(),
                "radius", fmt(radius), "volume", fmt(volume));
    }

    /** Takes a speaker down: its model, its light, and the music for whoever was listening to it. */
    public void remove(Speaker s) {
        World world = Bukkit.getWorld(s.world());
        for (UUID u : s.parts()) {
            Entity e = Bukkit.getEntity(u);
            if (e != null) {
                e.remove();
            }
        }
        if (world != null) {
            // Parts that weren't loaded by their UUID yet: find them by their speaker id.
            for (Entity e : world.getNearbyEntities(new BoundingBox(s.x(), s.y(), s.z(), s.x() + 1, s.y() + 1, s.z() + 1))) {
                Integer id = e.getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
                if (id != null && id == s.id()) {
                    e.remove();
                }
            }
            Block spot = world.getBlockAt(s.x(), s.y(), s.z());
            if (spot.getType() == Material.LIGHT && plugin.lights().at(spot, null) == null) {
                spot.setType(Material.AIR, false);
            }
        }
        speakers.remove(s);
        for (Iterator<Map.Entry<UUID, Listening>> it = listening.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Listening> entry = it.next();
            if (entry.getValue().speaker() == s.id()) {
                Player p = Bukkit.getPlayer(entry.getKey());
                if (p != null) {
                    p.stopSound(sound, category);
                }
                it.remove();
            }
        }
        save();
    }

    /** The speaker in this block, or null. */
    public Speaker at(Block spot) {
        for (Speaker s : speakers) {
            if (s.world().equals(spot.getWorld().getName()) && s.x() == spot.getX() && s.y() == spot.getY() && s.z() == spot.getZ()) {
                return s;
            }
        }
        return null;
    }

    /** The nearest speaker within {@code reach} blocks, or null. */
    public Speaker nearest(Location where, double reach) {
        Speaker best = null;
        double bestSq = reach * reach;
        for (Speaker s : speakers) {
            if (where.getWorld() == null || !s.world().equals(where.getWorld().getName())) {
                continue;
            }
            double d = s.source(where.getWorld()).distanceSquared(where);
            if (d <= bestSq) {
                bestSq = d;
                best = s;
            }
        }
        return best;
    }

    /** Once a second: start, loop or stop the music for every player. */
    private void tick() {
        if (!enabled || speakers.isEmpty()) {
            if (!listening.isEmpty()) {
                stopAll();
            }
            return;
        }
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID uuid = p.getUniqueId();
            Listening current = listening.get(uuid);
            Location at = p.getLocation();
            World world = at.getWorld();
            Speaker best = null;
            double bestSq = Double.MAX_VALUE;
            if (world != null) {
                for (Speaker s : speakers) {
                    if (!s.world().equals(world.getName())) {
                        continue;
                    }
                    double reach = current != null && current.speaker() == s.id() ? s.radius() + LEAVE_MARGIN : s.radius();
                    double d = s.source(world).distanceSquared(at);
                    if (d <= reach * reach && d < bestSq) {
                        bestSq = d;
                        best = s;
                    }
                }
            }
            if (best == null) {
                if (current != null) {
                    p.stopSound(sound, category);
                    listening.remove(uuid);
                }
            } else if (current == null || current.speaker() != best.id() || now - current.since() >= lengthMillis) {
                if (current != null) {
                    p.stopSound(sound, category); // another speaker, or the track ended: start it fresh
                }
                p.playSound(best.source(world), sound, category,
                        AmbientModel.packetVolume(best.radius(), best.volume(), packRange), 1f);
                listening.put(uuid, new Listening(best.id(), now));
            }
        }
    }

    /** Stops the music for everyone who is listening. */
    private void stopAll() {
        for (UUID uuid : listening.keySet()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                p.stopSound(sound, category);
            }
        }
        listening.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        listening.remove(event.getPlayer().getUniqueId());
    }

    /** 24 instead of 24.0, 0.8 instead of 0.80. */
    public static String fmt(double v) {
        if (v == Math.rint(v)) {
            return String.valueOf((long) v);
        }
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.endsWith("0") ? s.substring(0, s.length() - 1) : s;
    }

    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("next-id", nextId);
        for (Speaker s : speakers) {
            String k = "speakers." + s.id() + ".";
            yml.set(k + "world", s.world());
            yml.set(k + "x", s.x());
            yml.set(k + "y", s.y());
            yml.set(k + "z", s.z());
            yml.set(k + "radius", s.radius());
            yml.set(k + "volume", s.volume());
            List<String> parts = new ArrayList<>();
            for (UUID u : s.parts()) {
                parts.add(u.toString());
            }
            yml.set(k + "parts", parts);
        }
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save ambient.yml: " + e.getMessage());
        }
    }
}
