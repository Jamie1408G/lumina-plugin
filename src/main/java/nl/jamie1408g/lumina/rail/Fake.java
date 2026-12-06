package nl.jamie1408g.lumina.rail;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import nl.jamie1408g.lumina.rail.core.Quat;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A display (block, item or text) that only exists on the screens of the players who can see it: the
 * server only sends packets, like the MTR mod draws its trains on the client. Nothing is placed in
 * the world, saved with chunks or counted as an entity.
 */
public final class Fake {

    /** Far above the ids the server hands out, so they never clash. */
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1_900_000_000);

    public enum Kind { BLOCK, ITEM, TEXT }

    public final int id = NEXT_ID.getAndIncrement();
    private final UUID uuid = UUID.randomUUID();
    private final Kind kind;
    private final Set<UUID> viewers = new HashSet<>();

    private Vec3 pos = Vec3.ZERO;
    private float yaw;
    private float pitch;
    private Vector3f translation = new Vector3f(0, 0, 0);
    private Vector3f scale = new Vector3f(1, 1, 1);
    private Quaternion4f rotation = new Quaternion4f(0, 0, 0, 1);
    private int teleportTicks = 2;
    private int transformTicks = 0;
    private int brightness = -1;
    private float viewRange = 2.5f;
    /** Culling box (blocks): width around it and height up from it; 0 = the game never culls it. */
    private float cullWidth = 0, cullHeight = 0;
    private byte billboard = 0;
    private Object content; // block state id (Integer), item (ItemStack) or text (Component)
    private int background = 0x40000000;
    private int lineWidth = 200;
    private byte textFlags = 0;
    private byte itemContext = 0; // NONE
    private boolean metaDirty = true;
    /**
     * Whether the place, turn or size (or how long the client takes to get there) changed: only
     * then is the interpolation sent again, which makes the client start a new glide. A change of
     * text or colour alone doesn't interrupt a glide.
     */
    private boolean transformDirty = true;
    private boolean moved;
    private boolean hidden;
    private static final com.github.retrooper.packetevents.protocol.item.ItemStack EMPTY_ITEM =
            com.github.retrooper.packetevents.protocol.item.ItemStack.EMPTY;

    public Fake(Kind kind) {
        this.kind = kind;
    }

    // ------------------------------------------------------------ what it looks like

    public static Fake block(BlockData data) {
        Fake f = new Fake(Kind.BLOCK);
        f.content = SpigotConversionUtil.fromBukkitBlockData(data).getGlobalId();
        return f;
    }

    public static Fake item(ItemStack item, byte context) {
        Fake f = new Fake(Kind.ITEM);
        f.content = SpigotConversionUtil.fromBukkitItemStack(item);
        f.itemContext = context;
        return f;
    }

    /** An empty item display: draws nothing, other displays can ride on it. */
    public static Fake carrier() {
        Fake f = new Fake(Kind.ITEM);
        f.content = EMPTY_ITEM;
        return f;
    }

    /** Shows or hides the model (it stays spawned, so switching is one small packet). */
    public void setVisible(boolean visible) {
        if (hidden == visible) {
            hidden = !visible;
            metaDirty = true;
        }
    }

    public void setItem(ItemStack item) {
        if (kind == Kind.ITEM) {
            content = SpigotConversionUtil.fromBukkitItemStack(item);
            metaDirty = true;
        }
    }

    /** Mounts displays on a carrier for one player (they then move with it). */
    public static void mount(Player player, int vehicle, int[] passengers) {
        send(player, new WrapperPlayServerSetPassengers(vehicle, passengers));
    }

    public static Fake text(Component text) {
        Fake f = new Fake(Kind.TEXT);
        f.content = text;
        return f;
    }

    /** An item for a model: a material with an item model from a resource pack (empty = the plain item). */
    public static ItemStack modelItem(Material material, String model) {
        return modelItem(material, model, -1);
    }

    /** Same, with custom model data (like TrainCarts uses) when it is 0 or more. */
    @SuppressWarnings("deprecation")
    public static ItemStack modelItem(Material material, String model, int customModelData) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        if (model != null && !model.isEmpty()) {
            NamespacedKey key = NamespacedKey.fromString(model);
            if (key != null) {
                meta.setItemModel(key);
            }
        }
        if (customModelData >= 0) {
            meta.setCustomModelData(customModelData);
        }
        item.setItemMeta(meta);
        return item;
    }

    public void setText(Component text) {
        if (kind == Kind.TEXT && !text.equals(content)) {
            content = text;
            metaDirty = true;
        }
    }

    public void setBlock(BlockData data) {
        if (kind == Kind.BLOCK) {
            int id = SpigotConversionUtil.fromBukkitBlockData(data).getGlobalId();
            if (!Integer.valueOf(id).equals(content)) {
                content = id;
                metaDirty = true;
            }
        }
    }

    public void setTextStyle(int background, int lineWidth, boolean shadow, int alignment) {
        // bit 1 shadow, bit 8/16 alignment (0 centre, 8 left, 16 right)
        byte flags = (byte) ((shadow ? 1 : 0) | (alignment == 1 ? 8 : alignment == 2 ? 16 : 0));
        if (background != this.background || lineWidth != this.lineWidth || flags != textFlags) {
            this.background = background;
            this.lineWidth = lineWidth;
            this.textFlags = flags;
            metaDirty = true;
        }
    }

    public void setTransform(Vec3 translation, Vec3 scale) {
        setTransform(translation, 0, 0, 0, scale);
    }

    /**
     * Moves, turns and sizes the model inside the entity: turned by yaw, pitch and roll (degrees,
     * like an entity: yaw clockwise seen from above) around its own origin, then scaled.
     */
    public void setTransform(Vec3 translation, double yaw, double pitch, double roll, Vec3 scale) {
        Vector3f t = new Vector3f((float) translation.x(), (float) translation.y(), (float) translation.z());
        Vector3f s = new Vector3f((float) scale.x(), (float) scale.y(), (float) scale.z());
        Quaternion4f q = quaternion(yaw, pitch, roll);
        if (!t.equals(this.translation) || !s.equals(this.scale) || !same(q, rotation)) {
            this.translation = t;
            this.scale = s;
            this.rotation = q;
            metaDirty = true;
            transformDirty = true;
        }
    }

    /** Sets the model's place, turn and size inside the entity directly (all in the entity's frame). */
    public void setTransform(Vec3 translation, Quat q, Vec3 scale) {
        Vector3f t = new Vector3f((float) translation.x(), (float) translation.y(), (float) translation.z());
        Vector3f s = new Vector3f((float) scale.x(), (float) scale.y(), (float) scale.z());
        Quaternion4f r = new Quaternion4f((float) q.x(), (float) q.y(), (float) q.z(), (float) q.w());
        if (far(t, this.translation, 1e-4) || far(s, this.scale, 1e-5) || !close(r, rotation)) {
            this.translation = t;
            this.scale = s;
            this.rotation = r;
            metaDirty = true;
            transformDirty = true;
        }
    }

    private static boolean far(Vector3f a, Vector3f b, double eps) {
        return Math.abs(a.getX() - b.getX()) > eps || Math.abs(a.getY() - b.getY()) > eps || Math.abs(a.getZ() - b.getZ()) > eps;
    }

    private static boolean close(Quaternion4f a, Quaternion4f b) {
        double d = Math.abs(a.getX() * b.getX() + a.getY() * b.getY() + a.getZ() * b.getZ() + a.getW() * b.getW());
        return d > 1 - 1e-9;
    }

    private static boolean same(Quaternion4f a, Quaternion4f b) {
        return a.getX() == b.getX() && a.getY() == b.getY() && a.getZ() == b.getZ() && a.getW() == b.getW();
    }

    /** Rotation about Y by -yaw, then X by pitch, then Z by roll (the order entities use). */
    static Quaternion4f quaternion(double yaw, double pitch, double roll) {
        if (yaw == 0 && pitch == 0 && roll == 0) {
            return new Quaternion4f(0, 0, 0, 1);
        }
        double hy = Math.toRadians(-yaw) / 2, hx = Math.toRadians(pitch) / 2, hz = Math.toRadians(roll) / 2;
        double sy = Math.sin(hy), cy = Math.cos(hy);
        double sx = Math.sin(hx), cx = Math.cos(hx);
        double sz = Math.sin(hz), cz = Math.cos(hz);
        // qY * qX
        double w1 = cy * cx, x1 = cy * sx, y1 = sy * cx, z1 = -sy * sx;
        // (qY * qX) * qZ
        double w = w1 * cz - z1 * sz;
        double x = x1 * cz + y1 * sz;
        double y = y1 * cz - x1 * sz;
        double z = z1 * cz + w1 * sz;
        return new Quaternion4f((float) x, (float) y, (float) z, (float) w);
    }

    public void setTeleportTicks(int ticks) {
        ticks = Math.max(0, Math.min(59, ticks));
        if (ticks != teleportTicks) {
            teleportTicks = ticks;
            metaDirty = true;
            transformDirty = true;
        }
    }

    public void setTransformTicks(int ticks) {
        if (ticks != transformTicks) {
            transformTicks = ticks;
            metaDirty = true;
            transformDirty = true;
        }
    }

    /** Light level 0-15 to always draw it with, or -1 for the light where it is. */
    public void setBrightness(int level) {
        int packed = level < 0 ? -1 : (level << 4) | (level << 20);
        if (packed != brightness) {
            brightness = packed;
            metaDirty = true;
        }
    }

    /** Draws it with these light levels (0-15) for light from lamps and from the sky. */
    public void setLight(int block, int sky) {
        int packed = (Math.max(0, Math.min(15, block)) << 4) | (Math.max(0, Math.min(15, sky)) << 20);
        if (packed != brightness) {
            brightness = packed;
            metaDirty = true;
        }
    }

    public void setViewRange(float range) {
        viewRange = range;
        metaDirty = true;
    }

    /**
     * The box the game (and mods like Sodium or Entity Culling) checks to decide whether it can be
     * seen: {@code width} around where it is, {@code height} up from there. It must hold everything
     * it draws, or that is skipped when the box is out of sight.
     */
    public void setCulling(double width, double height) {
        float w = (float) width, h = (float) height;
        if (w != cullWidth || h != cullHeight) {
            cullWidth = w;
            cullHeight = h;
            metaDirty = true;
        }
    }

    /** 0 fixed, 1 vertical, 2 horizontal, 3 center (turns to face the player). */
    public void setBillboard(int mode) {
        billboard = (byte) mode;
        metaDirty = true;
    }

    public void moveTo(Vec3 pos, float yaw, float pitch) {
        if (pos.distance(this.pos) > 1e-4 || Math.abs(yaw - this.yaw) > 0.01 || Math.abs(pitch - this.pitch) > 0.01) {
            this.pos = pos;
            this.yaw = yaw;
            this.pitch = pitch;
            moved = true;
        }
    }

    /** Sets where it appears when it is spawned, without sending a move. */
    public void spawnAt(Vec3 pos) {
        this.pos = pos;
    }

    public Vec3 pos() {
        return pos;
    }

    // ------------------------------------------------------------ packets

    private List<EntityData<?>> metadata() {
        return metadata(false);
    }

    /** What changed: without the place and its interpolation when only the look changed. */
    private List<EntityData<?>> changes() {
        List<EntityData<?>> d = metadata(false);
        if (!transformDirty) {
            d.removeIf(e -> e.getIndex() >= 8 && e.getIndex() <= 14);
        }
        return d;
    }

    /**
     * Everything about it. On spawn without interpolation: the client would otherwise glide it from
     * where a new display starts (no turn, size 1, at the middle of what carries it) to its place,
     * so it would fly in from somewhere else when it comes into view.
     */
    private List<EntityData<?>> metadata(boolean spawn) {
        List<EntityData<?>> d = new ArrayList<>();
        d.add(new EntityData<>(8, EntityDataTypes.INT, 0)); // interpolation delay
        d.add(new EntityData<>(9, EntityDataTypes.INT, spawn ? 0 : transformTicks));
        d.add(new EntityData<>(10, EntityDataTypes.INT, spawn ? 0 : teleportTicks));
        d.add(new EntityData<>(11, EntityDataTypes.VECTOR3F, translation));
        d.add(new EntityData<>(12, EntityDataTypes.VECTOR3F, scale));
        d.add(new EntityData<>(13, EntityDataTypes.QUATERNION, rotation));
        d.add(new EntityData<>(14, EntityDataTypes.QUATERNION, new Quaternion4f(0, 0, 0, 1)));
        d.add(new EntityData<>(15, EntityDataTypes.BYTE, billboard));
        d.add(new EntityData<>(16, EntityDataTypes.INT, brightness));
        d.add(new EntityData<>(17, EntityDataTypes.FLOAT, viewRange));
        d.add(new EntityData<>(20, EntityDataTypes.FLOAT, cullWidth));
        d.add(new EntityData<>(21, EntityDataTypes.FLOAT, cullHeight));
        switch (kind) {
            case BLOCK -> d.add(new EntityData<>(23, EntityDataTypes.BLOCK_STATE, hidden ? 0 : (Integer) content));
            case ITEM -> {
                d.add(new EntityData<>(23, EntityDataTypes.ITEMSTACK,
                        hidden ? EMPTY_ITEM : (com.github.retrooper.packetevents.protocol.item.ItemStack) content));
                d.add(new EntityData<>(24, EntityDataTypes.BYTE, itemContext));
            }
            case TEXT -> {
                d.add(new EntityData<>(23, EntityDataTypes.ADV_COMPONENT, hidden ? Component.empty() : (Component) content));
                d.add(new EntityData<>(24, EntityDataTypes.INT, lineWidth));
                d.add(new EntityData<>(25, EntityDataTypes.INT, hidden ? 0 : background));
                d.add(new EntityData<>(26, EntityDataTypes.BYTE, (byte) -1));
                d.add(new EntityData<>(27, EntityDataTypes.BYTE, textFlags));
            }
        }
        return d;
    }

    private EntityType type() {
        return switch (kind) {
            case BLOCK -> EntityTypes.BLOCK_DISPLAY;
            case ITEM -> EntityTypes.ITEM_DISPLAY;
            case TEXT -> EntityTypes.TEXT_DISPLAY;
        };
    }

    private static void send(Player player, PacketWrapper<?> packet) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
    }

    public boolean seenBy(Player player) {
        return viewers.contains(player.getUniqueId());
    }

    public Set<UUID> viewers() {
        return viewers;
    }

    public void show(Player player) {
        if (!viewers.add(player.getUniqueId())) {
            return;
        }
        send(player, new WrapperPlayServerSpawnEntity(id, Optional.of(uuid), type(),
                new Vector3d(pos.x(), pos.y(), pos.z()), pitch, yaw, yaw, 0, Optional.empty()));
        send(player, new WrapperPlayServerEntityMetadata(id, metadata(true)));
    }

    public void hide(Player player) {
        if (viewers.remove(player.getUniqueId())) {
            send(player, new WrapperPlayServerDestroyEntities(id));
        }
    }

    /** Forgets a player without sending anything (they left or changed world). */
    public void forget(UUID player) {
        viewers.remove(player);
    }

    /** Sends what changed since last time to everyone who sees it. */
    public void flush(Iterable<? extends Player> online) {
        if (!metaDirty && !moved) {
            return;
        }
        WrapperPlayServerEntityMetadata meta = metaDirty ? new WrapperPlayServerEntityMetadata(id, changes()) : null;
        WrapperPlayServerEntityTeleport tp = moved
                ? new WrapperPlayServerEntityTeleport(id, new Vector3d(pos.x(), pos.y(), pos.z()), yaw, pitch, false) : null;
        for (Player p : online) {
            if (!viewers.contains(p.getUniqueId())) {
                continue;
            }
            if (meta != null) {
                send(p, meta);
            }
            if (tp != null) {
                send(p, tp);
            }
        }
        metaDirty = false;
        transformDirty = false;
        moved = false;
    }

    /** Removes it from every screen. */
    public void destroy(Iterable<? extends Player> online) {
        for (Player p : online) {
            if (viewers.contains(p.getUniqueId())) {
                send(p, new WrapperPlayServerDestroyEntities(id));
            }
        }
        viewers.clear();
    }
}
