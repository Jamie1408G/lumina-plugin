package nl.jamie1408g.lumina.ambient;
import nl.jamie1408g.lumina.ambient.AmbientModel.Part;
public class AmbientTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    public static void main(String[] a) {
        for (Part p : AmbientModel.PARTS) {
            boolean in = p.x0() >= 0 && p.y0() >= 0 && p.z0() >= 0 && p.x1() <= 1 && p.y1() <= 1 && p.z1() <= 1
                    && p.x1() > p.x0() && p.y1() > p.y0() && p.z1() > p.z0();
            if (!in) check(false, p.material() + " inside the block");
        }
        check(true, "every part of the Aero speaker stays inside its block");
        check(AmbientModel.PARTS.size() == 9, "the speaker has 9 parts");
        check(AmbientModel.PARTS.get(0).y0() == 0, "the base stands on the floor");
        check(AmbientModel.packetVolume(24, 0.8, 24) == 0.8f, "radius 24 keeps the chosen volume");
        check(AmbientModel.packetVolume(12, 1.7, 24) == 1f, "volume never goes above 1 inside the pack's range");
        check(AmbientModel.packetVolume(48, 0.5, 24) == 2f, "radius 48 stretches the sound to twice the pack's range");
    }
}
