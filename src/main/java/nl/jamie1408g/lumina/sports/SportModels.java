package nl.jamie1408g.lumina.sports;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The 3D sports gear from the Lumissentials pack (namespace lumina_sports): balls, pins, clubs,
 * bats, rackets, gloves, the punching bag, the tennis bot's head and the golf flag. Without the
 * pack the items still work, they just look like their vanilla item.
 */
final class SportModels {

    static final String NS = "lumina_sports";

    private SportModels() {
    }

    static NamespacedKey key(String model) {
        return new NamespacedKey(NS, model);
    }

    /** Puts the model on an item (keeps everything else). */
    static ItemStack apply(ItemStack it, String model) {
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setItemModel(key(model));
            it.setItemMeta(meta);
        }
        return it;
    }

    static ItemStack item(Material fallback, String model) {
        return apply(new ItemStack(fallback), model);
    }

    /** The model for the item you get for a sport. */
    static String gear(Venue.Type t) {
        return switch (t) {
            case BOWLING -> "bowling_ball";
            case GOLF -> "golf_club";
            case BASEBALL -> "bat";
            case TENNIS -> "racket";
            case BOXING -> "boxing_glove";
            case POOL -> "pool_cue";
            case BEERPONG -> "pong_ball";
        };
    }

    /**
     * A model standing on the spot: the model's bottom (at model y {@code bottom}, in model units
     * 0..16 where 8 is the middle) sits on the entity's location, scaled by {@code scale}.
     */
    static ItemDisplay stand(Location at, Material fallback, String model, float scale, float bottom) {
        return at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(item(fallback, model));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setTransformation(upright(scale, bottom, new AxisAngle4f()));
            d.setTeleportDuration(1);
            d.setInterpolationDuration(4);
            d.setPersistent(false);
        });
    }

    /** Transformation that keeps the model's bottom point on the entity while tilting by {@code tilt}. */
    static Transformation upright(float scale, float bottom, AxisAngle4f tilt) {
        float lift = (8 - bottom) / 16f * scale;
        Vector3f t = new Vector3f(0, lift, 0).rotate(new Quaternionf(tilt));
        return new Transformation(t, tilt, new Vector3f(scale, scale, scale), new AxisAngle4f());
    }

    static void bright(Display d) {
        d.setBrightness(new Display.Brightness(15, 15));
    }
}
