package nl.jamie1408g.lumina.community;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.command.Cmd;
import nl.jamie1408g.lumina.util.Menus;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.conversations.Conversation;
import org.bukkit.conversations.ConversationAbandonedEvent;
import org.bukkit.conversations.ConversationContext;
import org.bukkit.conversations.ConversationFactory;
import org.bukkit.conversations.Prompt;
import org.bukkit.conversations.StringPrompt;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The community area: players post their fan art (a map in their hand: map art) and their builds
 * and projects (the place they stand), staff approve them, and everyone can see them.
 * <ul>
 *     <li>Approved fan art hangs in the gallery's item frames (staff mark them with
 *     /lumina gallery frame), named "title - by author".</li>
 *     <li>Approved builds are listed in the menu with the way there; players like them.</li>
 *     <li>An approved post earns its author LumiCoins (gallery.reward, 10 unless changed).</li>
 * </ul>
 * Opened with /gallery or a [Gallery] sign.
 */
public final class Gallery implements Listener {

    public enum Kind { ART, BUILD }

    public static final class Post {
        int id;
        Kind kind;
        UUID author;
        String authorName;
        String title;
        String text = "";
        boolean approved;
        long created;
        String world;
        double x, y, z;
        ItemStack map;
        /** Where the art hangs: world;x;y;z of the frame, or null. */
        String frame;
        final Set<UUID> likes = new LinkedHashSet<>();
    }

    private final LuminaPlugin plugin;
    private final File file;
    private final Map<Integer, Post> posts = new LinkedHashMap<>();
    /** Gallery frames, in the order they were marked: world;x;y;z;face. */
    private final List<String> frames = new ArrayList<>();
    private final org.bukkit.NamespacedKey frameKey;
    private int nextId = 1;

