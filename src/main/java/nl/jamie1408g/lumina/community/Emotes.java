package nl.jamie1408g.lumina.community;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.util.Menus;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Emotes: wave, clap, cheer, dance, point, love, laugh, bow, shrug, spin, sit and crawl. Pick one
 * in the emote menu (/emote, or sneak + swap hands (F) with an empty hand), or /emote &lt;name&gt;.
 * Everyone nearby sees it: arm swings, crouching, jumps, particles and sounds, and a short line in
 * chat ("* Jamie waves"). No resource pack or client mod needed. Sit and crawl last until you sneak
 * or use /emote stop.
 */
public final class Emotes implements Listener, TabExecutor {

    /** An emote: its name and menu icon. */
    private record Emote(String key, Material icon) {
    }

    private static final List<Emote> EMOTES = List.of(
            new Emote("wave", Material.WHITE_BANNER), new Emote("clap", Material.NOTE_BLOCK),
            new Emote("cheer", Material.FIREWORK_ROCKET), new Emote("dance", Material.JUKEBOX),
            new Emote("point", Material.SPECTRAL_ARROW), new Emote("love", Material.POPPY),
            new Emote("laugh", Material.SLIME_BALL), new Emote("bow", Material.IRON_HELMET),
            new Emote("shrug", Material.FEATHER), new Emote("spin", Material.HEART_OF_THE_SEA),
            new Emote("sit", Material.OAK_STAIRS), new Emote("crawl", Material.SCAFFOLDING),
            new Emote("sleepy", Material.WHITE_BED), new Emote("angry", Material.BLAZE_POWDER));

    private final LuminaPlugin plugin;
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Map<UUID, BukkitTask> running = new HashMap<>();
    /** Crawling players and the block where they see a fake barrier (so they crawl). */
    private final Map<UUID, Location> crawling = new HashMap<>();

