package nl.jamie1408g.lumina.sports;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.command.Cmd;
import nl.jamie1408g.lumina.util.Menus;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Lumina Sports, like Wii Sports: bowling, golf, baseball (home-run derby), tennis and boxing.
 * Staff make the places to play with /lumina sports; players right-click a [Bowling], [Golf],
 * [Baseball], [Tennis] or [Boxing] sign with the place's name on line 2 (or pick one in /sports),
 * get the ball, club, bat, racket or gloves for as long as they play, and play with right-click
 * (power meter) and left-click (swing). Tennis and boxing are for two; alone you play the computer
 * (tennis) or the punching bag (boxing) after a short wait. The first game of each sport each day
 * earns LumiCoins (sports.daily-reward, 10).
 */
public final class Sports implements Listener {

    static final ZoneId ZONE = ZoneId.of("Europe/Amsterdam");

    final LuminaPlugin plugin;
    private final File file;
    final NamespacedKey itemKey;
    private final Map<String, Venue> venues = new LinkedHashMap<>();
    /** Who plays in which game. */
    private final Map<UUID, Game> playing = new HashMap<>();
    /** One game per venue. */
    private final Map<String, Game> running = new HashMap<>();
    /** Waiting for a second player (tennis, boxing): venue id -> player and since when. */
    private final Map<String, UUID> waiting = new HashMap<>();
    private final Map<String, Long> waitingSince = new HashMap<>();
    /** player uuid -> sport -> last day a reward was paid. */
    private final Map<String, String> rewarded = new HashMap<>();

