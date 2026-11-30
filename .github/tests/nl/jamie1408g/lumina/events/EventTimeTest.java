package nl.jamie1408g.lumina.events;

import java.time.ZoneId;
import java.time.ZonedDateTime;

public class EventTimeTest {
    static ZonedDateTime now = ZonedDateTime.of(2026, 11, 30, 21, 50, 0, 0, ZoneId.of("Europe/Amsterdam")); // a Monday

    static void check(String input, String want) {
        ZonedDateTime got = EventTime.parse(input, now);
        String g = got == null ? "null" : got.toLocalDateTime().toString();
        boolean ok = g.equals(want);
        System.out.println((ok ? "ok   " : "FAIL ") + "'" + input + "' -> " + g + (ok ? "" : " (want " + want + ")"));
        if (!ok) {
            System.exit(1);
        }
    }

    public static void main(String[] a) {
        check("sat 20:00", "2026-12-05T20:00");
        check("za 20:00", "2026-12-05T20:00");
        check("saturday at 20:00", "2026-12-05T20:00");
        check("mon 22:00", "2026-11-30T22:00");
        check("mon 20:00", "2026-12-07T20:00");
        check("next mon 22:00", "2026-12-07T22:00");
        check("tomorrow 19:30", "2026-12-01T19:30");
        check("morgen 8u", "2026-12-01T08:00");
        check("today 23:15", "2026-11-30T23:15");
        check("23:15", "2026-11-30T23:15");
        check("20:00", "2026-12-01T20:00");
        check("5-12 20:00", "2026-12-05T20:00");
        check("05.12 20.00", "2026-12-05T20:00");
        check("5/1 18:00", "2027-01-05T18:00");
        check("2026-12-24 21:00", "2026-12-24T21:00");
        check("24-12-2026 21:00", "2026-12-24T21:00");
        check("in 2h", "2026-11-30T23:50");
        check("in 30m", "2026-11-30T22:20");
        check("in 1d", "2026-12-01T21:50");
        check("sat", "null");
        check("31-2 20:00", "null");
        check("25:00", "null");
        check("hello", "null");
        System.out.println("all times ok · " + EventTime.format(now.toInstant().toEpochMilli(), now.getZone()) + " · "
                + EventTime.until(now.toInstant().toEpochMilli() + 3 * 3600_000L + 20 * 60_000L, now.toInstant().toEpochMilli()));
    }
}
