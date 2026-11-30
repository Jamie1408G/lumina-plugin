package nl.jamie1408g.lumina.build;

import org.bukkit.Axis;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;

import java.util.List;

/** Which way blocks face: when placed (like the game does), and when mirrored or turned by a build. */
final class BlockTurn {

    private BlockTurn() {
    }

    private static final List<BlockFace> SIXTEEN = List.of(BlockFace.NORTH, BlockFace.NORTH_NORTH_EAST, BlockFace.NORTH_EAST,
            BlockFace.EAST_NORTH_EAST, BlockFace.EAST, BlockFace.EAST_SOUTH_EAST, BlockFace.SOUTH_EAST,
            BlockFace.SOUTH_SOUTH_EAST, BlockFace.SOUTH, BlockFace.SOUTH_SOUTH_WEST, BlockFace.SOUTH_WEST,
            BlockFace.WEST_SOUTH_WEST, BlockFace.WEST, BlockFace.WEST_NORTH_WEST, BlockFace.NORTH_WEST,
            BlockFace.NORTH_NORTH_WEST);

    /** Blocks that are more than one block (doors, beds, tall flowers) can't be built in shapes. */
    static boolean single(BlockData data) {
        if (data instanceof Bed || data instanceof Door) {
            return false;
        }
        return !(data instanceof Bisected) || data instanceof Stairs || data instanceof TrapDoor;
    }

    static BlockFace horizontal(float yaw) {
        float y = ((yaw % 360) + 360) % 360;
        if (y >= 315 || y < 45) {
            return BlockFace.SOUTH;
        } else if (y < 135) {
            return BlockFace.WEST;
        } else if (y < 225) {
            return BlockFace.NORTH;
        }
        return BlockFace.EAST;
    }

