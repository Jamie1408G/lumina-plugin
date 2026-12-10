package nl.jamie1408g.lumina.community;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.util.Menus;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Photo booths: right-click the seat of a booth (you sit down, it's a stair), smile for 3 seconds,
 * a flash, and everyone in the booth gets a Lumina photo strip with their names, the booth and the
 * date. Staff: /lumina booth add &lt;name&gt; looking at the seat; the Civic Skyline hangout prebuilt
 * makes its own. Kept in booths.yml.
 */
public final class PhotoBooths implements Listener {

    private final LuminaPlugin plugin;
    private final File file;
    private final Map<String, Location> booths = new LinkedHashMap<>();
    private final Set<String> busy = new HashSet<>();

    public PhotoBooths(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "booths.yml");
    }

    private static String id(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    public void load() {
        booths.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("booths");
        if (s == null) {
            return;
        }
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            World w = c == null ? null : Bukkit.getWorld(c.getString("world", "world"));
            if (w != null) {
                booths.put(k, new Location(w, c.getInt("x"), c.getInt("y"), c.getInt("z")));
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, Location> e : booths.entrySet()) {
            Location l = e.getValue();
            y.set("booths." + e.getKey() + ".world", l.getWorld().getName());
            y.set("booths." + e.getKey() + ".x", l.getBlockX());
            y.set("booths." + e.getKey() + ".y", l.getBlockY());
            y.set("booths." + e.getKey() + ".z", l.getBlockZ());
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save booths.yml: " + e.getMessage());
        }
    }

    public boolean exists(String name) {
        return booths.containsKey(id(name));
    }

    /** A booth whose seat is the block at {@code seat}. */
    public void add(String name, Location seat) {
        booths.put(id(name), seat.getBlock().getLocation());
        save();
    }

    private String boothAt(Block b) {
        for (Map.Entry<String, Location> e : booths.entrySet()) {
            Location l = e.getValue();
            if (l.getWorld().equals(b.getWorld()) && l.getBlockX() == b.getX() && l.getBlockY() == b.getY() && l.getBlockZ() == b.getZ()) {
                return e.getKey();
            }
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSeat(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) {
            return;
        }
        String booth = boothAt(event.getClickedBlock());
        if (booth == null) {
            return;
        }
        if (!busy.add(booth)) {
            plugin.msg().actionBar(event.getPlayer(), "booth.busy");
            return;
        }
        Location seat = event.getClickedBlock().getLocation().add(0.5, 0.5, 0.5);
        new BukkitRunnable() {
            int n = 3;

            @Override
            public void run() {
                List<Player> in = inBooth(seat);
                if (n > 0) {
                    for (Player p : in) {
                        p.sendTitle("", plugin.msg().get("booth.smile", "n", n), 0, 22, 4);
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.8f, 1.6f);
                    }
                    n--;
                    return;
                }
                cancel();
                busy.remove(booth);
                if (in.isEmpty()) {
                    return;
                }
                seat.getWorld().spawnParticle(Particle.END_ROD, seat.clone().add(0, 1, 0), 30, 0.4, 0.4, 0.4, 0.05);
                seat.getWorld().playSound(seat, Sound.BLOCK_NOTE_BLOCK_SNARE, 1f, 2f);
                List<String> names = new ArrayList<>();
                for (Player p : in) {
                    names.add(p.getName());
                }
                String date = LocalDate.now(ZoneId.of("Europe/Amsterdam")).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH));
                String where = booth.replace('-', ' ');
                for (Player p : in) {
                    p.sendTitle(plugin.msg().get("booth.flash"), "", 0, 12, 8);
                    ItemStack strip = new ItemStack(Material.PAPER);
                    ItemMeta meta = strip.getItemMeta();
                    meta.setDisplayName(plugin.msg().get("booth.strip-name"));
                    meta.setLore(Menus.lore(plugin.msg().get("booth.strip-lore", "where", "Photo booth " + where,
                            "who", String.join(", ", names), "date", date)));
                    meta.setEnchantmentGlintOverride(true);
                    strip.setItemMeta(meta);
                    if (p.getInventory().addItem(strip).isEmpty()) {
                        continue;
                    }
                    p.getWorld().dropItem(p.getLocation(), strip);
                }
            }
        }.runTaskTimer(plugin, 10L, 20L);
    }

    /** Players within the booth (about a block and a half from the seat). */
    private static List<Player> inBooth(Location seat) {
        List<Player> out = new ArrayList<>();
        for (Player p : seat.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(seat) < 2.6 * 2.6) {
                out.add(p);
            }
        }
        return out;
    }

    public void command(Player p, String[] args) {
        String a = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        Block b = p.getTargetBlockExact(5);
        if (b == null) {
            b = p.getLocation().getBlock();
        }
        if (a.equals("add") && args.length >= 3) {
            String name = String.join("-", java.util.Arrays.copyOfRange(args, 2, args.length));
            add(name, b.getLocation());
            plugin.msg().send(p, "booth.added", "name", id(name));
        } else if (a.equals("remove")) {
            String booth = boothAt(b);
            if (booth == null) {
                plugin.msg().send(p, "booth.none-here");
                return;
            }
            booths.remove(booth);
            save();
            plugin.msg().send(p, "booth.removed");
        } else {
            plugin.msg().send(p, "booth.usage");
        }
    }
}
