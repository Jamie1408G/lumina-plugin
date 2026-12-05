package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.RailNetwork;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Node;
import nl.jamie1408g.lumina.rail.core.RailNetwork.RailType;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns track that is already built with vanilla rails (the TrainCarts lines) into railway nodes:
 * it follows the rails from the one you click, straightens the zig-zag of diagonals, and puts smooth
 * curves where the track bends, so trains glide over the old track.
 */
public final class RailTracer {

    /** What a trace made. */
    public record Result(int nodes, int rails, double length, String problem) {
    }

    private static final int MAX_BLOCKS = 20000;

    private RailTracer() {
    }

    static boolean isRail(Block b) {
        return b.getBlockData() instanceof Rail;
    }

    /** The two directions (dx, dy, dz) a rail block connects to. */
    private static int[][] ends(Rail.Shape shape) {
        return switch (shape) {
            case NORTH_SOUTH -> new int[][]{{0, 0, -1}, {0, 0, 1}};
            case EAST_WEST -> new int[][]{{1, 0, 0}, {-1, 0, 0}};
            case ASCENDING_EAST -> new int[][]{{1, 1, 0}, {-1, 0, 0}};
            case ASCENDING_WEST -> new int[][]{{-1, 1, 0}, {1, 0, 0}};
            case ASCENDING_NORTH -> new int[][]{{0, 1, -1}, {0, 0, 1}};
            case ASCENDING_SOUTH -> new int[][]{{0, 1, 1}, {0, 0, -1}};
            case SOUTH_EAST -> new int[][]{{0, 0, 1}, {1, 0, 0}};
            case SOUTH_WEST -> new int[][]{{0, 0, 1}, {-1, 0, 0}};
            case NORTH_WEST -> new int[][]{{0, 0, -1}, {-1, 0, 0}};
            case NORTH_EAST -> new int[][]{{0, 0, -1}, {1, 0, 0}};
        };
    }

    private static boolean ascending(Rail.Shape s) {
        return s.name().startsWith("ASCENDING");
    }

    /** The rail block joined to this one in a direction (same level, one up, or one down), or null. */
    private static Block next(Block from, int[] d) {
        Block same = from.getRelative(d[0], d[1], d[2]);
        if (isRail(same) && connects(same, from)) {
            return same;
        }
        Block down = from.getRelative(d[0], d[1] - 1, d[2]);
        if (isRail(down) && connects(down, from)) {
            return down;
        }
        if (d[1] == 0) {
            Block up = from.getRelative(d[0], 1, d[2]);
            if (isRail(up) && connects(up, from)) {
                return up;
            }
        }
        return null;
    }

    private static boolean connects(Block b, Block to) {
        for (int[] e : ends(((Rail) b.getBlockData()).getShape())) {
            int dx = to.getX() - b.getX(), dz = to.getZ() - b.getZ();
            if (e[0] == dx && e[2] == dz) {
                return true;
            }
        }
        return false;
    }

    /** Centre of the top of a rail block, where wheels run (halfway up for slopes). */
    private static Vec3 point(Block b) {
        BlockData data = b.getBlockData();
        double y = b.getY() + (data instanceof Rail r && ascending(r.getShape()) ? 0.5 : 0);
        return new Vec3(b.getX() + 0.5, y, b.getZ() + 0.5);
    }

    /** Follows the rails both ways from a block. Returns the blocks in order, and whether it is a loop. */
    static List<Block> follow(Block start, boolean[] loop) {
        List<Block> forward = new ArrayList<>();
        List<Block> backward = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        seen.add(key(start));
        int[][] ends = ends(((Rail) start.getBlockData()).getShape());
        for (int side = 0; side < 2; side++) {
            List<Block> out = side == 0 ? forward : backward;
            Block prev = start;
            Block cur = next(start, ends[side]);
            while (cur != null && out.size() < MAX_BLOCKS) {
                if (!seen.add(key(cur))) {
                    if (cur.equals(start)) {
                        loop[0] = true;
                    }
                    break;
                }
                out.add(cur);
                Block nxt = null;
                for (int[] e : ends(((Rail) cur.getBlockData()).getShape())) {
                    Block cand = next(cur, e);
                    if (cand != null && !cand.equals(prev)) {
                        nxt = cand;
                        break;
                    }
                }
                prev = cur;
                cur = nxt;
            }
            if (loop[0]) {
                break;
            }
        }
        Collections.reverse(backward);
        List<Block> all = new ArrayList<>(backward);
        all.add(start);
        all.addAll(forward);
        return all;
    }

    private static String key(Block b) {
        return b.getX() + "," + b.getY() + "," + b.getZ();
    }

