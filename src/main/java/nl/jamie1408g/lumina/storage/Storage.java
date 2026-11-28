package nl.jamie1408g.lumina.storage;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Player data, saved as YAML in the plugin folder. (Lumina Cards are gone: fares come straight from
 * LumiCoins. An old cards.yml is moved onto the owners' wallets once, see migrateCards.)
 * Snapshots are taken on the main thread and written by one background thread.
 */
public final class Storage {

    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JavaPlugin plugin;
    private final File playersFile;
    private final File cardsFile;
    private final File logFile;
    private final Map<UUID, PlayerData> players = new HashMap<>();
    private final Map<String, UUID> nameIndex = new HashMap<>();
    private final List<String> logBuffer = new ArrayList<>();
    private ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r, "Lumina-IO"));
    private boolean dirty;

    public Storage(JavaPlugin plugin) {
        this.plugin = plugin;
        this.playersFile = new File(plugin.getDataFolder(), "players.yml");
        this.cardsFile = new File(plugin.getDataFolder(), "cards.yml");
        this.logFile = new File(plugin.getDataFolder(), "transactions.log");
    }

    // ------------------------------------------------------------ players

    public PlayerData get(UUID uuid) {
        return players.get(uuid);
    }

    /** Returns the player's data, creating it with the starting balance if new. */
    public PlayerData getOrCreate(UUID uuid, String name, long startingBalance) {
        PlayerData data = players.get(uuid);
        if (data == null) {
            data = new PlayerData(uuid, name);
            data.setBalance(startingBalance);
            players.put(uuid, data);
            log("NEW " + name + " starting balance " + startingBalance);
            dirty = true;
        } else if (name != null && !name.equals(data.name())) {
            nameIndex.remove(data.name().toLowerCase(Locale.ROOT));
            data.setName(name);
            dirty = true;
        }
        nameIndex.put(name.toLowerCase(Locale.ROOT), uuid);
        return data;
    }

    /** Finds a known player (online or offline) by name. */
    public PlayerData findByName(String name) {
        UUID uuid = nameIndex.get(name.toLowerCase(Locale.ROOT));
        return uuid == null ? null : players.get(uuid);
    }

    public Collection<PlayerData> allPlayers() {
        return Collections.unmodifiableCollection(players.values());
    }

    public List<String> knownNames() {
        List<String> names = new ArrayList<>();
        for (PlayerData data : players.values()) {
            names.add(data.name());
        }
        return names;
    }

    // ------------------------------------------------------------ saving

    public void markDirty() {
        dirty = true;
    }

    /** Adds a line to transactions.log (written with the next save). */
    public void log(String line) {
        logBuffer.add(LocalDateTime.now().format(LOG_TIME) + " " + line);
        dirty = true;
    }

    public void load() {
        players.clear();
        nameIndex.clear();

        YamlConfiguration playerYaml = YamlConfiguration.loadConfiguration(playersFile);
        ConfigurationSection root = playerYaml.getConfigurationSection("players");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(key);
                if (s == null) {
                    continue;
                }
                UUID uuid;
                try {
                    uuid = UUID.fromString(key);
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning("Skipping player with invalid UUID " + key);
                    continue;
                }
                PlayerData data = new PlayerData(uuid, s.getString("name", "unknown"));
                data.setBalance(s.getLong("balance"));
                data.setJob(s.getString("job"));
                data.setLastJobChange(s.getLong("last-job-change"));
                data.setPeriodMinutes(s.getInt("period-minutes"));
                data.setWorkMinutes(s.getLong("work-minutes"));
                data.setTrips(s.getInt("trips"));
                data.setGateFines(s.getInt("gate-fines"));
                data.setDistance(s.getLong("distance"));
                data.setWalkthroughSeen(s.getBoolean("walkthrough-seen"));
                data.setXaeroWaypoints(s.getBoolean("xaero-waypoints"));
                data.setPassUntil(s.getLong("pass-until"));
                data.setPassRenew(s.getBoolean("pass-renew"));
                data.setTappedIn(s.getString("tapped-in"), s.getLong("tap-in-time"));
                data.setCardRefund(s.getLong("card-refund"));
                data.setPlannerGiven(s.getBoolean("planner-given"));
                data.history().addAll(s.getStringList("history"));
                data.visitedStations().addAll(s.getStringList("visited"));
                ConfigurationSection quests = s.getConfigurationSection("quests");
                if (quests != null) {
                    for (String questId : quests.getKeys(false)) {
                        ConfigurationSection q = quests.getConfigurationSection(questId);
                        if (q == null) {
                            continue;
                        }
                        PlayerData.QuestProgress progress = new PlayerData.QuestProgress();
                        progress.progress = q.getLong("progress");
                        progress.completed = q.getBoolean("completed");
                        progress.period = q.getLong("period");
                        progress.seen.addAll(q.getStringList("seen"));
                        data.quests().put(questId, progress);
                    }
                }
                players.put(uuid, data);
                nameIndex.put(data.name().toLowerCase(Locale.ROOT), uuid);
            }
        }

        boolean migrated = migrateCards();
        dirty = false;
        if (migrated) {
            // Save the new LumiCoins first, only then put the old cards file aside.
            write(snapshot());
            File old = new File(plugin.getDataFolder(), "cards-migrated.yml");
            if (!cardsFile.renameTo(old)) {
                plugin.getLogger().warning("Could not rename cards.yml; delete it by hand so cards aren't moved twice.");
            }
        }
    }

    /**
     * Lumina Cards are gone. Once: whatever was on each card goes to its owner's LumiCoins, a trip in
     * progress moves to the player, and cards.yml is kept as cards-migrated.yml. True if it did that.
     */
    private boolean migrateCards() {
        if (!cardsFile.exists()) {
            return false;
        }
        YamlConfiguration cardYaml = YamlConfiguration.loadConfiguration(cardsFile);
        ConfigurationSection cardRoot = cardYaml.getConfigurationSection("cards");
        int moved = 0;
        if (cardRoot != null) {
            for (String id : cardRoot.getKeys(false)) {
                ConfigurationSection s = cardRoot.getConfigurationSection(id);
                PlayerData owner;
                try {
                    owner = s == null ? null : players.get(UUID.fromString(s.getString("owner", "")));
                } catch (IllegalArgumentException e) {
                    owner = null;
                }
                if (owner == null) {
                    continue;
                }
                long value = s.getLong("value");
                if (value != 0) {
                    owner.setBalance(owner.balance() + value);
                    owner.setCardRefund(owner.cardRefund() + value);
                    log((value > 0 ? "+" : "") + nl.jamie1408g.lumina.util.Money.plain(value) + " " + owner.name()
                            + " (Lumina Card " + id + " moved to LumiCoins) -> " + nl.jamie1408g.lumina.util.Money.plain(owner.balance()));
                    moved++;
                }
                String tapped = s.getString("tapped-in");
                if (tapped != null && owner.tappedIn() == null) {
                    owner.setTappedIn(tapped, s.getLong("tap-in-time"));
                }
                for (String entry : s.getStringList("history")) {
                    owner.addHistory(entry);
                }
            }
        }
        plugin.getLogger().info("Lumina Cards are gone: moved the value of " + moved + " card(s) to the owners' LumiCoins"
                + " (old file kept as cards-migrated.yml).");
        return true;
    }

    /** Saves in the background if anything changed. Call from the main thread. */
    public void saveAsync() {
        if (!dirty) {
            return;
        }
        Snapshot snapshot = snapshot();
        io.execute(() -> write(snapshot));
    }

    /** Saves right away (used when the plugin stops). */
    public void saveNow() {
        Snapshot snapshot = dirty ? snapshot() : null;
        io.shutdown();
        try {
            if (!io.awaitTermination(10, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("Background save took too long.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (snapshot != null) {
            write(snapshot);
        }
        io = Executors.newSingleThreadExecutor(r -> new Thread(r, "Lumina-IO"));
    }

    private record Snapshot(String players, List<String> log) {
    }

    private Snapshot snapshot() {
        YamlConfiguration playerYaml = new YamlConfiguration();
        for (PlayerData data : players.values()) {
            String base = "players." + data.uuid() + ".";
            playerYaml.set(base + "name", data.name());
            playerYaml.set(base + "balance", data.balance());
            playerYaml.set(base + "job", data.job());
            playerYaml.set(base + "last-job-change", data.lastJobChange());
            playerYaml.set(base + "period-minutes", data.periodMinutes());
            playerYaml.set(base + "work-minutes", data.workMinutes());
            playerYaml.set(base + "trips", data.trips());
            playerYaml.set(base + "gate-fines", data.gateFines() == 0 ? null : data.gateFines());
            playerYaml.set(base + "distance", data.distance());
            playerYaml.set(base + "walkthrough-seen", data.walkthroughSeen() ? true : null);
            playerYaml.set(base + "xaero-waypoints", data.xaeroWaypoints() ? true : null);
            playerYaml.set(base + "pass-until", data.passUntil() > 0 ? data.passUntil() : null);
            playerYaml.set(base + "pass-renew", data.passRenew() ? true : null);
            playerYaml.set(base + "tapped-in", data.tappedIn());
            playerYaml.set(base + "tap-in-time", data.tappedIn() == null ? null : data.tapInTime());
            playerYaml.set(base + "card-refund", data.cardRefund() != 0 ? data.cardRefund() : null);
            playerYaml.set(base + "planner-given", data.plannerGiven() ? true : null);
            playerYaml.set(base + "history", data.history().isEmpty() ? null : new ArrayList<>(data.history()));
            playerYaml.set(base + "visited", new ArrayList<>(data.visitedStations()));
            for (Map.Entry<String, PlayerData.QuestProgress> entry : data.quests().entrySet()) {
                String q = base + "quests." + entry.getKey() + ".";
                PlayerData.QuestProgress progress = entry.getValue();
                playerYaml.set(q + "progress", progress.progress);
                playerYaml.set(q + "completed", progress.completed);
                playerYaml.set(q + "period", progress.period);
                if (!progress.seen.isEmpty()) {
                    playerYaml.set(q + "seen", new ArrayList<>(progress.seen));
                }
            }
        }

        List<String> log = new ArrayList<>(logBuffer);
        logBuffer.clear();
        dirty = false;
        return new Snapshot(playerYaml.saveToString(), log);
    }

    private void write(Snapshot snapshot) {
        try {
            Files.createDirectories(plugin.getDataFolder().toPath());
            writeAtomic(playersFile.toPath(), snapshot.players());
            if (!snapshot.log().isEmpty()) {
                Files.write(logFile.toPath(), snapshot.log(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save Lumina data", e);
        }
    }

    public static void writeAtomic(Path target, String content) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
