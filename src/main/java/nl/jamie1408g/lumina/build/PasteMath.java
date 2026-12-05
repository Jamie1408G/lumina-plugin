package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.build.Shapes.Pos;

import java.util.Collection;

/**
 * Where pasted blocks go. Plain Java (no Bukkit), so it can be tested on its own. Copied blocks are
 * stored relative to the first corner that was clicked; pasting turns them clockwise (seen from
 * above), then flips them east-west and/or north-south, then puts them at the paste point.
 */
public final class PasteMath {

    private PasteMath() {
    }

    /** A copied block's place relative to the paste point. */
    public static Pos place(Pos k, int turns, boolean flipX, boolean flipZ) {
        int x = k.x(), z = k.z();
        for (int i = 0; i < ((turns % 4) + 4) % 4; i++) {
            int t = x;
            x = -z;
            z = t;
        }
        return new Pos(flipX ? -x : x, k.y(), flipZ ? -z : z);
    }

    /**
     * The middle of the bottom of the pasted blocks, relative to the paste point. Pasting where you
     * look puts this on the block you look at, so the copy sits there, centred.
     */
    public static Pos bottomCentre(Collection<Pos> keys, int turns, boolean flipX, boolean flipZ) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (Pos k : keys) {
            Pos r = place(k, turns, flipX, flipZ);
            minX = Math.min(minX, r.x());
            maxX = Math.max(maxX, r.x());
            minY = Math.min(minY, r.y());
            minZ = Math.min(minZ, r.z());
            maxZ = Math.max(maxZ, r.z());
        }
        if (minX == Integer.MAX_VALUE) {
            return new Pos(0, 0, 0);
        }
        return new Pos(Math.floorDiv(minX + maxX, 2), minY, Math.floorDiv(minZ + maxZ, 2));
    }

    /** The paste point that puts the copy's bottom centre at {@code target}. */
    public static Pos originFor(Pos target, Collection<Pos> keys, int turns, boolean flipX, boolean flipZ) {
        Pos c = bottomCentre(keys, turns, flipX, flipZ);
        return new Pos(target.x() - c.x(), target.y() - c.y(), target.z() - c.z());
    }

    /**
     * Mirror left / right: the copy, mirrored, right against the side of the copied area. side is
     * 'W', 'E', 'N' or 'S' (the side of the area it goes on). from: the first corner clicked when
     * copying (what the blocks are stored relative to); min / max: the copied area. Paste with no
     * turns, flipped east-west for W and E, north-south for N and S.
     */
    public static Pos mirrorOrigin(char side, Pos from, Pos min, Pos max) {
        return switch (side) {
            case 'W' -> new Pos(2 * min.x() - 1 - from.x(), from.y(), from.z());
            case 'E' -> new Pos(2 * max.x() + 1 - from.x(), from.y(), from.z());
            case 'N' -> new Pos(from.x(), from.y(), 2 * min.z() - 1 - from.z());
            case 'S' -> new Pos(from.x(), from.y(), 2 * max.z() + 1 - from.z());
            default -> throw new IllegalArgumentException("side " + side);
        };
    }

    /** Mirroring onto side W or E flips east-west; N or S flips north-south. */
    public static boolean flipsX(char side) {
        return side == 'W' || side == 'E';
    }

    /**
     * The side to your left or right when you look towards {@code facing} ('N', 'E', 'S' or 'W').
     * Facing north, your left is west.
     */
    public static char side(char facing, boolean left) {
        String order = "NESW"; // clockwise
        int i = order.indexOf(facing);
        return order.charAt(Math.floorMod(i + (left ? -1 : 1), 4));
    }
}
