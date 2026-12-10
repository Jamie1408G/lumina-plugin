package nl.jamie1408g.lumina.shop;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.property.Property;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.UUID;

/**
 * Player shops: anyone can sell things for LumiCoins from their own chest (or barrel). Put a sign
 * on the chest (or on top of it):
 * <pre>
 * [Sell]
 * 16          (how many per purchase)
 * 5           (price in LumiCoins)
 * </pre>
 * The shop sells whatever item is first in the chest. Buyers right-click the sign: the items go
 * into their inventory and the LumiCoins straight to the owner (also when offline). The owner
 * right-clicks to see the stock. Only the owner and staff can break the sign or the chest. Inside a
 * property only its owner (and trusted players) can open a shop there.
 */
public final class PlayerShops implements Listener {

    private final LuminaPlugin plugin;
    private final NamespacedKey ownerKey, amountKey, priceKey;

    public PlayerShops(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.ownerKey = new NamespacedKey(plugin, "shop_owner");
        this.amountKey = new NamespacedKey(plugin, "shop_amount");
        this.priceKey = new NamespacedKey(plugin, "shop_price");
    }

    private static boolean isSellLine(String line) {
        return Msg.strip(line).trim().equalsIgnoreCase("[sell]");
    }

    /** The chest behind a wall sign, or under a standing sign. */
    private static Container containerFor(Block sign) {
        Block behind = sign.getBlockData() instanceof WallSign ws ? sign.getRelative(ws.getFacing().getOppositeFace())
                : sign.getRelative(BlockFace.DOWN);
        return behind.getState() instanceof Container c && !(c instanceof org.bukkit.block.ShulkerBox) ? c : null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        if (!isSellLine(event.getLine(0))) {
            return;
        }
        Player p = event.getPlayer();
        Block b = event.getBlock();
        Container chest = containerFor(b);
        if (chest == null) {
            event.setCancelled(true);
            plugin.msg().send(p, "pshop.no-chest");
            return;
        }
        Property prop = plugin.properties().at(chest.getLocation());
        if (prop != null && !prop.isMember(p.getUniqueId()) && !p.hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().send(p, "pshop.not-your-property", "id", prop.id());
            return;
        }
        int amount;
        try {
            amount = Integer.parseInt(Msg.strip(event.getLine(1)).trim());
        } catch (NumberFormatException e) {
            amount = -1;
        }
        long price = Money.parse(Msg.strip(event.getLine(2)).trim());
        if (amount < 1 || amount > 64 * 27 || price < 0) {
            event.setCancelled(true);
            plugin.msg().send(p, "pshop.usage");
            return;
        }
        final int amountFinal = amount;
        event.setLine(0, Msg.color("&2&l[Sell]"));
        event.setLine(1, Msg.color("&0" + amount + "x"));
        event.setLine(2, Msg.color("&0" + Money.format(price)));
        event.setLine(3, Msg.color("&8" + p.getName()));
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (b.getState() instanceof Sign sign) {
                PersistentDataContainer pdc = sign.getPersistentDataContainer();
                pdc.set(ownerKey, PersistentDataType.STRING, p.getUniqueId().toString());
                pdc.set(amountKey, PersistentDataType.INTEGER, amountFinal);
                pdc.set(priceKey, PersistentDataType.LONG, price);
                sign.setWaxed(true); // nobody edits it by accident
                sign.update(true, false);
            }
        });
        plugin.msg().send(p, "pshop.created", "amount", amount, "price", Money.format(price));
    }

    private static ItemStack goods(Inventory inv) {
        for (ItemStack it : inv.getContents()) {
            if (it != null && !it.getType().isAir()) {
                return it;
            }
        }
        return null;
    }

    private static int count(Inventory inv, ItemStack like) {
        int n = 0;
        for (ItemStack it : inv.getContents()) {
            if (it != null && it.isSimilar(like)) {
                n += it.getAmount();
            }
        }
        return n;
    }

    private static boolean fits(Player p, ItemStack like, int amount) {
        int room = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it == null || it.getType().isAir()) {
                room += like.getMaxStackSize();
            } else if (it.isSimilar(like)) {
                room += like.getMaxStackSize() - it.getAmount();
            }
        }
        return room >= amount;
    }

    private static String label(ItemStack it) {
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return it.getItemMeta().getDisplayName();
        }
        return ShopManager.pretty(it.getType().name());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block b = event.getClickedBlock();
        if (b == null || !Tag.ALL_SIGNS.isTagged(b.getType())) {
            return;
        }
        BlockState state = b.getState();
        if (!(state instanceof Sign sign) || !isSellLine(sign.getSide(Side.FRONT).getLine(0))) {
            return;
        }
        PersistentDataContainer pdc = sign.getPersistentDataContainer();
        String ownerId = pdc.get(ownerKey, PersistentDataType.STRING);
        if (ownerId == null) {
            return;
        }
        event.setCancelled(true);
        Player p = event.getPlayer();
        UUID owner = UUID.fromString(ownerId);
        int amount = pdc.getOrDefault(amountKey, PersistentDataType.INTEGER, 1);
        long price = pdc.getOrDefault(priceKey, PersistentDataType.LONG, 0L);
        Container chest = containerFor(b);
        if (chest == null) {
            plugin.msg().send(p, "pshop.broken");
            return;
        }
        Inventory inv = chest.getInventory();
        ItemStack like = goods(inv);
        if (p.getUniqueId().equals(owner)) {
            plugin.msg().send(p, "pshop.stock", "item", like == null ? "-" : label(like),
                    "stock", like == null ? 0 : count(inv, like), "amount", amount, "price", Money.format(price));
            return;
        }
        OfflinePlayer op = Bukkit.getOfflinePlayer(owner);
        String ownerName = op.getName() == null ? "?" : op.getName();
        if (like == null || count(inv, like) < amount) {
            plugin.msg().send(p, "pshop.sold-out", "owner", ownerName);
            plugin.gates().playDeny(p);
            return;
        }
        if (!fits(p, like, amount)) {
            plugin.msg().send(p, "shop.inventory-full");
            plugin.gates().playDeny(p);
            return;
        }
        if (price > 0 && !plugin.economy().transfer(p.getUniqueId(), owner, price)) {
            plugin.msg().send(p, "general.not-enough-money", "amount", Money.format(price),
                    "balance", Money.format(plugin.economy().balance(p.getUniqueId())));
            plugin.gates().playDeny(p);
            return;
        }
        ItemStack take = like.clone();
        take.setAmount(amount);
        inv.removeItem(take.clone());
        int left = amount;
        while (left > 0) {
            ItemStack part = like.clone();
            part.setAmount(Math.min(left, like.getMaxStackSize()));
            p.getInventory().addItem(part);
            left -= part.getAmount();
        }
        plugin.storage().markDirty();
        plugin.gates().playSuccess(p);
        plugin.msg().send(p, "pshop.bought", "amount", amount, "item", label(like), "price", Money.format(price), "owner", ownerName);
        Player o = op.getPlayer();
        if (o != null) {
            plugin.msg().actionBar(o, "pshop.sold", "player", p.getName(), "amount", amount, "item", label(like),
                    "price", Money.format(price));
        }
    }

    private UUID ownerOf(Block b) {
        if (b.getState() instanceof Sign sign) {
            String id = sign.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
            return id == null ? null : UUID.fromString(id);
        }
        return null;
    }

    /** The shop sign on this chest (or on the other half of a double chest), if any. */
    private UUID shopOwnerOfChest(Block chest) {
        UUID own = signOwnerOn(chest);
        if (own == null && chest.getState() instanceof org.bukkit.block.Chest c
                && c.getInventory().getHolder() instanceof org.bukkit.block.DoubleChest dc) {
            for (Object half : new Object[] {dc.getLeftSide(), dc.getRightSide()}) {
                if (half instanceof org.bukkit.block.Chest h && !h.getBlock().equals(chest)) {
                    own = signOwnerOn(h.getBlock());
                }
            }
        }
        return own;
    }

    private UUID signOwnerOn(Block chest) {
        for (BlockFace f : new BlockFace[] {BlockFace.UP, BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST}) {
            Block s = chest.getRelative(f);
            if (!Tag.ALL_SIGNS.isTagged(s.getType())) {
                continue;
            }
            UUID owner = ownerOf(s);
            Container c = owner == null ? null : containerFor(s);
            if (c != null && c.getBlock().equals(chest)) {
                return owner;
            }
        }
        return null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block b = event.getBlock();
        UUID owner = Tag.ALL_SIGNS.isTagged(b.getType()) ? ownerOf(b)
                : b.getState() instanceof Container ? shopOwnerOfChest(b) : null;
        if (owner != null && !owner.equals(event.getPlayer().getUniqueId()) && !event.getPlayer().hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().send(event.getPlayer(), "pshop.not-yours");
        }
    }

    /** Somebody else's shop chest can't be opened (only bought from through the sign). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpenChest(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null
                || !(event.getClickedBlock().getState() instanceof Container)) {
            return;
        }
        UUID owner = shopOwnerOfChest(event.getClickedBlock());
        if (owner != null && !owner.equals(event.getPlayer().getUniqueId()) && !event.getPlayer().hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().actionBar(event.getPlayer(), "pshop.locked");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(b -> (Tag.ALL_SIGNS.isTagged(b.getType()) && ownerOf(b) != null)
                || (b.getState() instanceof Container && shopOwnerOfChest(b) != null));
    }
}
