package nl.jamie1408g.lumina.card;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.api.TripCompletedEvent;
import nl.jamie1408g.lumina.network.Station;
import nl.jamie1408g.lumina.storage.PlayerData;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.scheduler.BukkitTask;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Faregate signs, and the tap-in/tap-out rules every faregate uses (sign gates here, the 3D gates
 * that open by themselves in {@link ModelGateManager}). No tickets or cards: fares come straight
 * from your LumiCoins when you tap out (changing lines inside the gates is free), except on a job
 * pass or a Monthly Pass.
 *
 * Admins write on a sign:
 *   [Faregate]         / station code or name / in, out or both (empty = both)
 *   [Journey Planner]  / station code or name (optional: trips start there) - opens the planner menu
 * Old [Top Up], [Card Machine] and [Ticket Machine] signs just say cards aren't needed anymore.
 */
public final class FaregateListener implements Listener {

    private enum SignType { GATE, TOP_UP, MACHINE, TICKET, PLANNER }

    /** Which way a gate lets people through. */
    public enum Mode { IN, OUT, BOTH }

    /** What a gate does when a tap is accepted or refused. */
    public interface GateHandle {
        void open();

        default void refuse() {
        }
    }

    private static final DateTimeFormatter HISTORY_TIME = DateTimeFormatter.ofPattern("dd-MM HH:mm");

    private final LuminaPlugin plugin;
    private final Map<Location, BukkitTask> closing = new HashMap<>();

    private int openTicks = 50;
    private int radius = 2;
    private long incompleteFare;
    private long graceMillis;
    private long minToEnter;

    public FaregateListener(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        FileConfiguration config = plugin.getConfig();
        openTicks = Math.max(10, config.getInt("faregates.open-ticks", 50));
        radius = Math.max(1, Math.min(4, config.getInt("faregates.search-radius", 2)));
        incompleteFare = Money.fromDouble(config.getDouble("fares.incomplete-trip-fare", 6.00));
        graceMillis = Math.max(0, config.getLong("fares.same-station-grace-minutes", 5)) * 60_000L;
        minToEnter = Money.fromDouble(config.getDouble("fares.min-value-to-enter", 1.60));
    }

    private static SignType typeOf(String firstLine) {
        String head = Msg.strip(firstLine).trim().toLowerCase(Locale.ROOT);
        return switch (head) {
            case "[faregate]", "[gate]" -> SignType.GATE;
            case "[top up]", "[topup]", "[top-up]" -> SignType.TOP_UP;
            case "[card machine]", "[lumina card]" -> SignType.MACHINE;
            case "[ticket machine]", "[tickets]", "[gtm]" -> SignType.TICKET;
            case "[journey planner]", "[route planner]", "[planner]", "[journey]" -> SignType.PLANNER;
            default -> null;
        };
    }

