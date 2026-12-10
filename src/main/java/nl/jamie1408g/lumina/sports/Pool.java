package nl.jamie1408g.lumina.sports;

import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pool (9-ball, Lumina rules) on a 5 x 3 table. The venue origin is the middle of the felt (the
 * carpet block), facing along the table. Hold the cue, look where the white ball should go,
 * right-click to start the power meter and right-click again to shoot. Pot a ball and you go
 * again; the 9 counts double. Potting the white: your turn ends and it goes back on its spot. Two
 * players take turns; alone, clear the table in as few shots as you can.
 */
final class Pool extends Game {

    static final double R = 0.075;          // ball radius (blocks)
    static final int BALLS = 10;            // 0 = the white
    private final double halfL, halfW, surface;
    private final double[] x = new double[BALLS], z = new double[BALLS], vx = new double[BALLS], vz = new double[BALLS];
    private final boolean[] on = new boolean[BALLS];
    private final ItemDisplay[] show = new ItemDisplay[BALLS];
    private final int[] points;
    private final boolean solo;
    private int turn, shots;
    private boolean rolling, scratched;
    private final List<Integer> pottedThisShot = new ArrayList<>();
    private int quietTicks;

    Pool(Sports sports, Venue venue, List<Player> players) {
        super(sports, venue, players);
        halfL = plugin.getConfig().getDouble("sports.pool.length", 5) / 2;
        halfW = plugin.getConfig().getDouble("sports.pool.width", 3) / 2;
        surface = 1.0 / 16; // on top of the carpet
        points = new int[players.size()];
        solo = players.size() == 1;
    }

    private Location world(double along, double across, double up) {
        return venue.at(along, across, surface + up);
    }

    @Override
    void start() {
        World w = venue.world();
        // the six pockets (black discs on the felt, only while playing)
        double[][] pockets = pockets();
        for (double[] pk : pockets) {
            Location l = world(pk[0], pk[1], 0.003);
            BlockDisplay d = w.spawn(l, BlockDisplay.class, e -> {
                e.setBlock(Material.BLACK_CONCRETE.createBlockData());
                float s = 0.3f;
                e.setTransformation(new Transformation(new Vector3f(-s / 2, 0, -s / 2), new AxisAngle4f(),
                        new Vector3f(s, 0.01f, s), new AxisAngle4f()));
                e.setPersistent(false);
            });
            spawned.add(d);
        }
        rack();
        for (int i = 0; i < BALLS; i++) {
            int n = i;
            show[i] = w.spawn(world(x[i], z[i], R), ItemDisplay.class, d -> {
                d.setItemStack(SportModels.item(Material.SNOWBALL, n == 0 ? "pool_cue_ball" : "pool_ball_" + n));
                float s = (float) (R * 2.1);
                d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
                d.setTeleportDuration(1);
                d.setPersistent(false);
                d.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
            });
            spawned.add(show[i]);
        }
        tell(solo ? "sports.pool-start-solo" : "sports.pool-start", "name", venue.name, "a", name(0), "b", name(solo ? 0 : 1));
        announceTurn();
        scoreCard();
    }

    private String name(int i) {
        return players.get(Math.min(i, players.size() - 1)).getName();
    }

    /** Corners and the middle of the long sides. */
    private double[][] pockets() {
        return new double[][]{{-halfL, -halfW}, {-halfL, halfW}, {halfL, -halfW}, {halfL, halfW}, {0, -halfW}, {0, halfW}};
    }

    /** The diamond rack: 1 at the front, 9 in the middle, the rest shuffled; the white on the head spot. */
    private void rack() {
        List<Integer> rest = new ArrayList<>(List.of(2, 3, 4, 5, 6, 7, 8));
        Collections.shuffle(rest);
        int[] rows = {1, 2, 3, 2, 1};
        double foot = halfL / 2;
        double dr = 2 * R * 0.88, dw = 2 * R * 1.02;
        int k = 0;
        for (int row = 0; row < rows.length; row++) {
            for (int j = 0; j < rows[row]; j++) {
                int ball;
                if (row == 0) {
                    ball = 1;
                } else if (row == 2 && j == 1) {
                    ball = 9;
                } else {
                    ball = rest.get(k++);
                }
                x[ball] = foot + row * dr;
                z[ball] = (j - (rows[row] - 1) / 2.0) * dw;
                on[ball] = true;
            }
        }
        x[0] = -halfL / 2;
        z[0] = 0;
        on[0] = true;
    }

    private Player shooter() {
        return players.get(turn % players.size());
    }

