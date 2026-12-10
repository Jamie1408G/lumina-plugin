package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Ten-pin bowling on a lane. The venue origin is the foul line, facing down the lane. Stand at
 * the line where you want to release, look where you want to roll, right-click to start the power
 * meter and right-click again to bowl. Turning your head in the first second after the throw puts
 * spin on the ball, so it hooks. Ten frames with strikes and spares, a score card on the side.
 * Pins and ball are simulated in 2D on the lane (circles that bump into each other).
 */
final class Bowling extends Game {

    /** Lane length (foul line to the last row of pins) and width between the gutters, in blocks. */
    private final double length, width;
    private final double ballR, pinR, spacing;

    private static final class Pin {
        double lat, fwd, vLat, vFwd;
        boolean down, gone;
        BlockDisplay body;
    }

    private final Pin[] pins = new Pin[10];
    private BlockDisplay ballShow;
    // the ball
    private boolean rolling;
    private double bLat, bFwd, vLat, vFwd, spin;
    private float releaseYaw;
    private boolean gutter;
    private int rollTicks;
    // the score
    private final List<Integer> rolls = new ArrayList<>();
    private int frame = 1, roll = 1, standingBefore = 10;
    private int waitTicks;

    Bowling(Sports sports, Venue venue, List<Player> players) {
        super(sports, venue, players);
        length = Math.max(8, plugin.getConfig().getDouble("sports.bowling.length", 18));
        width = Math.max(1, plugin.getConfig().getDouble("sports.bowling.width", 2));
        ballR = width * 0.104;
        pinR = width * 0.06;
        spacing = width * 0.29;
    }

    private Player player() {
        return players.get(0);
    }

    @Override
    void start() {
        setPins(true);
        ballShow = venue.world().spawn(venue.at(-0.5, 0, 0.1), BlockDisplay.class, d -> {
            d.setBlock(Material.BLUE_CONCRETE.createBlockData());
            float s = (float) (ballR * 2);
            d.setTransformation(new Transformation(new Vector3f(-s / 2, 0, -s / 2), new AxisAngle4f(),
                    new Vector3f(s, s, s), new AxisAngle4f()));
            d.setTeleportDuration(1);
            d.setPersistent(false);
        });
        spawned.add(ballShow);
        tell("sports.bowling-start", "name", venue.name);
        scoreCard();
    }

    private Location pinSpot(int i) {
        int row = i == 0 ? 0 : i < 3 ? 1 : i < 6 ? 2 : 3;
        int first = row == 0 ? 0 : row == 1 ? 1 : row == 2 ? 3 : 6;
        int k = i - first;
        double lat = (k - row / 2.0) * spacing;
        double fwd = length - 3 * spacing * 0.866 + row * spacing * 0.866;
        return venue.at(fwd, lat, 0);
    }

    /** Puts up all ten pins (a new frame) or only clears the fallen ones (after the first roll). */
    private void setPins(boolean all) {
        for (int i = 0; i < 10; i++) {
            Pin p = pins[i];
            if (all) {
                if (p != null && p.body != null) {
                    p.body.remove();
                    spawned.remove(p.body);
                }
                p = new Pin();
                pins[i] = p;
                int row = i == 0 ? 0 : i < 3 ? 1 : i < 6 ? 2 : 3;
                int first = row == 0 ? 0 : row == 1 ? 1 : row == 2 ? 3 : 6;
                p.lat = (i - first - row / 2.0) * spacing;
                p.fwd = length - 3 * spacing * 0.866 + row * spacing * 0.866;
                Location at = pinSpot(i);
                float w = (float) (pinR * 2), h = (float) (width * 0.36);
                p.body = venue.world().spawn(at, BlockDisplay.class, d -> {
                    d.setBlock(Material.WHITE_CONCRETE.createBlockData());
                    d.setTransformation(new Transformation(new Vector3f(-w / 2, 0, -w / 2), new AxisAngle4f(),
                            new Vector3f(w, h, w), new AxisAngle4f()));
                    d.setTeleportDuration(1);
                    d.setInterpolationDuration(4);
                    d.setPersistent(false);
                });
                spawned.add(p.body);
            } else if (p.down && !p.gone) {
                p.gone = true;
                p.body.remove();
                spawned.remove(p.body);
            }
            p.vLat = 0;
            p.vFwd = 0;
        }
    }

    private int standing() {
        int n = 0;
        for (Pin p : pins) {
            if (!p.down) {
                n++;
            }
        }
        return n;
    }

