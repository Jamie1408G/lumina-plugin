package nl.jamie1408g.lumina.city;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The entry tax: every time someone comes into Lumina (across the city border: walking, flying,
 * by train or by teleport) they pay a fixed amount of LumiCoins (20 unless changed with
 * /lumina tax). Coming back in within the grace time (10 minutes) after paying is free, so walking
 * along the border or stepping out for a moment doesn't cost twice. Logging in inside Lumina isn't
 * coming in. With too few LumiCoins the tax still comes off (the wallet can go below zero, like
 * fares used to); it has to be earned back. Creative, spectator and lumina.tax.free don't pay.
 */
public final class EntryTax implements Listener {

    private final LuminaPlugin plugin;
    /** Who is inside Lumina right now (as last seen). */
    private final Set<UUID> inside = new HashSet<>();
    /** When each player last paid. */
    private final Map<UUID, Long> paid = new HashMap<>();

    public EntryTax(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.city().inCity(p.getLocation())) {
                inside.add(p.getUniqueId()); // already in when the plugin (re)starts: not coming in
            }
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 10L);
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("entry-tax.enabled", true) && amount() > 0;
    }

    /** In cents. */
    public long amount() {
        return Money.fromDouble(plugin.getConfig().getDouble("entry-tax.amount", 20));
    }

    public int graceMinutes() {
        return Math.max(0, plugin.getConfig().getInt("entry-tax.grace-minutes", 10));
    }

    private boolean exempt(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR
                || p.hasPermission("lumina.tax.free");
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            check(p, p.getLocation());
        }
    }

    private void check(Player p, Location at) {
        UUID id = p.getUniqueId();
        boolean in = plugin.city().inCity(at);
        if (!in) {
            inside.remove(id);
            return;
        }
        if (!inside.add(id)) {
            return; // was already inside
        }
        if (!enabled() || exempt(p)) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = paid.get(id);
        if (last != null && now - last < graceMinutes() * 60_000L) {
            plugin.msg().actionBar(p, "tax.welcome-back");
            return;
        }
        long amount = amount();
        plugin.economy().charge(id, amount, "Lumina entry tax");
        plugin.storage().markDirty();
        paid.put(id, now);
        long balance = plugin.economy().balance(id);
        plugin.msg().send(p, balance < 0 ? "tax.paid-debt" : "tax.paid", "amount", Money.format(amount),
                "balance", Money.format(balance), "minutes", graceMinutes());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (plugin.city().inCity(p.getLocation())) {
            inside.add(p.getUniqueId()); // logging in inside Lumina isn't coming in
        } else {
            inside.remove(p.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() != null) {
            Player p = event.getPlayer();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    check(p, p.getLocation());
                }
            });
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        inside.remove(event.getPlayer().getUniqueId());
    }
}