    public Sports(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "sports.yml");
        this.itemKey = new NamespacedKey(plugin, "sport_item");
    }

    // ------------------------------------------------------------ data

    public void load() {
        venues.clear();
        rewarded.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("venues");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                ConfigurationSection c = s.getConfigurationSection(id);
                if (c == null) {
                    continue;
                }
                try {
                    Venue v = new Venue(id, c.getString("name", id), Venue.Type.valueOf(c.getString("type", "BOWLING")));
                    v.world = c.getString("world", "world");
                    v.x = c.getDouble("x");
                    v.y = c.getDouble("y");
                    v.z = c.getDouble("z");
                    v.yaw = (float) c.getDouble("yaw");
                    for (Map<?, ?> h : c.getMapList("holes")) {
                        Venue.Hole hole = new Venue.Hole();
                        hole.tee = h.get("tee") == null ? null : String.valueOf(h.get("tee"));
                        hole.cup = h.get("cup") == null ? null : String.valueOf(h.get("cup"));
                        hole.par = h.get("par") instanceof Number n ? n.intValue() : 3;
                        v.holes.add(hole);
                    }
                    venues.put(id, v);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("sports.yml: " + id + " skipped: " + e.getMessage());
                }
            }
        }
        ConfigurationSection r = y.getConfigurationSection("rewarded");
        if (r != null) {
            for (String k : r.getKeys(false)) {
                rewarded.put(k, r.getString(k));
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Venue v : venues.values()) {
            String k = "venues." + v.id + ".";
            y.set(k + "name", v.name);
            y.set(k + "type", v.type.name());
            y.set(k + "world", v.world);
            y.set(k + "x", v.x);
            y.set(k + "y", v.y);
            y.set(k + "z", v.z);
            y.set(k + "yaw", v.yaw);
            if (!v.holes.isEmpty()) {
                List<Map<String, Object>> holes = new ArrayList<>();
                for (Venue.Hole h : v.holes) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tee", h.tee);
                    m.put("cup", h.cup);
                    m.put("par", h.par);
                    holes.add(m);
                }
                y.set(k + "holes", holes);
            }
        }
        for (Map.Entry<String, String> e : rewarded.entrySet()) {
            y.set("rewarded." + e.getKey(), e.getValue());
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't save sports.yml", e);
        }
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Venue v : venues.values()) {
                showIdlePins(v);
            }
        }, 100L);
    }

    // ------------------------------------------------------------ pins standing on free lanes

    private final Map<String, List<org.bukkit.entity.Entity>> idlePins = new HashMap<>();

    /** A bowling lane nobody plays on shows its ten pins standing (gone while a game runs there). */
    void showIdlePins(Venue v) {
        hideIdlePins(v);
        if (v.type != Venue.Type.BOWLING || v.origin() == null || running.containsKey(v.id)) {
            return;
        }
        double length = Math.max(8, plugin.getConfig().getDouble("sports.bowling.length", 18));
        double width = Math.max(1, plugin.getConfig().getDouble("sports.bowling.width", 3));
        double spacing = width * 0.29;
        float h = (float) Math.min(width * 0.36, 0.8);
        List<org.bukkit.entity.Entity> list = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int row = i == 0 ? 0 : i < 3 ? 1 : i < 6 ? 2 : 3;
            int first = row == 0 ? 0 : row == 1 ? 1 : row == 2 ? 3 : 6;
            double lat = (i - first - row / 2.0) * spacing;
            double fwd = length - 3 * spacing * 0.866 + row * spacing * 0.866;
            Location at = v.at(fwd, lat, 0);
            if (at == null || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
                continue;
            }
            org.bukkit.entity.ItemDisplay pin = SportModels.stand(at, Material.WHITE_CONCRETE, "bowling_pin", h, 0f);
            pin.addScoreboardTag("lumina_idle_pin");
            list.add(pin);
        }
        idlePins.put(v.id, list);
    }

    void hideIdlePins(Venue v) {
        List<org.bukkit.entity.Entity> list = idlePins.remove(v.id);
        if (list != null) {
            for (org.bukkit.entity.Entity e : list) {
                e.remove();
            }
        }
    }

    /** Chunks with a free lane come back: stand its pins up again. */
    @EventHandler
    public void onChunkLoad(org.bukkit.event.world.ChunkLoadEvent event) {
        for (Venue v : venues.values()) {
            Location o = v.origin();
            if (v.type == Venue.Type.BOWLING && o != null && o.getWorld() == event.getWorld() && !running.containsKey(v.id)
                    && Math.abs((o.getBlockX() >> 4) - event.getChunk().getX()) <= 2
                    && Math.abs((o.getBlockZ() >> 4) - event.getChunk().getZ()) <= 2) {
                List<org.bukkit.entity.Entity> list = idlePins.get(v.id);
                if (list == null || list.isEmpty() || list.stream().anyMatch(e -> !e.isValid())) {
                    Bukkit.getScheduler().runTask(plugin, () -> showIdlePins(v));
                }
            }
        }
    }

    public void stop() {
        for (Venue v : venues.values()) {
            hideIdlePins(v);
        }
        for (Game g : new ArrayList<>(running.values())) {
            g.end(null);
        }
    }

    static String id(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    Venue venue(String name) {
        return venues.get(id(name));
    }

    /** True if a place to play with this name exists (any sport). */
    public boolean exists(String name) {
        return venues.containsKey(id(name));
    }

    /**
     * Makes (or moves) a place to play, like /lumina sports &lt;type&gt; create &lt;name&gt; standing at
     * {@code at} facing its yaw. Used by prebuilt buildings. False for an unknown type.
     */
    public boolean createVenue(String typeName, String name, Location at) {
        Venue.Type type;
        try {
            type = Venue.Type.valueOf(typeName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
        String id = id(name);
        if (id.isEmpty() || at.getWorld() == null) {
            return false;
        }
        Venue v = new Venue(id, name, type);
        v.world = at.getWorld().getName();
        v.x = at.getX();
        v.y = at.getY();
        v.z = at.getZ();
        v.yaw = Math.round(at.getYaw() / 90f) * 90f;
        Venue old = venues.get(id);
        if (old != null) {
            v.holes.addAll(old.holes);
        }
        venues.put(id, v);
        save();
        showIdlePins(v);
        return true;
    }

    /** Sets tee or cup {@code n} (1-based) of a golf course, like /lumina sports golf &lt;course&gt; tee|cup n. */
    public boolean setHole(String course, int n, String what, Location at, int par) {
        Venue v = venues.get(id(course));
        if (v == null || v.type != Venue.Type.GOLF || n < 1 || n > 18) {
            return false;
        }
        while (v.holes.size() < n) {
            v.holes.add(new Venue.Hole());
        }
        Venue.Hole h = v.holes.get(n - 1);
        Location spot = new Location(at.getWorld(), at.getBlockX() + 0.5, at.getBlockY(), at.getBlockZ() + 0.5, at.getYaw(), 0);
        if (what.equals("tee")) {
            h.tee = Venue.key(spot);
        } else {
            h.cup = Venue.key(spot);
            h.par = Math.max(1, Math.min(9, par));
        }
        save();
        return true;
    }

    // ------------------------------------------------------------ staff: /lumina sports

    public void command(Player p, String[] args) {
        String a = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "list";
        if (a.equals("list")) {
            plugin.msg().send(p, "sports.list-header", "count", venues.size());
            for (Venue v : venues.values()) {
                Location o = v.origin();
                plugin.msg().line(p, "sports.list-entry", "type", v.type.name().toLowerCase(Locale.ROOT), "name", v.name,
                        "where", o == null ? "?" : o.getBlockX() + ", " + o.getBlockY() + ", " + o.getBlockZ(),
                        "holes", v.type == Venue.Type.GOLF ? " (" + v.holes.size() + " holes)" : "");
            }
            plugin.msg().send(p, "sports.usage");
            return;
        }
        if (a.equals("remove") && args.length >= 3) {
            String name = Cmd.join(args, 2);
            Venue v = venues.remove(id(name));
            if (v != null) {
                hideIdlePins(v);
            }
            if (v == null) {
                plugin.msg().send(p, "sports.unknown", "name", name);
                return;
            }
            Game g = running.get(v.id);
            if (g != null) {
                g.end("sports.ended-removed");
            }
            save();
            plugin.msg().send(p, "sports.removed", "name", v.name);
            return;
        }
        Venue.Type type;
        try {
            type = Venue.Type.valueOf(a.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            plugin.msg().send(p, "sports.usage");
            return;
        }
        if (args.length < 4) {
            plugin.msg().send(p, "sports.usage");
            return;
        }
        String sub = args[2].toLowerCase(Locale.ROOT);
        if (sub.equals("create")) {
            String name = Cmd.join(args, 3);
            String id = id(name);
            if (id.isEmpty()) {
                plugin.msg().send(p, "sports.usage");
                return;
            }
            Venue v = new Venue(id, name, type);
            Location l = p.getLocation();
            v.world = l.getWorld().getName();
            v.x = l.getBlockX() + 0.5;
            v.y = l.getBlockY();
            v.z = l.getBlockZ() + 0.5;
            v.yaw = Math.round(l.getYaw() / 90f) * 90f; // straight along the blocks
            Venue old = venues.get(id);
            if (old != null) {
                v.holes.addAll(old.holes);
            }
            venues.put(id, v);
            save();
            showIdlePins(v);
            plugin.msg().send(p, "sports.created-" + type.name().toLowerCase(Locale.ROOT), "name", name);
            return;
        }
        // golf: /lumina sports golf <course> tee|cup <n> [par]
        if (type == Venue.Type.GOLF && args.length >= 5) {
            Venue v = venues.get(id(args[2]));
            if (v == null || v.type != Venue.Type.GOLF) {
                plugin.msg().send(p, "sports.unknown", "name", args[2]);
                return;
            }
            int n;
            try {
                n = Integer.parseInt(args[4]);
            } catch (NumberFormatException e) {
                n = -1;
            }
            if (n < 1 || n > 18) {
                plugin.msg().send(p, "sports.usage");
                return;
            }
            while (v.holes.size() < n) {
                v.holes.add(new Venue.Hole());
            }
            Venue.Hole h = v.holes.get(n - 1);
            Location l = p.getLocation();
            Location spot = new Location(l.getWorld(), l.getBlockX() + 0.5, l.getBlockY(), l.getBlockZ() + 0.5, l.getYaw(), 0);
            switch (args[3].toLowerCase(Locale.ROOT)) {
                case "tee" -> h.tee = Venue.key(spot);
                case "cup", "hole" -> {
                    h.cup = Venue.key(spot);
                    if (args.length >= 6) {
                        try {
                            h.par = Math.max(1, Math.min(9, Integer.parseInt(args[5])));
                        } catch (NumberFormatException ignored) {
                            // keep par
                        }
                    }
                }
                default -> {
                    plugin.msg().send(p, "sports.usage");
                    return;
                }
            }
            save();
            plugin.msg().send(p, "sports.golf-set", "what", args[3].toLowerCase(Locale.ROOT), "n", n, "course", v.name, "par", h.par);
            return;
        }
        plugin.msg().send(p, "sports.usage");
    }

    // ------------------------------------------------------------ joining and leaving

    boolean isPlaying(Player p) {
        return playing.containsKey(p.getUniqueId());
    }

    /** A player asks to play at this venue (sign or menu). */
    public void join(Player p, Venue v) {
        if (playing.containsKey(p.getUniqueId())) {
            plugin.msg().send(p, "sports.already-playing");
            return;
        }
        if (running.containsKey(v.id)) {
            plugin.msg().send(p, "sports.busy", "name", v.name);
            return;
        }
        if (v.origin() == null) {
            plugin.msg().send(p, "sports.unknown", "name", v.name);
            return;
        }
        if (v.type == Venue.Type.GOLF && (v.holes.isEmpty() || v.holes.stream().anyMatch(h -> h.tee == null || h.cup == null))) {
            plugin.msg().send(p, "sports.golf-not-ready", "name", v.name);
            return;
        }
        if (twoPlayer(v.type)) {
            UUID first = waiting.get(v.id);
            if (first == null || Bukkit.getPlayer(first) == null) {
                waiting.put(v.id, p.getUniqueId());
                waitingSince.put(v.id, System.currentTimeMillis());
                plugin.msg().send(p, "sports.waiting-" + v.type.name().toLowerCase(Locale.ROOT), "name", v.name);
                return;
            }
            if (first.equals(p.getUniqueId())) {
                // second click while waiting: play alone now
                waiting.remove(v.id);
                begin(v, List.of(p));
                return;
            }
            Player other = Bukkit.getPlayer(first);
            waiting.remove(v.id);
            begin(v, List.of(other, p));
            return;
        }
        begin(v, List.of(p));
    }

    /** Sports for two (alone after a short wait): tennis, boxing, pool and beer pong. */
    static boolean twoPlayer(Venue.Type t) {
        return t == Venue.Type.TENNIS || t == Venue.Type.BOXING || t == Venue.Type.POOL || t == Venue.Type.BEERPONG;
    }

    /** Right-click a pool table or beer pong table (empty hand or anything that isn't sports gear) to play there. */
    @EventHandler(priority = EventPriority.LOW)
    public void onTableClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.getClickedBlock() == null || isSportItem(event.getItem())) {
            return;
        }
        Player p = event.getPlayer();
        if (playing.containsKey(p.getUniqueId()) || p.isSneaking()) {
            return;
        }
        Location b = event.getClickedBlock().getLocation().add(0.5, 0.5, 0.5);
        for (Venue v : venues.values()) {
            if (v.type != Venue.Type.POOL && v.type != Venue.Type.BEERPONG) {
                continue;
            }
            Location o = v.origin();
            if (o == null || o.getWorld() != b.getWorld() || Math.abs(b.getY() - o.getY()) > 1.6) {
                continue;
            }
            double halfL = v.type == Venue.Type.POOL ? 2.6 : 3.6, halfW = 1.6;
            if (Math.abs(v.along(b)) <= halfL && Math.abs(v.across(b)) <= halfW) {
                event.setCancelled(true);
                if (waiting.get(v.id) != null && waiting.get(v.id).equals(p.getUniqueId())) {
                    join(p, v); // second click while waiting: play alone now
                } else {
                    join(p, v);
                }
                return;
            }
        }
    }

    private void begin(Venue v, List<Player> who) {
        hideIdlePins(v);
        for (Player p : who) {
            if (!giveItem(p, v.type)) {
                plugin.msg().send(p, "sports.no-room");
                for (Player q : who) {
                    takeItems(q);
                }
                return;
            }
        }
        Game g = switch (v.type) {
            case BOWLING -> new Bowling(this, v, who);
            case GOLF -> new Golf(this, v, who);
            case BASEBALL -> new Baseball(this, v, who);
            case TENNIS -> new Tennis(this, v, who);
            case BOXING -> new Boxing(this, v, who);
            case POOL -> new Pool(this, v, who);
            case BEERPONG -> new BeerPong(this, v, who);
        };
        running.put(v.id, g);
        for (Player p : who) {
            playing.put(p.getUniqueId(), g);
        }
        g.start();
    }

    /** Called by a game when it's over. */
    void finished(Game g) {
        g.cleanup();
        running.remove(g.venue.id);
        showIdlePins(g.venue);
        for (Player p : g.players) {
            playing.remove(p.getUniqueId());
            if (p.isOnline()) {
                takeItems(p);
            }
        }
    }

    public void leave(Player p) {
        Game g = playing.get(p.getUniqueId());
        if (g == null) {
            waiting.values().remove(p.getUniqueId());
            plugin.msg().send(p, "sports.not-playing");
            return;
        }
        g.quit(p);
    }

    /** Pays the daily reward for the first finished game of this sport today. */
    void reward(Player p, String sport) {
        long amount = Money.fromDouble(plugin.getConfig().getDouble("sports.daily-reward", 10));
        String key = p.getUniqueId() + "." + sport;
        String today = LocalDate.now(ZONE).toString();
        if (amount <= 0 || today.equals(rewarded.get(key))) {
            return;
        }
        rewarded.put(key, today);
        plugin.economy().deposit(p.getUniqueId(), amount, "sports: " + sport);
        plugin.storage().markDirty();
        save();
        plugin.msg().send(p, "sports.reward", "reward", Money.format(amount));
    }

    // ------------------------------------------------------------ items

    static Material itemFor(Venue.Type t) {
        return switch (t) {
            case BOWLING -> Material.HEART_OF_THE_SEA;
            case GOLF -> Material.IRON_HOE;
            case BASEBALL -> Material.STICK;
            case TENNIS -> Material.BRUSH;
            case BOXING -> Material.RED_DYE;
            case POOL -> Material.STICK;
            case BEERPONG -> Material.SLIME_BALL;
        };
    }

    private boolean giveItem(Player p, Venue.Type t) {
        ItemStack it = SportModels.item(itemFor(t), SportModels.gear(t));
        ItemMeta meta = it.getItemMeta();
        String sport = t.name().toLowerCase(Locale.ROOT);
        meta.setDisplayName(ChatColor.RESET + plugin.msg().get("sports.item-" + sport));
        meta.setLore(Menus.lore(plugin.msg().get("sports.item-lore-" + sport)));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, sport);
        meta.setUnbreakable(true);
        it.setItemMeta(meta);
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s == null || s.getType().isAir()) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            int free = p.getInventory().firstEmpty();
            if (free < 0) {
                return false;
            }
            // move what's in the current hotbar slot to the free slot, the item goes in the hand
            int held = p.getInventory().getHeldItemSlot();
            p.getInventory().setItem(free, p.getInventory().getItem(held));
            slot = held;
        }
        p.getInventory().setItem(slot, it);
        p.getInventory().setHeldItemSlot(slot);
        return true;
    }

    boolean isSportItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.STRING);
    }

    void takeItems(Player p) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) {
            if (isSportItem(c[i])) {
                p.getInventory().setItem(i, null);
            }
        }
        if (isSportItem(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
        }
    }

    // ------------------------------------------------------------ the loop

    private void tick() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, UUID> w : new ArrayList<>(waiting.entrySet())) {
            Player p = Bukkit.getPlayer(w.getValue());
            Venue v = venues.get(w.getKey());
            if (p == null || v == null) {
                waiting.remove(w.getKey());
                continue;
            }
            long waited = now - waitingSince.getOrDefault(w.getKey(), now);
            if (waited > 20_000) {
                waiting.remove(w.getKey());
                plugin.msg().send(p, "sports.solo-" + v.type.name().toLowerCase(Locale.ROOT));
                begin(v, List.of(p));
            } else if (waited / 50 % 20 == 0) {
                plugin.msg().actionBar(p, "sports.waiting-bar", "seconds", 20 - waited / 1000);
            }
        }
        for (Game g : new ArrayList<>(running.values())) {
            if (g.over) {
                continue;
            }
            g.ticks++;
            for (Player p : new ArrayList<>(g.players)) {
                if (!p.isOnline()) {
                    g.quit(p);
                    break;
                }
            }
            if (g.over) {
                continue;
            }
            try {
                g.showMeters();
                g.tick();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Sports game at " + g.venue.name + " stopped", e);
                g.end("sports.ended-error");
            }
        }
    }

    // ------------------------------------------------------------ listeners

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent event) {
        Player p = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND) {
            if (isSportItem(p.getInventory().getItemInOffHand())) {
                event.setCancelled(true);
            }
            return;
        }
        if (!isSportItem(event.getItem())) {
            return;
        }
        event.setCancelled(true); // no hoeing, brushing or blocks broken with sports gear
        Game g = playing.get(p.getUniqueId());
        if (g == null) {
            takeItems(p);
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            g.use(p);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUseEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.HAND && isSportItem(event.getPlayer().getInventory().getItemInMainHand())) {
            event.setCancelled(true);
            Game g = playing.get(event.getPlayer().getUniqueId());
            if (g != null) {
                g.use(event.getPlayer());
            }
        }
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) {
            return;
        }
        Player p = event.getPlayer();
        Game g = playing.get(p.getUniqueId());
        if (g != null && isSportItem(p.getInventory().getItemInMainHand())) {
            g.swing(p);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p && isSportItem(p.getInventory().getItemInMainHand())) {
            event.setCancelled(true); // the swing is handled by the game; bats don't hurt
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (isSportItem(event.getPlayer().getInventory().getItemInMainHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isSportItem(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (isSportItem(event.getOffHandItem()) || isSportItem(event.getMainHandItem())) {
            event.setCancelled(true);
        }
    }

    /** Sports gear stays in your own inventory (not into chests). */
    @EventHandler(ignoreCancelled = true)
    public void onInventory(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof SportsMenu menu) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p && event.getClickedInventory() == event.getView().getTopInventory()) {
                menu.click(this, p, event.getSlot());
            }
            return;
        }
        if (event.getView().getTopInventory().getType() == org.bukkit.event.inventory.InventoryType.CRAFTING) {
            return;
        }
        if (isSportItem(event.getCurrentItem()) || isSportItem(event.getCursor())
                || (event.getClick() == org.bukkit.event.inventory.ClickType.NUMBER_KEY
                && isSportItem(event.getWhoClicked().getInventory().getItem(event.getHotbarButton())))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof SportsMenu || isSportItem(event.getOldCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        event.getDrops().removeIf(this::isSportItem);
        Game g = playing.get(event.getEntity().getUniqueId());
        if (g != null) {
            g.quit(event.getEntity());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        waiting.values().remove(p.getUniqueId());
        Game g = playing.get(p.getUniqueId());
        if (g != null) {
            g.quit(p);
        }
        takeItems(p);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        takeItems(event.getPlayer()); // left over from a crash
    }

    // ------------------------------------------------------------ signs and menu

    private static Venue.Type signType(String line) {
        return switch (Msg.strip(line).trim().toLowerCase(Locale.ROOT)) {
            case "[bowling]" -> Venue.Type.BOWLING;
            case "[golf]" -> Venue.Type.GOLF;
            case "[baseball]" -> Venue.Type.BASEBALL;
            case "[tennis]" -> Venue.Type.TENNIS;
            case "[boxing]" -> Venue.Type.BOXING;
            case "[pool]", "[billiards]" -> Venue.Type.POOL;
            case "[beer pong]", "[beerpong]", "[pong]" -> Venue.Type.BEERPONG;
            default -> null;
        };
    }

    private static boolean isSportsSign(String line) {
        return Msg.strip(line).trim().equalsIgnoreCase("[sports]");
    }

    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        Venue.Type t = signType(event.getLine(0));
        boolean menu = isSportsSign(event.getLine(0));
        if (t == null && !menu) {
            return;
        }
        if (!event.getPlayer().hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().send(event.getPlayer(), "signs.no-permission");
            return;
        }
        if (menu) {
            event.setLine(0, Msg.color("&9&l[Sports]"));
            event.setLine(1, Msg.color("&0" + plugin.msg().get("sports.sign-menu-1")));
            event.setLine(2, Msg.color("&0" + plugin.msg().get("sports.sign-menu-2")));
            event.setLine(3, Msg.color("&8" + plugin.msg().get("sports.sign-click")));
            return;
        }
        Venue v = venue(Msg.strip(event.getLine(1)));
        if (v == null || v.type != t) {
            event.setCancelled(true);
            plugin.msg().send(event.getPlayer(), "sports.sign-unknown", "name", Msg.strip(event.getLine(1)),
                    "type", t.name().toLowerCase(Locale.ROOT));
            return;
        }
        String cap = t.name().charAt(0) + t.name().substring(1).toLowerCase(Locale.ROOT);
        event.setLine(0, Msg.color("&9&l[" + cap + "]"));
        event.setLine(1, Msg.color("&0&l" + v.name));
        event.setLine(2, Msg.color("&0" + plugin.msg().get("sports.sign-play")));
        event.setLine(3, Msg.color("&8" + plugin.msg().get("sports.sign-click")));
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSignClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block b = event.getClickedBlock();
        if (b == null || !Tag.ALL_SIGNS.isTagged(b.getType()) || !(b.getState() instanceof Sign sign)) {
            return;
        }
        String[] lines = sign.getSide(Side.FRONT).getLines();
        Venue.Type t = signType(lines[0]);
        if (t == null && !isSportsSign(lines[0])) {
            return;
        }
        event.setCancelled(true);
        if (t == null) {
            openMenu(event.getPlayer());
            return;
        }
        Venue v = venue(Msg.strip(lines[1]));
        if (v != null) {
            join(event.getPlayer(), v);
        }
    }

    public void openMenu(Player p) {
        SportsMenu.open(this, p);
    }

    List<Venue> venues() {
        return new ArrayList<>(venues.values());
    }

    boolean busy(Venue v) {
        return running.containsKey(v.id);
    }

    void showWay(Player p, Venue v) {
        Location o = v.origin();
        if (o == null) {
            return;
        }
        boolean same = o.getWorld().equals(p.getWorld());
        plugin.msg().send(p, "sports.way", "name", v.name, "x", o.getBlockX(), "y", o.getBlockY(), "z", o.getBlockZ(),
                "distance", same ? Cmd.distance(Math.round(Math.hypot(p.getLocation().getX() - o.getX(), p.getLocation().getZ() - o.getZ()))) : "-",
                "direction", same ? Cmd.compass(p.getLocation().getX(), p.getLocation().getZ(), o.getX(), o.getZ()) : "-");
        if (same) {
            p.setCompassTarget(o);
        }
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }

    /** The /sports menu: every place to play, click for the way there. */
    static final class SportsMenu implements InventoryHolder {
        private Inventory inventory;
        private final List<Venue> slots = new ArrayList<>();

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        static void open(Sports s, Player p) {
            SportsMenu m = new SportsMenu();
            m.inventory = Bukkit.createInventory(m, 54, s.plugin.msg().get("sports.menu-title"));
            for (Venue v : s.venues()) {
                if (m.slots.size() >= 45) {
                    break;
                }
                String sport = v.type.name().toLowerCase(Locale.ROOT);
                Location o = v.origin();
                List<String> lore = new ArrayList<>(Menus.lore(s.plugin.msg().get("sports.menu-entry",
                        "sport", s.plugin.msg().get("sports.name-" + sport),
                        "state", s.plugin.msg().get(s.busy(v) ? "sports.menu-busy" : "sports.menu-free"),
                        "x", o == null ? "?" : o.getBlockX(), "z", o == null ? "?" : o.getBlockZ())));
                lore.addAll(Menus.lore(s.plugin.msg().get("sports.how-" + sport)));
                m.inventory.setItem(m.slots.size(), Menus.item(itemFor(v.type), s.plugin.msg().get("sports.menu-name", "name", v.name),
                        false, lore));
                m.slots.add(v);
            }
            if (m.slots.isEmpty()) {
                m.inventory.setItem(22, Menus.item(Material.PAPER, s.plugin.msg().get("sports.menu-none"), false, List.of()));
            }
            m.inventory.setItem(49, Menus.item(Material.BARRIER, s.plugin.msg().get("sports.menu-close"), false, List.of()));
            p.openInventory(m.inventory);
        }

        void click(Sports s, Player p, int slot) {
            if (slot == 49) {
                p.closeInventory();
            } else if (slot < slots.size()) {
                p.closeInventory();
                s.showWay(p, slots.get(slot));
            }
        }
    }
}
