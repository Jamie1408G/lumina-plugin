package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Boxing in a ring (the venue origin is the middle of the ring). Two players: 3 rounds of 40
 * seconds; every punch that lands (left-click with the gloves, close enough) is a point; a punch
 * while sprinting is a power punch (2 points, more knockback); sneaking is your guard and blocks
 * punches from the front. Nobody gets hurt. Most points wins. Alone: 30 seconds on the punching
 * bag, as many punches as you can.
 */
final class Boxing extends Game {

    private static final int ROUND_TICKS = 40 * 20, BREAK_TICKS = 8 * 20, ROUNDS = 3, BAG_TICKS = 30 * 20;
    private final double half;
    private final boolean solo;
    private final int[] score = new int[2];
    private final long[] lastPunch = new long[2];
    private int round = 1, clock, breakTicks;
    private BlockDisplay bag;
    private Interaction bagHit;
    private int bagWobble;

    Boxing(Sports sports, Venue venue, List<Player> players) {
        super(sports, venue, players);
        half = plugin.getConfig().getDouble("sports.boxing.size", 6) / 2;
        solo = players.size() == 1;
    }

    @Override
    void start() {
        if (solo) {
            Location c = venue.at(0, 0, 0);
            bag = c.getWorld().spawn(c.clone().add(0, 0.4, 0), BlockDisplay.class, d -> {
                d.setBlock(Material.RED_WOOL.createBlockData());
                d.setTransformation(new Transformation(new Vector3f(-0.35f, 0, -0.35f), new AxisAngle4f(),
                        new Vector3f(0.7f, 1.5f, 0.7f), new AxisAngle4f()));
                d.setInterpolationDuration(3);
                d.setPersistent(false);
            });
            bagHit = c.getWorld().spawn(c.clone().add(0, 0.4, 0), Interaction.class, i -> {
                i.setInteractionWidth(0.8f);
                i.setInteractionHeight(1.6f);
                i.setPersistent(false);
            });
            spawned.add(bag);
            spawned.add(bagHit);
            Player p = players.get(0);
            Location stand = venue.at(-1.6, 0, 0);
            stand.setYaw(venue.yaw);
            p.teleport(stand);
            tell("sports.boxing-bag", "seconds", BAG_TICKS / 20);
        } else {
            corners();
            tell("sports.boxing-start", "a", players.get(0).getName(), "b", players.get(1).getName(), "rounds", ROUNDS);
        }
        card();
    }

    private void corners() {
        Location a = venue.at(-half + 1, -half + 1, 0), b = venue.at(half - 1, half - 1, 0);
        a.setDirection(b.toVector().subtract(a.toVector()));
        b.setDirection(a.toVector().subtract(b.toVector()));
        players.get(0).teleport(a);
        players.get(1).teleport(b);
        for (Player p : players) {
            p.sendTitle(ChatColor.GOLD + plugin.msg().get("sports.boxing-round", "n", round), "", 5, 30, 5);
        }
        sound(Sound.BLOCK_BELL_USE, 1.0f);
    }

    @Override
    void quit(Player p) {
        if (!solo && !over) {
            Player other = players.get(1 - players.indexOf(p));
            tell("sports.boxing-forfeit", "player", p.getName(), "winner", other.getName());
        }
        end(null);
    }

