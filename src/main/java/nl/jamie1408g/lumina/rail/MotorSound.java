package nl.jamie1408g.lumina.rail;

import nl.jamie1408g.lumina.rail.core.Train;
import nl.jamie1408g.lumina.rail.core.TrainSpec;
import nl.jamie1408g.lumina.rail.core.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Motor sound while a train powers, like OpenBVE and the MTR mod: a real recording cut into short
 * overlapping pieces (grains) by speed. Up to the loop speed the piece for the train's speed plays,
 * so the sound follows the train however fast it speeds up; above it a seamless loop from the end of
 * the recording plays, its pitch rising to the top speed. Grains are 0.6 s with a soft fade in and
 * out and start every 0.2 s, so they blend into one smooth sound. Riders hear it where they are;
 * people outside hear it from the nearest car, fading with distance. Nothing plays when the train
 * coasts or stands still. Braking plays the same pieces backwards and from high speed to low (the
 * whine only goes down); below braking-end-speed the pieces play forwards for the long final tone.
 * The air conditioning hums all the time a train is out: a 5 s sound started every 4.5 s, overlapping softly.
 */
public final class MotorSound {

    private static final double GRAIN = 0.6;
    private static final int HOP_TICKS = 4;

    private final RailService rail;
    private final Map<Long, long[]> state = new HashMap<>(); // train id -> {next tick, loop grain}
    private long tick;

    public MotorSound(RailService rail) {
        this.rail = rail;
    }

    public void update() {
        tick++;
        Set<Long> seen = new HashSet<>();
        for (Train t : rail.simulator().trains()) {
            TrainSpec.Motor m = t.spec.motor;
            if (t.state() == Train.State.PARKED || t.world() == null || (m == null && t.spec.aircon == null)) {
                continue;
            }
            seen.add(t.id);
            long[] s = state.computeIfAbsent(t.id, k -> new long[]{0, 0, 0});
            TrainSpec.Aircon ac = t.spec.aircon;
            if (ac != null && tick >= s[2]) {
                s[2] = tick + ac.everyTicks;
                play(t, ac.sound, (float) ac.volume, (float) ac.insideVolume, ac.distance, 1f);
            }
            if (m == null || t.state() != Train.State.RUNNING) {
                s[0] = 0;
                continue;
            }
            double kmh = t.speed() * 3.6;
            boolean powering = t.acceleration() > 0.05 && kmh < m.topSpeed + 5;
            boolean braking = m.brake && t.acceleration() < -0.05 && kmh > 0.2;
            if (!powering && !braking) {
                s[0] = 0;
                continue;
            }
            if (tick < s[0]) {
                continue;
            }
            String sound;
            float pitch;
            if (kmh < m.loopSpeed) {
                int i = Math.min(m.rampGrains - 1, (int) Math.round(Math.max(0, kmh) / m.loopSpeed * (m.rampGrains - 1)));
                sound = m.sound + (braking && kmh >= m.brakeEnd ? ".brake." : ".ramp.") + i;
                pitch = 1f;
            } else {
                sound = m.sound + (braking ? ".brakeloop." : ".loop.") + (s[1]++ % m.loopGrains);
                double f = Math.min(1, (kmh - m.loopSpeed) / Math.max(1, m.topSpeed - m.loopSpeed));
                pitch = (float) Math.min(2.0, 1 + (m.topPitch - 1) * f);
            }
            // a higher pitch plays a grain faster: start them closer together, keep the loudness even
            int hop = Math.max(2, (int) Math.round(HOP_TICKS / pitch));
            double overlap = (GRAIN / pitch) / (hop * 0.05);
            double level = braking ? m.brakeVolume * Math.min(1, kmh / 2) : 1; // braking fades in the last 2 km/h
            float volume = (float) (level * m.volume * Math.min(1.3, 1.5 / (overlap / 2)));
            s[0] = tick + hop;
            play(t, sound, volume, (float) m.insideVolume, m.distance, pitch);
        }
        state.keySet().retainAll(seen);
    }

    private void play(Train t, String sound, float volume, float inside, double distance, float pitch) {
        World w = Bukkit.getWorld(t.world());
        if (w == null) {
            return;
        }
        List<Player> riders = rail.rides().ridersOf(t);
        for (Player p : riders) {
            p.playSound(p.getLocation(), sound, SoundCategory.NEUTRAL, volume * inside, pitch);
        }
        double len = t.spec.totalLength();
        for (Player p : w.getPlayers()) {
            if (riders.contains(p)) {
                continue;
            }
            Vec3 best = null;
            double bestD = Double.MAX_VALUE;
            for (double d = 0; d <= len; d += 4) {
                Vec3 at = t.pointBehind(d);
                double dx = p.getLocation().getX() - at.x(), dy = p.getLocation().getY() - at.y(), dz = p.getLocation().getZ() - at.z();
                double dd = dx * dx + dy * dy + dz * dz;
                if (dd < bestD) {
                    bestD = dd;
                    best = at;
                }
            }
            if (best != null && bestD <= distance * distance) {
                p.playSound(new Location(w, best.x(), best.y() + 1, best.z()), sound, SoundCategory.NEUTRAL, volume, pitch);
            }
        }
    }

    public void clear() {
        state.clear();
    }
}
