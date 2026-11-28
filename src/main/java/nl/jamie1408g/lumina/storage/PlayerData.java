package nl.jamie1408g.lumina.storage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Everything Lumina remembers about one player. */
public final class PlayerData {

    /** Progress on one quest. */
    public static final class QuestProgress {
        public long progress;
        public boolean completed;
        /** Day or week number the progress belongs to (for repeating quests). */
        public long period;
        /** Stations already counted, for VISIT_STATIONS quests. */
        public final Set<String> seen = new LinkedHashSet<>();
    }

    private final UUID uuid;
    private String name;
    private long balance;

    private String job;
    private boolean onDuty;
    private long lastJobChange;
    private int periodMinutes;
    private long workMinutes;

    private int trips;
    /** How often this player got the incomplete-trip fine (skipping a gate); after enough it gets big. */
    private int gateFines;
    private long distance;
    private boolean walkthroughSeen;
    private boolean xaeroWaypoints;
    private long passUntil;
    private boolean passRenew;
    private String tappedIn;
    private long tapInTime;
    private long cardRefund;
    private boolean plannerGiven;
    private final List<String> history = new ArrayList<>();
    private final Set<String> visitedStations = new LinkedHashSet<>();
    private final Map<String, QuestProgress> quests = new HashMap<>();

    public PlayerData(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public long balance() {
        return balance;
    }

    public void setBalance(long balance) {
        this.balance = balance;
    }

    public String job() {
        return job;
    }

    public void setJob(String job) {
        this.job = job == null || job.isEmpty() ? null : job;
    }

    public boolean onDuty() {
        return onDuty;
    }

    public void setOnDuty(boolean onDuty) {
        this.onDuty = onDuty;
    }

    public long lastJobChange() {
        return lastJobChange;
    }

    public void setLastJobChange(long lastJobChange) {
        this.lastJobChange = lastJobChange;
    }

    public int periodMinutes() {
        return periodMinutes;
    }

    public void setPeriodMinutes(int periodMinutes) {
        this.periodMinutes = periodMinutes;
    }

    public long workMinutes() {
        return workMinutes;
    }

    public void setWorkMinutes(long workMinutes) {
        this.workMinutes = workMinutes;
    }

    public int trips() {
        return trips;
    }

    public int gateFines() {
        return gateFines;
    }

    public void setGateFines(int gateFines) {
        this.gateFines = Math.max(0, gateFines);
    }

    public void setTrips(int trips) {
        this.trips = trips;
    }

    public long distance() {
        return distance;
    }

    public void setDistance(long distance) {
        this.distance = distance;
    }

    /** Seen (or skipped) the Lumina walkthrough. */
    public boolean walkthroughSeen() {
        return walkthroughSeen;
    }

    public void setWalkthroughSeen(boolean walkthroughSeen) {
        this.walkthroughSeen = walkthroughSeen;
    }

    /** Monthly Pass valid until this time (epoch millis), 0 = no pass. */
    public long passUntil() {
        return passUntil;
    }

    public void setPassUntil(long passUntil) {
        this.passUntil = passUntil;
    }

    /** The Monthly Pass renews itself from the wallet when it runs out. */
    public boolean passRenew() {
        return passRenew;
    }

    public void setPassRenew(boolean passRenew) {
        this.passRenew = passRenew;
    }

    /** Key of the station where this player went through the faregates, or null when outside. */
    public String tappedIn() {
        return tappedIn;
    }

    public void setTappedIn(String stationKey, long time) {
        this.tappedIn = stationKey;
        this.tapInTime = stationKey == null ? 0 : time;
    }

    public long tapInTime() {
        return tapInTime;
    }

    /** Last trips and fares, newest last (at most 10). */
    public List<String> history() {
        return history;
    }

    public void addHistory(String entry) {
        history.add(entry);
        while (history.size() > 10) {
            history.remove(0);
        }
    }

    /** LumiCoins moved from their old Lumina Card that they haven't been told about yet. */
    public long cardRefund() {
        return cardRefund;
    }

    public void setCardRefund(long cardRefund) {
        this.cardRefund = cardRefund;
    }

    /** Got the Journey Planner item already (it's handed out once, the first time in Lumina). */
    public boolean plannerGiven() {
        return plannerGiven;
    }

    public void setPlannerGiven(boolean plannerGiven) {
        this.plannerGiven = plannerGiven;
    }

    /** Wants journey destinations as Xaero's Minimap waypoints in chat (/route xaero). */
    public boolean xaeroWaypoints() {
        return xaeroWaypoints;
    }

    public void setXaeroWaypoints(boolean xaeroWaypoints) {
        this.xaeroWaypoints = xaeroWaypoints;
    }

    public Set<String> visitedStations() {
        return visitedStations;
    }

    public Map<String, QuestProgress> quests() {
        return quests;
    }
}