    private void announceTurn() {
        Player p = shooter();
        bar(p, "sports.pool-your-turn");
        if (!solo) {
            tell("sports.pool-turn", "player", p.getName());
        }
    }

    @Override
    void use(Player p) {
        if (rolling) {
            bar(p, "sports.pool-wait");
            return;
        }
        if (p != shooter()) {
            bar(p, "sports.pool-not-your-turn", "player", shooter().getName());
            return;
        }
        Location cue = world(x[0], z[0], R);
        if (p.getLocation().toVector().setY(0).distance(cue.toVector().setY(0)) > 3.5) {
            bar(p, "sports.pool-too-far");
            return;
        }
        Double power = meterClick(p, 36);
        if (power == null) {
            return; // the meter runs; aim and right-click again
        }
        // the way you look, on the table
        Vector look = p.getLocation().getDirection().setY(0);
        if (look.lengthSquared() < 1e-6) {
            return;
        }
        look.normalize();
        double a = look.dot(venue.forward()), c = look.dot(venue.right());
        double speed = 0.04 + power * 0.42;
        vx[0] = a * speed;
        vz[0] = c * speed;
        rolling = true;
        quietTicks = 0;
        scratched = false;
        pottedThisShot.clear();
        shots++;
        p.getWorld().playSound(cue, Sound.BLOCK_BAMBOO_WOOD_HIT, 0.9f, 1.6f);
    }