    /** Ramer-Douglas-Peucker: keeps the corners of a line, drops points closer than tol to it. */
    static List<Vec3> simplify(List<Vec3> pts, double tol) {
        if (pts.size() < 3) {
            return new ArrayList<>(pts);
        }
        boolean[] keep = new boolean[pts.size()];
        keep[0] = keep[pts.size() - 1] = true;
        ArrayDeque<int[]> stack = new ArrayDeque<>();
        stack.push(new int[]{0, pts.size() - 1});
        while (!stack.isEmpty()) {
            int[] seg = stack.pop();
            Vec3 a = pts.get(seg[0]), b = pts.get(seg[1]);
            double worst = -1;
            int idx = -1;
            for (int i = seg[0] + 1; i < seg[1]; i++) {
                double d = distanceToSegment(pts.get(i), a, b);
                if (d > worst) {
                    worst = d;
                    idx = i;
                }
            }
            if (worst > tol && idx > 0) {
                keep[idx] = true;
                stack.push(new int[]{seg[0], idx});
                stack.push(new int[]{idx, seg[1]});
            }
        }
        List<Vec3> out = new ArrayList<>();
        for (int i = 0; i < pts.size(); i++) {
            if (keep[i]) {
                out.add(pts.get(i));
            }
        }
        return out;
    }

    static double distanceToSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.sub(a);
        double len2 = ab.dot(ab);
        double t = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, p.sub(a).dot(ab) / len2));
        return p.distance(a.add(ab.mul(t)));
    }

    /** A node to make: where, and the direction of the track there. */
    record Spot(Vec3 pos, double yaw) {
    }

    /**
     * Where the nodes go along a simplified line: one at each end, and at every bend two nodes (one
     * on each side of the corner) so the rail between them can be a smooth curve.
     */
    static List<Spot> spots(List<Vec3> line, double maxCut, boolean loop) {
        List<Spot> out = new ArrayList<>();
        int n = line.size();
        for (int i = 0; i < n; i++) {
            Vec3 p = line.get(i);
            boolean end = !loop && (i == 0 || i == n - 1);
            Vec3 prev = line.get((i - 1 + n) % n), next = line.get((i + 1) % n);
            if (end) {
                Vec3 dir = i == 0 ? next.sub(p) : p.sub(prev);
                out.add(new Spot(p, new Vec3(dir.x(), 0, dir.z()).yaw()));
                continue;
            }
            Vec3 in = p.sub(prev), outDir = next.sub(p);
            Vec3 inH = new Vec3(in.x(), 0, in.z()).normalize(), outH = new Vec3(outDir.x(), 0, outDir.z()).normalize();
            double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, in.normalize().dot(outDir.normalize())))));
            if (turn < 2) {
                out.add(new Spot(p, inH.add(outH).yaw()));
                continue;
            }
            double cut = Math.min(maxCut, Math.min(in.length(), outDir.length()) * 0.45);
            out.add(new Spot(p.sub(in.normalize().mul(cut)), inH.yaw()));
            out.add(new Spot(p.add(outDir.normalize().mul(cut)), outH.yaw()));
        }
        return out;
    }

    /** Traces the track from a rail block into the network. */
    public static Result trace(RailNetwork net, Block start, int speed, double maxCut) {
        if (!isRail(start)) {
            return new Result(0, 0, 0, "not-a-rail");
        }
        boolean[] loop = {false};
        List<Block> blocks = follow(start, loop);
        if (blocks.size() < 3) {
            return new Result(0, 0, 0, "too-short");
        }
        List<Vec3> pts = new ArrayList<>(blocks.size());
        for (Block b : blocks) {
            pts.add(point(b));
        }
        List<Vec3> line = simplify(pts, 0.75);
        if (loop[0] && line.size() > 2 && line.get(0).distance(line.get(line.size() - 1)) < 0.01) {
            line.remove(line.size() - 1);
        }
        List<Spot> spots = spots(line, maxCut, loop[0]);
        String world = start.getWorld().getName();
        List<Node> nodes = new ArrayList<>();
        int made = 0;
        for (Spot s : spots) {
            Node existing = net.nodeNear(world, s.pos(), 0.9);
            if (existing != null) {
                nodes.add(existing);
            } else {
                nodes.add(net.addNode(world, s.pos(), s.yaw()));
                made++;
            }
        }
        int rails = 0;
        double length = 0;
        int count = loop[0] ? nodes.size() : nodes.size() - 1;
        for (int i = 0; i < count; i++) {
            Node a = nodes.get(i), b = nodes.get((i + 1) % nodes.size());
            var r = net.connect(a, b, RailType.NORMAL, speed);
            if (r != null) {
                rails++;
                length += r.length();
            }
        }
        return new Result(made, rails, length, null);
    }
}
