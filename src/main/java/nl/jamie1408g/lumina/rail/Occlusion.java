package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.Sight;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.World;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Whether something can be seen from a player's eyes, or whether solid blocks are in the way of
 * every line to it. The MTR mod does this for its trains (a ray from the camera to each car, against
 * the world's blocks): cars behind walls, in tunnels or under the ground aren't drawn at all. The
 * game itself only leaves out what is outside the screen, not what is behind blocks.
 *
 * Only full, solid blocks block the view (stone, concrete, dirt...): glass, leaves, slabs, fences
 * and the like don't. Chunks that aren't loaded don't either.
 */
final class Occlusion implements Sight.Blocks {

    private final World world;
    /** Whether a block blocks the view, looked up once per check (lines from one eye share blocks). */
    private final Map<Long, Boolean> solid = new HashMap<>();

    Occlusion(World world) {
        this.world = world;
    }

    /** Whether at least one of the points can be seen from the eye. */
    boolean anyVisible(Vec3 eye, List<Vec3> points) {
        for (Vec3 p : points) {
            if (Sight.clear(eye, p, this)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean solid(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight()) {
            return false;
        }
        long key = ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
        Boolean known = solid.get(key);
        if (known != null) {
            return known;
        }
        boolean s = world.isChunkLoaded(x >> 4, z >> 4) && world.getType(x, y, z).isOccluding();
        solid.put(key, s);
        return s;
    }
}