    public Gallery(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "gallery.yml");
        this.frameKey = new org.bukkit.NamespacedKey(plugin, "gallery_frame");
    }

    // ------------------------------------------------------------ data

    public void load() {
        posts.clear();
        frames.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        nextId = y.getInt("next-id", 1);
        frames.addAll(y.getStringList("frames"));
        ConfigurationSection s = y.getConfigurationSection("posts");
        if (s == null) {
            return;
        }
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            if (c == null) {
                continue;
            }
            try {
                Post p = new Post();
                p.id = Integer.parseInt(k);
                p.kind = Kind.valueOf(c.getString("kind", "BUILD"));
                p.author = UUID.fromString(c.getString("author", ""));
                p.authorName = c.getString("author-name", "?");
                p.title = c.getString("title", "?");
                p.text = c.getString("text", "");
                p.approved = c.getBoolean("approved");
                p.created = c.getLong("created");
                p.world = c.getString("world");
                p.x = c.getDouble("x");
                p.y = c.getDouble("y");
                p.z = c.getDouble("z");
                p.map = c.getItemStack("map");
                p.frame = c.getString("frame");
                for (String u : c.getStringList("likes")) {
                    p.likes.add(UUID.fromString(u));
                }
                posts.put(p.id, p);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("gallery.yml: post " + k + " skipped: " + e.getMessage());
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-id", nextId);
        y.set("frames", frames);
        for (Post p : posts.values()) {
            String k = "posts." + p.id + ".";
            y.set(k + "kind", p.kind.name());
            y.set(k + "author", p.author.toString());
            y.set(k + "author-name", p.authorName);
            y.set(k + "title", p.title);
            y.set(k + "text", p.text);
            y.set(k + "approved", p.approved);
            y.set(k + "created", p.created);
            y.set(k + "world", p.world);
            y.set(k + "x", p.x);
            y.set(k + "y", p.y);
            y.set(k + "z", p.z);
            y.set(k + "map", p.map);
            y.set(k + "frame", p.frame);
            List<String> likes = new ArrayList<>();
            for (UUID u : p.likes) {
                likes.add(u.toString());
            }
            y.set(k + "likes", likes);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't save gallery.yml", e);
        }
    }

    private long reward() {
        return Money.fromDouble(plugin.getConfig().getDouble("gallery.reward", 10));
    }

    private int maxPending() {
        return Math.max(1, plugin.getConfig().getInt("gallery.max-pending", 3));
    }

    List<Post> list(Kind kind, boolean approved) {
        List<Post> out = new ArrayList<>();
        for (Post p : posts.values()) {
            if (p.kind == kind && p.approved == approved) {
                out.add(p);
            }
        }
        out.sort(approved ? Comparator.comparingInt((Post p) -> -p.likes.size()).thenComparingLong(p -> -p.created)
                : Comparator.comparingLong(p -> p.created));
        return out;
    }

    List<Post> pending() {
        List<Post> out = new ArrayList<>();
        for (Post p : posts.values()) {
            if (!p.approved) {
                out.add(p);
            }
        }
        out.sort(Comparator.comparingLong(p -> p.created));
        return out;
    }

    Post get(int id) {
        return posts.get(id);
    }

    boolean isStaff(Player p) {
        return p.hasPermission("lumina.admin.gallery");
    }

    // ------------------------------------------------------------ posting

    void startPost(Player p, Kind kind) {
        if (p.isConversing()) {
            return;
        }
        long open = posts.values().stream().filter(x -> !x.approved && x.author.equals(p.getUniqueId())).count();
        if (open >= maxPending()) {
            plugin.msg().send(p, "gallery.too-many", "max", maxPending());
            return;
        }
        ItemStack map = null;
        if (kind == Kind.ART) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType() != Material.FILLED_MAP) {
                plugin.msg().send(p, "gallery.hold-map");
                return;
            }
            map = hand.clone();
            map.setAmount(1);
        }
        p.closeInventory();
        Location at = p.getLocation();
        ItemStack finalMap = map;
        Conversation c = new ConversationFactory(plugin)
                .withModality(true)
                .withLocalEcho(true)
                .withEscapeSequence("cancel")
                .withTimeout(300)
                .withFirstPrompt(new TitlePrompt(kind, at, finalMap))
                .addConversationAbandonedListener(this::abandoned)
                .buildConversation(p);
        c.begin();
    }

    private void abandoned(ConversationAbandonedEvent event) {
        if (!event.gracefulExit() && event.getContext().getForWhom() instanceof Player p) {
            plugin.msg().send(p, "gallery.post-stopped");
        }
    }

    private final class TitlePrompt extends StringPrompt {
        private final Kind kind;
        private final Location at;
        private final ItemStack map;

        TitlePrompt(Kind kind, Location at, ItemStack map) {
            this.kind = kind;
            this.at = at;
            this.map = map;
        }

        @Override
        public String getPromptText(ConversationContext c) {
            return plugin.msg().get(kind == Kind.ART ? "gallery.ask-title-art" : "gallery.ask-title-build");
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            String title = Menus.clean(input);
            if (title.length() < 2 || title.length() > 32) {
                c.getForWhom().sendRawMessage(plugin.msg().get("gallery.bad-title"));
                return this;
            }
            c.setSessionData("title", title);
            return kind == Kind.BUILD ? new TextPrompt(at) : finish(c, kind, at, map, "");
        }
    }

    private final class TextPrompt extends StringPrompt {
        private final Location at;

        TextPrompt(Location at) {
            this.at = at;
        }

        @Override
        public String getPromptText(ConversationContext c) {
            return plugin.msg().get("gallery.ask-text");
        }

        @Override
        public Prompt acceptInput(ConversationContext c, String input) {
            String text = Menus.clean(input);
            if (text.equals("-")) {
                text = "";
            }
            if (text.length() > 120) {
                c.getForWhom().sendRawMessage(plugin.msg().get("gallery.bad-text"));
                return this;
            }
            return finish(c, Kind.BUILD, at, null, text);
        }
    }

    private Prompt finish(ConversationContext c, Kind kind, Location at, ItemStack map, String text) {
        if (!(c.getForWhom() instanceof Player p)) {
            return Prompt.END_OF_CONVERSATION;
        }
        Post post = new Post();
        post.id = nextId++;
        post.kind = kind;
        post.author = p.getUniqueId();
        post.authorName = p.getName();
        post.title = (String) c.getSessionData("title");
        post.text = text;
        post.created = System.currentTimeMillis();
        post.world = at.getWorld() == null ? null : at.getWorld().getName();
        post.x = at.getX();
        post.y = at.getY();
        post.z = at.getZ();
        post.map = map;
        posts.put(post.id, post);
        save();
        plugin.msg().send(p, "gallery.posted", "title", post.title);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (isStaff(staff)) {
                plugin.msg().send(staff, "gallery.staff-new", "player", p.getName(), "title", post.title);
            }
        }
        return Prompt.END_OF_CONVERSATION;
    }

    // ------------------------------------------------------------ staff

    void approve(Player staff, Post post) {
        if (post.approved) {
            return;
        }
        post.approved = true;
        if (post.kind == Kind.ART) {
            hang(post);
        }
        save();
        long reward = reward();
        if (reward > 0) {
            plugin.economy().deposit(post.author, reward, "gallery post " + post.id);
            plugin.storage().markDirty();
        }
        Player author = Bukkit.getPlayer(post.author);
        if (author != null) {
            plugin.msg().send(author, "gallery.approved", "title", post.title, "reward", Money.format(reward));
        }
        plugin.msg().send(staff, "gallery.staff-approved", "title", post.title,
                "where", post.kind == Kind.ART && post.frame == null ? plugin.msg().get("gallery.no-frame") : "");
    }

    void remove(Player by, Post post) {
        posts.remove(post.id);
        if (post.frame != null) {
            ItemFrame f = frameAt(post.frame);
            if (f != null) {
                f.setItem(null);
            }
        }
        save();
        plugin.msg().send(by, "gallery.removed", "title", post.title);
        Player author = Bukkit.getPlayer(post.author);
        if (author != null && !author.equals(by)) {
            plugin.msg().send(author, post.approved ? "gallery.taken-down" : "gallery.rejected", "title", post.title);
        }
        fillFrames();
    }

    void like(Player p, Post post) {
        if (p.getUniqueId().equals(post.author)) {
            plugin.msg().actionBar(p, "gallery.own-post");
            return;
        }
        if (!post.likes.add(p.getUniqueId())) {
            post.likes.remove(p.getUniqueId());
            plugin.msg().actionBar(p, "gallery.unliked", "title", post.title);
        } else {
            plugin.msg().actionBar(p, "gallery.liked", "title", post.title);
        }
        save();
    }

    void showWay(Player p, Post post) {
        boolean same = post.world != null && p.getWorld().getName().equals(post.world);
        plugin.msg().send(p, "gallery.way", "title", post.title, "author", post.authorName,
                "x", Math.round(post.x), "y", Math.round(post.y), "z", Math.round(post.z),
                "distance", same ? Cmd.distance(Math.round(Math.hypot(p.getLocation().getX() - post.x, p.getLocation().getZ() - post.z))) : "-",
                "direction", same ? Cmd.compass(p.getLocation().getX(), p.getLocation().getZ(), post.x, post.z) : "-");
        if (same) {
            p.setCompassTarget(new Location(p.getWorld(), post.x, post.y, post.z));
        }
    }

    /** Where a piece of fan art hangs (its frame), with the compass pointing there. */
    void showArt(Player p, Post post) {
        if (post.frame == null) {
            plugin.msg().send(p, "gallery.art-not-hung", "title", post.title);
            return;
        }
        String[] k = post.frame.split(";");
        boolean same = p.getWorld().getName().equals(k[0]);
        int x = Integer.parseInt(k[1]), y = Integer.parseInt(k[2]), z = Integer.parseInt(k[3]);
        plugin.msg().send(p, "gallery.art-where", "title", post.title, "author", post.authorName, "x", x, "y", y, "z", z,
                "distance", same ? Cmd.distance(Math.round(Math.hypot(p.getLocation().getX() - x, p.getLocation().getZ() - z))) : "-",
                "direction", same ? Cmd.compass(p.getLocation().getX(), p.getLocation().getZ(), x, z) : "-");
        if (same) {
            p.setCompassTarget(new Location(p.getWorld(), x, y, z));
        }
    }

    // ------------------------------------------------------------ frames

    private static String key(Entity e) {
        Location l = e.getLocation();
        return l.getWorld().getName() + ";" + l.getBlockX() + ";" + l.getBlockY() + ";" + l.getBlockZ();
    }

    private ItemFrame frameAt(String key) {
        String[] p = key.split(";");
        World w = Bukkit.getWorld(p[0]);
        if (w == null) {
            return null;
        }
        Location l = new Location(w, Integer.parseInt(p[1]) + 0.5, Integer.parseInt(p[2]) + 0.5, Integer.parseInt(p[3]) + 0.5);
        if (!w.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) {
            return null;
        }
        for (Entity e : w.getNearbyEntities(l, 0.6, 0.6, 0.6)) {
            if (e instanceof ItemFrame f && key(f).equals(key)) {
                return f;
            }
        }
        return null;
    }

    /** /lumina gallery frame: the item frame staff look at becomes a gallery frame. */
    public void markFrame(Player staff, boolean add) {
        RayTraceResult hit = staff.getWorld().rayTraceEntities(staff.getEyeLocation(), staff.getEyeLocation().getDirection(), 6, 0.2,
                e -> e instanceof ItemFrame);
        if (hit == null || !(hit.getHitEntity() instanceof ItemFrame f)) {
            plugin.msg().send(staff, "gallery.look-frame");
            return;
        }
        String k = key(f);
        if (add) {
            if (!frames.contains(k)) {
                frames.add(k);
            }
            f.getPersistentDataContainer().set(frameKey, PersistentDataType.BYTE, (byte) 1);
            f.setFixed(true);
            f.setInvulnerable(true);
            save();
            fillFrames();
            plugin.msg().send(staff, "gallery.frame-added", "count", frames.size());
        } else {
            frames.remove(k);
            f.getPersistentDataContainer().remove(frameKey);
            f.setFixed(false);
            f.setInvulnerable(false);
            for (Post p : posts.values()) {
                if (k.equals(p.frame)) {
                    p.frame = null;
                    f.setItem(null);
                }
            }
            save();
            fillFrames();
            plugin.msg().send(staff, "gallery.frame-removed", "count", frames.size());
        }
    }

    public int frameCount() {
        return frames.size();
    }

    private void hang(Post post) {
        Set<String> used = new LinkedHashSet<>();
        for (Post p : posts.values()) {
            if (p.frame != null) {
                used.add(p.frame);
            }
        }
        for (String k : frames) {
            if (used.contains(k)) {
                continue;
            }
            ItemFrame f = frameAt(k);
            if (f == null) {
                continue;
            }
            ItemStack art = post.map == null ? null : post.map.clone();
            if (art == null) {
                return;
            }
            ItemMeta meta = art.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(Msg.color(plugin.msg().get("gallery.art-name", "title", post.title, "author", post.authorName)));
                art.setItemMeta(meta);
            }
            f.setItem(art, false);
            post.frame = k;
            return;
        }
    }

    /** Puts approved art that has no frame yet into free frames (after frames were added or freed). */
    private void fillFrames() {
        boolean changed = false;
        for (Post p : list(Kind.ART, true)) {
            if (p.frame == null) {
                hang(p);
                changed |= p.frame != null;
            }
        }
        if (changed) {
            save();
        }
    }

    private boolean isGalleryFrame(Entity e) {
        return e instanceof ItemFrame && e.getPersistentDataContainer().has(frameKey, PersistentDataType.BYTE);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFrameClick(PlayerInteractEntityEvent event) {
        if (!isGalleryFrame(event.getRightClicked())) {
            return;
        }
        event.setCancelled(true); // nobody turns or takes the art
        String k = key(event.getRightClicked());
        for (Post p : posts.values()) {
            if (k.equals(p.frame)) {
                plugin.msg().actionBar(event.getPlayer(), "gallery.art-bar", "title", p.title, "author", p.authorName,
                        "likes", p.likes.size());
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFrameHit(EntityDamageByEntityEvent event) {
        if (isGalleryFrame(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFrameBreak(HangingBreakEvent event) {
        if (isGalleryFrame(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------ signs and menu

    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        if (!Msg.strip(event.getLine(0)).trim().equalsIgnoreCase("[gallery]")) {
            return;
        }
        if (!event.getPlayer().hasPermission("lumina.admin.signs")) {
            event.setCancelled(true);
            plugin.msg().send(event.getPlayer(), "signs.no-permission");
            return;
        }
        event.setLine(0, Msg.color("&d&l[Gallery]"));
        event.setLine(1, Msg.color("&0" + plugin.msg().get("gallery.sign-1")));
        event.setLine(2, Msg.color("&0" + plugin.msg().get("gallery.sign-2")));
        event.setLine(3, Msg.color("&8" + plugin.msg().get("gallery.sign-3")));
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
        if (!Msg.strip(sign.getSide(Side.FRONT).getLine(0)).trim().equalsIgnoreCase("[gallery]")) {
            return;
        }
        event.setCancelled(true);
        open(event.getPlayer());
    }

    public void open(Player p) {
        GalleryMenu.open(plugin, this, p, GalleryMenu.Page.BUILDS);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof GalleryMenu menu)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player p && event.getClickedInventory() == event.getView().getTopInventory()) {
            menu.click(plugin, this, p, event.getSlot(), event.getClick());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof GalleryMenu) {
            event.setCancelled(true);
        }
    }

    static String when(long t) {
        return java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.of("Europe/Amsterdam"))
                .format(java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH));
    }
}
