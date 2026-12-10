package nl.jamie1408g.lumina.sports;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * A place to play one sport: a bowling lane, a golf course, a baseball field, a tennis court or a
 * boxing ring. The origin is where the staff member stood when making it (foul line, home plate,
 * centre of the net, centre of the ring; for golf just the clubhouse), and yaw the way they faced
 * (down the lane, towards the pitcher, towards the far side of the court).
 */
public final class Venue {

    public enum Type { BOWLING, GOLF, BASEBALL, TENNIS, BOXING, POOL, BEERPONG }

    /** A golf hole: where you tee off and where the cup is. */
    public static final class Hole {
        public String tee;
        public String cup;
        public int par = 3;
    }

    final String id;
    String name;
    final Type type;
    String world;
    double x, y, z;
    float yaw;
    final List<Hole> holes = new ArrayList<>();

    Venue(String id, String name, Type type) {
        this.id = id;
        this.name = name;
        this.type = type;
    }

    public String name() {
        return name;
    }

    public Type type() {
        return type;
    }

    public World world() {
        return Bukkit.getWorld(world);
    }

    public Location origin() {
        World w = world();
        return w == null ? null : new Location(w, x, y, z, yaw, 0);
    }

    /** Unit vector the venue faces (down the lane, towards the pitcher...). */
    public Vector forward() {
        double r = Math.toRadians(yaw);
        return new Vector(-Math.sin(r), 0, Math.cos(r));
    }

    /** Unit vector to the right when facing forward. */
    public Vector right() {
        double r = Math.toRadians(yaw);
        return new Vector(-Math.cos(r), 0, -Math.sin(r));
    }

    /** World point at so far forward, so far right and so high above the origin. */
    public Location at(double fwd, double rightOf, double up) {
        Location o = origin();
        return o == null ? null : o.clone().add(forward().multiply(fwd)).add(right().multiply(rightOf)).add(0, up, 0);
    }

    /** How far forward a point is from the origin. */
    public double along(Location l) {
        return l.toVector().subtract(new Vector(x, y, z)).dot(forward());
    }

    /** How far right of the centre line a point is. */
    public double across(Location l) {
        return l.toVector().subtract(new Vector(x, y, z)).dot(right());
    }

    static String key(Location l) {
        return l.getWorld().getName() + ";" + l.getX() + ";" + l.getY() + ";" + l.getZ() + ";" + l.getYaw();
    }

    static Location loc(String key) {
        if (key == null) {
            return null;
        }
        String[] p = key.split(";");
        World w = Bukkit.getWorld(p[0]);
        return w == null ? null : new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]),
                p.length > 4 ? Float.parseFloat(p[4]) : 0f, 0f);
    }
}