    @Override
    void tick() {
        // the aiming line while the meter runs
        Player sh = shooter();
        if (!rolling && meters.containsKey(sh.getUniqueId()) && ticks % 2 == 0) {
            Vector look = sh.getLocation().getDirection().setY(0);
            if (look.lengthSquared() > 1e-6) {
                look.normalize();
                double a = look.dot(venue.forward()), c = look.dot(venue.right());
                Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(255, 255, 255), 0.5f);
                for (double t = 0.15; t < 1.6; t += 0.12) {
                    sh.spawnParticle(Particle.DUST, world(x[0] + a * t, z[0] + c * t, R), 1, 0, 0, 0, 0, dust);
                }
            }
        }
        if (!rolling) {
            return;
        }
        int sub = 6;
        boolean moving = false;
        for (int s = 0; s < sub; s++) {
            for (int i = 0; i < BALLS; i++) {
                if (!on[i]) {
                    continue;
                }
                x[i] += vx[i] / sub;
                z[i] += vz[i] / sub;
            }
            collide();
            for (int i = 0; i < BALLS; i++) {
                if (on[i]) {
                    cushionsAndPockets(i);
                }
            }
        }
        for (int i = 0; i < BALLS; i++) {
            if (!on[i]) {
                continue;
            }
            double sp = Math.hypot(vx[i], vz[i]);
            if (sp > 0) {
                double ns = Math.max(0, sp - 0.0032) * 0.992;
                if (ns < 0.002) {
                    ns = 0;
                }
                vx[i] *= ns / sp;
                vz[i] *= ns / sp;
                if (ns > 0) {
                    moving = true;
                }
            }
            show[i].teleport(world(x[i], z[i], R));
        }
        if (moving) {
            quietTicks = 0;
            return;
        }
        if (++quietTicks < 4) {
            return;
        }
        rolling = false;
        shotOver();
    }

    private void collide() {
        for (int i = 0; i < BALLS; i++) {
            if (!on[i]) {
                continue;
            }
            for (int j = i + 1; j < BALLS; j++) {
                if (!on[j]) {
                    continue;
                }
                double dx = x[j] - x[i], dz = z[j] - z[i];
                double d = Math.hypot(dx, dz);
                if (d >= 2 * R || d < 1e-9) {
                    continue;
                }
                double nx = dx / d, nz = dz / d;
                double rel = (vx[i] - vx[j]) * nx + (vz[i] - vz[j]) * nz;
                if (rel > 0) {
                    double imp = rel * 0.97;
                    vx[i] -= imp * nx;
                    vz[i] -= imp * nz;
                    vx[j] += imp * nx;
                    vz[j] += imp * nz;
                    if (rel > 0.02) {
                        Location l = world(x[i], z[i], R);
                        l.getWorld().playSound(l, Sound.BLOCK_STONE_HIT, (float) Math.min(1, rel * 4), 1.8f);
                    }
                }
                double over = (2 * R - d) / 2;
                x[i] -= nx * over;
                z[i] -= nz * over;
                x[j] += nx * over;
                z[j] += nz * over;
            }
        }
    }

    private void cushionsAndPockets(int i) {
        for (double[] pk : pockets()) {
            boolean corner = pk[0] != 0;
            double reach = corner ? 0.17 : 0.15;
            if (Math.hypot(x[i] - pk[0], z[i] - pk[1]) < reach) {
                pot(i);
                return;
            }
        }
        double lim = halfL - R, limW = halfW - R;
        boolean nearCorner = Math.abs(x[i]) > halfL - 0.24 && Math.abs(z[i]) > halfW - 0.24;
        boolean nearSide = Math.abs(x[i]) < 0.17 && Math.abs(z[i]) > halfW - 0.26;
        if (nearCorner || nearSide) {
            if (Math.abs(x[i]) > halfL + 0.1 || Math.abs(z[i]) > halfW + 0.1) {
                pot(i); // went into the mouth of the pocket
            }
            return;
        }
        if (Math.abs(x[i]) > lim) {
            x[i] = Math.signum(x[i]) * lim;
            vx[i] = -vx[i] * 0.78;
            cushionSound(i);
        }
        if (Math.abs(z[i]) > limW) {
            z[i] = Math.signum(z[i]) * limW;
            vz[i] = -vz[i] * 0.78;
            cushionSound(i);
        }
    }

    private void cushionSound(int i) {
        if (Math.hypot(vx[i], vz[i]) > 0.03) {
            Location l = world(x[i], z[i], R);
            l.getWorld().playSound(l, Sound.BLOCK_WOOL_HIT, 0.6f, 1.0f);
        }
    }

    private void pot(int i) {
        on[i] = false;
        vx[i] = 0;
        vz[i] = 0;
        show[i].teleport(world(x[i], z[i], -0.6));
        Location l = world(x[i], z[i], 0);
        l.getWorld().playSound(l, Sound.BLOCK_WOOD_FALL, 0.9f, 0.7f);
        if (i == 0) {
            scratched = true;
        } else {
            pottedThisShot.add(i);
        }
    }

    private void shotOver() {
        int who = turn % players.size();
        for (int b : pottedThisShot) {
            points[who] += b == 9 ? 2 : 1;
            tell("sports.pool-potted", "player", shooter().getName(), "ball", b);
        }
        if (scratched) {
            tell("sports.pool-scratch", "player", shooter().getName());
            respotWhite();
        }
        boolean cleared = true;
        for (int i = 1; i < BALLS; i++) {
            if (on[i]) {
                cleared = false;
                break;
            }
        }
        scoreCard();
        if (cleared) {
            finish();
            return;
        }
        if (!solo && (scratched || pottedThisShot.isEmpty())) {
            turn++;
        }
        announceTurn();
    }

    private void respotWhite() {
        double sx = -halfL / 2, sz = 0;
        for (int tries = 0; tries < 20; tries++) {
            boolean free = true;
            for (int i = 1; i < BALLS; i++) {
                if (on[i] && Math.hypot(x[i] - sx, z[i] - sz) < 2.2 * R) {
                    free = false;
                    break;
                }
            }
            if (free) {
                break;
            }
            sx -= 2.2 * R;
        }
        x[0] = sx;
        z[0] = sz;
        vx[0] = 0;
        vz[0] = 0;
        on[0] = true;
        show[0].teleport(world(x[0], z[0], R));
    }

    private void finish() {
        if (solo) {
            Player p = players.get(0);
            sports.reward(p, sport());
            end("sports.pool-done-solo", "shots", shots);
            return;
        }
        int a = points[0], b = points[1];
        for (Player p : players) {
            sports.reward(p, sport());
        }
        if (a == b) {
            end("sports.pool-draw", "points", a);
        } else {
            end("sports.pool-done", "winner", name(a > b ? 0 : 1), "a", Math.max(a, b), "b", Math.min(a, b));
        }
    }

    private void scoreCard() {
        List<String> lines = new ArrayList<>();
        StringBuilder left = new StringBuilder();
        for (int i = 1; i < BALLS; i++) {
            if (on[i]) {
                left.append(i).append(' ');
            }
        }
        if (solo) {
            lines.add(ChatColor.GRAY + plugin.msg().get("sports.pool-line-shots", "shots", shots));
        } else {
            for (int i = 0; i < players.size(); i++) {
                lines.add((i == turn % players.size() ? ChatColor.AQUA + "» " : ChatColor.WHITE + "  ") + name(i)
                        + ChatColor.GRAY + ": " + ChatColor.WHITE + points[i]);
            }
        }
        lines.add(ChatColor.DARK_GRAY + plugin.msg().get("sports.pool-line-left") + " " + ChatColor.WHITE + left.toString().trim());
        for (Player p : players) {
            sidebar(p, ChatColor.AQUA + "" + ChatColor.BOLD + plugin.msg().get("sports.name-pool"), lines);
        }
    }
}
