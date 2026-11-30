package nl.jamie1408g.lumina.events;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reading and writing event times the way people type them: "sat 20:00", "tomorrow 19:30",
 * "5-12 20:00", "2026-12-05 20:00", "in 2h". Dutch day names work too ("za 20:00"). Plain Java, so
 * it can be tested on its own.
 */
public final class EventTime {

    private EventTime() {
    }

    private static final Map<String, DayOfWeek> DAYS = Map.ofEntries(
            Map.entry("mon", DayOfWeek.MONDAY), Map.entry("monday", DayOfWeek.MONDAY), Map.entry("ma", DayOfWeek.MONDAY),
            Map.entry("maandag", DayOfWeek.MONDAY),
            Map.entry("tue", DayOfWeek.TUESDAY), Map.entry("tues", DayOfWeek.TUESDAY), Map.entry("tuesday", DayOfWeek.TUESDAY),
            Map.entry("di", DayOfWeek.TUESDAY), Map.entry("dinsdag", DayOfWeek.TUESDAY),
            Map.entry("wed", DayOfWeek.WEDNESDAY), Map.entry("wednesday", DayOfWeek.WEDNESDAY), Map.entry("wo", DayOfWeek.WEDNESDAY),
            Map.entry("woensdag", DayOfWeek.WEDNESDAY),
            Map.entry("thu", DayOfWeek.THURSDAY), Map.entry("thur", DayOfWeek.THURSDAY), Map.entry("thurs", DayOfWeek.THURSDAY),
            Map.entry("thursday", DayOfWeek.THURSDAY), Map.entry("do", DayOfWeek.THURSDAY), Map.entry("donderdag", DayOfWeek.THURSDAY),
            Map.entry("fri", DayOfWeek.FRIDAY), Map.entry("friday", DayOfWeek.FRIDAY), Map.entry("vr", DayOfWeek.FRIDAY),
            Map.entry("vrijdag", DayOfWeek.FRIDAY),
            Map.entry("sat", DayOfWeek.SATURDAY), Map.entry("saturday", DayOfWeek.SATURDAY), Map.entry("za", DayOfWeek.SATURDAY),
            Map.entry("zaterdag", DayOfWeek.SATURDAY),
            Map.entry("sun", DayOfWeek.SUNDAY), Map.entry("sunday", DayOfWeek.SUNDAY), Map.entry("zo", DayOfWeek.SUNDAY),
            Map.entry("zondag", DayOfWeek.SUNDAY));