    @Override
    void use(Player p) {
        if (rolling || waitTicks > 0 || over) {
            return;
        }
        double along = venue.along(p.getLocation()), across = venue.across(p.getLocation());
        if (along > 0.6 || along < -4 || Math.abs(across) > width / 2 + 1) {
            bar(p, "sports.bowling-stand");
            meters.remove(p.getUniqueId());
            return;
        }
        Double power = meterClick(p, 30);
        if (power == null) {
            return;
        }
        // release
        float rel = p.getLocation().getYaw() - venue.yaw;
        while (rel > 180) {
            rel -= 360;
        }
        while (rel < -180) {
            rel += 360;
        }
        double angle = Math.toRadians(Math.max(-8, Math.min(8, rel)));
        double speed = 0.32 + 0.45 * power;
        bLat = Math.max(-width / 2 + ballR, Math.min(width / 2 - ballR, across));
        bFwd = 0.2;
        vFwd = speed * Math.cos(angle);
        vLat = speed * Math.sin(angle); // looking right (more yaw) rolls to the right
        releaseYaw = p.getLocation().getYaw();
        spin = 0;
        gutter = false;
        rolling = true;
        rollTicks = 0;
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 0.7f);
    }

    @Override
    void tick() {
        if (waitTicks > 0) {
            if (--waitTicks == 0) {
                nextRoll();
            }
            return;
        }
        if (!rolling) {
            if (ticks % 20 == 0 && !meters.containsKey(player().getUniqueId())) {
                bar(player(), "sports.bowling-turn", "frame", frame, "roll", roll);
            }
            return;
        }
        rollTicks++;
        Player p = player();
        if (rollTicks <= 20) {
            float d = p.getLocation().getYaw() - releaseYaw;
            while (d > 180) {
                d -= 360;
            }
            while (d < -180) {
                d += 360;
            }
            spin = Math.max(-1, Math.min(1, d / 30.0));
        }
        int steps = 4;
        for (int s = 0; s < steps; s++) {
            if (!gutter) {
                // the hook: more in the back half of the lane, where the oil ends
                double hook = bFwd > length * 0.4 ? 0.0035 : 0.001;
                vLat += spin * hook / steps; // turned right after the throw: hooks right
                bLat += vLat / steps;
                bFwd += vFwd / steps;
                if (Math.abs(bLat) > width / 2) {
                    gutter = true;
                    bLat = Math.signum(bLat) * (width / 2 + ballR);
                    vLat = 0;
                    sound(Sound.BLOCK_WOOD_HIT, 0.6f);
                }
                if (!gutter && bFwd < length + 1) {
                    for (Pin pin : pins) {
                        if (!pin.gone) {
                            collideBall(pin);
                        }
                    }
                }
            } else {
                bFwd += vFwd / steps;
            }
            for (int i = 0; i < 10; i++) {
                Pin a = pins[i];
                if (a.gone) {
                    continue;
                }
                a.lat += a.vLat / steps;
                a.fwd += a.vFwd / steps;
                for (int j = i + 1; j < 10; j++) {
                    if (!pins[j].gone) {
                        collidePins(a, pins[j]);
                    }
                }
            }
        }
        vFwd *= 0.999;
        for (Pin pin : pins) {
            if (pin.gone) {
                continue;
            }
            pin.vLat *= 0.88;
            pin.vFwd *= 0.88;
            if (!pin.down && Math.hypot(pin.vLat, pin.vFwd) > 0.02) {
                knock(pin);
            }
            if (pin.fwd > length + 1.2 || Math.abs(pin.lat) > width / 2 + 0.4) {
                if (!pin.down) {
                    knock(pin);
                }
            }
            Location at = venue.at(pin.fwd, pin.lat, 0);
            pin.body.teleport(at);
        }
        ballShow.teleport(venue.at(bFwd, bLat, 0.0));
        boolean pinsStill = true;
        for (Pin pin : pins) {
            if (!pin.gone && Math.hypot(pin.vLat, pin.vFwd) > 0.01) {
                pinsStill = false;
            }
        }
        if ((bFwd > length + 1.5 && pinsStill) || rollTicks > 200) {
            rolling = false;
            rollDone();
        }
    }

    private void collideBall(Pin pin) {
        double dl = pin.lat - bLat, df = pin.fwd - bFwd, dist = Math.hypot(dl, df), min = ballR + pinR;
        if (dist >= min || dist == 0) {
            return;
        }
        double nl = dl / dist, nf = df / dist;
        double rel = (vLat - pin.vLat) * nl + (vFwd - pin.vFwd) * nf;
        if (rel <= 0) {
            return;
        }
        double mb = 1.0, mp = 0.22, e = 0.75;
        double j = (1 + e) * rel / (1 / mb + 1 / mp);
        vLat -= j / mb * nl;
        vFwd -= j / mb * nf;
        pin.vLat += j / mp * nl;
        pin.vFwd += j / mp * nf;
        // push apart
        double over = min - dist;
        pin.lat += nl * over;
        pin.fwd += nf * over;
        if (vFwd < 0.08) {
            vFwd = 0.08; // a ball keeps rolling through the pins
        }
    }

    private void collidePins(Pin a, Pin b) {
        double dl = b.lat - a.lat, df = b.fwd - a.fwd, dist = Math.hypot(dl, df), min = pinR * 2.4;
        if (dist >= min || dist == 0) {
            return;
        }
        double nl = dl / dist, nf = df / dist;
        double rel = (a.vLat - b.vLat) * nl + (a.vFwd - b.vFwd) * nf;
        if (rel > 0) {
            double j = (1 + 0.6) * rel / 2;
            a.vLat -= j * nl;
            a.vFwd -= j * nf;
            b.vLat += j * nl;
            b.vFwd += j * nf;
            if (!a.down && Math.abs(j) > 0.01) {
                knock(a);
            }
            if (!b.down && Math.abs(j) > 0.01) {
                knock(b);
            }
        }
        double over = (min - dist) / 2;
        a.lat -= nl * over;
        a.fwd -= nf * over;
        b.lat += nl * over;
        b.fwd += nf * over;
    }

    private void knock(Pin pin) {
        pin.down = true;
        double dir = Math.atan2(pin.vLat, pin.vFwd);
        float w = (float) (pinR * 2), h = (float) (width * 0.36);
        // lie down in the direction it was hit
        AxisAngle4f fall = new AxisAngle4f((float) Math.toRadians(85), (float) Math.cos(dir), 0f, (float) Math.sin(dir));
        pin.body.setTransformation(new Transformation(new Vector3f(-w / 2, 0.02f, -w / 2), fall, new Vector3f(w, h, w), new AxisAngle4f()));
        pin.body.setInterpolationDelay(0);
        Location at = venue.at(pin.fwd, pin.lat, 0.3);
        at.getWorld().playSound(at, Sound.BLOCK_BAMBOO_WOOD_HIT, 1f, 1.3f + (float) Math.random() * 0.4f);
    }

    private void rollDone() {
        int now = standing();
        int down = standingBefore - now;
        rolls.add(down);
        Player p = player();
        boolean strike = roll == 1 && now == 0 || (frame == 10 && standingBefore == 10 && now == 0);
        boolean spare = !strike && now == 0;
        if (strike) {
            p.sendTitle(ChatColor.GOLD + "" + ChatColor.BOLD + plugin.msg().get("sports.bowling-strike"), "", 5, 30, 10);
            sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.2f);
            p.getWorld().spawnParticle(Particle.FIREWORK, venue.at(length, 0, 1), 40, 0.6, 0.5, 0.6, 0.05);
        } else if (spare) {
            p.sendTitle(ChatColor.AQUA + "" + ChatColor.BOLD + plugin.msg().get("sports.bowling-spare"), "", 5, 30, 10);
            sound(Sound.ENTITY_PLAYER_LEVELUP, 1.4f);
        } else if (gutter && down == 0) {
            bar(p, "sports.bowling-gutter");
        } else {
            bar(p, "sports.bowling-pins", "pins", down);
        }
        scoreCard();
        waitTicks = 40;
    }

    private void nextRoll() {
        int now = standing();
        boolean frameOver;
        if (frame < 10) {
            frameOver = roll == 2 || now == 0;
        } else {
            int n = rolls.size();
            frameOver = roll == 3 || (roll == 2 && rolls.get(n - 2) + rolls.get(n - 1) < 10);
        }
        if (frameOver) {
            if (frame == 10) {
                finish();
                return;
            }
            frame++;
            roll = 1;
            setPins(true);
            standingBefore = 10;
        } else {
            roll++;
            if (now == 0) {
                setPins(true); // 10th frame after a strike or spare: a fresh rack
                standingBefore = 10;
            } else {
                setPins(false);
                standingBefore = now;
            }
        }
        ballShow.teleport(venue.at(-0.5, 0, 0.1));
        bar(player(), "sports.bowling-turn", "frame", frame, "roll", roll);
    }

    /** The total so far; null entries for frames not yet scorable. */
    private Integer[] frameScores() {
        Integer[] out = new Integer[10];
        int i = 0, total = 0;
        for (int f = 0; f < 10 && i < rolls.size(); f++) {
            int r1 = rolls.get(i);
            if (f < 9 && r1 == 10) {
                if (i + 2 >= rolls.size()) {
                    break;
                }
                total += 10 + rolls.get(i + 1) + rolls.get(i + 2);
                i += 1;
            } else {
                if (i + 1 >= rolls.size()) {
                    break;
                }
                int r2 = rolls.get(i + 1);
                if (f < 9 && r1 + r2 == 10) {
                    if (i + 2 >= rolls.size()) {
                        break;
                    }
                    total += 10 + rolls.get(i + 2);
                    i += 2;
                } else if (f == 9) {
                    boolean bonus = r1 == 10 || r1 + r2 == 10;
                    if (bonus && i + 2 >= rolls.size()) {
                        break;
                    }
                    total += r1 + r2 + (bonus ? rolls.get(i + 2) : 0);
                    i += bonus ? 3 : 2;
                } else {
                    total += r1 + r2;
                    i += 2;
                }
            }
            out[f] = total;
        }
        return out;
    }

    /** "X", "7 /", "8 1" for each frame. */
    private String[] marks() {
        String[] m = new String[10];
        int i = 0;
        for (int f = 0; f < 10 && i < rolls.size(); f++) {
            StringBuilder sb = new StringBuilder();
            int r1 = rolls.get(i);
            if (f < 9) {
                if (r1 == 10) {
                    sb.append("X");
                    i++;
                } else {
                    sb.append(r1 == 0 ? "-" : r1);
                    if (i + 1 < rolls.size()) {
                        int r2 = rolls.get(i + 1);
                        sb.append(' ').append(r1 + r2 == 10 ? "/" : r2 == 0 ? "-" : String.valueOf(r2));
                    }
                    i += 2;
                }
            } else {
                int prev = -1, pinsUp = 10;
                for (int k = 0; k < 3 && i < rolls.size(); k++, i++) {
                    int r = rolls.get(i);
                    String c = r == 10 && pinsUp == 10 ? "X" : prev >= 0 && prev + r == 10 && pinsUp < 10 ? "/" : r == 0 ? "-" : String.valueOf(r);
                    sb.append(k > 0 ? " " : "").append(c);
                    pinsUp = pinsUp - r == 0 ? 10 : pinsUp - r;
                    prev = pinsUp == 10 ? -1 : r;
                }
            }
            m[f] = sb.toString();
        }
        return m;
    }

    private void scoreCard() {
        Integer[] sc = frameScores();
        String[] mk = marks();
        List<String> lines = new ArrayList<>();
        int total = 0;
        for (int f = 0; f < 10; f++) {
            String mark = mk[f] == null ? "" : mk[f];
            String score = sc[f] == null ? "" : String.valueOf(sc[f]);
            if (sc[f] != null) {
                total = sc[f];
            }
            lines.add((f + 1 == frame && !over ? ChatColor.YELLOW : ChatColor.GRAY) + "" + (f + 1) + ". " + ChatColor.WHITE + mark
                    + ChatColor.DARK_GRAY + "  " + ChatColor.AQUA + score);
        }
        lines.add(ChatColor.GOLD + plugin.msg().get("sports.bowling-total", "score", total));
        sidebar(player(), plugin.msg().get("sports.bowling-card", "name", venue.name), lines);
    }

    private void finish() {
        Integer[] sc = frameScores();
        int total = sc[9] == null ? 0 : sc[9];
        Player p = player();
        scoreCard();
        sports.reward(p, sport());
        if (total == 300) {
            for (Player o : p.getServer().getOnlinePlayers()) {
                plugin.msg().send(o, "sports.bowling-perfect", "player", p.getName(), "name", venue.name);
            }
        }
        end("sports.bowling-done", "score", total);
    }

    @Override
    void cleanup() {
        super.cleanup();
        for (Pin p : pins) {
            if (p != null && p.body != null) {
                p.body.remove();
            }
        }
    }
}