    /** The block as it would be placed by this player, clicking on side {@code clicked}. */
    static BlockData placed(BlockData base, Player player, BlockFace clicked) {
        BlockData d = base.clone();
        BlockFace facing = horizontal(player.getLocation().getYaw());
        float pitch = player.getLocation().getPitch();
        if (d instanceof Waterlogged w) {
            w.setWaterlogged(false);
        }
        if (d instanceof Stairs s) {
            s.setFacing(facing);
            s.setHalf(clicked == BlockFace.DOWN ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
        } else if (d instanceof TrapDoor t) {
            t.setFacing(facing.getOppositeFace());
            t.setHalf(clicked == BlockFace.DOWN ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
        } else if (d instanceof Directional dir) {
            BlockFace want = pitch > 60 ? BlockFace.UP : pitch < -60 ? BlockFace.DOWN : facing.getOppositeFace();
            if (dir.getFaces().contains(clicked) && clicked != BlockFace.UP && clicked != BlockFace.DOWN
                    && !dir.getFaces().contains(BlockFace.UP)) {
                want = clicked; // ladders and other things on walls
            }
            if (!dir.getFaces().contains(want)) {
                want = facing.getOppositeFace();
            }
            if (dir.getFaces().contains(want)) {
                dir.setFacing(want);
            }
        }
        if (d instanceof Slab slab && slab.getType() != Slab.Type.DOUBLE) {
            slab.setType(clicked == BlockFace.DOWN ? Slab.Type.TOP : Slab.Type.BOTTOM);
        }
        if (d instanceof Orientable o) {
            Axis axis = clicked == BlockFace.UP || clicked == BlockFace.DOWN ? Axis.Y
                    : clicked == BlockFace.EAST || clicked == BlockFace.WEST ? Axis.X : Axis.Z;
            if (o.getAxes().contains(axis)) {
                o.setAxis(axis);
            }
        }
        if (d instanceof Rotatable r) {
            // facing the player: looking south (yaw 0) gives a sign that faces north
            int i = Math.round((((player.getLocation().getYaw() % 360) + 360) % 360) / 22.5f) % 16;
            r.setRotation(SIXTEEN.get(i));
        }
        return d;
    }

    /** Mirrored (in x, y and/or z) and then turned clockwise {@code turns} quarter turns. */
    static BlockData transform(BlockData data, boolean mx, boolean my, boolean mz, int turns) {
        if (!mx && !my && !mz && turns % 4 == 0) {
            return data;
        }
        BlockData d = data.clone();
        if (d instanceof Directional dir) {
            BlockFace f = face(dir.getFacing(), mx, my, mz, turns);
            if (dir.getFaces().contains(f)) {
                dir.setFacing(f);
            }
        }
        if (d instanceof Rotatable r) {
            int i = SIXTEEN.indexOf(r.getRotation());
            if (i >= 0) {
                if (mx) {
                    i = (16 - i) % 16;
                }
                if (mz) {
                    i = (24 - i) % 16;
                }
                i = (i + 4 * turns) % 16;
                r.setRotation(SIXTEEN.get(i));
            }
        }
        if (d instanceof org.bukkit.block.data.MultipleFacing mf) {
            java.util.Set<BlockFace> had = new java.util.HashSet<>(mf.getFaces());
            for (BlockFace f : mf.getAllowedFaces()) {
                mf.setFace(f, false);
            }
            for (BlockFace f : had) {
                BlockFace t = face(f, mx, my, mz, turns);
                if (mf.getAllowedFaces().contains(t)) {
                    mf.setFace(t, true);
                }
            }
        }
        if (d instanceof org.bukkit.block.data.type.Wall wall) {
            java.util.Map<BlockFace, org.bukkit.block.data.type.Wall.Height> had = new java.util.HashMap<>();
            for (BlockFace f : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                had.put(f, wall.getHeight(f));
            }
            for (java.util.Map.Entry<BlockFace, org.bukkit.block.data.type.Wall.Height> e : had.entrySet()) {
                wall.setHeight(face(e.getKey(), mx, my, mz, turns), e.getValue());
            }
        }
        if (d instanceof Orientable o && turns % 2 == 1 && o.getAxis() != Axis.Y) {
            Axis a = o.getAxis() == Axis.X ? Axis.Z : Axis.X;
            if (o.getAxes().contains(a)) {
                o.setAxis(a);
            }
        }
        if (d instanceof Stairs s && (mx ^ mz)) {
            s.setShape(switch (s.getShape()) {
                case INNER_LEFT -> Stairs.Shape.INNER_RIGHT;
                case INNER_RIGHT -> Stairs.Shape.INNER_LEFT;
                case OUTER_LEFT -> Stairs.Shape.OUTER_RIGHT;
                case OUTER_RIGHT -> Stairs.Shape.OUTER_LEFT;
                default -> s.getShape();
            });
        }
        if (my) {
            if (d instanceof Bisected b && single(d)) {
                b.setHalf(b.getHalf() == Bisected.Half.TOP ? Bisected.Half.BOTTOM : Bisected.Half.TOP);
            }
            if (d instanceof Slab slab && slab.getType() != Slab.Type.DOUBLE) {
                slab.setType(slab.getType() == Slab.Type.TOP ? Slab.Type.BOTTOM : Slab.Type.TOP);
            }
        }
        return d;
    }

    /** A side, mirrored and then turned clockwise. */
    static BlockFace face(BlockFace f, boolean mx, boolean my, boolean mz, int turns) {
        if (mx && (f == BlockFace.EAST || f == BlockFace.WEST)) {
            f = f.getOppositeFace();
        }
        if (mz && (f == BlockFace.NORTH || f == BlockFace.SOUTH)) {
            f = f.getOppositeFace();
        }
        if (my && (f == BlockFace.UP || f == BlockFace.DOWN)) {
            f = f.getOppositeFace();
        }
        for (int i = 0; i < ((turns % 4) + 4) % 4; i++) {
            f = switch (f) {
                case NORTH -> BlockFace.EAST;
                case EAST -> BlockFace.SOUTH;
                case SOUTH -> BlockFace.WEST;
                case WEST -> BlockFace.NORTH;
                default -> f;
            };
        }
        return f;
    }
}