    private static final Pattern TIME = Pattern.compile("(\\d{1,2})[:.u](\\d{2})");
    private static final Pattern HOUR_ONLY = Pattern.compile("(\\d{1,2})\\s*(u|h|uur|o'?clock)?");
    private static final Pattern IN = Pattern.compile("in\\s+(?:(\\d+)\\s*d(?:ays?)?)?\\s*(?:(\\d+)\\s*h(?:ours?)?)?\\s*(?:(\\d+)\\s*m(?:in(?:utes?)?)?)?");
    private static final Pattern ISO = Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})");
    private static final Pattern DAY_MONTH = Pattern.compile("(\\d{1,2})[-/.](\\d{1,2})(?:[-/.](\\d{2,4}))?");

    /** The moment someone means, or null when it can't be read. Times without a day are the next time it comes. */
    public static ZonedDateTime parse(String input, ZonedDateTime now) {
        if (input == null) {
            return null;
        }
        String s = input.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (s.isEmpty()) {
            return null;
        }
        Matcher in = IN.matcher(s);
        if (in.matches() && (in.group(1) != null || in.group(2) != null || in.group(3) != null)) {
            long minutes = (in.group(1) == null ? 0 : Long.parseLong(in.group(1)) * 1440)
                    + (in.group(2) == null ? 0 : Long.parseLong(in.group(2)) * 60)
                    + (in.group(3) == null ? 0 : Long.parseLong(in.group(3)));
            return minutes <= 0 ? null : now.plusMinutes(minutes).withSecond(0).withNano(0);
        }
        // Split off the time (the last part with a ':' or '.', or a lone hour after a day)
        LocalTime time = null;
        String day = s;
        Matcher t = TIME.matcher(s);
        int found = -1;
        while (t.find()) {
            found = t.start();
            int h = Integer.parseInt(t.group(1));
            int m = Integer.parseInt(t.group(2));
            if (h > 23 || m > 59) {
                return null;
            }
            time = LocalTime.of(h, m);
        }
        if (time != null) {
            day = (s.substring(0, found) + s.substring(found).replaceFirst(TIME.pattern(), "")).trim();
            // a date written with dots ("5.12") must not be read as a time when a real time follows
        } else {
            // "sat 20" or "tomorrow 8u": a day followed by an hour
            String[] parts = s.split(" ");
            if (parts.length >= 2) {
                Matcher h = HOUR_ONLY.matcher(parts[parts.length - 1]);
                if (h.matches() && Integer.parseInt(h.group(1)) <= 23) {
                    time = LocalTime.of(Integer.parseInt(h.group(1)), 0);
                    day = s.substring(0, s.lastIndexOf(' ')).trim();
                }
            }
        }
        if (time == null) {
            return null; // a day without a time isn't a start time
        }
        day = day.replace(",", "").replace(" at ", " ").replace(" om ", " ").trim();
        if (day.endsWith(" at") || day.endsWith(" om")) {
            day = day.substring(0, day.length() - 3).trim();
        }
        LocalDate today = now.toLocalDate();
        LocalDate date;
        if (day.isEmpty()) {
            date = today;
            if (now.toLocalTime().isAfter(time)) {
                date = today.plusDays(1);
            }
        } else if (day.equals("today") || day.equals("tonight") || day.equals("vandaag") || day.equals("vanavond")) {
            date = today;
        } else if (day.equals("tomorrow") || day.equals("morgen")) {
            date = today.plusDays(1);
        } else if (DAYS.containsKey(day) || (day.startsWith("next ") && DAYS.containsKey(day.substring(5)))) {
            boolean next = day.startsWith("next ");
            DayOfWeek dow = DAYS.get(next ? day.substring(5) : day);
            int ahead = (dow.getValue() - today.getDayOfWeek().getValue() + 7) % 7;
            if (ahead == 0 && (next || !now.toLocalTime().isBefore(time))) {
                ahead = 7;
            }
            date = today.plusDays(ahead);
        } else {
            Matcher iso = ISO.matcher(day);
            Matcher dm = DAY_MONTH.matcher(day);
            try {
                if (iso.matches()) {
                    date = LocalDate.of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)));
                } else if (dm.matches()) {
                    int d = Integer.parseInt(dm.group(1));
                    int m = Integer.parseInt(dm.group(2));
                    if (dm.group(3) != null) {
                        int y = Integer.parseInt(dm.group(3));
                        date = LocalDate.of(y < 100 ? 2000 + y : y, m, d);
                    } else {
                        date = LocalDate.of(today.getYear(), m, d);
                        if (date.atTime(time).isBefore(now.toLocalDateTime())) {
                            date = date.plusYears(1); // "5-1" in December means next January
                        }
                    }
                } else {
                    return null;
                }
            } catch (java.time.DateTimeException e) {
                return null;
            }
        }
        return ZonedDateTime.of(date, time, now.getZone());
    }

    /** "Sat 5 Dec, 20:00" */
    public static String format(long millis, ZoneId zone) {
        ZonedDateTime z = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), zone);
        return z.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + z.getDayOfMonth() + " "
                + z.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + ", " + String.format("%02d:%02d", z.getHour(), z.getMinute());
    }

    /** "20:00" */
    public static String clock(long millis, ZoneId zone) {
        ZonedDateTime z = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), zone);
        return String.format("%02d:%02d", z.getHour(), z.getMinute());
    }

    /** "in 2 days", "in 3 h 20 min", "in 5 min", "now" */
    public static String until(long millis, long now) {
        long min = (millis - now + 59_999) / 60_000;
        if (min <= 0) {
            return "now";
        }
        if (min >= 2 * 1440) {
            return "in " + (min / 1440) + " days";
        }
        if (min >= 60) {
            return "in " + (min / 60) + " h" + (min % 60 == 0 ? "" : " " + (min % 60) + " min");
        }
        return "in " + min + " min";
    }
}
