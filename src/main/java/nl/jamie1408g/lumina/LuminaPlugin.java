package nl.jamie1408g.lumina;

import nl.jamie1408g.lumina.card.CardCleanup;
import nl.jamie1408g.lumina.card.FaregateListener;
import nl.jamie1408g.lumina.card.LrtFareListener;
import nl.jamie1408g.lumina.card.ModelGateManager;
import nl.jamie1408g.lumina.card.PassManager;
import nl.jamie1408g.lumina.lag.DatapackGuard;
import nl.jamie1408g.lumina.lag.LagMonitor;
import nl.jamie1408g.lumina.city.CityManager;
import nl.jamie1408g.lumina.shop.ShopManager;
import nl.jamie1408g.lumina.shop.TraderManager;
import nl.jamie1408g.lumina.update.Updater;
import nl.jamie1408g.lumina.command.TravelCommand;
import nl.jamie1408g.lumina.command.JobCommand;
import nl.jamie1408g.lumina.command.LawsCommand;
import nl.jamie1408g.lumina.command.LumiCoinsCommand;
import nl.jamie1408g.lumina.command.LuminaCommand;
import nl.jamie1408g.lumina.command.MetroCommand;
import nl.jamie1408g.lumina.command.PropertyCommand;
import nl.jamie1408g.lumina.command.QuestCommand;
import nl.jamie1408g.lumina.command.RouteCommand;
import nl.jamie1408g.lumina.economy.Economy;
import nl.jamie1408g.lumina.guide.JourneyGuide;
import nl.jamie1408g.lumina.guide.PlannerMenu;
import nl.jamie1408g.lumina.jobs.JobManager;
import nl.jamie1408g.lumina.network.NetworkService;
import nl.jamie1408g.lumina.property.PropertyManager;
import nl.jamie1408g.lumina.quests.QuestManager;
import nl.jamie1408g.lumina.signage.SignageManager;
import nl.jamie1408g.lumina.lights.LightManager;
import nl.jamie1408g.lumina.storage.PlayerData;
import nl.jamie1408g.lumina.storage.Storage;
import nl.jamie1408g.lumina.util.Money;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Lumina: journey planner, LumiCoins, faregates that open as you walk up, city jobs, quests and property
 * for Minecraft Lumina.
 */
public final class LuminaPlugin extends JavaPlugin implements Listener {

    private Msg msg;
    private Storage storage;
    private Economy economy;
    private NetworkService network;
    private CardCleanup cardCleanup;
    private FaregateListener gates;
    private ModelGateManager modelGates;
    private LrtFareListener lrt;
    private JobManager jobs;
    private QuestManager quests;
    private PropertyManager properties;
    private CityManager city;
    private ShopManager shop;
    private TraderManager traders;
    private nl.jamie1408g.lumina.community.Gallery gallery;
    private nl.jamie1408g.lumina.games.Parkour parkour;
    private nl.jamie1408g.lumina.zoo.Zoo zoo;
    private nl.jamie1408g.lumina.city.Chairs chairs;
    private nl.jamie1408g.lumina.shop.PlayerShops playerShops;
    private nl.jamie1408g.lumina.sports.Sports sports;
    private nl.jamie1408g.lumina.shop.Mart mart;
    private nl.jamie1408g.lumina.community.Emotes emotes;
    private nl.jamie1408g.lumina.community.PhotoBooths booths;
    private Updater updater;
    private JourneyGuide guide;
    private PlannerMenu planner;
    private PassManager passes;
    private nl.jamie1408g.lumina.pilot.ElytraPilot pilot;
    private nl.jamie1408g.lumina.pilot.TransportRules transport;
    private nl.jamie1408g.lumina.city.EntryTax entryTax;
    private nl.jamie1408g.lumina.pilot.Walkways walkways;
    private LagMonitor lag;
    private DatapackGuard datapacks;
    private SignageManager signs;
    private LightManager lights;
    private nl.jamie1408g.lumina.lights.LightItems lightItems;
    private nl.jamie1408g.lumina.build.BuildManager build;
    private nl.jamie1408g.lumina.events.EventManager events;
    private nl.jamie1408g.lumina.rail.RailService rail;
    private boolean packets;
    private BukkitTask autosave;

