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
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Gate;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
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
    /**
     * Sign gates (fence gates, doors) that are open, and the side they were opened from: along the
     * way they face, -1 or +1. Only that way through while they're open.
     */
    private record Passage(String world, int x, int y, int z, int nx, int nz, int fromSide) {}
    private final Map<Location, Passage> passages = new HashMap<>();
    private final Map<java.util.UUID, Long> toldWrongWay = new HashMap<>();
    /** Until when each player can't use a gate again (after going through one). */
    private final Map<java.util.UUID, Long> cooldownUntil = new HashMap<>();
    private long cooldownMillis = 10_000L;

    private int openTicks = 50;
    private int radius = 2;
    private long incompleteFare;
    /** After this many incomplete-trip fines, each next one is abuseFine instead. */
    private int abuseAfter = 10;
    private long abuseFine;
    private long graceMillis;
    private long minToEnter;

    public FaregateListener(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        FileConfiguration config = plugin.getConfig();
        openTicks = Math.max(10, config.getInt("faregates.open-ticks", 50));
        cooldownMillis = Math.max(0, config.getLong("faregates.cooldown-seconds", 10)) * 1000L;
        radius = Math.max(1, Math.min(4, config.getInt("faregates.search-radius", 2)));
        incompleteFare = Money.fromDouble(config.getDouble("fares.incomplete-trip-fare", 6.00));
        abuseAfter = Math.max(1, config.getInt("fares.abuse.after-fines", 10));
        abuseFine = Money.fromDouble(config.getDouble("fares.abuse.fine", 200.00));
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
        useGate(player, station, parseModeSign(lines[3]), () -> openGate(signBlock, player));
    }

    /**
     * A player goes through a gate of this station (walked up to a 3D gate, or clicked a sign gate).
     * In or out depends on the gate and on whether they're inside already. The gate opens or
     * refuses through the handle.
     */
    public void useGate(Player player, Station station, Mode mode, GateHandle opened) {
        long now = System.currentTimeMillis();
        Long until = cooldownUntil.get(player.getUniqueId());
        if (until != null && now < until) {
            // Just went through a gate: wait a moment (others can go right behind them).
            plugin.msg().actionBar(player, "gate.cooldown-bar", "seconds", (until - now + 999) / 1000);
            return;
        }
        GateHandle gate = new GateHandle() {
            @Override
            public void open() {
                if (cooldownMillis > 0) {
                    cooldownUntil.put(player.getUniqueId(), System.currentTimeMillis() + cooldownMillis);
                }
                opened.open();
            }

            @Override
            public void refuse() {
                opened.refuse();
            }
        };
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

    /**
     * Charges the incomplete-trip fine (no way in or no way out through a gate) and counts it. The
     * first abuseAfter fines are the normal one; every one after that is abuseFine. Returns the amount.
     */
    private long fine(Player player, PlayerData data, String reason) {
        int before = data.gateFines();
        long amount = before >= abuseAfter ? Math.max(incompleteFare, abuseFine) : incompleteFare;
        plugin.economy().charge(player.getUniqueId(), amount, reason + (amount > incompleteFare ? " (repeated)" : ""));
        data.setGateFines(before + 1);
        plugin.storage().markDirty();
        if (before >= abuseAfter) {
            plugin.msg().send(player, "gate.abuse-charged", "fine", Money.format(amount), "count", before + 1);
        } else if (before + 1 >= abuseAfter - 2) {
            // Getting close: say what's coming.
            plugin.msg().send(player, before + 1 >= abuseAfter ? "gate.abuse-now" : "gate.abuse-warning",
                    "count", before + 1, "max", abuseAfter, "fine", Money.format(Math.max(incompleteFare, abuseFine)));
        }
        return amount;
    }

    public int abuseAfter() {
        return abuseAfter;
    }

    public long abuseFine() {
        return Math.max(incompleteFare, abuseFine);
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
        boolean pilot = plugin.pilot().mrtFree(); // the elytra pilot / the transport update: the MRT is free
        boolean pass = plugin.passes().active(player.getUniqueId());
        boolean free = !pass && plugin.jobs().freeTravel(player);
        long now = System.currentTimeMillis();
        if (data.tappedIn() != null) {
            boolean turnedBack = data.tappedIn().equals(station.key()) && now - data.tapInTime() <= graceMillis;
            if (turnedBack) {
                // Walked back out and in at the same station: nothing to pay.
            } else if (!pilot && !pass && !free && incompleteFare > 0) {
                // Never went out through a gate last time.
                long fine = fine(player, data, "incomplete trip");
                data.addHistory(time() + " | incomplete trip | -" + Money.plain(fine));
                plugin.msg().send(player, "gate.incomplete-charged", "fare", Money.format(fine),
                        "balance", Money.format(data.balance()));
            }
        }
        if (!pilot && !free && !pass && data.balance() < minToEnter) {
            plugin.msg().send(player, "gate.insufficient-enter", "min", Money.format(minToEnter),
                    "balance", Money.format(data.balance()));
            plugin.msg().actionBar(player, "gate.insufficient-bar", "balance", Money.format(data.balance()));
            deny(player, gate);
            return;
        }
        data.setTappedIn(station.key(), now);
        plugin.storage().markDirty();
        gate.open();
        plugin.msg().actionBar(player, pilot ? plugin.pilot().freeMsg("tap-in-bar") : pass ? "gate.tap-in-pass-bar" : free ? "gate.tap-in-free-bar" : "gate.tap-in-bar",
                "station", station.name(), "balance", Money.format(data.balance()));
        playSuccess(player);
        visit(player, station);
    }

    private void tapOut(Player player, PlayerData data, Station station, GateHandle gate) {
        boolean pilot = plugin.pilot().mrtFree(); // the elytra pilot / the transport update: the MRT is free
        boolean pass = !pilot && plugin.passes().active(player.getUniqueId());
        boolean free = !pilot && !pass && plugin.jobs().freeTravel(player);
        if (data.tappedIn() == null) {
            // Slipped in behind someone, or was inside before cards were removed: the incomplete-trip
            // fare, and out they go (nobody gets stuck behind the gates).
            long fare = 0;
            if (!pilot && !pass && !free && incompleteFare > 0) {
                fare = fine(player, data, "no tap-in");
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
        if (pilot) {
            noted = fare; // free during the elytra pilot
            fare = 0;
        } else if (pass) {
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
                + (pilot ? plugin.msg().get(plugin.pilot().freeMsg("history")) : pass ? plugin.msg().get("pass.history") : free ? plugin.msg().get("gate.history-job")
                : rideHome ? plugin.msg().get("gate.history-ride-home") : "-" + Money.plain(fare)));
        plugin.storage().markDirty();
        gate.open();
        String balance = Money.format(data.balance());
        if (pilot) {
            plugin.msg().actionBar(player, plugin.pilot().freeMsg("tap-out-bar"), "station", station.name(), "fare", Money.format(noted));
        } else if (pass) {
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
            plugin.pilot().recordTrip(player, data.trips() == 0);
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

    /**
     * Opens fence gates, doors and trapdoors near the sign, and closes them again later. Fence gates
     * and doors only let people through the way the player who tapped is going.
     */
    private void openGate(Block signBlock, Player player) {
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
            if (block.getBlockData() instanceof Directional d && (d instanceof Gate || d instanceof Door)) {
                int nx = d.getFacing().getModX(), nz = d.getFacing().getModZ();
                double along = (player.getLocation().getX() - (block.getX() + 0.5)) * nx
                        + (player.getLocation().getZ() - (block.getZ() + 0.5)) * nz;
                int fromSide = Math.abs(along) >= 0.2 ? (along < 0 ? -1 : 1)
                        : (player.getLocation().getDirection().getX() * nx + player.getLocation().getDirection().getZ() * nz) >= 0 ? -1 : 1;
                passages.put(key, new Passage(block.getWorld().getName(), block.getX(), block.getY(), block.getZ(), nx, nz, fromSide));
            }
            BukkitTask previous = closing.remove(key);
            if (previous != null) {
                previous.cancel();
            }
            closing.put(key, Bukkit.getScheduler().runTaskLater(plugin, () -> {
                closing.remove(key);
                passages.remove(key);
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

    /**
     * Through an open sign gate the wrong way (against the player it opened for): undone. Shut, the
     * fence gate or door itself stops people.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCrossSignGate(PlayerMoveEvent event) {
        long started = nl.jamie1408g.lumina.lag.LuminaTimings.start();
        try {
            onCrossSignGateTimed(event);
        } finally {
            nl.jamie1408g.lumina.lag.LuminaTimings.stop("sign faregates: walking through", started);
        }
    }

    private void onCrossSignGateTimed(PlayerMoveEvent event) {
        if (passages.isEmpty()) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || from.getWorld() == null || !from.getWorld().equals(to.getWorld())
                || (from.getX() == to.getX() && from.getZ() == to.getZ())) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR || player.hasPermission(ModelGateManager.BYPASS)) {
            return;
        }
        for (Passage p : passages.values()) {
            if (!p.world().equals(from.getWorld().getName())) {
                continue;
            }
            double cx = p.x() + 0.5, cz = p.z() + 0.5;
            double a = (from.getX() - cx) * p.nx() + (from.getZ() - cz) * p.nz();
            double b = (to.getX() - cx) * p.nx() + (to.getZ() - cz) * p.nz();
            if ((a < 0) == (b < 0)) {
                continue;
            }
            double t = a / (a - b);
            // Across the passage: the other horizontal direction.
            double ax = (from.getX() - cx) * -p.nz() + (from.getZ() - cz) * p.nx();
            double bx = (to.getX() - cx) * -p.nz() + (to.getZ() - cz) * p.nx();
            double across = ax + t * (bx - ax);
            double y = from.getY() + t * (to.getY() - from.getY()) - p.y();
            if (Math.abs(across) >= 0.8 || y < -0.5 || y > 1.6) {
                continue;
            }
            if ((a < 0 ? -1 : 1) != p.fromSide()) {
                event.setCancelled(true);
                long now = System.currentTimeMillis();
                Long last = toldWrongWay.get(player.getUniqueId());
                if (last == null || now - last > 1500) {
                    toldWrongWay.put(player.getUniqueId(), now);
                    plugin.msg().actionBar(player, "gate.wrong-way-bar");
                    playDeny(player);
                }
            }
            return;
        }
    }

    @EventHandler
    public void onQuitClearTold(PlayerQuitEvent event) {
        toldWrongWay.remove(event.getPlayer().getUniqueId());
        cooldownUntil.remove(event.getPlayer().getUniqueId());
    }

    /** Closes every gate that is still open (used on shutdown). */
    public void closeAll() {
        for (Map.Entry<Location, BukkitTask> entry : closing.entrySet()) {
            entry.getValue().cancel();
            close(entry.getKey().getBlock());
        }
        closing.clear();
        passages.clear();
    }

    public void playSuccess(Player player) {
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.6f);
    }

    public void playDeny(Player player) {
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
    }
}
