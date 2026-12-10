package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Golf on a course of holes (a tee and a cup each, with a par). Walk to your ball, look where you
 * want it to go and right-click for the power meter (a dotted line shows the aim); right-click
 * again to hit. Looking down putts along the ground; looking up lofts the ball (a chip or a drive).
 * Sand slows it, the green lets it roll, water or falling off the course costs a stroke and puts
 * it back. Sink it in the cup: next hole. 10 strokes on a hole and you pick up.
 */
final class Golf extends Game {

    private int hole;
    private int strokes;
    private final List<Integer> card = new ArrayList<>();
    private Ball ball;
    private Location lastLie;
    private boolean flying;
    private int sinkTicks;

    Golf(Sports sports, Venue venue, List<Player> players) {
        super(sports, venue, players);
    }

    private Player player() {
        return players.get(0);
    }

    private Venue.Hole current() {
        return venue.holes.get(hole);
    }

    private org.bukkit.entity.ItemDisplay flag;

    @Override
    void start() {
        tell("sports.golf-start", "name", venue.name, "holes", venue.holes.size());
        startHole();
    }

    private void startHole() {
        strokes = 0;
        Location tee = Venue.loc(current().tee).add(0, 0.15, 0);
        if (ball == null) {
            ball = new Ball(tee, Material.SNOWBALL, "golf_ball", 0.17f, 0.07);
            ball.bounce = 0.35;
            spawned.add(ball.display);
        } else {
            ball.place(tee);
        }
        lastLie = tee.clone();
        flying = false;
        Location cup = Venue.loc(current().cup);
        // the flag stands in the cup of the hole you are playing (pole bottom at model y -16)
        Location pole = cup.clone().add(0.18, -0.35, 0.18);
        if (flag == null || !flag.isValid()) {
            flag = SportModels.stand(pole, Material.WHITE_BANNER, "golf_flag", 1f, -16f);
            spawned.add(flag);
        } else {
            flag.teleport(pole);
        }
        Player p = player();
        plugin.msg().send(p, "sports.golf-hole", "n", hole + 1, "par", current().par,
                "distance", Math.round(tee.distance(cup)));
        p.setCompassTarget(tee);
        scoreCard();
    }

    @Override
    void use(Player p) {
        if (flying || sinkTicks > 0) {
            return;
        }
        if (p.getWorld() != ball.world || p.getLocation().distance(ball.location()) > 3.5) {
            meters.remove(p.getUniqueId());
            bar(p, "sports.golf-walk", "distance", Math.round(p.getWorld() == ball.world ? p.getLocation().distance(ball.location()) : 0));
            p.setCompassTarget(ball.location());
            return;
        }
        Double power = meterClick(p, 36);
        if (power == null) {
            return;
        }
        double yaw = Math.toRadians(p.getLocation().getYaw());
        double pitch = -p.getLocation().getPitch(); // up is positive
        double angle;
        double speed;
        if (pitch < 6) {
            angle = 0; // a putt
            speed = 0.06 + 0.75 * power;
        } else {
            angle = Math.toRadians(Math.min(55, pitch));
            speed = 0.25 + 1.45 * power;
        }
        Vector dir = new Vector(-Math.sin(yaw) * Math.cos(angle), Math.sin(angle), Math.cos(yaw) * Math.cos(angle));
        ball.vel = dir.multiply(speed);
        lastLie = ball.location();
        flying = true;
        strokes++;
        p.playSound(p.getLocation(), angle == 0 ? Sound.BLOCK_STONE_BUTTON_CLICK_ON : Sound.ENTITY_ARROW_SHOOT, 0.9f, angle == 0 ? 1.6f : 1.4f);
        scoreCard();
    }