    @Override
    public void onLoad() {
        // Lumina Railway draws trains with packets only (like the MTR mod draws them on the client).
        try {
            com.github.retrooper.packetevents.PacketEvents.setAPI(
                    io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder.build(this));
            com.github.retrooper.packetevents.PacketEvents.getAPI().getSettings()
                    .checkForUpdates(false).bStats(false).reEncodeByDefault(false);
            com.github.retrooper.packetevents.PacketEvents.getAPI().load();
            packets = true;
        } catch (Throwable t) {
            packets = false;
            getLogger().warning("Lumina Railway is off: PacketEvents could not start (" + t + ").");
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Money.setSymbol(getConfig().getString("lumicoins.symbol", "LC"));

        msg = new Msg(this);
        msg.load();

        storage = new Storage(this);
        storage.load();
        economy = new Economy(storage);

        network = new NetworkService(this);
        network.load();

        passes = new PassManager(this);
        passes.load();
        gates = new FaregateListener(this);
        gates.load();
        modelGates = new ModelGateManager(this);
        modelGates.load();
        lrt = new LrtFareListener(this);
        lrt.load();
        jobs = new JobManager(this);
        jobs.load();
        quests = new QuestManager(this);
        quests.load();
        properties = new PropertyManager(this);
        properties.load();
        city = new CityManager(this);
        city.load();
        transport = new nl.jamie1408g.lumina.pilot.TransportRules(this);
        transport.load();
        entryTax = new nl.jamie1408g.lumina.city.EntryTax(this);
        pilot = new nl.jamie1408g.lumina.pilot.ElytraPilot(this);
        pilot.load();
        walkways = new nl.jamie1408g.lumina.pilot.Walkways(this);
        walkways.load();
        shop = new ShopManager(this);
        traders = new TraderManager(this);
        gallery = new nl.jamie1408g.lumina.community.Gallery(this);
        gallery.load();
        parkour = new nl.jamie1408g.lumina.games.Parkour(this);
        parkour.load();
        zoo = new nl.jamie1408g.lumina.zoo.Zoo(this);
        chairs = new nl.jamie1408g.lumina.city.Chairs(this);
        playerShops = new nl.jamie1408g.lumina.shop.PlayerShops(this);
        sports = new nl.jamie1408g.lumina.sports.Sports(this);
        sports.load();
        mart = new nl.jamie1408g.lumina.shop.Mart(this);
        emotes = new nl.jamie1408g.lumina.community.Emotes(this);
        booths = new nl.jamie1408g.lumina.community.PhotoBooths(this);
        booths.load();
        shop.load();
        updater = new Updater(this);
        updater.load();
        guide = new JourneyGuide(this);
        guide.load();
        planner = new PlannerMenu(this);
        planner.load();
        cardCleanup = new CardCleanup(this);
        cardCleanup.load();
        lag = new LagMonitor(this);
        lag.load();
        datapacks = new DatapackGuard(this);
        datapacks.load();
        signs = new SignageManager(this);
        signs.load();
        lights = new LightManager(this);
        lights.load();
        lightItems = new nl.jamie1408g.lumina.lights.LightItems(this);
        lightItems.registerRecipes();
        build = new nl.jamie1408g.lumina.build.BuildManager(this);
        build.load();
        events = new nl.jamie1408g.lumina.events.EventManager(this);
        events.load();
        if (packets) {
            try {
                com.github.retrooper.packetevents.PacketEvents.getAPI().init();
                rail = new nl.jamie1408g.lumina.rail.RailService(this);
                rail.load();
            } catch (Throwable t) {
                rail = null;
                getLogger().severe("Lumina Railway could not start: " + t);
                t.printStackTrace();
            }
        }

        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(lightItems, this);
        Bukkit.getPluginManager().registerEvents(build, this);
        Bukkit.getPluginManager().registerEvents(events, this);
        Bukkit.getPluginManager().registerEvents(gates, this);
        Bukkit.getPluginManager().registerEvents(modelGates, this);
        Bukkit.getPluginManager().registerEvents(lrt, this);
        Bukkit.getPluginManager().registerEvents(jobs, this);
        Bukkit.getPluginManager().registerEvents(properties, this);
        Bukkit.getPluginManager().registerEvents(city, this);
        Bukkit.getPluginManager().registerEvents(shop, this);
        Bukkit.getPluginManager().registerEvents(traders, this);
        Bukkit.getPluginManager().registerEvents(gallery, this);
        Bukkit.getPluginManager().registerEvents(parkour, this);
        Bukkit.getPluginManager().registerEvents(zoo, this);
        Bukkit.getPluginManager().registerEvents(chairs, this);
        Bukkit.getPluginManager().registerEvents(playerShops, this);
        parkour.start();
        Bukkit.getPluginManager().registerEvents(sports, this);
        Bukkit.getPluginManager().registerEvents(mart, this);
        Bukkit.getPluginManager().registerEvents(emotes, this);
        Bukkit.getPluginManager().registerEvents(booths, this);
        sports.start();
        Bukkit.getPluginManager().registerEvents(updater, this);
        Bukkit.getPluginManager().registerEvents(guide, this);
        Bukkit.getPluginManager().registerEvents(planner, this);
        Bukkit.getPluginManager().registerEvents(passes, this);
        Bukkit.getPluginManager().registerEvents(cardCleanup, this);
        Bukkit.getPluginManager().registerEvents(lag, this);
        Bukkit.getPluginManager().registerEvents(signs, this);
        Bukkit.getPluginManager().registerEvents(pilot, this);
        Bukkit.getPluginManager().registerEvents(transport, this);
        Bukkit.getPluginManager().registerEvents(entryTax, this);
        entryTax.start();
        Bukkit.getPluginManager().registerEvents(walkways, this);

        register("lumina", new LuminaCommand(this));
        register("route", new RouteCommand(this));
        register("metro", new MetroCommand(this));
        register("lumicoins", new LumiCoinsCommand(this));
        register("travel", new TravelCommand(this));
        register("luminajob", new JobCommand(this));
        register("lquests", new QuestCommand(this));
        register("property", new PropertyCommand(this));
        register("lulaws", new LawsCommand(this));
        register("build", new nl.jamie1408g.lumina.build.BuildCommand(this));
        register("events", new nl.jamie1408g.lumina.command.EventsCommand(this));
        register("gallery", new nl.jamie1408g.lumina.command.GalleryCommand(this));
        register("lowdetail", new nl.jamie1408g.lumina.command.LowDetailCommand(this));
        register("sports", new nl.jamie1408g.lumina.command.SportsCommand(this));
        register("emote", emotes);
        if (rail != null) {
            register("railway", new nl.jamie1408g.lumina.rail.RailCommand(rail));
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            data(player);
        }
        startAutosave();
        getLogger().info("Lumina is running. Welcome to the city!");
    }

    @Override
    public void onDisable() {
        if (autosave != null) {
            autosave.cancel();
        }
        if (rail != null) {
            rail.stop();
        }
        if (packets) {
            try {
                com.github.retrooper.packetevents.PacketEvents.getAPI().terminate();
            } catch (Throwable ignored) {
                // shutting down anyway
            }
        }
        if (build != null) {
            build.stop();
        }
        if (chairs != null) {
            chairs.clear(); // everyone stands up, no seats left behind
        }
        if (emotes != null) {
            emotes.clear();
        }
        if (sports != null) {
            sports.stop(); // games end, balls and pins go, sports gear is taken back
        }
        if (events != null) {
            events.stop();
        }
        if (guide != null) {
            guide.stopAll();
        }
        if (planner != null) {
            planner.closeAll();
        }
        if (lag != null) {
            lag.stop();
        }
        if (datapacks != null) {
            datapacks.stop(); // the server gets its own list of tick functions back
        }
        if (gates != null) {
            gates.closeAll();
        }
        if (modelGates != null) {
            modelGates.shutAll();
        }
        if (pilot != null) {
            pilot.stop();
        }
        if (transport != null) {
            transport.stop();
        }
        if (walkways != null) {
            walkways.stop();
        }
        if (storage != null) {
            storage.saveNow();
        }
        if (properties != null) {
            properties.save();
        }
    }

    /** Reloads all config files. Player data and properties stay as they are. */
    public void reload() {
        reloadConfig();
        Money.setSymbol(getConfig().getString("lumicoins.symbol", "LC"));
        msg.load();
        network.load();
        gates.load();
        jobs.load();
        quests.load();
        properties.loadSettings();
        city.load();
        shop.load();
        updater.load();
        lrt.load();
        guide.load();
        planner.load();
        passes.load();
        lag.load();
        datapacks.load();
        signs.load();
        lights.load();
        lightItems.registerRecipes(); // their names and descriptions come from messages.yml
        build.load();
        events.save();
        events.load();
        if (rail != null) {
            rail.load();
        }
        startAutosave();
    }

    private void startAutosave() {
        if (autosave != null) {
            autosave.cancel();
        }
        long ticks = Math.max(1, getConfig().getLong("autosave-minutes", 5)) * 60L * 20L;
        autosave = Bukkit.getScheduler().runTaskTimer(this, storage::saveAsync, ticks, ticks);
    }

    private void register(String name, TabExecutor executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().severe("Command /" + name + " is missing from plugin.yml");
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        data(event.getPlayer());
    }

    /** Data of an online player, created on first use. */
    public PlayerData data(Player player) {
        return storage.getOrCreate(player.getUniqueId(), player.getName(),
                Money.fromDouble(getConfig().getDouble("lumicoins.starting-balance", 50)));
    }

    public Msg msg() {
        return msg;
    }

    public Storage storage() {
        return storage;
    }

    public Economy economy() {
        return economy;
    }

    public NetworkService network() {
        return network;
    }

    public FaregateListener gates() {
        return gates;
    }

    public ModelGateManager modelGates() {
        return modelGates;
    }

    public Updater updater() {
        return updater;
    }

    public nl.jamie1408g.lumina.community.Gallery gallery() {
        return gallery;
    }

    public nl.jamie1408g.lumina.games.Parkour parkour() {
        return parkour;
    }

    public nl.jamie1408g.lumina.city.Chairs chairs() {
        return chairs;
    }

    public nl.jamie1408g.lumina.community.Emotes emotes() {
        return emotes;
    }

    public nl.jamie1408g.lumina.shop.Mart mart() {
        return mart;
    }

    public nl.jamie1408g.lumina.community.PhotoBooths booths() {
        return booths;
    }

    public nl.jamie1408g.lumina.sports.Sports sports() {
        return sports;
    }

    public nl.jamie1408g.lumina.zoo.Zoo zoo() {
        return zoo;
    }

    public TraderManager traders() {
        return traders;
    }

    public ShopManager shop() {
        return shop;
    }

    public CityManager city() {
        return city;
    }

    public JourneyGuide guide() {
        return guide;
    }

    public PlannerMenu planner() {
        return planner;
    }

    /** The transport update: elytras in Lumina only at launch spots, no speed powers in Lumina, the MRT free. */
    /** The entry tax: LumiCoins every time someone comes into Lumina. */
    public nl.jamie1408g.lumina.city.EntryTax entryTax() {
        return entryTax;
    }

    public nl.jamie1408g.lumina.pilot.TransportRules transport() {
        return transport;
    }

    /** Escalators and moving walkways. */
    public nl.jamie1408g.lumina.pilot.Walkways walkways() {
        return walkways;
    }

    /** The elytra pilot (elytra flights in Lumina cost LumiCoins, the MRT is free). */
    public nl.jamie1408g.lumina.pilot.ElytraPilot pilot() {
        return pilot;
    }

    public PassManager passes() {
        return passes;
    }

    public SignageManager signs() {
        return signs;
    }

    public LightManager lights() {
        return lights;
    }

    public nl.jamie1408g.lumina.lights.LightItems lightItems() {
        return lightItems;
    }

    public nl.jamie1408g.lumina.build.BuildManager build() {
        return build;
    }

    public nl.jamie1408g.lumina.events.EventManager events() {
        return events;
    }

    /** Lumina Railway (the trains), or null when it couldn't start. */
    public nl.jamie1408g.lumina.rail.RailService rail() {
        return rail;
    }

    public DatapackGuard datapacks() {
        return datapacks;
    }

    public LagMonitor lag() {
        return lag;
    }

    public JobManager jobs() {
        return jobs;
    }

    public QuestManager quests() {
        return quests;
    }

    public PropertyManager properties() {
        return properties;
    }
}
