package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Beer pong (cup pong) on a 3 x 7 table. The venue origin is the middle of the table top, facing
 * along it. Six cups stand in a triangle at each end. Stand behind your end, look where you want to
 * throw (higher = a higher arc), right-click for the power meter and right-click again to throw.
 * A ball that lands in a cup takes the cup away. Two players take turns, first to clear the other
 * end wins; alone you clear the far end in as few throws as you can.
 */
final class BeerPong extends Game {

    static final double CUP_SCALE = 0.36, CUP_TOP = 0.105, CUP_H = 0.36, BALL_R = 0.035;
    private final double halfL;
    private final boolean solo;
    /** cups[end][i]: along, across, alive (end 0 = the -along end, 1 = the +along end). */
    private final double[][][] cups = new double[2][6][2];
    private final boolean[][] alive = new boolean[2][6];
    private final ItemDisplay[][] cupShow = new ItemDisplay[2][6];
    private Ball ball;
    private int turn, throwsMade, flying;
    private int thrower;
    private final int[] sunk;

    BeerPong(Sports sports, Venue venue, List<Player> players) {
        super(sports, venue, players);
        halfL = plugin.getConfig().getDouble("sports.beerpong.length", 7) / 2;
        solo = players.size() == 1;
        sunk = new int[2];
    }

    @Override
    void start() {
        double[][] tri = {{0.30, -0.22}, {0.30, 0}, {0.30, 0.22}, {0.49, -0.11}, {0.49, 0.11}, {0.68, 0}};
        for (int end = 0; end < 2; end++) {
            double sign = end == 0 ? -1 : 1;
            for (int i = 0; i < 6; i++) {
                cups[end][i][0] = sign * (halfL - tri[i][0]);
                cups[end][i][1] = tri[i][1];
                alive[end][i] = !(solo && end == 0); // alone: only the far cups
                if (alive[end][i]) {
                    cupShow[end][i] = SportModels.stand(venue.at(cups[end][i][0], cups[end][i][1], 0), Material.RED_DYE,
                            "pong_cup", (float) CUP_SCALE, 0f);
                    spawned.add(cupShow[end][i]);
                }
            }
        }
        tell(solo ? "sports.pong-start-solo" : "sports.pong-start", "name", venue.name, "a", players.get(0).getName(),
                "b", players.get(solo ? 0 : 1).getName());
        announce();
        scoreCard();
    }

    private Player current() {
        return players.get(turn % players.size());
    }

    /** The end the current player throws from (they aim at the other end). */
    private int ownEnd() {
        return solo ? 0 : turn % 2;
    }

    private void announce() {
        bar(current(), "sports.pong-your-turn");
        if (!solo) {
            tell("sports.pong-turn", "player", current().getName());
        }
    }

    @Override
    void use(Player p) {
        if (ball != null) {
            bar(p, "sports.pong-wait");
            return;
        }
        if (p != current()) {
            bar(p, "sports.pong-not-your-turn", "player", current().getName());
            return;
        }
        int own = ownEnd();
        double along = venue.along(p.getLocation());
        boolean behind = own == 0 ? along < -halfL + 0.6 : along > halfL - 0.6;
        if (!behind || Math.abs(venue.across(p.getLocation())) > 3 || Math.abs(along) > halfL + 4) {
            bar(p, "sports.pong-stand-behind");
            return;
        }
        Double power = meterClick(p, 34);
        if (power == null) {
            return;
        }
        Vector dir = p.getEyeLocation().getDirection().normalize();
        if (dir.getY() < 0.05) {
            dir.setY(0.05).normalize();
        }
        Location from = p.getEyeLocation().add(dir.clone().multiply(0.6)).add(0, -0.2, 0);
        ball = new Ball(from, Material.SNOWBALL, "pong_ball", 0.08f, BALL_R);
        ball.bounce = 0.55;
        ball.gravity = 0.03;
        ball.drag = 0.995;
        ball.vel = dir.multiply(0.18 + power * 0.42);
        spawned.add(ball.display);
        thrower = turn % players.size();
        throwsMade++;
        flying = 0;
        p.getWorld().playSound(from, Sound.ENTITY_SNOWBALL_THROW, 0.7f, 1.3f);
    }

