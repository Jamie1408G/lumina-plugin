package nl.jamie1408g.lumina.shop;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;

/**
 * The trading hall: villagers that cost LumiCoins to trade with. Staff look at a villager and use
 * /lumina trader <price> [name]; every trade a player takes from it then costs that many
 * LumiCoins (on top of the villager's own price). The price lives on the villager itself, so it
 * needs no file. Traders can't be hurt, don't despawn and keep their job.
 */
public final class TraderManager implements Listener {

    /** The result slot of a villager's trade screen. */
    private static final int RESULT = 2;

    private final LuminaPlugin plugin;
    private final NamespacedKey priceKey;

    public TraderManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.priceKey = new NamespacedKey(plugin, "trade_price");
    }

    /** LumiCoins (in cents) per trade, or -1 if this isn't a Lumina trader. */
    public long price(Entity entity) {
        if (!(entity instanceof AbstractVillager)) {
            return -1;
        }
        Long p = entity.getPersistentDataContainer().get(priceKey, PersistentDataType.LONG);
        return p == null ? -1 : p;
    }

    /** The villager the player is looking at (up to 6 blocks), or null. */
    public AbstractVillager lookedAt(Player player) {
        RayTraceResult hit = player.getWorld().rayTraceEntities(player.getEyeLocation(),
                player.getEyeLocation().getDirection(), 6, 0.3, e -> e instanceof AbstractVillager);
        return hit != null && hit.getHitEntity() instanceof AbstractVillager v ? v : null;
    }

    public void make(AbstractVillager villager, long price, String name) {
        villager.getPersistentDataContainer().set(priceKey, PersistentDataType.LONG, price);
        villager.setInvulnerable(true);
        villager.setPersistent(true);
        villager.setRemoveWhenFarAway(false);
        if (villager instanceof Villager v && v.getVillagerExperience() == 0) {
            v.setVillagerExperience(1); // a villager that has traded keeps its job
        }
        if (name != null && !name.isBlank()) {
            villager.setCustomName(Msg.color(name));
        }
        villager.setCustomNameVisible(true);
        if (name == null || name.isBlank()) {
            villager.setCustomName(Msg.color(plugin.msg().get("trader.nametag", "price", Money.format(price))));
        }
    }

    public void remove(AbstractVillager villager) {
        villager.getPersistentDataContainer().remove(priceKey);
        villager.setInvulnerable(false);
        villager.setCustomName(null);
        villager.setCustomNameVisible(false);
    }

    private long priceOf(Merchant merchant) {
        return merchant instanceof Entity e ? price(e) : -1;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory() instanceof MerchantInventory mi && event.getPlayer() instanceof Player p) {
            long price = priceOf(mi.getMerchant());
            if (price >= 0) {
                plugin.msg().actionBar(p, "trader.open", "price", Money.format(price),
                        "balance", Money.format(plugin.economy().balance(p.getUniqueId())));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTrade(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory() instanceof MerchantInventory mi)
                || event.getClickedInventory() != mi || event.getSlot() != RESULT
                || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        long price = priceOf(mi.getMerchant());
        ItemStack result = event.getCurrentItem();
        if (price <= 0 || result == null || result.getType().isAir()) {
            return;
        }
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            // shift-click, number keys, dropping: those take several trades or skip the cursor
            event.setCancelled(true);
            plugin.msg().actionBar(player, "trader.one-at-a-time", "price", Money.format(price));
            return;
        }
        ItemStack cursor = event.getCursor();
        boolean takes = cursor == null || cursor.getType().isAir()
                || (cursor.isSimilar(result) && cursor.getAmount() + result.getAmount() <= cursor.getMaxStackSize());
        if (!takes) {
            return; // Minecraft won't make the trade either
        }
        if (!plugin.economy().withdraw(player.getUniqueId(), price, "trade with a villager")) {
            event.setCancelled(true);
            plugin.gates().playDeny(player);
            plugin.msg().actionBar(player, "trader.too-poor", "price", Money.format(price),
                    "balance", Money.format(plugin.economy().balance(player.getUniqueId())));
            return;
        }
        plugin.storage().markDirty();
        plugin.msg().actionBar(player, "trader.paid", "price", Money.format(price),
                "balance", Money.format(plugin.economy().balance(player.getUniqueId())));
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (price(event.getEntity()) >= 0) {
            event.setCancelled(true);
        }
    }

    /** Lightning and zombies don't turn a trader into a witch or a zombie villager. */
    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (price(event.getEntity()) >= 0) {
            event.setCancelled(true);
        }
    }
}
