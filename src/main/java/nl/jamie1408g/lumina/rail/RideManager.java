package nl.jamie1408g.lumina.rail;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import nl.jamie1408g.lumina.rail.TrainRenderer.CarPose;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.rail.core.TrainSpec;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Riding like in the MTR mod: walk onto a train through its open doors and you're on board. Walk
 * around inside with WASD (through the gangways into the next car), and walk out through open doors
 * to get off. Underneath, every rider sits on an invisible seat that moves with the train and with
 * their steps; that is how a vanilla client is carried smoothly. On the rider's own screen that seat
 * is a display that only exists there, moved in the same moment and the same way as the cars, so
 * the train and its screens stand perfectly still around them; the server's real seat (which the
 * server and everyone else go by) is never shown to the rider.
 */
public final class RideManager implements Listener {

    private static final String SEAT_TAG = "lumina_rail_seat";

    private final RailService rail;
    private final Map<UUID, Rider> riders = new HashMap<>();
    /** The real seats, by entity id, and whose they are: the rider never gets them (see above). */
    private final Map<Integer, UUID> hiddenSeats = new ConcurrentHashMap<>();
    private double seatHeight = 0.6;
    private double walkSpeed = 4.3;
    private double sprintSpeed = 5.6;
    private double sneakExitSeconds = 1.5;
    private boolean exitAnywhere = false;

    private Method paperTeleport;
    private Object retainPassengers;
    private boolean paperChecked;

    final class Rider {
        final Player player;
        final ItemDisplay seat;
        /** The seat as the rider sees it: only on their screen, moved along with the cars. */
        final Fake view = Fake.carrier();
        final Train train;
        /** Physical car and the spot in it: x to the left, z to the front, from the middle of the car. */
        int car;
        double x;
        double z;
        double sneak;
        boolean leaving;
        long hintAt;

        Rider(Player player, ItemDisplay seat, Train train, int car, double x, double z) {
            this.player = player;
            this.seat = seat;
            this.train = train;
            this.car = car;
            this.x = x;
            this.z = z;
        }
    }

