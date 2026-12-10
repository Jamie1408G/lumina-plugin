package nl.jamie1408g.lumina.sports;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * A ball with simple physics (gravity, air drag, bouncing off blocks, rolling with friction that
 * depends on the ground) drawn by an item display that always faces the player, so it looks round.
 * Speeds are in blocks per tick.
 */
final class Ball {

    final World world;
    Vector pos;
    Vector vel = new Vector();
    final double radius;
    double gravity = 0.03;
    double drag = 0.993;
    double bounce = 0.45;
    boolean onGround;
    boolean inWater;
    int stillTicks;
    final ItemDisplay display;

    Ball(Location at, Material item, String model, float size, double radius) {
        this.world = at.getWorld();
        this.pos = at.toVector();
        this.radius = radius;
        this.display = world.spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(SportModels.item(item, model));
            d.setBillboard(Display.Billboard.CENTER);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(size, size, size), new AxisAngle4f()));
            d.setPersistent(false);
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
        });
    }

    Location location() {
        return pos.toLocation(world);
    }

    void place(Location at) {
        pos = at.toVector();
        vel = new Vector();
        stillTicks = 0;
        display.teleport(at);
    }

    void remove() {
        display.remove();
    }

    private boolean solidAt(BoundingBox box) {
        int x0 = (int) Math.floor(box.getMinX()), x1 = (int) Math.floor(box.getMaxX());
        int y0 = (int) Math.floor(box.getMinY()), y1 = (int) Math.floor(box.getMaxY());
        int z0 = (int) Math.floor(box.getMinZ()), z1 = (int) Math.floor(box.getMaxZ());
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (b.isPassable()) {
                        continue;
                    }
                    BoundingBox local = box.clone().shift(-x, -y, -z);
                    if (b.getCollisionShape().overlaps(local)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private BoundingBox box(Vector p) {
        return new BoundingBox(p.getX() - radius, p.getY() - radius, p.getZ() - radius,
                p.getX() + radius, p.getY() + radius, p.getZ() + radius);
    }

    /** How much a rolling ball keeps of its speed each tick on this ground. */
    static double friction(Material ground) {
        String n = ground.name();
        if (n.contains("SAND") || n.equals("GRAVEL") || n.contains("SNOW")) {
            return 0.72; // bunker
        }
        if (n.contains("ICE")) {
            return 0.995;
        }
        if (n.contains("WOOL") || n.contains("MOSS") || n.contains("CARPET")) {
            return 0.965; // the green
        }
        if (n.contains("GRASS") || n.contains("DIRT") || n.contains("LEAVES")) {
            return 0.93;
        }
        return 0.95;
    }

    /** One tick of movement, in 4 small steps so fast balls don't pass through walls. */
    void tick() {
        Block in = world.getBlockAt(pos.getBlockX(), pos.getBlockY(), pos.getBlockZ());
        inWater = in.isLiquid();
        if (inWater) {
            vel.multiply(0.6);
        }
        onGround = false;
        int steps = 4;
        for (int s = 0; s < steps; s++) {
            vel.setY(vel.getY() - gravity / steps);
            for (int axis = 0; axis < 3; axis++) {
                Vector next = pos.clone();
                double d = (axis == 0 ? vel.getX() : axis == 1 ? vel.getY() : vel.getZ()) / steps;
                if (d == 0) {
                    continue;
                }
                if (axis == 0) {
                    next.setX(next.getX() + d);
                } else if (axis == 1) {
                    next.setY(next.getY() + d);
                } else {
                    next.setZ(next.getZ() + d);
                }
                if (solidAt(box(next))) {
                    if (axis == 1) {
                        if (d < 0) {
                            onGround = true;
                        }
                        vel.setY(Math.abs(vel.getY()) < 0.06 ? 0 : -vel.getY() * bounce);
                    } else if (axis == 0) {
                        vel.setX(-vel.getX() * bounce);
                    } else {
                        vel.setZ(-vel.getZ() * bounce);
                    }
                } else {
                    pos = next;
                }
            }
        }
        if (!onGround && vel.getY() == 0 && solidAt(box(pos.clone().add(new Vector(0, -0.05, 0))))) {
            onGround = true;
        }
        if (onGround) {
            Material ground = world.getBlockAt(pos.getBlockX(), (int) Math.floor(pos.getY() - radius - 0.05), pos.getBlockZ()).getType();
            double f = friction(ground);
            vel.setX(vel.getX() * f);
            vel.setZ(vel.getZ() * f);
        } else {
            vel.multiply(drag);
        }
        double speed = vel.length();
        stillTicks = onGround && speed < 0.012 ? stillTicks + 1 : 0;
        if (stillTicks > 0) {
            vel.zero();
        }
        display.teleport(location());
    }

    boolean stopped() {
        return stillTicks >= 6;
    }
}
