package nl.jamie1408g.lumina.events;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.events.CityEvent.Status;
import nl.jamie1408g.lumina.util.Money;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.conversations.Conversation;
import org.bukkit.conversations.ConversationAbandonedEvent;
import org.bukkit.conversations.ConversationContext;
import org.bukkit.conversations.ConversationFactory;
import org.bukkit.conversations.Prompt;
import org.bukkit.conversations.StringPrompt;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Lumina event calendar. Players propose events (name, description, when, how long, where),
 * staff approve or turn them down, and everyone sees what's coming in the /events menu. Whoever is
 * at the event while it's on gets LumiCoins once they've been there long enough. Players can ask
 * for a reminder (10 minutes before and when it starts). Saved in events.yml.
 */
public final class EventManager implements Listener {

    public static final String PERMISSION = "lumina.events";
    public static final String PROPOSE = "lumina.events.propose";
    public static final String ADMIN = "lumina.admin.events";
    private static final int TICK_SECONDS = 20;

    private final LuminaPlugin plugin;
    private final File file;
    private final Map<Integer, CityEvent> events = new LinkedHashMap<>();
    private int nextId = 1;
    private BukkitTask task;

    ZoneId zone = ZoneId.of("Europe/Amsterdam");
    long defaultReward = 2500;
    int radius = 32;
    int minMinutes = 5;
    int maxPending = 3;
    int maxDaysAhead = 90;