    public Emotes(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------ command

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.msg().send(sender, "general.players-only");
            return true;
        }
        if (args.length == 0) {
            openMenu(p);
            return true;
        }
        String a = args[0].toLowerCase(Locale.ROOT);
        if (a.equals("stop")) {
            stop(p);
            return true;
        }
        play(p, a);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (Emote e : EMOTES) {
                if (e.key().startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(e.key());
                }
            }
            if ("stop".startsWith(args[0].toLowerCase(Locale.ROOT))) {
                out.add("stop");
            }
        }
        return out;
    }

    // ------------------------------------------------------------ menu

    static final class EmoteMenu implements InventoryHolder {
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    public void openMenu(Player p) {
        EmoteMenu m = new EmoteMenu();
        m.inventory = Bukkit.createInventory(m, 27, plugin.msg().get("emote.menu-title"));
        int[] slots = {1, 2, 3, 4, 5, 6, 7, 10, 11, 12, 13, 14, 15, 16};
        for (int i = 0; i < EMOTES.size() && i < slots.length; i++) {
            Emote e = EMOTES.get(i);
            m.inventory.setItem(slots[i], Menus.item(e.icon(), plugin.msg().get("emote.name-" + e.key()), false,
                    Menus.lore(plugin.msg().get("emote.how-" + e.key()))));
        }
        m.inventory.setItem(22, Menus.item(Material.BARRIER, plugin.msg().get("emote.menu-stop"), false,
                Menus.lore(plugin.msg().get("emote.menu-stop-lore"))));
        p.openInventory(m.inventory);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof EmoteMenu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p) || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        int[] slots = {1, 2, 3, 4, 5, 6, 7, 10, 11, 12, 13, 14, 15, 16};
        int slot = event.getSlot();
        if (slot == 22) {
            p.closeInventory();
            stop(p);
            return;
        }
        for (int i = 0; i < slots.length && i < EMOTES.size(); i++) {
            if (slots[i] == slot) {
                p.closeInventory();
                String key = EMOTES.get(i).key();
                Bukkit.getScheduler().runTask(plugin, () -> play(p, key));
                return;
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof EmoteMenu) {
            event.setCancelled(true);
        }
    }

    /** Sneak + swap hands (F) with nothing in either hand opens the emote menu (no typing needed). */
    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player p = event.getPlayer();
        if (p.isSneaking() && p.getInventory().getItemInMainHand().getType().isAir()
                && p.getInventory().getItemInOffHand().getType().isAir()) {
            event.setCancelled(true);
            openMenu(p);
        }
    }

    // ------------------------------------------------------------ playing

    private void announce(Player p, String key) {
        String line = plugin.msg().get("emote.chat-" + key, "player", p.getName());
        for (Player o : p.getWorld().getPlayers()) {
            if (o.getLocation().distanceSquared(p.getLocation()) <= 32 * 32) {
                o.sendMessage(line);
            }
        }
    }

    private static Location above(Player p, double up) {
        return p.getLocation().add(0, p.getHeight() + up, 0);
    }

    /** Runs {@code step(t)} every {@code every} ticks, {@code times} times. */
    private void repeat(Player p, int times, int every, java.util.function.IntConsumer step) {
        BukkitTask old = running.remove(p.getUniqueId());
        if (old != null) {
            old.cancel();
        }
        BukkitTask t = new BukkitRunnable() {
            int i;

            @Override
            public void run() {
                if (!p.isOnline() || i >= times) {
                    cancel();
                    running.remove(p.getUniqueId());
                    return;
                }
                step.accept(i++);
            }
        }.runTaskTimer(plugin, 0L, every);
        running.put(p.getUniqueId(), t);
    }

    public void play(Player p, String key) {
        Emote e = null;
        for (Emote x : EMOTES) {
            if (x.key().equals(key)) {
                e = x;
            }
        }
        if (e == null) {
            plugin.msg().send(p, "emote.unknown", "list", String.join(", ", EMOTES.stream().map(Emote::key).toList()));
            return;
        }
        long now = System.currentTimeMillis();
        if (now < cooldown.getOrDefault(p.getUniqueId(), 0L)) {
            plugin.msg().actionBar(p, "emote.wait");
            return;
        }
        cooldown.put(p.getUniqueId(), now + 2000);
        if (!key.equals("crawl")) {
            stopCrawl(p);
        }
        switch (key) {
            case "wave" -> repeat(p, 5, 5, i -> {
                p.swingMainHand();
                if (i == 0) {
                    p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_NODAMAGE, 0.5f, 1.6f);
                }
            });
            case "clap" -> repeat(p, 8, 3, i -> {
                if (i % 2 == 0) {
                    p.swingMainHand();
                } else {
                    p.swingOffHand();
                }
                p.getWorld().playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.7f, 1.5f + (i % 3) * 0.1f);
                p.getWorld().spawnParticle(Particle.CRIT, above(p, -0.6).add(p.getLocation().getDirection().multiply(0.5)), 3,
                        0.1, 0.1, 0.1, 0.05);
            });
            case "cheer" -> repeat(p, 3, 10, i -> {
                if (p.isOnGround()) {
                    p.setVelocity(p.getVelocity().setY(0.42));
                }
                p.swingMainHand();
                p.swingOffHand();
                p.getWorld().spawnParticle(Particle.FIREWORK, above(p, 0.3), 12, 0.3, 0.2, 0.3, 0.05);
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.6f, 1.2f);
            });
            case "dance" -> repeat(p, 24, 5, i -> {
                p.setSneaking(i % 2 == 0);
                if (i % 2 == 0) {
                    p.swingMainHand();
                } else {
                    p.swingOffHand();
                }
                p.getWorld().spawnParticle(Particle.NOTE, above(p, 0.4), 1, 0.4, 0.1, 0.4, 1);
                if (i == 23) {
                    p.setSneaking(false);
                }
            });
            case "point" -> {
                p.swingMainHand();
                Location eye = p.getEyeLocation();
                Vector dir = eye.getDirection().normalize();
                Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(120, 220, 255), 0.9f);
                repeat(p, 6, 4, i -> {
                    for (double d = 0.8; d < 8; d += 0.35) {
                        p.getWorld().spawnParticle(Particle.DUST, eye.clone().add(dir.clone().multiply(d)), 1, 0, 0, 0, 0, dust);
                    }
                });
            }
            case "love" -> repeat(p, 6, 5, i -> {
                p.getWorld().spawnParticle(Particle.HEART, above(p, 0.3), 2, 0.4, 0.2, 0.4, 0);
                if (i == 0) {
                    p.getWorld().playSound(p.getLocation(), Sound.ENTITY_CAT_PURREOW, 0.6f, 1.4f);
                }
            });
            case "laugh" -> repeat(p, 6, 4, i -> {
                p.setSneaking(i % 2 == 0);
                p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, above(p, 0.2), 4, 0.4, 0.2, 0.4, 0);
                if (i == 0) {
                    p.getWorld().playSound(p.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 0.7f, 1.3f);
                }
                if (i == 5) {
                    p.setSneaking(false);
                }
            });
            case "bow" -> repeat(p, 2, 20, i -> p.setSneaking(i == 0));
            case "shrug" -> repeat(p, 2, 4, i -> {
                p.swingMainHand();
                p.swingOffHand();
            });
            case "spin" -> {
                float start = p.getLocation().getYaw();
                repeat(p, 12, 1, i -> {
                    Location l = p.getLocation();
                    l.setYaw(start + 30 * (i + 1));
                    p.teleport(l);
                    if (i == 0) {
                        p.getWorld().playSound(l, Sound.ENTITY_BREEZE_WIND_BURST, 0.5f, 1.4f);
                    }
                    p.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(0, 0.2, 0), 2, 0.3, 0, 0.3, 0.01);
                });
            }
            case "sleepy" -> repeat(p, 5, 10, i -> {
                p.getWorld().spawnParticle(Particle.SNOWFLAKE, above(p, 0.3 + i * 0.1), 2, 0.2, 0.1, 0.2, 0);
                if (i == 0) {
                    p.getWorld().playSound(p.getLocation(), Sound.ENTITY_FOX_SLEEP, 0.7f, 1.0f);
                }
            });
            case "angry" -> repeat(p, 6, 5, i -> {
                p.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, above(p, 0.2), 1, 0.3, 0.1, 0.3, 0);
                if (i == 0) {
                    p.getWorld().playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 0.8f);
                }
            });
            case "sit" -> {
                if (!plugin.chairs().sitHere(p)) {
                    plugin.msg().actionBar(p, "emote.cant-sit");
                    return;
                }
            }
            case "crawl" -> {
                if (crawling.containsKey(p.getUniqueId())) {
                    stopCrawl(p);
                    return;
                }
                startCrawl(p);
                plugin.msg().actionBar(p, "emote.crawl-help");
            }
            default -> {
                return;
            }
        }
        announce(p, key);
    }

    // ------------------------------------------------------------ crawling (a barrier only you see, above you)

    private void startCrawl(Player p) {
        crawling.put(p.getUniqueId(), null);
        BukkitTask old = running.remove(p.getUniqueId());
        if (old != null) {
            old.cancel();
        }
        BukkitTask t = new BukkitRunnable() {
            @Override
            public void run() {
                if (!p.isOnline() || !crawling.containsKey(p.getUniqueId())) {
                    cancel();
                    return;
                }
                Block head = p.getLocation().add(0, 1.2, 0).getBlock();
                Location was = crawling.get(p.getUniqueId());
                Location now = head.getLocation();
                if (was != null && was.equals(now)) {
                    return;
                }
                if (was != null) {
                    p.sendBlockChange(was, was.getBlock().getBlockData());
                }
                if (head.getType().isAir()) {
                    BlockData barrier = Material.BARRIER.createBlockData();
                    p.sendBlockChange(now, barrier);
                    crawling.put(p.getUniqueId(), now);
                } else {
                    crawling.put(p.getUniqueId(), null);
                }
            }
        }.runTaskTimer(plugin, 0L, 2L);
        running.put(p.getUniqueId(), t);
    }

    private void stopCrawl(Player p) {
        if (!crawling.containsKey(p.getUniqueId())) {
            return;
        }
        Location was = crawling.remove(p.getUniqueId());
        if (was != null && p.isOnline()) {
            p.sendBlockChange(was, was.getBlock().getBlockData());
        }
        BukkitTask t = running.remove(p.getUniqueId());
        if (t != null) {
            t.cancel();
        }
    }

    public void stop(Player p) {
        stopCrawl(p);
        BukkitTask t = running.remove(p.getUniqueId());
        if (t != null) {
            t.cancel();
        }
        p.setSneaking(false);
        if (p.getVehicle() != null && p.getVehicle().getType() == org.bukkit.entity.EntityType.ARMOR_STAND) {
            p.getVehicle().eject();
        }
        plugin.msg().actionBar(p, "emote.stopped");
    }

    /** Sneaking stands you up from crawling. */
    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        if (event.isSneaking() && crawling.containsKey(event.getPlayer().getUniqueId())) {
            stopCrawl(event.getPlayer());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        crawling.remove(id);
        BukkitTask t = running.remove(id);
        if (t != null) {
            t.cancel();
        }
        cooldown.remove(id);
    }

    /** Lumina stops: nobody keeps crawling under a fake barrier. */
    public void clear() {
        for (UUID id : new ArrayList<>(crawling.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                stopCrawl(p);
            }
        }
    }
}