    public RideManager(RailService rail) {
        this.rail = rail;
        removeLeftoverSeats();
        PacketEvents.getAPI().getEventManager().registerListener(new PacketListenerAbstract(PacketListenerPriority.NORMAL) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                if (event.getPacketType() != PacketType.Play.Server.SPAWN_ENTITY || hiddenSeats.isEmpty()) {
                    return;
                }
                UUID rider = hiddenSeats.get(new WrapperPlayServerSpawnEntity(event).getEntityId());
                if (rider != null && rider.equals(event.getUser().getUUID())) {
                    event.setCancelled(true); // the rider rides their own copy of the seat instead
                }
            }
        });
    }

    public void load(YamlConfiguration c) {
        seatHeight = c.getDouble("riding.seat-height", 0.6);
        walkSpeed = c.getDouble("riding.walk-speed", 4.3);
        sprintSpeed = c.getDouble("riding.sprint-speed", 5.6);
        sneakExitSeconds = c.getDouble("riding.sneak-to-get-off-seconds", 1.5);
        exitAnywhere = c.getBoolean("riding.get-off-anywhere", false);
    }

    private void removeLeftoverSeats() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntitiesByClass(ItemDisplay.class)) {
                if (e.getScoreboardTags().contains(SEAT_TAG)) {
                    e.remove();
                }
            }
        }
    }

    public boolean isRiding(Player p) {
        return riders.containsKey(p.getUniqueId());
    }

    /** The train a player is on, or null. */
    public Train trainOf(Player p) {
        Rider r = riders.get(p.getUniqueId());
        return r == null ? null : r.train;
    }

    /** Everyone on a train. */
    public List<Player> ridersOf(Train t) {
        List<Player> list = new ArrayList<>();
        for (Rider r : riders.values()) {
            if (r.train == t) {
                list.add(r.player);
            }
        }
        return list;
    }

    // ------------------------------------------------------------ every tick

    public void update(double dt, int interp) {
        dt = Math.min(dt, 0.25);
        for (Rider r : new ArrayList<>(riders.values())) {
            if (!r.player.isOnline() || r.seat.isDead()) {
                remove(r, false);
                continue;
            }
            if (rail.simulator().train(r.train.id) != r.train) {
                alight(r, here(r, 0), "rail.ride-stopped");
                continue;
            }
            walk(r, dt);
            if (riders.get(r.player.getUniqueId()) != r) {
                continue; // got off
            }
            move(r, interp);
        }
        boarding();
    }

    private void boarding() {
        List<Train> open = new ArrayList<>();
        for (Train t : rail.simulator().trains()) {
            if (t.state() == Train.State.STOPPED && t.doors() > 0.6) {
                open.add(t);
            }
        }
        if (open.isEmpty()) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (riders.containsKey(p.getUniqueId()) || p.isInsideVehicle() || p.getGameMode() == GameMode.SPECTATOR
                    || p.isFlying() || p.isDead()) {
                continue;
            }
            Location loc = p.getLocation();
            for (Train t : open) {
                if (!loc.getWorld().getName().equals(t.world())) {
                    continue;
                }
                double len = t.spec.totalLength();
                if (!TrainRenderer.near(p, t.pointBehind(len / 2), len / 2 + 6)) {
                    continue;
                }
                if (tryBoard(p, t, loc)) {
                    break;
                }
            }
        }
    }

    private boolean tryBoard(Player p, Train t, Location loc) {
        TrainSpec spec = t.spec;
        boolean[] sides = TrainRenderer.openSides(t);
        Vec3 pos = new Vec3(loc.getX(), loc.getY(), loc.getZ());
        for (int car = 0; car < spec.cars; car++) {
            CarPose pose = TrainRenderer.pose(t, car);
            Vec3 fwd = new Vec3(pose.forward().x(), 0, pose.forward().z()).normalize();
            Vec3 left = fwd.right().mul(-1);
            Vec3 rel = pos.sub(pose.center());
            double lz = rel.dot(fwd);
            double lx = rel.dot(left);
            double floor = pose.center().y() + spec.floorHeight;
            if (Math.abs(lz) > spec.lengthOf(car) / 2 || Math.abs(lx) > spec.width / 2 + 0.1
                    || loc.getY() < floor - 0.7 || loc.getY() > floor + 1.2) {
                continue;
            }
            boolean side = lx > 0 ? sides[0] : sides[1];
            if (!side || !inDoorway(spec, car, lz, 0.2)) {
                continue;
            }
            board(p, t, car, lx, lz);
            return true;
        }
        return false;
    }

    private static boolean inDoorway(TrainSpec spec, int car, double z, double extra) {
        for (double d : spec.doorsOf(car)) {
            if (Math.abs(z - d) <= spec.doorWidth / 2 + extra) {
                return true;
            }
        }
        return false;
    }

    private double halfInside(TrainSpec spec) {
        return Math.max(0.2, spec.width / 2 - 0.35);
    }

    // ------------------------------------------------------------ getting on and off

    public void board(Player p, Train t, int car, double x, double z) {
        TrainSpec spec = t.spec;
        double hw = halfInside(spec);
        x = Math.max(-hw, Math.min(hw, x));
        z = Math.max(-spec.lengthOf(car) / 2 + 0.4, Math.min(spec.lengthOf(car) / 2 - 0.4, z));
        CarPose pose = TrainRenderer.pose(t, car);
        Vec3 at = pose.at(x, spec.floorHeight + seatHeight, z);
        World world = p.getWorld();
        Location loc = new Location(world, at.x(), at.y(), at.z());
        ItemDisplay seat = world.spawn(loc, ItemDisplay.class, d -> {
            hiddenSeats.put(d.getEntityId(), p.getUniqueId()); // before anyone is sent it
            d.setPersistent(false);
            d.setInvulnerable(true);
            d.setSilent(true);
            d.addScoreboardTag(SEAT_TAG);
            d.setTeleportDuration(rail.interpolationTicks());
        });
        if (!seat.addPassenger(p)) {
            hiddenSeats.remove(seat.getEntityId());
            seat.remove();
            return;
        }
        Rider r = new Rider(p, seat, t, car, x, z);
        riders.put(p.getUniqueId(), r);
        r.view.spawnAt(at);
        r.view.setTeleportTicks(rail.interpolationTicks());
        r.view.show(p);
        Fake.mount(p, r.view.id, new int[]{p.getEntityId()});
        rail.announcer().boarded(p, t);
        p.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                new net.md_5.bungee.api.chat.TextComponent(rail.t("ride-boarded")));
    }

    /** Where a rider would stand outside the car, beside them on one side (0 = where they are). */
    private Location here(Rider r, int side) {
        TrainSpec spec = r.train.spec;
        CarPose pose = TrainRenderer.pose(r.train, r.car);
        double x = side == 0 ? r.x : side * (spec.width / 2 + 0.45);
        Vec3 at = pose.at(x, spec.floorHeight, r.z);
        Location loc = new Location(r.seat.getWorld(), at.x(), at.y() + 0.05, at.z());
        loc.setYaw(r.player.getLocation().getYaw());
        loc.setPitch(r.player.getLocation().getPitch());
        return loc;
    }

    void alight(Rider r, Location to, String messageKey) {
        r.leaving = true;
        riders.remove(r.player.getUniqueId());
        if (r.player.isOnline()) {
            // off the rider's own seat first, so they stand where they're put
            Fake.mount(r.player, r.view.id, new int[0]);
            r.view.hide(r.player);
        }
        r.view.forget(r.player.getUniqueId());
        hiddenSeats.remove(r.seat.getEntityId());
        r.seat.removePassenger(r.player);
        r.seat.remove();
        if (to != null) {
            r.player.teleport(to, PlayerTeleportEvent.TeleportCause.PLUGIN);
        }
        if (messageKey != null) {
            r.player.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                    new net.md_5.bungee.api.chat.TextComponent(rail.plugin().msg().get(messageKey)));
        }
        rail.announcer().alighted(r.player);
        if (to != null) {
            rail.plugin().guide().gotOffTrain(r.player, to);
        }
    }

    private void remove(Rider r, boolean teleport) {
        alight(r, teleport ? here(r, 0) : null, null);
    }

    /** A train is taken off the rails: everyone gets off where they are. */
    public void trainRemoved(Train t) {
        for (Rider r : new ArrayList<>(riders.values())) {
            if (r.train == t) {
                alight(r, here(r, 0), "rail.ride-stopped");
            }
        }
    }

    /** At a terminus where the train goes to its depot: everyone still on board steps out. */
    public void emptyTrain(Train t) {
        boolean[] sides = TrainRenderer.openSides(t);
        for (Rider r : new ArrayList<>(riders.values())) {
            if (r.train == t) {
                int side = sides[0] ? 1 : sides[1] ? -1 : 0;
                r.z = nearestDoor(t.spec, r.car, r.z);
                alight(r, here(r, side), "rail.ride-terminates");
            }
        }
    }

    private static double nearestDoor(TrainSpec spec, int car, double z) {
        double best = z, bestD = Double.MAX_VALUE;
        for (double d : spec.doorsOf(car)) {
            if (Math.abs(d - z) < bestD) {
                bestD = Math.abs(d - z);
                best = d;
            }
        }
        return best;
    }

    public void stopAll() {
        for (Rider r : new ArrayList<>(riders.values())) {
            alight(r, here(r, 0), null);
        }
    }

    // ------------------------------------------------------------ walking inside

    private void walk(Rider r, double dt) {
        Player p = r.player;
        Train t = r.train;
        TrainSpec spec = t.spec;
        Input in = p.getCurrentInput();
        // Sneak to get off (at a station with the doors open, or anywhere if allowed)
        if (in.isSneak()) {
            r.sneak += dt;
            boolean[] sides = TrainRenderer.openSides(t);
            boolean canLeave = (t.state() == Train.State.STOPPED && t.doors() > 0.5 && (sides[0] || sides[1])) || exitAnywhere;
            if (r.sneak >= sneakExitSeconds) {
                if (canLeave) {
                    int side = sides[0] ? 1 : sides[1] ? -1 : (r.x >= 0 ? 1 : -1);
                    r.z = nearestDoor(spec, r.car, r.z);
                    alight(r, here(r, side), "rail.ride-alighted");
                    return;
                }
                hint(r, "ride-wait-for-station");
                r.sneak = 0;
            }
        } else {
            r.sneak = 0;
        }
        double fwd = (in.isForward() ? 1 : 0) - (in.isBackward() ? 1 : 0);
        double strafe = (in.isRight() ? 1 : 0) - (in.isLeft() ? 1 : 0);
        if (fwd == 0 && strafe == 0) {
            return;
        }
        double speed = (in.isSprint() || p.isSprinting() ? sprintSpeed : walkSpeed) * dt;
        Vec3 look = Vec3.ofYaw(p.getLocation().getYaw());
        Vec3 right = look.right();
        Vec3 move = look.mul(fwd).add(right.mul(strafe)).normalize().mul(speed);
        CarPose pose = TrainRenderer.pose(t, r.car);
        Vec3 cf = new Vec3(pose.forward().x(), 0, pose.forward().z()).normalize();
        Vec3 cl = cf.right().mul(-1);
        double nx = r.x + move.dot(cl);
        double nz = r.z + move.dot(cf);
        double hw = halfInside(spec);
        // out through an open door
        if (Math.abs(nx) > hw) {
            boolean[] sides = TrainRenderer.openSides(t);
            boolean open = nx > 0 ? sides[0] : sides[1];
            if (open && t.doors() > 0.8 && inDoorway(spec, r.car, nz, -0.1) && Math.abs(nx) > hw + 0.05) {
                r.z = nz;
                alight(r, here(r, nx > 0 ? 1 : -1), "rail.ride-alighted");
                return;
            }
            nx = Math.max(-hw, Math.min(hw, nx));
            if (open && t.doors() > 0.8 && inDoorway(spec, r.car, nz, -0.1)) {
                nx = nx > 0 ? hw + 0.06 : -hw - 0.06; // one more step and you're out
            }
        }
        // through the gangway into the next car
        double half = spec.lengthOf(r.car) / 2;
        double end = half - 0.4;
        if (nz > end || nz < -end) {
            int next = nz > 0 ? r.car - 1 : r.car + 1;
            boolean throughGangway = spec.gangways && next >= 0 && next < spec.cars && Math.abs(nx) < 0.6;
            if (throughGangway && Math.abs(nz) > half) {
                double step = half + spec.gap + spec.lengthOf(next) / 2;
                r.car = next;
                nz = nz > 0 ? nz - step : nz + step;
            } else if (!throughGangway || Math.abs(nz) > half + spec.gap) {
                nz = Math.max(-end, Math.min(end, nz));
            }
        }
        r.x = nx;
        r.z = nz;
    }

    private void hint(Rider r, String key) {
        long now = System.currentTimeMillis();
        if (now - r.hintAt > 2500) {
            r.hintAt = now;
            r.player.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                    new net.md_5.bungee.api.chat.TextComponent(rail.t(key)));
        }
    }

    private void move(Rider r, int interp) {
        TrainSpec spec = r.train.spec;
        CarPose pose = TrainRenderer.pose(r.train, r.car);
        Vec3 at = pose.at(r.x, spec.floorHeight + seatHeight, r.z);
        // the seat on the rider's screen: sent right after the cars, gliding the same way
        r.view.setTeleportTicks(interp);
        r.view.moveTo(at, 0, 0);
        r.view.flush(List.of(r.player));
        Location loc = new Location(r.seat.getWorld(), at.x(), at.y(), at.z());
        if (r.seat.getTeleportDuration() != interp) {
            r.seat.setTeleportDuration(interp);
        }
        Location now = r.seat.getLocation();
        if (now.distanceSquared(loc) < 1e-6) {
            return;
        }
        teleportWithRider(r, loc);
    }

    /** Moves the seat with its rider on it (Paper keeps passengers; plain Spigot needs a remount). */
    private void teleportWithRider(Rider r, Location loc) {
        if (!paperChecked) {
            paperChecked = true;
            try {
                Class<?> flag = Class.forName("io.papermc.paper.entity.TeleportFlag");
                Class<?> state = Class.forName("io.papermc.paper.entity.TeleportFlag$EntityState");
                Object retain = null;
                for (Object c : state.getEnumConstants()) {
                    if (((Enum<?>) c).name().equals("RETAIN_PASSENGERS")) {
                        retain = c;
                    }
                }
                Object arr = Array.newInstance(flag, 1);
                Array.set(arr, 0, retain);
                paperTeleport = Entity.class.getMethod("teleport", Location.class, PlayerTeleportEvent.TeleportCause.class, arr.getClass());
                retainPassengers = arr;
            } catch (ReflectiveOperationException | RuntimeException e) {
                paperTeleport = null;
                rail.plugin().getLogger().warning("Riding trains works best on Paper: on this server riders are moved by "
                        + "getting off and on every tick, which can look jumpy.");
            }
        }
        if (paperTeleport != null) {
            try {
                paperTeleport.invoke(r.seat, loc, PlayerTeleportEvent.TeleportCause.PLUGIN, retainPassengers);
                return;
            } catch (ReflectiveOperationException e) {
                paperTeleport = null;
            }
        }
        r.leaving = true;
        r.seat.removePassenger(r.player);
        r.seat.teleport(loc);
        r.seat.addPassenger(r.player);
        r.leaving = false;
    }

    // ------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH)
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) {
            return;
        }
        Rider r = riders.get(p.getUniqueId());
        if (r != null && e.getDismounted() == r.seat && !r.leaving) {
            e.setCancelled(true); // sneaking: hold it to get off (handled in walk)
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Rider r = riders.get(e.getPlayer().getUniqueId());
        if (r != null) {
            // log out standing on the platform side (or where they are), never stuck in a moving train
            boolean[] sides = TrainRenderer.openSides(r.train);
            int side = sides[0] ? 1 : sides[1] ? -1 : 0;
            alight(r, here(r, side), null);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Rider r = riders.get(e.getEntity().getUniqueId());
        if (r != null) {
            alight(r, null, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Rider r = riders.get(e.getPlayer().getUniqueId());
        if (r != null && !r.leaving && e.getCause() != PlayerTeleportEvent.TeleportCause.PLUGIN) {
            alight(r, null, null);
        }
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Rider r = riders.get(e.getPlayer().getUniqueId());
        if (r != null) {
            alight(r, null, null);
        }
    }

    /** For staff: who is on which train. */
    public Map<UUID, Rider> all() {
        return riders;
    }

    public void stopping(Train t, Stop stop) {
        // nothing yet: kept for announcements that depend on riders
    }
}