    public EventManager(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "events.yml");
    }

    // ------------------------------------------------------------------ loading and saving

    public void load() {
        FileConfiguration c = plugin.getConfig();
        try {
            zone = ZoneId.of(c.getString("events.timezone", "Europe/Amsterdam"));
        } catch (RuntimeException e) {
            zone = ZoneId.of("Europe/Amsterdam");
        }
        defaultReward = Money.fromDouble(Math.max(0, c.getDouble("events.reward", 25)));
        radius = Math.max(4, c.getInt("events.radius", 32));
        minMinutes = Math.max(1, c.getInt("events.minutes-to-earn", 5));
        maxPending = Math.max(1, c.getInt("events.max-proposals-per-player", 3));
        maxDaysAhead = Math.max(1, c.getInt("events.max-days-ahead", 90));
        events.clear();
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        nextId = Math.max(1, yml.getInt("next-id", 1));
        ConfigurationSection all = yml.getConfigurationSection("events");
        if (all != null) {
            for (String key : all.getKeys(false)) {
                ConfigurationSection s = all.getConfigurationSection(key);
                if (s == null) {
                    continue;
                }
                try {
                    String uuid = s.getString("proposer", "");
                    CityEvent e = new CityEvent(Integer.parseInt(key), uuid.isEmpty() ? null : UUID.fromString(uuid),
                            s.getString("proposer-name", "?"));
                    e.name = s.getString("name", "Event");
                    e.description = s.getString("description", "");
                    e.start = s.getLong("start");
                    e.minutes = s.getInt("minutes", 60);
                    e.hasPlace = s.isString("world");
                    e.world = s.getString("world", "");
                    e.x = s.getDouble("x");
                    e.y = s.getDouble("y");
                    e.z = s.getDouble("z");
                    e.reward = s.getLong("reward", defaultReward);
                    e.status = Status.valueOf(s.getString("status", "PENDING"));
                    e.tellProposer = s.getBoolean("tell-proposer", false);
                    e.remindedSoon = s.getBoolean("reminded-soon", false);
                    e.remindedStart = s.getBoolean("reminded-start", false);
                    for (String u : s.getStringList("paid")) {
                        e.paid.add(UUID.fromString(u));
                    }
                    for (String u : s.getStringList("remind")) {
                        e.remind.add(UUID.fromString(u));
                    }
                    ConfigurationSection pres = s.getConfigurationSection("presence");
                    if (pres != null) {
                        for (String u : pres.getKeys(false)) {
                            e.presence.put(UUID.fromString(u), pres.getInt(u));
                        }
                    }
                    events.put(e.id, e);
                    nextId = Math.max(nextId, e.id + 1);
                } catch (RuntimeException ex) {
                    plugin.getLogger().warning("events.yml: skipped event " + key + ": " + ex.getMessage());
                }
            }
        }
        if (task != null) {
            task.cancel();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * TICK_SECONDS, 20L * TICK_SECONDS);
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("next-id", nextId);
        for (CityEvent e : events.values()) {
            String k = "events." + e.id + ".";
            yml.set(k + "name", e.name);
            yml.set(k + "description", e.description);
            yml.set(k + "start", e.start);
            yml.set(k + "minutes", e.minutes);
            if (e.hasPlace) {
                yml.set(k + "world", e.world);
                yml.set(k + "x", e.x);
                yml.set(k + "y", e.y);
                yml.set(k + "z", e.z);
            }
            yml.set(k + "reward", e.reward);
            yml.set(k + "status", e.status.name());
            yml.set(k + "proposer", e.proposer == null ? "" : e.proposer.toString());
            yml.set(k + "proposer-name", e.proposerName);
            yml.set(k + "tell-proposer", e.tellProposer);
            yml.set(k + "reminded-soon", e.remindedSoon);
            yml.set(k + "reminded-start", e.remindedStart);
            yml.set(k + "paid", e.paid.stream().map(UUID::toString).toList());
            yml.set(k + "remind", e.remind.stream().map(UUID::toString).toList());
            for (Map.Entry<UUID, Integer> p : e.presence.entrySet()) {
                yml.set(k + "presence." + p.getKey(), p.getValue());
            }
        }
        try {
            yml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save events.yml: " + ex.getMessage());
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        save();
    }

    // ------------------------------------------------------------------ the calendar

    public ZoneId zone() {
        return zone;
    }

    public CityEvent get(int id) {
        return events.get(id);
    }

    /** Approved events that haven't ended, the ones that are on first. */
    public List<CityEvent> upcoming() {
        long now = System.currentTimeMillis();
        List<CityEvent> out = new ArrayList<>();
        for (CityEvent e : events.values()) {
            if (e.status == Status.APPROVED && e.end() > now) {
                out.add(e);
            }
        }
        out.sort(Comparator.comparingLong(e -> e.start));
        return out;
    }

    public List<CityEvent> pending() {
        long now = System.currentTimeMillis();
        List<CityEvent> out = new ArrayList<>();
        for (CityEvent e : events.values()) {
            if (e.status == Status.PENDING && e.end() > now) {
                out.add(e);
            }
        }
        out.sort(Comparator.comparingLong(e -> e.start));
        return out;
    }

    public List<CityEvent> mine(UUID uuid) {
        List<CityEvent> out = new ArrayList<>();
        for (CityEvent e : events.values()) {
            if (uuid.equals(e.proposer)) {
                out.add(e);
            }
        }
        out.sort(Comparator.comparingLong((CityEvent e) -> e.start).reversed());
        return out;
    }

    public void approve(CityEvent e, String by) {
        e.status = Status.APPROVED;
        e.tellProposer = !tell(e, "events.approved-you");
        save();
        plugin.getLogger().info("Event " + e.id + " (" + e.name + ") approved by " + by + ".");
    }

    public void reject(CityEvent e, String by) {
        e.status = Status.REJECTED;
        e.tellProposer = !tell(e, "events.rejected-you");
        save();
        plugin.getLogger().info("Event " + e.id + " (" + e.name + ") turned down by " + by + ".");
    }

    public void cancel(CityEvent e, String by) {
        events.remove(e.id);
        for (UUID u : e.remind) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) {
                plugin.msg().send(p, "events.cancelled-reminder", "name", e.name);
            }
        }
        save();
        plugin.getLogger().info("Event " + e.id + " (" + e.name + ") cancelled by " + by + ".");
    }

    public boolean toggleReminder(CityEvent e, Player p) {
        boolean on = !e.remind.remove(p.getUniqueId());
        if (on) {
            e.remind.add(p.getUniqueId());
        }
        save();
        return on;
    }

    /** Tells the proposer, if they're online. False when they aren't (they hear it when they join). */
    private boolean tell(CityEvent e, String key) {
        Player p = e.proposer == null ? null : Bukkit.getPlayer(e.proposer);
        if (p == null) {
            return false;
        }
        plugin.msg().send(p, key, "name", e.name, "when", EventTime.format(e.start, zone));
        return true;
    }

    // ------------------------------------------------------------------ while events are on

    private void tick() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (CityEvent e : new ArrayList<>(events.values())) {
            // Old events and proposals nobody looked at go away a day after they would have ended.
            if (e.end() + 86_400_000L < now) {
                events.remove(e.id);
                changed = true;
                continue;
            }
            if (e.status != Status.APPROVED) {
                continue;
            }
            if (!e.remindedSoon && now >= e.start - 10 * 60_000L && now < e.start) {
                e.remindedSoon = true;
                remind(e, "events.reminder-soon");
                changed = true;
            }
            if (!e.remindedStart && now >= e.start && now < e.end()) {
                e.remindedStart = true;
                remind(e, "events.reminder-now");
                changed = true;
            }
            if (!e.live(now) || !e.hasPlace || e.reward <= 0) {
                continue;
            }
            int need = Math.min(minMinutes, Math.max(1, e.minutes)) * 60;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (e.paid.contains(p.getUniqueId()) || !p.getWorld().getName().equals(e.world)) {
                    continue;
                }
                Location l = p.getLocation();
                double dx = l.getX() - e.x, dy = l.getY() - e.y, dz = l.getZ() - e.z;
                if (dx * dx + dy * dy + dz * dz > (double) radius * radius) {
                    continue;
                }
                int seconds = e.presence.merge(p.getUniqueId(), TICK_SECONDS, Integer::sum);
                changed = true;
                if (seconds >= need && plugin.storage().get(p.getUniqueId()) != null) {
                    e.paid.add(p.getUniqueId());
                    plugin.economy().deposit(p.getUniqueId(), e.reward, "event " + e.id);
                    plugin.msg().send(p, "events.paid", "name", e.name, "reward", Money.format(e.reward),
                            "balance", Money.format(plugin.economy().balance(p.getUniqueId())));
                    p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
                    plugin.storage().markDirty();
                }
            }
        }
        if (changed) {
            save();
        }
    }

    private void remind(CityEvent e, String key) {
        for (UUID u : e.remind) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) {
                plugin.msg().send(p, key, "name", e.name, "where", where(e, p), "until", EventTime.clock(e.end(), zone));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.2f);
            }
        }
    }

    /** "at 120 64 -45 (95 blocks away)" */
    String where(CityEvent e, Player p) {
        if (!e.hasPlace) {
            return plugin.msg().get("events.no-place");
        }
        String dist = "";
        if (p != null && p.getWorld().getName().equals(e.world)) {
            Location l = p.getLocation();
            dist = plugin.msg().get("events.distance", "blocks",
                    Math.round(Math.sqrt(Math.pow(l.getX() - e.x, 2) + Math.pow(l.getZ() - e.z, 2))));
        }
        return plugin.msg().get("events.place", "x", Math.round(e.x), "y", Math.round(e.y), "z", Math.round(e.z),
                "world", e.world, "distance", dist);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            boolean changed = false;
            for (CityEvent e : events.values()) {
                if (e.tellProposer && p.getUniqueId().equals(e.proposer)) {
                    plugin.msg().send(p, e.status == Status.APPROVED ? "events.approved-you" : "events.rejected-you",
                            "name", e.name, "when", EventTime.format(e.start, zone));
                    e.tellProposer = false;
                    changed = true;
                }
            }
            if (changed) {
                save();
            }
            int waiting = pending().size();
            if (waiting > 0 && p.hasPermission(ADMIN)) {
                plugin.msg().send(p, "events.waiting", "count", waiting);
            }
            long now = System.currentTimeMillis();
            for (CityEvent e : upcoming()) {
                if (e.live(now) && e.remind.contains(p.getUniqueId())) {
                    plugin.msg().send(p, "events.reminder-now", "name", e.name, "where", where(e, p),
                            "until", EventTime.clock(e.end(), zone));
                }
            }
        }, 60L);
    }

    // ------------------------------------------------------------------ proposing (a few questions in chat)

    public void startProposal(Player p) {
        if (!p.hasPermission(PROPOSE)) {
            plugin.msg().send(p, "general.no-permission");
            return;
        }
        long open = pending().stream().filter(e -> p.getUniqueId().equals(e.proposer)).count();
        if (open >= maxPending && !p.hasPermission(ADMIN)) {
            plugin.msg().send(p, "events.too-many", "max", maxPending);
            return;
        }
        if (p.isConversing()) {
            return;
        }
        p.closeInventory();
        Conversation c = new ConversationFactory(plugin)
                .withModality(true)
                .withLocalEcho(true)
                .withEscapeSequence("cancel")
                .withTimeout(300)
                .withFirstPrompt(new NamePrompt())
                .addConversationAbandonedListener(this::abandoned)
                .buildConversation(p);
        c.begin();
    }

    private void abandoned(ConversationAbandonedEvent event) {
        if (!event.gracefulExit() && event.getContext().getForWhom() instanceof Player p) {
            plugin.msg().send(p, "events.propose-stopped");
        }
    }

    private String q(String key, Object... args) {
        return plugin.msg().get("events." + key, args);
    }

    private final class NamePrompt extends StringPrompt {
        @Override
        public String getPromptText(ConversationContext c) {
            return q("ask-name");
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            String name = input == null ? "" : input.trim();
            if (name.length() < 3 || name.length() > 40) {
                c.getForWhom().sendRawMessage(q("bad-name"));
                return this;
            }
            c.setSessionData("name", name);
            return new DescriptionPrompt();
        }
    }

    private final class DescriptionPrompt extends StringPrompt {
        @Override
        public String getPromptText(ConversationContext c) {
            return q("ask-description");
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            String d = input == null ? "" : input.trim();
            if (d.equals("-")) {
                d = "";
            }
            if (d.length() > 150) {
                c.getForWhom().sendRawMessage(q("bad-description"));
                return this;
            }
            c.setSessionData("description", d);
            return new WhenPrompt();
        }
    }

    private final class WhenPrompt extends StringPrompt {
        @Override
        public String getPromptText(ConversationContext c) {
            return q("ask-when", "now", EventTime.format(System.currentTimeMillis(), zone));
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            ZonedDateTime now = ZonedDateTime.now(zone);
            ZonedDateTime when = EventTime.parse(input, now);
            if (when == null) {
                c.getForWhom().sendRawMessage(q("bad-when"));
                return this;
            }
            if (when.isBefore(now.minusMinutes(1)) || when.isAfter(now.plusDays(maxDaysAhead))) {
                c.getForWhom().sendRawMessage(q("bad-when-range", "days", maxDaysAhead));
                return this;
            }
            c.setSessionData("start", when.toInstant().toEpochMilli());
            return new LengthPrompt();
        }
    }

    private final class LengthPrompt extends StringPrompt {
        @Override
        public String getPromptText(ConversationContext c) {
            return q("ask-length");
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            int minutes;
            try {
                String s = input.trim().toLowerCase(java.util.Locale.ROOT).replace(" ", "");
                if (s.endsWith("h") || s.endsWith("u") || s.endsWith("hours") || s.endsWith("uur")) {
                    minutes = (int) Math.round(Double.parseDouble(s.replaceAll("[a-z]+$", "").replace(',', '.')) * 60);
                } else {
                    minutes = Integer.parseInt(s.replaceAll("(min|m|minutes)$", ""));
                }
            } catch (RuntimeException e) {
                c.getForWhom().sendRawMessage(q("bad-length"));
                return this;
            }
            if (minutes < 5 || minutes > 720) {
                c.getForWhom().sendRawMessage(q("bad-length"));
                return this;
            }
            c.setSessionData("minutes", minutes);
            return new PlacePrompt();
        }
    }

    private final class PlacePrompt extends StringPrompt {
        @Override
        public String getPromptText(ConversationContext c) {
            return q("ask-place");
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            String s = input == null ? "" : input.trim().toLowerCase(java.util.Locale.ROOT);
            if (s.equals("here") || s.equals("hier")) {
                if (c.getForWhom() instanceof Player p) {
                    Location l = p.getLocation();
                    c.setSessionData("world", l.getWorld().getName());
                    c.setSessionData("x", l.getX());
                    c.setSessionData("y", l.getY());
                    c.setSessionData("z", l.getZ());
                }
            } else if (!s.equals("none") && !s.equals("geen") && !s.equals("-")) {
                c.getForWhom().sendRawMessage(q("bad-place"));
                return this;
            }
            return new ConfirmPrompt();
        }
    }

    private final class ConfirmPrompt extends StringPrompt {
        @Override
        public String getPromptText(ConversationContext c) {
            long start = (Long) c.getSessionData("start");
            int minutes = (Integer) c.getSessionData("minutes");
            Object world = c.getSessionData("world");
            String place = world == null ? q("no-place")
                    : q("place", "x", Math.round((Double) c.getSessionData("x")), "y", Math.round((Double) c.getSessionData("y")),
                    "z", Math.round((Double) c.getSessionData("z")), "world", world, "distance", "");
            return q("ask-confirm", "name", c.getSessionData("name"), "when", EventTime.format(start, zone),
                    "until", EventTime.clock(start + minutes * 60_000L, zone), "where", place,
                    "description", String.valueOf(c.getSessionData("description")));
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            String s = input == null ? "" : input.trim().toLowerCase(java.util.Locale.ROOT);
            if (s.equals("no") || s.equals("nee")) {
                c.getForWhom().sendRawMessage(q("propose-stopped"));
                return Prompt.END_OF_CONVERSATION;
            }
            if (!s.equals("yes") && !s.equals("ja") && !s.equals("y") && !s.equals("j")) {
                c.getForWhom().sendRawMessage(q("bad-confirm"));
                return this;
            }
            if (c.getForWhom() instanceof Player p) {
                create(p, c);
            }
            return Prompt.END_OF_CONVERSATION;
        }
    }

    private void create(Player p, ConversationContext c) {
        CityEvent e = new CityEvent(nextId++, p.getUniqueId(), p.getName());
        e.name = (String) c.getSessionData("name");
        e.description = (String) c.getSessionData("description");
        e.start = (Long) c.getSessionData("start");
        e.minutes = (Integer) c.getSessionData("minutes");
        Object world = c.getSessionData("world");
        e.hasPlace = world != null;
        if (e.hasPlace) {
            e.world = (String) world;
            e.x = (Double) c.getSessionData("x");
            e.y = (Double) c.getSessionData("y");
            e.z = (Double) c.getSessionData("z");
        }
        e.reward = defaultReward;
        boolean staff = p.hasPermission(ADMIN);
        e.status = staff ? Status.APPROVED : Status.PENDING;
        events.put(e.id, e);
        save();
        if (staff) {
            plugin.msg().send(p, "events.added", "name", e.name, "when", EventTime.format(e.start, zone));
            return;
        }
        plugin.msg().send(p, "events.proposed", "name", e.name);
        for (Player staffMember : Bukkit.getOnlinePlayers()) {
            if (staffMember.hasPermission(ADMIN) && !staffMember.equals(p)) {
                plugin.msg().send(staffMember, "events.new-proposal", "player", p.getName(), "name", e.name,
                        "when", EventTime.format(e.start, zone));
            }
        }
    }

    // ------------------------------------------------------------------ menus

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof EventMenu menu)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player p && event.getClickedInventory() == event.getView().getTopInventory()) {
            menu.click(plugin, this, p, event.getSlot(), event.getClick());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof EventMenu) {
            event.setCancelled(true);
        }
    }

    public void open(Player p) {
        EventMenu.open(plugin, this, p, EventMenu.Page.CALENDAR);
    }
}