    @Override
    void tick() {
        Player p = player();
        if (sinkTicks > 0) {
            if (--sinkTicks == 0) {
                hole++;
                if (hole >= venue.holes.size()) {
                    finish();
                } else {
                    startHole();
                }
            }
            return;
        }
        Meter m = meters.get(p.getUniqueId());
        if (m != null && ticks % 3 == 0) {
            // the aim line
            double yaw = Math.toRadians(p.getLocation().getYaw());
            Vector d = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
            for (int i = 1; i <= 6; i++) {
                p.spawnParticle(Particle.END_ROD, ball.location().add(d.clone().multiply(i * 0.8)).add(0, 0.1, 0), 1, 0, 0, 0, 0);
            }
        }
        if (p.getWorld() == ball.world && p.getLocation().distance(ball.location()) > 160) {
            end("sports.golf-left");
            return;
        }
        if (!flying) {
            return;
        }
        ball.tick();
        Location at = ball.location();
        Location cup = Venue.loc(current().cup);
        double flat = Math.hypot(at.getX() - cup.getX(), at.getZ() - cup.getZ());
        if (cup.getWorld() == at.getWorld() && flat < 0.32 && Math.abs(at.getY() - cup.getY()) < 1.2 && ball.vel.length() < 0.45) {
            sink();
            return;
        }
        if (ball.inWater || at.getY() < lastLie.getY() - 40) {
            strokes++;
            plugin.msg().send(p, ball.inWater ? "sports.golf-water" : "sports.golf-lost");
            ball.place(lastLie);
            flying = false;
            scoreCard();
            return;
        }
        if (ticks % 4 == 0) {
            bar(p, "sports.golf-flying", "distance", Math.round(flat));
        }
        if (ball.stopped()) {
            flying = false;
            if (strokes >= 10) {
                plugin.msg().send(p, "sports.golf-pickup");
                card.add(10);
                sinkTicks = 40;
                return;
            }
            bar(p, "sports.golf-lie", "distance", Math.round(flat), "stroke", strokes + 1);
            p.setCompassTarget(at);
        }
    }

    private void sink() {
        Player p = player();
        flying = false;
        ball.place(Venue.loc(current().cup).add(0, -0.3, 0));
        card.add(strokes);
        int diff = strokes - current().par;
        String name = strokes == 1 ? "hole-in-one" : switch (diff) {
            case -3 -> "albatross";
            case -2 -> "eagle";
            case -1 -> "birdie";
            case 0 -> "par";
            case 1 -> "bogey";
            case 2 -> "double-bogey";
            default -> diff < 0 ? "eagle" : "over";
        };
        p.sendTitle(ChatColor.GREEN + plugin.msg().get("sports.golf-" + name), ChatColor.GRAY
                + plugin.msg().get("sports.golf-strokes", "strokes", strokes), 5, 40, 10);
        p.playSound(p.getLocation(), diff <= -1 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.BLOCK_NOTE_BLOCK_CHIME, 0.9f, 1.2f);
        sinkTicks = 50;
        scoreCard();
    }

    private void scoreCard() {
        List<String> lines = new ArrayList<>();
        int total = 0, par = 0;
        for (int i = 0; i < venue.holes.size() && lines.size() < 13; i++) {
            Venue.Hole h = venue.holes.get(i);
            String s;
            if (i < card.size()) {
                s = String.valueOf(card.get(i));
                total += card.get(i);
                par += h.par;
            } else if (i == hole) {
                s = ChatColor.YELLOW + "" + strokes + "…";
            } else {
                s = "";
            }
            lines.add((i == hole ? ChatColor.YELLOW : ChatColor.GRAY) + plugin.msg().get("sports.golf-line", "n", i + 1, "par", h.par)
                    + " " + ChatColor.WHITE + s);
        }
        int diff = total - par;
        lines.add(ChatColor.GOLD + plugin.msg().get("sports.golf-total", "total", total,
                "diff", diff == 0 ? "E" : (diff > 0 ? "+" : "") + diff));
        sidebar(player(), plugin.msg().get("sports.golf-card", "name", venue.name), lines);
    }

    private void finish() {
        int total = 0, par = 0;
        for (int i = 0; i < card.size(); i++) {
            total += card.get(i);
            par += venue.holes.get(i).par;
        }
        sports.reward(player(), sport());
        int diff = total - par;
        end("sports.golf-done", "total", total, "par", par, "diff", diff == 0 ? "E" : (diff > 0 ? "+" : "") + diff);
    }
}
