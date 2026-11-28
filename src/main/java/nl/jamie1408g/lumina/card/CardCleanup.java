package nl.jamie1408g.lumina.card;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.storage.PlayerData;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Clears up what's left of the Lumina Cards and ticket machines, now that fares come straight from
 * LumiCoins:
 *  - old Lumina Card items are taken out of players' inventories when they join, and they're told
 *    how many LumiCoins their card had (moved to their wallet when the server started);
 *  - ticket machines that were placed (machines.yml) disappear: their parts as their chunks load,
 *    their two invisible barrier blocks too. When they're all gone, machines.yml is removed.
 */
public final class CardCleanup implements Listener {

    private static final String MACHINE_TAG = "lumina_machine";

    private final LuminaPlugin plugin;
    private final NamespacedKey cardKey;
    private final File machinesFile;
    /** Barrier blocks of old machines still to clear: "world:x:y:z" of the lower block. */
    private final List<int[]> machineBlocks = new ArrayList<>();
    private final List<String> machineWorlds = new ArrayList<>();

    public CardCleanup(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.cardKey = new NamespacedKey(plugin, "card_id");
        this.machinesFile = new File(plugin.getDataFolder(), "machines.yml");
    }

    public void load() {
        if (!machinesFile.exists()) {
            return;
        }
        ConfigurationSection section = YamlConfiguration.loadConfiguration(machinesFile).getConfigurationSection("machines");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                ConfigurationSection m = section.getConfigurationSection(key);
                if (m != null) {
                    machineWorlds.add(m.getString("world", "world"));
                    machineBlocks.add(new int[] {m.getInt("x"), m.getInt("y"), m.getInt("z")});
                }
            }
        }
        // Whatever is loaded already.
        for (World world : Bukkit.getWorlds()) {
            for (Entity e : world.getEntities()) {
                if (e.getScoreboardTags().contains(MACHINE_TAG)) {
                    e.remove();
                }
            }
        }
        clearLoadedBarriers();
    }

    /** Removes the barrier blocks of old machines in loaded chunks; deletes machines.yml when all are done. */
    private void clearLoadedBarriers() {
        for (int i = machineBlocks.size() - 1; i >= 0; i--) {
            World w = Bukkit.getWorld(machineWorlds.get(i));
            int[] b = machineBlocks.get(i);
            if (w == null || !w.isChunkLoaded(b[0] >> 4, b[2] >> 4)) {
                continue;
            }
            for (int dy = 0; dy <= 1; dy++) {
                Block block = w.getBlockAt(b[0], b[1] + dy, b[2]);
                if (block.getType() == Material.BARRIER) {
                    block.setType(Material.AIR, false);
                }
            }
            machineBlocks.remove(i);
            machineWorlds.remove(i);
        }
        if (machineBlocks.isEmpty() && machinesFile.exists()) {
            File old = new File(plugin.getDataFolder(), "machines-removed.yml");
            if (!machinesFile.renameTo(old)) {
                machinesFile.delete();
            }
            plugin.getLogger().info("Ticket machines removed (fares come straight from LumiCoins now).");
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            if (e.getScoreboardTags().contains(MACHINE_TAG)) {
                e.remove();
            }
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!machineBlocks.isEmpty()) {
            Bukkit.getScheduler().runTask(plugin, this::clearLoadedBarriers);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            int removed = 0;
            ItemStack[] contents = player.getInventory().getContents();
            for (int i = 0; i < contents.length; i++) {
                ItemStack item = contents[i];
                ItemMeta meta = item == null ? null : item.getItemMeta();
                if (meta != null && meta.getPersistentDataContainer().has(cardKey, PersistentDataType.STRING)) {
                    player.getInventory().setItem(i, null);
                    removed++;
                }
            }
            PlayerData data = plugin.data(player);
            if (data.cardRefund() != 0) {
                plugin.msg().send(player, "travel.card-moved", "amount", Money.format(data.cardRefund()),
                        "balance", Money.format(data.balance()));
                data.setCardRefund(0);
                plugin.storage().markDirty();
            } else if (removed > 0) {
                plugin.msg().send(player, "travel.card-removed");
            }
        }, 30L);
    }
}
