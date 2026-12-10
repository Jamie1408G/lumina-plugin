package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;

/**
 * The power meter, Wii style: right-click and it fills up and down; right-click again to shoot at
 * that power. Shown in the action bar.
 */
final class Meter {

    private final long startTick;
    private final int period;

    Meter(long nowTick, int period) {
        this.startTick = nowTick;
        this.period = period;
    }

    /** 0..1..0..1, a triangle wave. */
    double value(long nowTick) {
        double t = ((nowTick - startTick) % period) / (double) period;
        return t < 0.5 ? t * 2 : 2 - t * 2;
    }

    static String bar(double v) {
        int n = 20, full = (int) Math.round(v * n);
        ChatColor c = v > 0.85 ? ChatColor.RED : v > 0.6 ? ChatColor.GOLD : ChatColor.GREEN;
        StringBuilder sb = new StringBuilder();
        sb.append(c);
        for (int i = 0; i < n; i++) {
            if (i == full) {
                sb.append(ChatColor.DARK_GRAY);
            }
            sb.append('|');
        }
        return sb.toString();
    }
}