    @Override
    void swing(Player p) {
        int me = players.indexOf(p);
        if (me < 0 || breakTicks > 0 || ticks - lastPunch[me] < 8) {
            return;
        }
        lastPunch[me] = ticks;
        RayTraceResult hit = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(), 3.2, 0.25,
                e -> solo ? e.equals(bagHit) : e.equals(players.get(1 - me)));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_WEAK, 0.6f, 1.2f);
        if (hit == null || hit.getHitEntity() == null) {
            return;
        }
        Entity target = hit.getHitEntity();
        boolean power = p.isSprinting();
        if (solo) {
            score[0]++;
            bagWobble = 6;
            float lean = (float) Math.toRadians(power ? 14 : 8);
            Vector away = target.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0).normalize();
            bag.setInterpolationDelay(0);
            bag.setTransformation(new Transformation(new Vector3f(-0.35f, 0, -0.35f),
                    new AxisAngle4f(lean, (float) away.getZ(), 0, (float) -away.getX()), new Vector3f(0.7f, 1.5f, 0.7f), new AxisAngle4f()));
            p.playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.9f, power ? 0.7f : 1.0f);
            card();
            return;
        }
        Player o = (Player) target;
        Vector dir = o.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() > 0) {
            dir.normalize();
        }
        // a guard (sneaking, facing the puncher) blocks
        Vector facing = o.getLocation().getDirection().setY(0);
        if (o.isSneaking() && facing.lengthSquared() > 0 && facing.normalize().dot(dir) < -0.3) {
            p.playSound(o.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.9f, 1.1f);
            o.setVelocity(dir.multiply(0.15));
            bar(p, "sports.boxing-blocked");
            return;
        }
        score[me] += power ? 2 : 1;
        o.setVelocity(dir.clone().multiply(power ? 0.7 : 0.4).setY(0.25));
        o.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, o.getLocation().add(0, 1.4, 0), power ? 6 : 3, 0.2, 0.2, 0.2, 0.1);
        o.getWorld().playSound(o.getLocation(), power ? Sound.ENTITY_PLAYER_ATTACK_CRIT : Sound.ENTITY_PLAYER_ATTACK_STRONG, 1f, 1f);
        o.playEffect(org.bukkit.EntityEffect.HURT);
        card();
    }

    @Override
    void tick() {
        for (Player p : players) {
            if (p.getWorld() != venue.world()) {
                quit(p);
                return;
            }
            double al = venue.along(p.getLocation()), ac = venue.across(p.getLocation());
            if (Math.abs(al) > half + 6 || Math.abs(ac) > half + 6) {
                quit(p);
                return;
            }
            if (Math.abs(al) > half - 0.3 || Math.abs(ac) > half - 0.3) {
                // the ropes push you back in
                Vector in = venue.origin().toVector().subtract(p.getLocation().toVector()).setY(0).normalize().multiply(0.3);
                p.setVelocity(in.setY(0.1));
            }
        }
        if (solo) {
            clock++;
            if (bagWobble > 0 && --bagWobble == 0) {
                bag.setInterpolationDelay(0);
                bag.setTransformation(new Transformation(new Vector3f(-0.35f, 0, -0.35f), new AxisAngle4f(),
                        new Vector3f(0.7f, 1.5f, 0.7f), new AxisAngle4f()));
            }
            if (clock % 20 == 0) {
                bar(players.get(0), "sports.boxing-bag-bar", "seconds", (BAG_TICKS - clock) / 20, "punches", score[0]);
            }
            if (clock >= BAG_TICKS) {
                sports.reward(players.get(0), sport());
                end("sports.boxing-bag-done", "punches", score[0]);
            }
            return;
        }
        if (breakTicks > 0) {
            if (--breakTicks == 0) {
                corners();
            } else if (breakTicks % 20 == 0) {
                for (Player p : players) {
                    bar(p, "sports.boxing-break", "seconds", breakTicks / 20, "n", round);
                }
            }
            return;
        }
        clock++;
        if (clock % 20 == 0) {
            for (Player p : players) {
                bar(p, "sports.boxing-bar", "n", round, "seconds", (ROUND_TICKS - clock) / 20,
                        "a", score[0], "b", score[1]);
            }
        }
        if (clock >= ROUND_TICKS) {
            sound(Sound.BLOCK_BELL_USE, 0.8f);
            clock = 0;
            if (round >= ROUNDS) {
                finish();
                return;
            }
            round++;
            breakTicks = BREAK_TICKS;
            card();
        }
    }

    private void card() {
        List<String> lines = new ArrayList<>();
        if (solo) {
            lines.add(plugin.msg().get("sports.boxing-line-punches", "punches", score[0]));
        } else {
            lines.add(ChatColor.WHITE + players.get(0).getName() + ChatColor.GRAY + "  " + score[0]);
            lines.add(ChatColor.WHITE + players.get(1).getName() + ChatColor.GRAY + "  " + score[1] + ChatColor.RESET);
            lines.add(plugin.msg().get("sports.boxing-line-round", "n", round, "of", ROUNDS));
        }
        for (Player p : players) {
            sidebar(p, plugin.msg().get("sports.boxing-card", "name", venue.name), lines);
        }
    }

    private void finish() {
        for (Player p : players) {
            sports.reward(p, sport());
        }
        if (score[0] == score[1]) {
            end("sports.boxing-draw", "a", score[0], "b", score[1]);
            return;
        }
        int w = score[0] > score[1] ? 0 : 1;
        for (Player p : players) {
            p.sendTitle(ChatColor.GOLD + plugin.msg().get("sports.boxing-winner", "player", players.get(w).getName()), "", 5, 50, 10);
        }
        end("sports.boxing-done", "winner", players.get(w).getName(), "a", score[0], "b", score[1]);
    }
}
