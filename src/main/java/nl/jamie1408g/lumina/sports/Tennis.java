package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * Tennis, for two players or one against Lumi Bot. The venue origin is the middle of the net,
 * facing the far half (the second player's, or the bot's). Swing (left-click with the racket) when
 * the ball is near you to hit it where you look; look up for a lob. The server swings to serve.
 * Normal tennis rules: one bounce, not out, not into the net; 15-30-40, deuce and advantage;
 * first to win 2 games wins the match.
 */
final class Tennis extends Game {

    private final double halfLen, halfWid;
    private Ball ball;
    private ArmorStand bot;
    private final boolean solo;
    private final int[] points = new int[2], games = new int[2];
    private int server;
    private int lastHitter = -1, bounces, pause = 40;
    private boolean inPlay, wasAir;
    private long botMissUntil;
    private final long[] swingCd = new long[2];

    Tennis(Sports sports, Venue venue, List<Player> players) {
        super(sports, venue, players);
        halfLen = plugin.getConfig().getDouble("sports.tennis.length", 24) / 2;
        halfWid = plugin.getConfig().getDouble("sports.tennis.width", 9) / 2;
        solo = players.size() == 1;
    }

    /** Side 0 is the near half (along < 0), side 1 the far half. */
    private int sideOf(Location l) {
        return venue.along(l) < 0 ? 0 : 1;
    }

    private Player playerOn(int side) {
        if (solo) {
            return side == 0 ? players.get(0) : null;
        }
        return players.get(side);
    }

    private String name(int side) {
        Player p = playerOn(side);
        return p != null ? p.getName() : plugin.msg().get("sports.tennis-bot");
    }

    @Override
    void start() {
        Location near = venue.at(-halfLen + 1, 0, 1.2);
        ball = new Ball(near, Material.SLIME_BALL, "tennis_ball", 0.15f, 0.06);
        ball.bounce = 0.72;
        ball.gravity = 0.022;
        ball.drag = 0.995;
        spawned.add(ball.display);
        if (solo) {
            Location at = venue.at(halfLen - 0.5, 0, 0);
            at.setYaw(venue.yaw + 180);
            bot = venue.world().spawn(at, ArmorStand.class, a -> {
                a.setArms(true);
                a.setBasePlate(false);
                a.setGravity(false);
                a.setInvulnerable(true);
                a.setPersistent(false);
                a.setCustomName(ChatColor.AQUA + plugin.msg().get("sports.tennis-bot"));
                a.setCustomNameVisible(true);
                a.getEquipment().setItem(EquipmentSlot.HAND, SportModels.item(Material.BRUSH, "racket"));
                a.getEquipment().setItem(EquipmentSlot.HEAD, SportModels.item(Material.LIGHT_BLUE_CONCRETE, "bot_head"));
            });
            spawned.add(bot);
        }
        tell(solo ? "sports.tennis-start-solo" : "sports.tennis-start", "name", venue.name,
                "a", name(0), "b", name(1));
        scoreCard();
    }

    @Override
    void quit(Player p) {
        if (!solo && !over) {
            int side = players.indexOf(p);
            tell("sports.tennis-forfeit", "player", p.getName(), "winner", name(1 - side));
        }
        end(null);
    }

    private Location serveSpot() {
        Player p = playerOn(server);
        if (p != null) {
            return p.getLocation().add(0, 2.3, 0);
        }
        return bot.getLocation().add(0, 2.3, 0);
    }

