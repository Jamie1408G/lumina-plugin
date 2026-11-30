package nl.jamie1408g.lumina.events;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One event on the Lumina calendar. */
public final class CityEvent {

    /** Proposed by a player and waiting for staff, on the calendar, or turned down. */
    public enum Status { PENDING, APPROVED, REJECTED }

    public final int id;
    public String name;
    public String description;
    public long start;
    public int minutes;
    public String world;
    public double x, y, z;
    public boolean hasPlace;
    public long reward;
    public Status status;
    public final UUID proposer;
    public final String proposerName;
    /** The proposer still has to hear whether it was approved (they were offline). */
    public boolean tellProposer;
    public boolean remindedSoon, remindedStart;
    public final Set<UUID> paid = new HashSet<>();
    public final Set<UUID> remind = new HashSet<>();
    /** Seconds each player has been there while it was on. */
    public final Map<UUID, Integer> presence = new HashMap<>();

    public CityEvent(int id, UUID proposer, String proposerName) {
        this.id = id;
        this.proposer = proposer;
        this.proposerName = proposerName;
    }

    public long end() {
        return start + minutes * 60_000L;
    }

    public boolean live(long now) {
        return status == Status.APPROVED && now >= start && now < end();
    }
}
