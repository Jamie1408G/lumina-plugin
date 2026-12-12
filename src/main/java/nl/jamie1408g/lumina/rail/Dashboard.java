package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.network.Line;
import nl.jamie1408g.lumina.network.Station;
import nl.jamie1408g.lumina.rail.core.Itinerary.Stop;
import nl.jamie1408g.lumina.rail.core.RailNetwork;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Depot;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Platform;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Rail;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Route;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Side;
import nl.jamie1408g.lumina.rail.core.RailNetwork.Siding;
import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.rail.core.TrainSpec;
import nl.jamie1408g.lumina.rail.core.Vec3;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The Railway Dashboard, like the MTR mod's: chest menus to set up platforms (station, side, PSDs,
 * stop time), routes (the platforms of one direction of a line) and depots (which routes, how often,
 * which train), and to see the trains that are running. Opened with /railway.
 */
public final class Dashboard implements Listener {

    private final RailService rail;
    /** The train type each player is changing in the settings menu (default: the depots' default). */
    private final Map<java.util.UUID, String> settingsTrain = new HashMap<>();

    public Dashboard(RailService rail) {
        this.rail = rail;
    }

    // ------------------------------------------------------------ a small menu framework

    private static final class Menu implements InventoryHolder {
        final Map<Integer, Consumer<InventoryClickEvent>> buttons = new HashMap<>();
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private Menu menu(String title, int rows) {
        Menu m = new Menu();
        m.inventory = Bukkit.createInventory(m, rows * 9, Msg.color(title));
        return m;
    }