    // ------------------------------------------------------------ creating signs

    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        SignType type = typeOf(event.getLine(0));
        if (type == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().send(player, "signs.no-permission");
            return;
        }
        if (event.getSide() != Side.FRONT) {
            event.setCancelled(true);
            plugin.msg().send(player, "signs.front-only");
            return;
        }
        switch (type) {
            case GATE -> {
                Station station = plugin.network().network().findStation(Msg.strip(event.getLine(1)).trim());
                if (station == null) {
                    event.setCancelled(true);
                    plugin.msg().send(player, "signs.unknown-station", "station", Msg.strip(event.getLine(1)));
                    return;
                }
                Mode mode = parseModeInput(Msg.strip(event.getLine(2)));
                boolean hasCodes = !station.codes().isEmpty();
                event.setLine(0, Msg.color("&1[Faregate]"));
                event.setLine(1, Msg.color("&0" + (hasCodes ? station.codeLabel() : station.name())));
                event.setLine(2, Msg.color("&0" + (hasCodes ? station.name() : "")));
                event.setLine(3, plugin.msg().get(switch (mode) {
                    case IN -> "signs.mode-in";
                    case OUT -> "signs.mode-out";
                    case BOTH -> "signs.mode-both";
                }));
                plugin.msg().send(player, "signs.gate-created", "station", station.name());
            }
            case TOP_UP, TICKET, MACHINE -> plugin.msg().send(player, "signs.cards-gone");
            case PLANNER -> {
                String text = Msg.strip(event.getLine(1)).trim();
                Station station = text.isEmpty() ? null : plugin.network().network().findStation(text);
                if (!text.isEmpty() && station == null) {
                    event.setCancelled(true);
                    plugin.msg().send(player, "signs.unknown-station", "station", text);
                    return;
                }
                event.setLine(0, Msg.color("&1[Journey Planner]"));
                event.setLine(1, Msg.color("&0" + (station == null ? "" : station.codes().isEmpty() ? station.name() : station.codeLabel())));
                event.setLine(2, Msg.color("&0" + (station == null ? "" : station.name())));
                event.setLine(3, plugin.msg().get("signs.planner-line4"));
                plugin.msg().send(player, "signs.planner-created");
            }
        }
    }

    private static Mode parseModeInput(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.equals("in") || t.equals("entry") || t.equals("enter")) {
            return Mode.IN;
        }
        if (t.equals("out") || t.equals("exit")) {
            return Mode.OUT;
        }
        return Mode.BOTH;
    }

    private Mode parseModeSign(String line) {
        String t = Msg.strip(line).trim();
        if (t.equalsIgnoreCase(Msg.strip(plugin.msg().get("signs.mode-in")).trim())) {
            return Mode.IN;
        }
        if (t.equalsIgnoreCase(Msg.strip(plugin.msg().get("signs.mode-out")).trim())) {
            return Mode.OUT;
        }
        return Mode.BOTH;
    }

    private Station parseStation(String line) {
        String text = Msg.strip(line).trim();
        Station station = plugin.network().network().findStation(text);
        if (station == null && text.contains("/")) {
            station = plugin.network().network().findStation(text.substring(0, text.indexOf('/')));
        }
        return station;
    }

    // ------------------------------------------------------------ using signs

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !Tag.ALL_SIGNS.isTagged(block.getType())) {
            return;
        }
        BlockState state = block.getState();
        if (!(state instanceof Sign sign)) {
            return;
        }
        String[] lines = sign.getSide(Side.FRONT).getLines();
        SignType type = typeOf(lines[0]);
        if (type == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        switch (type) {
            case GATE -> useSignGate(player, block, lines);
            case TOP_UP, MACHINE, TICKET -> plugin.msg().send(player, "signs.cards-gone");
            case PLANNER -> {
                Station station = Msg.strip(lines[1]).trim().isEmpty() ? null : parseStation(lines[1]);
                plugin.planner().open(player, station == null ? null : station.key());
                plugin.planner().give(player);
            }
        }
    }

    private void useSignGate(Player player, Block signBlock, String[] lines) {
        Station station = parseStation(lines[1]);
        if (station == null) {
            plugin.msg().send(player, "gate.out-of-service");
            playDeny(player);
            return;
        }
        useGate(player, station, parseModeSign(lines[3]), () -> openGate(signBlock));
    }

    /**
     * A player goes through a gate of this station (walked up to a 3D gate, or clicked a sign gate).
     * In or out depends on the gate and on whether they're inside already. The gate opens or
     * refuses through the handle.
     */
    public void useGate(Player player, Station station, Mode mode, GateHandle gate) {
        PlayerData data = plugin.data(player);
        boolean inside = data.tappedIn() != null;
        if (mode == Mode.IN || (mode == Mode.BOTH && !inside)) {
            tapIn(player, data, station, gate);
            if (station.key().equals(data.tappedIn())) {
                plugin.guide().tappedIn(player, station); // guided to an entrance: now on to the platform
            }
        } else {
            tapOut(player, data, station, gate);
            plugin.guide().tappedOut(player, station); // guided to an exit: now on to the place
        }
    }

    private void deny(Player player, GateHandle gate) {
        playDeny(player);
        gate.refuse();
    }

    public int openTicks() {
        return openTicks;
    }

    public long minToEnter() {
        return minToEnter;
    }

    private void tapIn(Player player, PlayerData data, Station station, GateHandle gate) {
        boolean pass = plugin.passes().active(player.getUniqueId());
        boolean free = !pass && plugin.jobs().freeTravel(player);
        long now = System.currentTimeMillis();
        if (data.tappedIn() != null) {
            boolean turnedBack = data.tappedIn().equals(station.key()) && now - data.tapInTime() <= graceMillis;
            if (turnedBack) {
                // Walked back out and in at the same station: nothing to pay.
            } else if (!pass && !free && incompleteFare > 0) {
                // Never went out through a gate last time.
                plugin.economy().charge(player.getUniqueId(), incompleteFare, "incomplete trip");
                data.addHistory(time() + " | incomplete trip | -" + Money.plain(incompleteFare));
                plugin.msg().send(player, "gate.incomplete-charged", "fare", Money.format(incompleteFare),
                        "balance", Money.format(data.balance()));
            }
        }
        if (!free && !pass && data.balance() < minToEnter) {
            plugin.msg().send(player, "gate.insufficient-enter", "min", Money.format(minToEnter),
                    "balance", Money.format(data.balance()));
            plugin.msg().actionBar(player, "gate.insufficient-bar", "balance", Money.format(data.balance()));
            deny(player, gate);
            return;
        }
        data.setTappedIn(station.key(), now);
        plugin.storage().markDirty();
        gate.open();
        plugin.msg().actionBar(player, pass ? "gate.tap-in-pass-bar" : free ? "gate.tap-in-free-bar" : "gate.tap-in-bar",
                "station", station.name(), "balance", Money.format(data.balance()));
        playSuccess(player);
        visit(player, station);
    }

    private void tapOut(Player player, PlayerData data, Station station, GateHandle gate) {
        boolean pass = plugin.passes().active(player.getUniqueId());
        boolean free = !pass && plugin.jobs().freeTravel(player);
        if (data.tappedIn() == null) {
            // Slipped in behind someone, or was inside before cards were removed: the incomplete-trip
            // fare, and out they go (nobody gets stuck behind the gates).
            long fare = pass || free ? 0 : incompleteFare;
            if (fare > 0) {
                plugin.economy().charge(player.getUniqueId(), fare, "no tap-in");
                data.addHistory(time() + " | out at " + station.name() + " without going in | -" + Money.plain(fare));
            }
            plugin.storage().markDirty();
            gate.open();
            plugin.msg().send(player, "gate.no-tap-in", "fare", Money.format(fare), "balance", Money.format(data.balance()));
            playSuccess(player);
            visit(player, station);
            return;
        }
        Station entry = plugin.network().network().byKey(data.tappedIn());
        int distance = 0;
        long fare;
        if (entry == null) {
            fare = plugin.network().fares().max();
        } else if (entry == station) {
            boolean withinGrace = System.currentTimeMillis() - data.tapInTime() <= graceMillis;
            fare = withinGrace ? 0 : plugin.network().fares().fare(0);
        } else {
            distance = plugin.network().planner().shortestDistance(entry, station);
            fare = distance < 0 ? plugin.network().fares().max() : plugin.network().fares().fare(distance);
            distance = Math.max(0, distance);
        }
        long noted = 0;
        boolean rideHome = false;
        if (pass) {
            noted = fare; // the Monthly Pass covers it
            fare = 0;
        } else if (free) {
            // Job pass: not charged now, but noted on the job; forgiven only if the job gets completed.
            noted = fare;
            plugin.jobs().noteFare(player, fare);
            fare = 0;
        } else if (plugin.jobs().useRideHome(player)) {
            rideHome = true;
            fare = 0;
        }
        // Straight from the LumiCoins, even below zero: they're already through, so they're let out.
        plugin.economy().charge(player.getUniqueId(), fare, "fare " + (entry == null ? "?" : entry.name()) + " > " + station.name());
        data.setTappedIn(null, 0);
        String fromName = entry == null ? "?" : entry.name();
        data.addHistory(time() + " | " + fromName + " > " + station.name() + " | "
                + (pass ? plugin.msg().get("pass.history") : free ? plugin.msg().get("gate.history-job")
                : rideHome ? plugin.msg().get("gate.history-ride-home") : "-" + Money.plain(fare)));
        plugin.storage().markDirty();
        gate.open();
        String balance = Money.format(data.balance());
        if (pass) {
            plugin.msg().actionBar(player, "gate.tap-out-pass-bar", "station", station.name(), "fare", Money.format(noted));
        } else if (free) {
            plugin.msg().actionBar(player, "gate.tap-out-job-bar", "fare", Money.format(noted));
        } else if (rideHome) {
            plugin.msg().actionBar(player, "gate.tap-out-ride-home-bar", "balance", balance);
        } else {
            plugin.msg().actionBar(player, "gate.tap-out-bar", "fare", Money.format(fare), "balance", balance,
                    "station", station.name());
        }
        if (fare > 0 && data.balance() < 0) {
            plugin.msg().send(player, "gate.below-zero", "balance", balance, "min", Money.format(minToEnter));
        }
        playSuccess(player);
        visit(player, station);

        if (entry != null && entry != station) {
            data.setTrips(data.trips() + 1);
            data.setDistance(data.distance() + distance);
            plugin.quests().onTrip(player, entry, station, distance);
            Bukkit.getPluginManager().callEvent(new TripCompletedEvent(player, entry, station, distance, fare));
        }
    }

    /** Records a station visit (for stats and the "visit stations" quests). */
    void visit(Player player, Station station) {
        PlayerData data = plugin.data(player);
        if (data.visitedStations().add(station.key())) {
            plugin.storage().markDirty();
        }
        plugin.quests().onStationVisit(player, station);
    }

    static String time() {
        return LocalDateTime.now().format(HISTORY_TIME);
    }

    // ------------------------------------------------------------ gates and sounds

    private static boolean isGateBlock(Material type) {
        return Tag.FENCE_GATES.isTagged(type) || Tag.DOORS.isTagged(type) || Tag.TRAPDOORS.isTagged(type);
    }

    /** Opens fence gates, doors and trapdoors near the sign, and closes them again later. */
    private void openGate(Block signBlock) {
        List<Block> opened = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    Block block = signBlock.getRelative(dx, dy, dz);
                    if (!isGateBlock(block.getType())) {
                        continue;
                    }
                    BlockData data = block.getBlockData();
                    if (data instanceof Openable openable) {
                        if (!openable.isOpen()) {
                            openable.setOpen(true);
                            block.setBlockData(openable);
                        }
                        opened.add(block);
                    }
                }
            }
        }
        for (Block block : opened) {
            Location key = block.getLocation();
            BukkitTask previous = closing.remove(key);
            if (previous != null) {
                previous.cancel();
            }
            closing.put(key, Bukkit.getScheduler().runTaskLater(plugin, () -> {
                closing.remove(key);
                close(block);
            }, openTicks));
        }
    }

    private static void close(Block block) {
        BlockData data = block.getBlockData();
        if (isGateBlock(block.getType()) && data instanceof Openable openable && openable.isOpen()) {
            openable.setOpen(false);
            block.setBlockData(openable);
        }
    }

    /** Closes every gate that is still open (used on shutdown). */
    public void closeAll() {
        for (Map.Entry<Location, BukkitTask> entry : closing.entrySet()) {
            entry.getValue().cancel();
            close(entry.getKey().getBlock());
        }
        closing.clear();
    }

    public void playSuccess(Player player) {
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.6f);
    }

    public void playDeny(Player player) {
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
    }
}