    @Override
    void tick() {
        if (ball == null) {
            return;
        }
        ball.tick();
        flying++;
        Vector pos = ball.pos;
        Location l = pos.toLocation(ball.world);
        double along = venue.along(l), across = venue.across(l);
        double up = pos.getY() - venue.origin().getY();
        int target = 1 - ownEnd();
        for (int i = 0; i < 6; i++) {
            if (!alive[target][i]) {
                continue;
            }
            double d = Math.hypot(along - cups[target][i][0], across - cups[target][i][1]);
            if (d < CUP_TOP - BALL_R * 0.3 && up < CUP_H + 0.02 && up > 0.05 && ball.vel.getY() <= 0) {
                sink(target, i, l);
                return;
            }
            if (d < CUP_TOP + BALL_R && up < CUP_H && up > 0) {
                // off the side of the cup
                Vector away = l.toVector().subtract(venue.at(cups[target][i][0], cups[target][i][1], up).toVector()).setY(0);
                if (away.lengthSquared() > 1e-9) {
                    away.normalize();
                    double into = ball.vel.getX() * away.getX() + ball.vel.getZ() * away.getZ();
                    if (into < 0) {
                        ball.vel.setX(ball.vel.getX() - 1.6 * into * away.getX());
                        ball.vel.setZ(ball.vel.getZ() - 1.6 * into * away.getZ());
                        ball.world.playSound(l, Sound.BLOCK_BAMBOO_HIT, 0.6f, 1.8f);
                    }
                }
            }
        }
        if (ball.stopped() || up < -2 || flying > 140 || Math.abs(along) > halfL + 12 || Math.abs(across) > 12) {
            miss();
        }
    }

    private void sink(int end, int i, Location at) {
        alive[end][i] = false;
        cupShow[end][i].remove();
        spawned.remove(cupShow[end][i]);
        at.getWorld().playSound(at, Sound.ENTITY_GENERIC_SPLASH, 0.8f, 1.6f);
        at.getWorld().spawnParticle(Particle.SPLASH, at, 12, 0.05, 0.05, 0.05, 0.1);
        sunk[thrower]++;
        tell("sports.pong-sunk", "player", players.get(thrower).getName());
        clearBall();
        boolean any = false;
        for (boolean a : alive[end]) {
            any |= a;
        }
        scoreCard();
        if (!any) {
            for (Player p : players) {
                sports.reward(p, sport());
            }
            if (solo) {
                end("sports.pong-done-solo", "throws", throwsMade);
            } else {
                end("sports.pong-done", "winner", players.get(thrower).getName());
            }
            return;
        }
        if (!solo) {
            turn++;
        }
        announce();
    }

    private void miss() {
        clearBall();
        if (solo && throwsMade >= 30) {
            end("sports.pong-out-of-balls", "cups", sunk[0]);
            return;
        }
        if (!solo) {
            turn++;
        }
        announce();
    }

    private void clearBall() {
        if (ball != null) {
            ball.remove();
            spawned.remove(ball.display);
            ball = null;
        }
    }

    private void scoreCard() {
        List<String> lines = new ArrayList<>();
        if (solo) {
            lines.add(ChatColor.GRAY + plugin.msg().get("sports.pong-line-throws", "throws", throwsMade));
            lines.add(ChatColor.GRAY + plugin.msg().get("sports.pong-line-sunk", "cups", sunk[0]));
        } else {
            for (int i = 0; i < 2; i++) {
                lines.add((i == turn % 2 ? ChatColor.AQUA + "» " : ChatColor.WHITE + "  ") + players.get(i).getName()
                        + ChatColor.GRAY + ": " + ChatColor.WHITE + sunk[i] + "/6");
            }
        }
        for (Player p : players) {
            sidebar(p, ChatColor.RED + "" + ChatColor.BOLD + plugin.msg().get("sports.name-beerpong"), lines);
        }
    }
}
