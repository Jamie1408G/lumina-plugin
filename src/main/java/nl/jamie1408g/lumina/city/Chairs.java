package nl.jamie1408g.lumina.city;

import nl.jamie1408g.lumina.LuminaPlugin;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.Map;

/**
 * Sitting down in Lumina (cozy hangouts, cafés, the pool, the zoo): right-click a stair or a
 * bottom slab with an empty hand to sit on it; jump off (sneak) to stand up. Only inside the city
 * (chairs.only-in-lumina), not while sneaking, and one person per seat. The seat is a tiny
 * invisible armour stand that disappears when you get up.
 */
public final class Chairs implements Listener {

    private final LuminaPlugin plugin;
    private final NamespacedKey seatKey;
    /** Seat block (world;x;y;z) -> the seat entity. */
    private final Map<String, ArmorStand> seats = new HashMap<>();

    public Chairs(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.seatKey = new NamespacedKey(plugin, "seat");
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    private boolean enabled(Block b) {
        if (!plugin.getConfig().getBoolean("chairs.enabled", true)) {
            return false;
        }
        return !plugin.getConfig().getBoolean("chairs.only-in-lumina", true) || plugin.city().inCity(b.getLocation());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.getClickedBlock() == null || event.getBlockFace() == BlockFace.DOWN) {
            return;
        }
        Player p = event.getPlayer();
        Block b = event.getClickedBlock();
        if (p.isSneaking() || p.isInsideVehicle() || !p.getInventory().getItemInMainHand().getType().isAir()) {
            return;
        }
        double height;
        if (b.getBlockData() instanceof Stairs st && st.getHalf() == Bisected.Half.BOTTOM && Tag.STAIRS.isTagged(b.getType())) {
            height = 0.5;
        } else if (b.getBlockData() instanceof Slab sl && sl.getType() == Slab.Type.BOTTOM) {
            height = 0.5;
        } else {
            return;
        }
        if (!enabled(b) || !b.getRelative(BlockFace.UP).isPassable()) {
            return;
        }
        if (p.getLocation().distanceSquared(b.getLocation().add(0.5, 0.5, 0.5)) > 9) {
            return;
        }
        String k = key(b);
        ArmorStand taken = seats.get(k);
        if (taken != null && taken.isValid() && !taken.getPassengers().isEmpty()) {
            plugin.msg().actionBar(p, "chairs.taken");
            return;
        }
        event.setCancelled(true);
        float yaw = p.getLocation().getYaw();
        if (b.getBlockData() instanceof Stairs st) {
            yaw = switch (st.getFacing()) { // sit facing away from the back of the stair
                case NORTH -> 0f;
                case EAST -> 90f;
                case SOUTH -> 180f;
                case WEST -> -90f;
                default -> yaw;
            };
        }
        Location at = b.getLocation().add(0.5, height - 0.4, 0.5);
        at.setYaw(yaw);
        ArmorStand seat = b.getWorld().spawn(at, ArmorStand.class, s -> {
            s.setInvisible(true);
            s.setMarker(true);
            s.setSmall(true);
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setPersistent(false);
            s.getPersistentDataContainer().set(seatKey, PersistentDataType.STRING, k);
        });
        seat.addPassenger(p);
        seats.put(k, seat);
        plugin.msg().actionBar(p, "chairs.sit");
    }

    /** Sits the player down on the ground right where they stand (the sit emote). False if that isn't possible. */
    public boolean sitHere(Player p) {
        if (p.isInsideVehicle() || p.isFlying() || p.isGliding() || p.isSwimming()) {
            return false;
        }
        Location feet = p.getLocation();
        Block below = feet.clone().add(0, -0.05, 0).getBlock();
        if (below.isPassable()) {
            return false; // in the air
        }
        String k = "emote:" + p.getUniqueId();
        Location at = feet.clone().add(0, -0.4, 0);
        ArmorStand seat = p.getWorld().spawn(at, ArmorStand.class, s -> {
            s.setInvisible(true);
            s.setMarker(true);
            s.setSmall(true);
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setPersistent(false);
            s.getPersistentDataContainer().set(seatKey, PersistentDataType.STRING, k);
        });
        seat.addPassenger(p);
        seats.put(k, seat);
        plugin.msg().actionBar(p, "chairs.sit");
        return true;
    }

    private void standUp(Entity seat, Entity rider) {
        String k = seat.getPersistentDataContainer().get(seatKey, PersistentDataType.STRING);
        if (k != null) {
            seats.remove(k);
        }
        seat.remove();
        if (rider != null) {
            Location up = rider.getLocation().add(0, 0.6, 0);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (rider.isValid()) {
                    rider.teleport(up);
                }
            });
        }
    }

    @EventHandler
    public void onDismount(EntityDismountEvent event) {
        if (event.getDismounted().getPersistentDataContainer().has(seatKey, PersistentDataType.STRING)) {
            standUp(event.getDismounted(), event.getEntity());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        ArmorStand seat = seats.remove(key(event.getBlock()));
        if (seat != null) {
            seat.eject();
            seat.remove();
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Entity v = event.getPlayer().getVehicle();
        if (v != null && v.getPersistentDataContainer().has(seatKey, PersistentDataType.STRING)) {
            v.eject();
            standUp(v, null);
        }
    }

    /** On shutdown: everyone stands up, no seats left behind. */
    public void clear() {
        for (ArmorStand s : seats.values()) {
            s.eject();
            s.remove();
        }
        seats.clear();
    }
}
