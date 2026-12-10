package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * Home-run derby. The venue origin is home plate, facing the pitcher. Ten pitches come in; swing
 * (left-click with the bat) as the ball reaches you. Good timing sends it far: early pulls it to
 * the left, late pushes it right; looking up hits it higher. Over the fence (sports.baseball.fence,
 * 60 blocks) between the foul lines is a home run.
 */
final class Baseball extends Game {

    private static final int PITCHES = 10;
    private Ball ball;
    private int pitch, homers, wait = 40;
    private double best;
    private enum State { WAIT, PITCH, HIT }
    private State state = State.WAIT;
    private boolean swung;
    private int stateTicks;

    Baseball(Sports sports, Venue venue, List<Player> players) {
        super(sports, venue, players);
    }

    private Player player() {
        return players.get(0);
    }

    private double fence() {
        return plugin.getConfig().getDouble("sports.baseball.fence", 60);
    }

    @Override
    void start() {
        tell("sports.baseball-start", "name", venue.name, "pitches", PITCHES, "fence", Math.round(fence()));
        score();
    }

    @Override
    void swing(Player p) {
        if (state != State.PITCH || swung) {
            return;
        }
        swung = true;
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.0f);
        Location b = ball.location();
        double along = venue.along(b), across = venue.across(b), up = b.getY() - venue.y;
        // the sweet spot: the ball about half a block in front of the plate, at bat height
        double timing = along - 0.6;
        boolean reach = Math.abs(across) < 1.6 && up > 0.2 && up < 2.4 && along > -1.2 && along < 3.2;
        if (!reach) {
            bar(p, "sports.baseball-miss");
            return;
        }
        double quality = Math.max(0, 1 - Math.abs(timing) / 2.0) * Math.max(0.3, 1 - Math.abs(up - 1.1) / 1.6);
        // early (ball still far): pull to the left; late: push to the right
        double spray = Math.toRadians(Math.max(-60, Math.min(60, -timing * 28)));
        double lift = Math.toRadians(Math.max(5, Math.min(45, -p.getLocation().getPitch() + 22)));
        double speed = 0.9 + 2.1 * quality;
        Vector f = venue.forward(), r = venue.right();
        Vector flat = f.clone().multiply(Math.cos(spray)).add(r.clone().multiply(Math.sin(spray)));
        ball.vel = flat.multiply(Math.cos(lift) * speed).setY(Math.sin(lift) * speed);
        ball.gravity = 0.03;
        ball.drag = 0.995;
        state = State.HIT;
        stateTicks = 0;
        p.playSound(p.getLocation(), quality > 0.75 ? Sound.ENTITY_GENERIC_EXPLODE : Sound.BLOCK_WOOD_BREAK, 0.6f, 1.6f);
        p.getWorld().spawnParticle(Particle.CRIT, b, 12, 0.2, 0.2, 0.2, 0.2);
    }

    @Override
    void tick() {
        Player p = player();
        if (p.getWorld() != venue.world() || p.getLocation().distance(venue.origin()) > 12) {
            end("sports.ended-walked-away");
            return;
        }
        stateTicks++;
        switch (state) {
            case WAIT -> {
                if (stateTicks >= wait) {
                    if (pitch >= PITCHES) {
                        finish();
                        return;
                    }
                    pitch++;
                    Location mound = venue.at(18, 0, 1.6);
                    if (ball == null) {
                        ball = new Ball(mound, Material.SNOWBALL, "baseball", 0.15f, 0.06);
                        spawned.add(ball.display);
                    } else {
                        ball.place(mound);
                    }
                    Location target = venue.at(0, (Math.random() - 0.5) * 0.8, 0.9 + Math.random() * 0.6);
                    Vector v = target.toVector().subtract(mound.toVector());
                    double speed = 1.05 + Math.random() * 0.45;
                    double t = v.length() / speed;
                    ball.gravity = 0.012;
                    ball.drag = 1.0;
                    Vector vel = v.multiply(1 / t);
                    vel.setY(vel.getY() + ball.gravity * t / 2);
                    ball.vel = vel;
                    swung = false;
                    state = State.PITCH;
                    stateTicks = 0;
                    bar(p, "sports.baseball-pitch", "n", pitch, "of", PITCHES);
                    p.playSound(p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 0.7f, 0.8f);
                }
            }
            case PITCH -> {
                ball.tick();
                if (venue.along(ball.location()) < -3 || stateTicks > 60) {
                    bar(p, swung ? "sports.baseball-miss" : "sports.baseball-strike");
                    p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6f, 0.6f);
                    state = State.WAIT;
                    stateTicks = 0;
                    wait = 40;
                    score();
                }
            }
            case HIT -> {
                ball.tick();
                Location b = ball.location();
                double dist = Math.hypot(venue.along(b), venue.across(b));
                if (stateTicks % 3 == 0) {
                    bar(p, "sports.baseball-flying", "distance", Math.round(dist));
                }
                if (ball.onGround || b.getY() < venue.y - 3 || stateTicks > 200) {
                    double angle = Math.toDegrees(Math.atan2(venue.across(b), venue.along(b)));
                    boolean fair = Math.abs(angle) <= 45 && venue.along(b) > 0;
                    if (!fair) {
                        bar(p, "sports.baseball-foul", "distance", Math.round(dist));
                    } else if (dist >= fence()) {
                        homers++;
                        p.sendTitle(ChatColor.GOLD + "" + ChatColor.BOLD + plugin.msg().get("sports.baseball-homer"),
                                ChatColor.WHITE + plugin.msg().get("sports.baseball-distance", "distance", Math.round(dist)), 5, 40, 10);
                        sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.2f);
                        b.getWorld().spawnParticle(Particle.FIREWORK, b.clone().add(0, 1, 0), 50, 1, 1, 1, 0.1);
                    } else {
                        bar(p, "sports.baseball-caught", "distance", Math.round(dist));
                    }
                    if (fair) {
                        best = Math.max(best, dist);
                    }
                    state = State.WAIT;
                    stateTicks = 0;
                    wait = 50;
                    score();
                }
            }
        }
    }

    private void score() {
        sidebar(player(), plugin.msg().get("sports.baseball-card", "name", venue.name), List.of(
                plugin.msg().get("sports.baseball-line-pitch", "n", pitch, "of", PITCHES),
                plugin.msg().get("sports.baseball-line-homers", "homers", homers),
                plugin.msg().get("sports.baseball-line-best", "best", Math.round(best)),
                plugin.msg().get("sports.baseball-line-fence", "fence", Math.round(fence()))));
    }

    private void finish() {
        sports.reward(player(), sport());
        end("sports.baseball-done", "homers", homers, "best", Math.round(best));
    }
}