    private static ItemStack icon(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Msg.color("&r" + name));
            List<String> lines = new ArrayList<>();
            for (String l : lore) {
                for (String part : l.split("\n")) {
                    lines.add(Msg.color("&7" + part));
                }
            }
            meta.setLore(lines);
            meta.addItemFlags(ItemFlag.values());
            item.setItemMeta(meta);
        }
        return item;
    }

    private void button(Menu m, int slot, ItemStack icon, Consumer<InventoryClickEvent> action) {
        m.inventory.setItem(slot, icon);
        m.buttons.put(slot, action);
    }

    private void back(Menu m, int slot, Consumer<Player> to) {
        button(m, slot, icon(Material.ARROW, rail.t("ui-back")), e -> to.accept((Player) e.getWhoClicked()));
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu m)) {
            return;
        }
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getInventory()) {
            return;
        }
        Consumer<InventoryClickEvent> action = m.buttons.get(e.getRawSlot());
        if (action != null) {
            Player p = (Player) e.getWhoClicked();
            Bukkit.getScheduler().runTask(rail.plugin(), () -> {
                if (p.isOnline()) {
                    action.accept(e);
                }
            });
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) {
            e.setCancelled(true);
        }
    }

    private boolean allowed(Player p) {
        if (!p.hasPermission("lumina.admin.rail")) {
            rail.plugin().msg().send(p, "general.no-permission");
            return false;
        }
        return true;
    }

    /** Pages of items: fills slots 0..44, with page buttons at the bottom. */
    private <T> void paged(Menu m, List<T> items, int page, java.util.function.Function<T, ItemStack> icon,
                           java.util.function.BiConsumer<T, InventoryClickEvent> click, Consumer<Integer> open) {
        int per = 45;
        int pages = Math.max(1, (items.size() + per - 1) / per);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = 0; i < per && page * per + i < items.size(); i++) {
            T t = items.get(page * per + i);
            button(m, i, icon.apply(t), e -> click.accept(t, e));
        }
        final int pg = page;
        if (page > 0) {
            button(m, 45, icon(Material.SPECTRAL_ARROW, rail.t("ui-previous")), e -> open.accept(pg - 1));
        }
        if (page < pages - 1) {
            button(m, 53, icon(Material.SPECTRAL_ARROW, rail.t("ui-next")), e -> open.accept(pg + 1));
        }
    }

    // ------------------------------------------------------------ main

    public void open(Player p) {
        if (!allowed(p)) {
            return;
        }
        RailNetwork net = rail.network();
        Menu m = menu(rail.t("ui-title"), 3);
        long running = rail.simulator().trains().stream().filter(t -> t.state() != Train.State.PARKED).count();
        button(m, 10, icon(Material.LIGHT_BLUE_CONCRETE, rail.t("ui-platforms"), rail.t("ui-platforms-lore", "count", net.platforms().size())),
                e -> platforms(p, 0));
        button(m, 11, icon(Material.MAP, rail.t("ui-routes"), rail.t("ui-routes-lore", "count", net.routes().size())),
                e -> routes(p, 0));
        button(m, 12, icon(Material.MINECART, rail.t("ui-depots"), rail.t("ui-depots-lore", "count", net.depots().size())),
                e -> depots(p, 0));
        button(m, 13, icon(Material.CLOCK, rail.t("ui-trains"), rail.t("ui-trains-lore", "count", running,
                "parked", rail.simulator().trains().size() - running)), e -> trains(p, 0));
        button(m, 14, icon(Material.COMPARATOR, rail.t("ui-settings"), rail.t("ui-settings-lore")), e -> settings(p));
        button(m, 15, icon(Material.BLAZE_ROD, rail.t("ui-get-tool"), rail.t("ui-get-tool-lore")), e -> {
            rail.tool().give(p);
            p.closeInventory();
        });
        button(m, 16, icon(Material.OAK_SIGN, rail.t("ui-help"), rail.t("ui-help-lore")), e -> {
            p.closeInventory();
            rail.plugin().msg().line(p, "rail.help");
        });
        button(m, 22, icon(Material.GLOW_ITEM_FRAME, rail.t("ui-pids"), rail.t("ui-pids-lore", "count", rail.pids().boards().size())),
                e -> boards(p, 0));
        p.openInventory(m.inventory);
    }

    // ------------------------------------------------------------ departure boards (PIDS)

    public void boards(Player p, int page) {
        Menu m = menu(rail.t("ui-pids"), 6);
        List<PidsManager.Board> list = new ArrayList<>(rail.pids().boards());
        list.sort((a, b) -> a.station.compareToIgnoreCase(b.station));
        paged(m, list, page, b -> icon(Material.GLOW_ITEM_FRAME, rail.t("ui-board-name", "id", b.id, "station",
                        b.station + " " + rail.stationName(b.station)), rail.t("ui-board-lore", "what", shows(b),
                        "x", Math.round(b.x), "y", Math.round(b.y), "z", Math.round(b.z))),
                (b, e) -> openBoard(p, b), pg -> boards(p, pg));
        back(m, 49, this::open);
        p.openInventory(m.inventory);
    }

    /** What a board shows: the whole station, or a platform and where its trains go. */
    private String shows(PidsManager.Board b) {
        if (b.platforms.isEmpty()) {
            return rail.t("ui-board-whole");
        }
        List<String> out = new ArrayList<>();
        for (long id : b.platforms) {
            Platform pl = rail.network().platform(id);
            if (pl != null) {
                String to = rail.pids().towards(pl);
                out.add(rail.platformLabel(pl) + (to.isEmpty() ? "" : " \u00b7 " + Msg.strip(rail.t("pids-towards", "dest", to))));
            }
        }
        return out.isEmpty() ? rail.t("ui-board-whole") : String.join(", ", out);
    }

    public void openBoard(Player p, PidsManager.Board b) {
        if (!allowed(p)) {
            return;
        }
        Menu m = menu(rail.t("ui-board-name", "id", b.id, "station", b.station), 3);
        button(m, 10, icon(Material.COMPASS, rail.t("ui-board-shows", "what", shows(b)), rail.t("ui-board-shows-lore")), e -> {
            // whole station -> each platform of the station in turn -> whole station
            List<Platform> options = rail.network().platformsOf(b.station);
            int at = -1;
            if (!b.platforms.isEmpty()) {
                for (int i = 0; i < options.size(); i++) {
                    if (options.get(i).railId == b.platforms.get(0)) {
                        at = i;
                    }
                }
            }
            b.platforms.clear();
            if (at + 1 < options.size()) {
                b.platforms.add(options.get(at + 1).railId);
            }
            rail.pids().changed(b);
            openBoard(p, b);
        });
        button(m, 11, icon(Material.PAPER, rail.t("ui-board-rows", "rows", b.rows), rail.t("ui-plus-minus-lore", "step", "1")), e -> {
            b.rows = Math.max(1, Math.min(8, b.rows + (e.isRightClick() ? -1 : 1)));
            rail.pids().changed(b);
            openBoard(p, b);
        });
        button(m, 12, icon(Material.SPYGLASS, rail.t("ui-board-width", "width", b.width), rail.t("ui-plus-minus-lore", "step", "0.5")), e -> {
            b.width = Math.max(1.5, Math.min(6, b.width + (e.isRightClick() ? -0.5 : 0.5)));
            rail.pids().changed(b);
            openBoard(p, b);
        });
        button(m, 15, icon(Material.ENDER_PEARL, rail.t("ui-teleport")), e -> {
            World w = Bukkit.getWorld(b.world);
            if (w != null) {
                p.closeInventory();
                // a couple of blocks in front of the board, looking at it
                double rad = Math.toRadians(b.yaw);
                double fx = -Math.sin(rad), fz = Math.cos(rad);
                p.teleport(new Location(w, b.x + fx * 2.5, b.y - 1.2, b.z + fz * 2.5, b.yaw + 180, 0));
            }
        });
        button(m, 16, icon(Material.LAVA_BUCKET, rail.t("ui-delete"), rail.t("ui-delete-lore")), e -> {
            if (e.getClick() == ClickType.SHIFT_LEFT || e.getClick() == ClickType.SHIFT_RIGHT) {
                rail.pids().remove(b);
                boards(p, 0);
            }
        });
        back(m, 22, pp -> boards(pp, 0));
        p.openInventory(m.inventory);
    }

    // ------------------------------------------------------------ settings

    /** Settings that can be changed in the game: how far trains, rails, PSDs and PIDS are drawn, and how
     *  far the drawn rails stick out of the ground. */
    public void settings(Player p) {
        if (!allowed(p)) {
            return;
        }
        Menu m = menu(rail.t("ui-settings-title"), 4);
        Material[] icons = {Material.MINECART, Material.RAIL, Material.GLASS_PANE, Material.OAK_SIGN, Material.SPYGLASS};
        String[] names = {"trains", "rails", "psds", "pids", "detail"};
        for (int i = 0; i < RailService.GAME_SETTINGS.length; i++) {
            String[] s = RailService.GAME_SETTINGS[i];
            String key = s[0];
            double def = Double.parseDouble(s[1]), min = Double.parseDouble(s[2]), max = Double.parseDouble(s[3]);
            int value = (int) Math.round(rail.setting(key, def));
            String where = rail.settingChanged(key) ? rail.t("ui-setting-in-game") : rail.t("ui-setting-from-file");
            button(m, 10 + i, icon(icons[i], rail.t("ui-view-" + names[i], "blocks", value),
                    rail.t("ui-view-" + names[i] + "-lore"), rail.t("ui-view-step-lore"), where), e -> {
                int step = e.isShiftClick() ? 64 : 16;
                double next = Math.max(min, Math.min(max, value + (e.isRightClick() ? -step : step)));
                rail.changeSetting(key, next);
                settings(p);
            });
        }
        // how far the drawn rails stick out of the ground (the trains go up and down with them)
        RailRenderer track = rail.track();
        int px = (int) Math.round((track.railTop() + track.lift()) * 16);
        String trackWhere = rail.settingChanged("rails.draw.lift") ? rail.t("ui-setting-in-game") : rail.t("ui-setting-from-file");
        button(m, 15, icon(Material.GRAVEL, rail.t("ui-track-height", "px", px), rail.t("ui-track-height-lore"),
                rail.t("ui-track-height-step-lore"), trackWhere), e -> {
            int next = Math.max(1, Math.min(16, px + (e.isRightClick() ? -1 : 1)));
            rail.changeSetting("rails.draw.lift", next / 16.0 - track.railTop());
            settings(p);
        });
        // trains behind walls, in tunnels or under the ground not drawn (like the MTR mod)
        boolean hideUnseen = rail.hideUnseenTrains();
        String hideWhere = rail.settingChanged("hide-unseen-trains") ? rail.t("ui-setting-in-game") : rail.t("ui-setting-from-file");
        button(m, 25, icon(hideUnseen ? Material.ENDER_EYE : Material.ENDER_PEARL,
                rail.t(hideUnseen ? "ui-hide-unseen-on" : "ui-hide-unseen-off"), rail.t("ui-hide-unseen-lore"), hideWhere), e -> {
            rail.changeSetting("hide-unseen-trains", hideUnseen ? 0 : 1);
            settings(p);
        });
        button(m, 16, icon(Material.WATER_BUCKET, rail.t("ui-settings-reset"), rail.t("ui-settings-reset-lore")), e -> {
            rail.resetSettings();
            settings(p);
        });
        // how the trains drive (the train type the depots use by default)
        List<String> ids = new ArrayList<>(rail.specs().keySet());
        String chosen = settingsTrain.getOrDefault(p.getUniqueId(), rail.defaultSpecId());
        if (!ids.contains(chosen)) {
            chosen = rail.defaultSpecId();
        }
        TrainSpec spec = rail.spec(chosen);
        String k = "trains." + spec.id + ".";
        // which train type the buttons in this row change: every train has its own values
        int at = Math.max(0, ids.indexOf(spec.id));
        button(m, 18, icon(Material.NAME_TAG, rail.t("ui-train-pick", "train", spec.name),
                rail.t("ui-train-pick-lore", "number", at + 1, "count", ids.size())), e -> {
            int next = Math.floorMod(at + (e.isRightClick() ? -1 : 1), ids.size());
            settingsTrain.put(p.getUniqueId(), ids.get(next));
            settings(p);
        });
        double top = spec.maxSpeedKmh, acc = spec.acceleration, dec = spec.deceleration;
        double topMs = top / 3.6;
        trainSetting(m, p, 19, Material.SUGAR, k + "acceleration", acc, 0.1, 0.5, 0.2, 3.0,
                rail.t("ui-train-accel", "value", one(acc)),
                rail.t("ui-train-accel-lore", "train", spec.name, "top", Math.round(top), "seconds", Math.round(topMs / acc)));
        trainSetting(m, p, 20, Material.SOUL_SAND, k + "deceleration", dec, 0.1, 0.5, 0.2, 3.0,
                rail.t("ui-train-brake", "value", one(dec)),
                rail.t("ui-train-brake-lore", "train", spec.name, "top", Math.round(top), "seconds", Math.round(topMs / dec),
                        "metres", Math.round(topMs * topMs / (2 * dec))));
        trainSetting(m, p, 21, Material.FEATHER, k + "max-speed", top, 10, 50, 20, 200,
                rail.t("ui-train-top", "value", Math.round(top)), rail.t("ui-train-top-lore", "train", spec.name));
        double blend = spec.jerk;
        trainSetting(m, p, 23, Material.HONEY_BOTTLE, k + "brake-blending", blend, 0.1, 0.5, 0.2, 3.0,
                rail.t("ui-train-blend", "value", one(blend)),
                rail.t("ui-train-blend-lore", "train", spec.name, "seconds", one(dec / blend)));
        double flare = spec.flareSpeedKmh;
        trainSetting(m, p, 24, Material.SLIME_BALL, k + "flare-speed", flare, 1, 5, 0, 30,
                rail.t(flare > 0 ? "ui-train-flare" : "ui-train-flare-off", "value", Math.round(flare)),
                rail.t("ui-train-flare-lore", "train", spec.name, "brake", one(spec.flareBrake)));
        // how close a player must be to see the texts on the door screens (0 = none): text costs FPS
        if (spec.liveScreens) {
            double near = spec.liveScreenDistance;
            trainSetting(m, p, 22, Material.OAK_SIGN, k + "screens.live.distance", near, 2, 8, 0, 32,
                    rail.t(near > 0 ? "ui-screen-texts" : "ui-screen-texts-off", "value", Math.round(near)),
                    rail.t("ui-screen-texts-lore", "train", spec.name));
        }
        back(m, 31, this::open);
        p.openInventory(m.inventory);
    }

    /** A setting button with steps: click +step, right-click -step, shift-click the big step. */
    private void trainSetting(Menu m, Player p, int slot, Material material, String key, double value, double step, double big,
                              double min, double max, String name, String lore) {
        String where = rail.settingChanged(key) ? rail.t("ui-setting-in-game") : rail.t("ui-setting-from-file");
        String steps = rail.t("ui-train-step-lore", "step", step >= 1 ? String.valueOf(Math.round(step)) : one(step),
                "big", big >= 1 ? String.valueOf(Math.round(big)) : one(big));
        button(m, slot, icon(material, name, lore, steps, where), e -> {
            double by = e.isShiftClick() ? big : step;
            double next = Math.max(min, Math.min(max, value + (e.isRightClick() ? -by : by)));
            rail.changeSetting(key, Math.round(next * 100) / 100.0);
            settings(p);
        });
    }

    private static String one(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    // ------------------------------------------------------------ the tool

    public void openTool(Player p) {
        Menu m = menu(rail.t("ui-tool-title"), 3);
        int slot = 0;
        Material[] icons = {Material.RAIL, Material.LIGHT_BLUE_CONCRETE, Material.ORANGE_CONCRETE, Material.RED_CONCRETE,
                Material.DETECTOR_RAIL, Material.SUGAR, Material.BARRIER, Material.BOOK, Material.GLOW_ITEM_FRAME};
        for (RailTool.Mode mode : RailTool.Mode.values()) {
            String key = mode.name().toLowerCase(Locale.ROOT);
            button(m, slot, icon(icons[slot], rail.t("mode-" + key), rail.t("mode-" + key + "-lore")), e -> {
                rail.tool().set(p, mode, null);
                p.closeInventory();
            });
            slot++;
        }
        int[] speeds = {20, 40, 60, 80, 100, 120, 160, 200, 300};
        for (int i = 0; i < speeds.length; i++) {
            int s = speeds[i];
            button(m, 18 + i, icon(Material.LIME_DYE, rail.t("ui-speed", "speed", s)), e -> {
                rail.tool().set(p, null, s);
                p.closeInventory();
            });
        }
        p.openInventory(m.inventory);
    }

    // ------------------------------------------------------------ platforms

    public void platforms(Player p, int page) {
        Menu m = menu(rail.t("ui-platforms"), 6);
        List<Platform> list = new ArrayList<>(rail.network().platforms());
        list.sort((a, b) -> a.station.compareToIgnoreCase(b.station));
        paged(m, list, page, pl -> icon(pl.station.isEmpty() ? Material.GRAY_CONCRETE : Material.LIGHT_BLUE_CONCRETE,
                        rail.platformLabel(pl), platformLore(pl)),
                (pl, e) -> openPlatform(p, pl), pg -> platforms(p, pg));
        back(m, 49, this::open);
        p.openInventory(m.inventory);
    }

    private String platformLore(Platform pl) {
        Rail r = rail.network().rail(pl.railId);
        return rail.t("ui-platform-lore", "length", r == null ? 0 : Math.round(r.length()), "side", rail.t("side-" + pl.side.name().toLowerCase(Locale.ROOT)),
                "psd", pl.psd ? pl.psdType.toUpperCase(Locale.ROOT) : rail.t("ui-off"), "dwell", pl.dwellSeconds);
    }

    public void openPlatform(Player p, Platform pl) {
        if (pl == null) {
            return;
        }
        Menu m = menu(rail.t("ui-platform-title", "platform", rail.platformLabel(pl)), 3);
        button(m, 10, icon(Material.NAME_TAG, rail.t("ui-station", "station", pl.station.isEmpty() ? "-" : rail.platformLabel(pl)),
                rail.t("ui-station-lore")), e -> stationPicker(p, pl, 0));
        button(m, 11, icon(Material.COMPASS, rail.t("ui-side", "side", rail.t("side-" + pl.side.name().toLowerCase(Locale.ROOT))),
                rail.t("ui-side-lore")), e -> {
            pl.side = Side.values()[(pl.side.ordinal() + 1) % Side.values().length];
            rail.changed();
            openPlatform(p, pl);
        });
        button(m, 12, icon(pl.psd ? Material.GLASS_PANE : Material.IRON_BARS,
                rail.t("ui-psd", "state", pl.psd ? pl.psdType.toUpperCase(Locale.ROOT) : rail.t("ui-off")), rail.t("ui-psd-lore")), e -> {
            if (e.getClick() == ClickType.RIGHT) {
                pl.psdType = pl.psdType.equals("psd") ? "apg" : "psd";
            } else {
                pl.psd = !pl.psd;
            }
            rail.changed();
            openPlatform(p, pl);
        });
        button(m, 13, icon(Material.SPYGLASS, rail.t("ui-psd-offset", "offset", pl.psdOffset), rail.t("ui-plus-minus-lore", "step", "0.25")), e -> {
            pl.psdOffset = Math.max(1.0, Math.min(4.0, pl.psdOffset + (e.isRightClick() ? -0.25 : 0.25)));
            rail.changed();
            openPlatform(p, pl);
        });
        button(m, 14, icon(Material.CLOCK, rail.t("ui-dwell", "seconds", pl.dwellSeconds), rail.t("ui-plus-minus-lore", "step", "5")), e -> {
            pl.dwellSeconds = Math.max(10, Math.min(300, pl.dwellSeconds + (e.isRightClick() ? -5 : 5)));
            rail.changed();
            openPlatform(p, pl);
        });
        String[] names = {"", "A", "B", "C", "D", "1", "2", "3", "4"};
        button(m, 15, icon(Material.PAPER, rail.t("ui-platform-name", "name", pl.name.isEmpty() ? "-" : pl.name), rail.t("ui-cycle-lore")), e -> {
            int i = Arrays.asList(names).indexOf(pl.name);
            pl.name = names[(i + 1) % names.length];
            rail.changed();
            openPlatform(p, pl);
        });
        button(m, 16, icon(Material.ENDER_PEARL, rail.t("ui-teleport")), e -> teleport(p, pl.railId));
        back(m, 22, pp -> platforms(pp, 0));
        p.openInventory(m.inventory);
    }

    private void stationPicker(Player p, Platform pl, int page) {
        Menu m = menu(rail.t("ui-pick-station"), 6);
        List<String> codes = new ArrayList<>();
        for (Station s : rail.plugin().network().network().stations()) {
            codes.addAll(s.codes());
        }
        codes.sort(String::compareToIgnoreCase);
        paged(m, codes, page, c -> icon(Material.NAME_TAG, c + " " + rail.stationName(c)), (c, e) -> {
            pl.station = c;
            rail.changed();
            openPlatform(p, pl);
        }, pg -> stationPicker(p, pl, pg));
        back(m, 49, pp -> openPlatform(pp, pl));
        p.openInventory(m.inventory);
    }

    private void teleport(Player p, long railId) {
        Rail r = rail.network().rail(railId);
        World w = r == null ? null : Bukkit.getWorld(r.world());
        if (w == null) {
            return;
        }
        Vec3 mid = r.curve.pointAt(r.length() / 2);
        p.closeInventory();
        p.teleport(new Location(w, mid.x(), mid.y() + 1, mid.z(), p.getLocation().getYaw(), p.getLocation().getPitch()));
    }

    // ------------------------------------------------------------ routes

    public void routes(Player p, int page) {
        Menu m = menu(rail.t("ui-routes"), 6);
        List<Route> list = new ArrayList<>(rail.network().routes());
        paged(m, list, page, r -> icon(Material.MAP, Msg.color(rail.lineColor(r)) + (r.name.isEmpty() ? rail.autoName(r) : r.name),
                rail.t("ui-route-lore", "count", r.platforms.size(), "stops", stops(r))), (r, e) -> openRoute(p, r), pg -> routes(p, pg));
        button(m, 47, icon(Material.LIME_CONCRETE, rail.t("ui-new-route")), e -> {
            Route r = rail.network().addRoute("");
            rail.changed();
            openRoute(p, r);
        });
        back(m, 49, this::open);
        p.openInventory(m.inventory);
    }

    private String stops(Route r) {
        List<String> names = new ArrayList<>();
        for (long id : r.platforms) {
            Platform pl = rail.network().platform(id);
            names.add(pl == null ? "?" : pl.station.isEmpty() ? "#" + id : pl.station);
        }
        return names.isEmpty() ? "-" : String.join(" > ", names);
    }

    public void openRoute(Player p, Route r) {
        Menu m = menu(rail.t("ui-route-title", "route", r.name.isEmpty() ? rail.autoName(r) : r.name), 3);
        Line line = rail.line(r);
        button(m, 10, icon(Material.WHITE_BANNER, rail.t("ui-line", "line", line == null ? "-" : line.color() + line.code() + " " + line.name()),
                rail.t("ui-line-lore")), e -> linePicker(p, r));
        button(m, 11, icon(Material.LIGHT_BLUE_CONCRETE, rail.t("ui-route-platforms", "count", r.platforms.size()), stops(r),
                rail.t("ui-route-platforms-lore")), e -> {
            if (e.isRightClick()) {
                if (!r.platforms.isEmpty()) {
                    r.platforms.remove(r.platforms.size() - 1);
                    rail.changed();
                }
                openRoute(p, r);
            } else {
                platformPicker(p, r, 0);
            }
        });
        button(m, 12, icon(Material.HOPPER, rail.t("ui-fill"), rail.t("ui-fill-lore")), e -> {
            fill(r, !e.isRightClick());
            rail.changed();
            openRoute(p, r);
        });
        button(m, 13, icon(Material.COMPARATOR, rail.t("ui-reverse")), e -> {
            java.util.Collections.reverse(r.platforms);
            rail.changed();
            openRoute(p, r);
        });
        button(m, 14, icon(Material.NAME_TAG, rail.t("ui-route-name", "name", r.name.isEmpty() ? rail.autoName(r) : r.name),
                rail.t("ui-route-name-lore", "id", r.id)), e -> {
            r.name = rail.autoName(r);
            rail.changed();
            openRoute(p, r);
        });
        button(m, 16, icon(Material.LAVA_BUCKET, rail.t("ui-delete"), rail.t("ui-delete-lore")), e -> {
            if (e.getClick() == ClickType.SHIFT_LEFT || e.getClick() == ClickType.SHIFT_RIGHT) {
                rail.network().removeRoute(r);
                rail.changed();
                routes(p, 0);
            }
        });
        back(m, 22, pp -> routes(pp, 0));
        p.openInventory(m.inventory);
    }

    /**
     * Fills a route with a platform for every station of its line, in order (or the other way). Where
     * a station has a platform per direction, the one a train can reach without turning round is used.
     */
    private void fill(Route r, boolean forward) {
        Line line = rail.line(r);
        if (line == null) {
            return;
        }
        List<Station> stations = new ArrayList<>(line.stations());
        if (!forward) {
            java.util.Collections.reverse(stations);
        }
        List<List<Platform>> options = new ArrayList<>();
        for (Station s : stations) {
            String code = s.codeOn(line.code());
            List<Platform> list = code == null ? List.of() : rail.network().platformsOf(code);
            if (!list.isEmpty()) {
                options.add(list);
            }
        }
        List<Long> chosen = new nl.jamie1408g.lumina.rail.core.PathFinder(rail.network())
                .choosePlatforms(options, rail.spec(rail.defaultSpecId()).totalLength());
        r.platforms.clear();
        if (chosen != null) {
            r.platforms.addAll(chosen);
            return;
        }
        for (List<Platform> list : options) {
            r.platforms.add(list.get(!forward && list.size() > 1 ? 1 : 0).railId);
        }
    }

    private void linePicker(Player p, Route r) {
        Menu m = menu(rail.t("ui-pick-line"), 3);
        int slot = 0;
        for (Line l : rail.plugin().network().network().lines()) {
            if (slot >= 18) {
                break;
            }
            button(m, slot++, icon(Material.WHITE_BANNER, l.color() + l.code() + " " + l.name()), e -> {
                r.line = l.code();
                rail.changed();
                openRoute(p, r);
            });
        }
        back(m, 22, pp -> openRoute(pp, r));
        p.openInventory(m.inventory);
    }

    private void platformPicker(Player p, Route r, int page) {
        Menu m = menu(rail.t("ui-add-platform"), 6);
        List<Platform> list = new ArrayList<>(rail.network().platforms());
        list.sort((a, b) -> a.station.compareToIgnoreCase(b.station));
        paged(m, list, page, pl -> icon(Material.LIGHT_BLUE_CONCRETE, rail.platformLabel(pl), platformLore(pl)), (pl, e) -> {
            r.platforms.add(pl.railId);
            rail.changed();
            openRoute(p, r);
        }, pg -> platformPicker(p, r, pg));
        back(m, 49, pp -> openRoute(pp, r));
        p.openInventory(m.inventory);
    }

    // ------------------------------------------------------------ depots

    public void depots(Player p, int page) {
        Menu m = menu(rail.t("ui-depots"), 6);
        List<Depot> list = new ArrayList<>(rail.network().depots());
        paged(m, list, page, d -> icon(d.enabled ? Material.MINECART : Material.CHEST_MINECART, d.name, depotLore(d)),
                (d, e) -> openDepot(p, d), pg -> depots(p, pg));
        button(m, 47, icon(Material.LIME_CONCRETE, rail.t("ui-new-depot")), e -> {
            Depot d = rail.network().addDepot("Depot " + (rail.network().depots().size() + 1));
            d.trainType = rail.defaultSpecId();
            rail.changed();
            openDepot(p, d);
        });
        back(m, 49, this::open);
        p.openInventory(m.inventory);
    }

    private String depotLore(Depot d) {
        String problem = rail.simulator().problem(d);
        return rail.t("ui-depot-lore", "sidings", rail.network().sidingsOf(d.id).size(), "routes", d.routes.size(),
                "headway", d.headwaySeconds, "train", rail.simulator().spec(d).name, "state", d.enabled ? rail.t("ui-on") : rail.t("ui-off"))
                + (problem == null ? "" : "\n" + rail.t("ui-problem", "problem", problem));
    }

    public void openDepot(Player p, Depot d) {
        Menu m = menu(rail.t("ui-depot-title", "depot", d.name), 4);
        List<String> routeNames = new ArrayList<>();
        for (long id : d.routes) {
            Route r = rail.network().route(id);
            routeNames.add(r == null ? "?" : r.name.isEmpty() ? rail.autoName(r) : r.name);
        }
        button(m, 10, icon(Material.MAP, rail.t("ui-depot-routes", "count", d.routes.size()), String.join("\n", routeNames),
                rail.t("ui-depot-routes-lore")), e -> depotRoutes(p, d, 0));
        button(m, 11, icon(Material.ORANGE_CONCRETE, rail.t("ui-depot-sidings", "count", rail.network().sidingsOf(d.id).size()),
                rail.t("ui-depot-sidings-lore")), e -> depotSidings(p, d, 0));
        button(m, 12, icon(Material.CLOCK, rail.t("ui-headway", "seconds", d.headwaySeconds), rail.t("ui-headway-lore")), e -> {
            int step = e.isShiftClick() ? 60 : 10;
            d.headwaySeconds = Math.max(10, Math.min(3600, d.headwaySeconds + (e.isRightClick() ? -step : step)));
            rail.changed();
            openDepot(p, d);
        });
        List<String> types = new ArrayList<>(rail.specs().keySet());
        button(m, 13, icon(Material.MINECART, rail.t("ui-train-type", "train", rail.simulator().spec(d).name), rail.t("ui-cycle-lore")), e -> {
            int i = types.indexOf(rail.simulator().spec(d).id);
            d.trainType = types.get((i + 1) % types.size());
            rail.simulator().clear(d);
            rail.changed();
            openDepot(p, d);
        });
        button(m, 14, icon(d.enabled ? Material.LIME_DYE : Material.GRAY_DYE, rail.t("ui-service", "state", d.enabled ? rail.t("ui-on") : rail.t("ui-off"))), e -> {
            d.enabled = !d.enabled;
            rail.changed();
            openDepot(p, d);
        });
        if (!d.spawn) {
            button(m, 15, icon(d.repeat ? Material.REPEATER : Material.COMPARATOR, rail.t("ui-repeat", "state", d.repeat ? rail.t("ui-on") : rail.t("ui-off")),
                    rail.t("ui-repeat-lore")), e -> {
                d.repeat = !d.repeat;
                rail.changed();
                openDepot(p, d);
            });
        }
        button(m, 16, icon(d.spawn ? Material.END_CRYSTAL : Material.CHEST_MINECART,
                rail.t("ui-new-trains", "state", d.spawn ? rail.t("ui-new-trains-on") : rail.t("ui-new-trains-off")),
                rail.t("ui-new-trains-lore")), e -> {
            d.spawn = !d.spawn;
            rail.simulator().clear(d);
            rail.changed();
            rail.simulator().check(d);
            openDepot(p, d);
        });
        String problem = rail.simulator().problem(d);
        if (!d.spawn) {
            button(m, 19, icon(Material.EMERALD, rail.t("ui-deploy"), rail.t("ui-deploy-lore")), e -> {
                int n = rail.simulator().deploy(d, System.currentTimeMillis());
                rail.plugin().msg().send(p, "rail.deployed", "count", n, "depot", d.name);
                openDepot(p, d);
            });
        }
        button(m, 20, icon(Material.TNT, rail.t("ui-clear"), rail.t("ui-clear-lore")), e -> {
            int n = rail.simulator().clear(d);
            rail.plugin().msg().send(p, "rail.cleared", "count", n, "depot", d.name);
            openDepot(p, d);
        });
        button(m, 21, icon(Material.BELL, rail.t("ui-send-now")), e -> {
            boolean ok = rail.simulator().dispatchNow(d, System.currentTimeMillis());
            rail.plugin().msg().send(p, ok ? "rail.sent" : "rail.none-to-send", "depot", d.name);
        });
        button(m, 22, icon(problem == null ? Material.LIME_STAINED_GLASS : Material.RED_STAINED_GLASS,
                problem == null ? rail.t("ui-check-ok") : rail.t("ui-problem", "problem", problem), rail.t("ui-check-lore")), e -> {
            String pr = rail.simulator().check(d);
            rail.plugin().msg().send(p, pr == null ? "rail.check-ok" : "rail.check-problem", "depot", d.name, "problem", pr == null ? "" : pr);
            openDepot(p, d);
        });
        button(m, 25, icon(Material.LAVA_BUCKET, rail.t("ui-delete"), rail.t("ui-delete-lore")), e -> {
            if (e.isShiftClick()) {
                rail.simulator().clear(d);
                rail.network().removeDepot(d);
                rail.changed();
                depots(p, 0);
            }
        });
        back(m, 31, pp -> depots(pp, 0));
        p.openInventory(m.inventory);
    }

    private void depotRoutes(Player p, Depot d, int page) {
        Menu m = menu(rail.t("ui-depot-routes", "count", d.routes.size()), 6);
        List<Route> list = new ArrayList<>(rail.network().routes());
        paged(m, list, page, r -> {
            int at = d.routes.indexOf(r.id);
            return icon(at >= 0 ? Material.FILLED_MAP : Material.MAP, Msg.color(rail.lineColor(r)) + (r.name.isEmpty() ? rail.autoName(r) : r.name),
                    at >= 0 ? rail.t("ui-in-depot", "order", at + 1) : rail.t("ui-not-in-depot"), stops(r));
        }, (r, e) -> {
            if (d.routes.contains(r.id)) {
                d.routes.remove(r.id);
            } else {
                d.routes.add(r.id);
            }
            rail.changed();
            depotRoutes(p, d, 0);
        }, pg -> depotRoutes(p, d, pg));
        back(m, 49, pp -> openDepot(pp, d));
        p.openInventory(m.inventory);
    }

    private void depotSidings(Player p, Depot d, int page) {
        Menu m = menu(rail.t("ui-depot-sidings", "count", rail.network().sidingsOf(d.id).size()), 6);
        List<Siding> list = new ArrayList<>(rail.network().sidings());
        paged(m, list, page, s -> {
            Rail r = rail.network().rail(s.railId);
            Depot owner = rail.network().depot(s.depotId);
            String where = r == null ? "?" : Math.round(r.curve.start().x()) + ", " + Math.round(r.curve.start().z());
            return icon(s.depotId == d.id ? Material.ORANGE_CONCRETE : Material.WHITE_CONCRETE, rail.t("ui-siding", "id", s.railId, "where", where),
                    owner == null ? rail.t("ui-not-in-depot") : owner.name, rail.t("ui-siding-lore"));
        }, (s, e) -> {
            if (e.isRightClick()) {
                teleport(p, s.railId);
                return;
            }
            s.depotId = s.depotId == d.id ? 0 : d.id;
            rail.changed();
            depotSidings(p, d, 0);
        }, pg -> depotSidings(p, d, pg));
        back(m, 49, pp -> openDepot(pp, d));
        p.openInventory(m.inventory);
    }

    /** Right after making a siding with the tool: which depot is it for? */
    public void openSidingDepot(Player p, Siding s) {
        if (s == null) {
            return;
        }
        Menu m = menu(rail.t("ui-siding-for"), 3);
        int slot = 0;
        for (Depot d : rail.network().depots()) {
            if (slot >= 18) {
                break;
            }
            button(m, slot++, icon(Material.MINECART, d.name), e -> {
                s.depotId = d.id;
                rail.changed();
                p.closeInventory();
                rail.plugin().msg().send(p, "rail.siding-added", "depot", d.name);
            });
        }
        button(m, 22, icon(Material.LIME_CONCRETE, rail.t("ui-new-depot")), e -> {
            Depot d = rail.network().addDepot("Depot " + (rail.network().depots().size() + 1));
            d.trainType = rail.defaultSpecId();
            s.depotId = d.id;
            rail.changed();
            openDepot(p, d);
        });
        p.openInventory(m.inventory);
    }

    // ------------------------------------------------------------ trains

    public void trains(Player p, int page) {
        Menu m = menu(rail.t("ui-trains"), 6);
        List<Train> list = new ArrayList<>(rail.simulator().trains());
        paged(m, list, page, t -> {
            Depot d = rail.network().depot(t.depotId);
            Route r = rail.shownRoute(t);
            Stop s = t.stop();
            String state = t.held() ? rail.t("train-held") : t.blocked() && t.state() == Train.State.RUNNING ? rail.t("train-waiting")
                    : rail.t("train-" + t.state().name().toLowerCase(Locale.ROOT));
            return icon(t.state() == Train.State.PARKED ? Material.CHEST_MINECART : Material.MINECART,
                    rail.t("ui-train", "id", t.id, "route", r == null ? "-" : (r.name.isEmpty() ? rail.autoName(r) : r.name)),
                    rail.t("ui-train-lore", "depot", d == null ? "-" : d.name, "state", state,
                            "next", s == null || s.platform == null ? "-" : rail.platformLabel(s.platform),
                            "speed", Math.round(t.speed() * 3.6), "riders", rail.rides().ridersOf(t).size()));
        }, (t, e) -> {
            if (e.isShiftClick()) {
                rail.simulator().setHeld(t, !t.held());
                trains(p, 0);
                return;
            }
            String world = t.world();
            World w = world == null ? null : Bukkit.getWorld(world);
            if (w != null) {
                Vec3 at = t.pointBehind(0);
                p.closeInventory();
                p.teleport(new Location(w, at.x(), at.y() + 4, at.z()));
            }
        }, pg -> trains(p, pg));
        back(m, 49, this::open);
        p.openInventory(m.inventory);
    }
}