    @Override
    void swing(Player p) {
        int side = players.indexOf(p);
        if (side < 0 || ticks - swingCd[side] < 6) {
            return;
        }
        swingCd[side] = ticks;
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, 1.5f);
        if (!inPlay) {
            if (pause > 0 || server != side) {
                return;
            }
            // serve: from above your head, where you look, into the other half
            ball.place(serveSpot());
            hit(side, p.getLocation().getYaw(), p.getLocation().getPitch(), true);
            inPlay = true;
            return;
        }
        if (lastHitter == side || sideOf(ball.location()) != side) {
            return;
        }
        Location reachFrom = p.getLocation().add(0, 1.0, 0);
        if (ball.location().distance(reachFrom) > 3.2) {
            return;
        }
        hit(side, p.getLocation().getYaw(), p.getLocation().getPitch(), false);
    }

    /** Sends the ball from side to the other half, in the direction of yaw (forced over the net). */
    private void hit(int side, float yaw, float pitch, boolean serve) {
        double r = Math.toRadians(yaw);
        Vector dir = new Vector(-Math.sin(r), 0, Math.cos(r));
        Vector f = venue.forward(), rt = venue.right();
        double a = dir.dot(f), c = dir.dot(rt);
        double toward = side == 0 ? 1 : -1;
        a = Math.abs(a) < 0.35 ? 0.35 * toward : Math.abs(a) * toward;
        Vector flat = f.clone().multiply(a).add(rt.clone().multiply(c)).normalize();
        double up = -pitch; // looking up: a lob
        double speed = serve ? 0.95 : 0.8 + Math.random() * 0.1;
        double vy = serve ? 0.08 : Math.max(0.18, Math.min(0.6, 0.26 + up / 120.0));
        if (up > 25) {
            speed *= 0.7; // a lob goes high and slower
        }
        ball.vel = flat.multiply(speed).setY(vy);
        lastHitter = side;
        bounces = 0;
        wasAir = true;
        ball.display.getWorld().playSound(ball.location(), Sound.ENTITY_SLIME_ATTACK, 1f, 1.6f);
    }

    /** Lumi Bot hits back to a random spot in the near half. */
    private void botHit() {
        Location from = ball.location();
        Location target = venue.at(-(3 + Math.random() * (halfLen - 4.5)), (Math.random() - 0.5) * 2 * (halfWid - 1), 0.1);
        Vector d = target.toVector().subtract(from.toVector());
        double t = 30 + Math.random() * 10;
        Vector v = d.multiply(1 / t);
        v.setY(v.getY() + ball.gravity * t / 2);
        ball.vel = v;
        lastHitter = 1;
        bounces = 0;
        wasAir = true;
        bot.swingMainHand();
        ball.display.getWorld().playSound(from, Sound.ENTITY_SLIME_ATTACK, 1f, 1.5f);
    }

    @Override
    void tick() {
        for (Player p : players) {
            if (p.getWorld() != venue.world() || p.getLocation().distance(venue.origin()) > halfLen + 20) {
                quit(p);
                return;
            }
        }
        if (solo) {
            moveBot();
        }
        if (!inPlay) {
            if (pause > 0) {
                pause--;
                if (pause == 0) {
                    for (Player p : players) {
                        bar(p, "sports.tennis-serve", "player", name(server));
                    }
                }
                return;
            }
            ball.place(serveSpot());
            if (solo && server == 1 && ticks % 40 == 0) {
                ball.place(serveSpot());
                botHit();
                inPlay = true;
            }
            return;
        }
        double before = venue.along(ball.location());
        double vyBefore = ball.vel.getY();
        ball.tick();
        Location b = ball.location();
        double along = venue.along(b), across = venue.across(b), height = b.getY() - venue.y;
        // the net
        if (Math.signum(before) != Math.signum(along) && height < 1.05 && Math.abs(across) <= halfWid + 1) {
            ball.vel = new Vector(0, -0.1, 0);
            sound(Sound.BLOCK_WOOL_HIT, 1f);
            pointTo(1 - lastHitter, "sports.tennis-net");
            return;
        }
        // a bounce
        if (ball.onGround && vyBefore < -0.02) {
            int side = sideOf(b);
            boolean in = Math.abs(along) <= halfLen && Math.abs(across) <= halfWid;
            b.getWorld().spawnParticle(Particle.DUST_PLUME, b, 3, 0.05, 0, 0.05, 0);
            if (bounces == 0) {
                if (side == lastHitter) {
                    pointTo(1 - lastHitter, "sports.tennis-own-side");
                    return;
                }
                if (!in) {
                    pointTo(1 - lastHitter, "sports.tennis-out");
                    return;
                }
                bounces = 1;
            } else {
                pointTo(lastHitter, "sports.tennis-two-bounces");
                return;
            }
        }
        if (height < -4 || Math.abs(along) > halfLen + 25 || Math.abs(across) > halfWid + 25) {
            pointTo(bounces == 0 ? 1 - lastHitter : lastHitter, "sports.tennis-out");
            return;
        }
        if (ball.stopped()) {
            pointTo(lastHitter, "sports.tennis-two-bounces");
            return;
        }
        if (solo && ticks > botMissUntil && lastHitter == 0 && sideOf(b) == 1 && b.distance(bot.getLocation().add(0, 1, 0)) < 2.6
                && height < 3 && (bounces == 1 || Math.random() < 0.15)) {
            if (Math.random() < plugin.getConfig().getDouble("sports.tennis.bot-skill", 0.85)) {
                botHit();
            } else {
                botMissUntil = ticks + 40; // a miss: the ball goes past Lumi Bot
            }
        }
    }

    private void moveBot() {
        Location at = bot.getLocation();
        double targetAcross = inPlay ? venue.across(ball.location()) : 0;
        double targetAlong = halfLen - 0.5;
        if (inPlay && lastHitter == 0 && bounces == 1) {
            targetAlong = Math.max(halfLen * 0.4, Math.min(halfLen + 2, venue.along(ball.location()) + 1));
        }
        double curAcross = venue.across(at), curAlong = venue.along(at);
        double dAcross = Math.max(-0.28, Math.min(0.28, targetAcross - curAcross));
        double dAlong = Math.max(-0.2, Math.min(0.2, targetAlong - curAlong));
        Location next = venue.at(curAlong + dAlong, curAcross + dAcross, 0);
        next.setYaw(venue.yaw + 180);
        bot.teleport(next);
    }

    private static String call(int p) {
        return switch (p) {
            case 0 -> "0";
            case 1 -> "15";
            case 2 -> "30";
            default -> "40";
        };
    }

    private void pointTo(int side, String why) {
        inPlay = false;
        pause = 50;
        tell(why, "player", name(1 - side));
        points[side]++;
        int o = 1 - side;
        if (points[side] >= 4 && points[side] - points[o] >= 2) {
            games[side]++;
            points[0] = 0;
            points[1] = 0;
            server = 1 - server;
            tell("sports.tennis-game", "player", name(side), "a", games[0], "b", games[1]);
            sound(Sound.ENTITY_PLAYER_LEVELUP, 1.2f);
            if (games[side] >= plugin.getConfig().getInt("sports.tennis.games", 2)) {
                for (Player p : players) {
                    p.sendTitle(ChatColor.GOLD + plugin.msg().get("sports.tennis-winner", "player", name(side)), "", 5, 50, 10);
                    sports.reward(p, sport());
                }
                end("sports.tennis-done", "winner", name(side), "a", games[0], "b", games[1]);
                return;
            }
        } else {
            sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1.5f);
        }
        lastHitter = -1;
        bounces = 0;
        scoreCard();
    }

    private String score() {
        int a = points[0], b = points[1];
        if (a >= 3 && b >= 3) {
            if (a == b) {
                return plugin.msg().get("sports.tennis-deuce");
            }
            return plugin.msg().get("sports.tennis-advantage", "player", name(a > b ? 0 : 1));
        }
        return call(a) + " - " + call(b);
    }

    private void scoreCard() {
        List<String> lines = List.of(
                ChatColor.WHITE + name(0) + ChatColor.GRAY + "  " + games[0],
                ChatColor.WHITE + name(1) + ChatColor.GRAY + "  " + games[1] + ChatColor.RESET,
                ChatColor.GOLD + score(),
                ChatColor.GRAY + plugin.msg().get("sports.tennis-serving", "player", name(server)));
        for (Player p : players) {
            sidebar(p, plugin.msg().get("sports.tennis-card", "name", venue.name), lines);
        }
    }
}
