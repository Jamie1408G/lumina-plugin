package nl.jamie1408g.lumina.build;
import nl.jamie1408g.lumina.build.TexturePattern.Kind;
import java.util.*;
public class TextureTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    public static void main(String[] a) {
        int[] two = {1, 1};
        // one block: always that one
        check(TexturePattern.pick(Kind.RANDOM, new int[]{5}, 3, 70, -2, 64, 80, 9L) == 0, "one block");
        // horizontal stripes: 2 rows of A, 1 row of B, repeating by y
        int[] ab = {2, 1};
        StringBuilder rows = new StringBuilder();
        for (int y = 0; y < 6; y++) rows.append(TexturePattern.pick(Kind.LAYERS, ab, 7, y, 3, 0, 5, 1L));
        check(rows.toString().equals("001001"), "layers 2:1 by height = " + rows);
        check(TexturePattern.pick(Kind.LAYERS, ab, 0, 5, 0, 0, 9, 1L) == TexturePattern.pick(Kind.LAYERS, ab, 99, 5, -40, 0, 9, 1L), "layers: same row, same block");
        check(TexturePattern.pick(Kind.LAYERS, ab, 0, -1, 0, 0, 9, 1L) == 1, "layers below 0 keep the order");
        // vertical stripes go along a wall in either direction
        StringBuilder alongX = new StringBuilder(), alongZ = new StringBuilder();
        for (int i = 0; i < 4; i++) { alongX.append(TexturePattern.pick(Kind.STRIPES, two, i, 64, 10, 64, 70, 1L)); alongZ.append(TexturePattern.pick(Kind.STRIPES, two, 10, 64, i, 64, 70, 1L)); }
        check(alongX.toString().equals(alongZ.toString()) && (alongX.toString().equals("0101") || alongX.toString().equals("1010")), "stripes alternate along x and z: " + alongX + " " + alongZ);
        check(TexturePattern.pick(Kind.STRIPES, two, 3, 64, 0, 0, 9, 1L) == TexturePattern.pick(Kind.STRIPES, two, 3, 90, 0, 0, 9, 1L), "stripes: same column, same block");
        // checkerboard: neighbours differ (in every direction)
        int c = TexturePattern.pick(Kind.CHECKER, two, 4, 4, 4, 0, 9, 1L);
        check(c != TexturePattern.pick(Kind.CHECKER, two, 5, 4, 4, 0, 9, 1L) && c != TexturePattern.pick(Kind.CHECKER, two, 4, 5, 4, 0, 9, 1L)
                && c != TexturePattern.pick(Kind.CHECKER, two, 4, 4, 5, 0, 9, 1L) && c == TexturePattern.pick(Kind.CHECKER, two, 5, 5, 4, 0, 9, 1L), "checkerboard");
        // random: follows the shares, and the same seed gives the same block (so the preview is right)
        int[] count = new int[3];
        for (int x = 0; x < 100; x++) for (int y = 0; y < 100; y++) count[TexturePattern.pick(Kind.RANDOM, new int[]{6, 3, 1}, x, y, 0, 0, 99, 42L)]++;
        check(Math.abs(count[0] - 6000) < 400 && Math.abs(count[1] - 3000) < 300 && Math.abs(count[2] - 1000) < 200, "random 6:3:1 = " + Arrays.toString(count));
        check(TexturePattern.pick(Kind.RANDOM, new int[]{6, 3, 1}, 12, 70, 5, 0, 99, 42L) == TexturePattern.pick(Kind.RANDOM, new int[]{6, 3, 1}, 12, 70, 5, 0, 99, 42L), "random: same seed, same block");
        boolean differs = false;
        for (int x = 0; x < 50 && !differs; x++) differs = TexturePattern.pick(Kind.RANDOM, two, x, 0, 0, 0, 9, 1L) != TexturePattern.pick(Kind.RANDOM, two, x, 0, 0, 0, 9, 2L);
        check(differs, "random: another seed, another mix");
        // gradient: first block at the bottom, last at the top
        int[] three = {1, 1, 1};
        int bottom = 0, top = 0;
        for (int x = 0; x < 40; x++) { if (TexturePattern.pick(Kind.GRADIENT, three, x, 64, 0, 64, 79, 7L) == 0) bottom++; if (TexturePattern.pick(Kind.GRADIENT, three, x, 79, 0, 64, 79, 7L) == 2) top++; }
        check(bottom == 40 && top == 40, "gradient: bottom row first block, top row last block (" + bottom + ", " + top + ")");
        int mid = 0;
        for (int x = 0; x < 40; x++) if (TexturePattern.pick(Kind.GRADIENT, three, x, 71, 0, 64, 79, 7L) == 1) mid++;
        check(mid > 20, "gradient: middle mostly the middle block (" + mid + "/40)");
        check(TexturePattern.pick(Kind.GRADIENT, three, 0, 64, 0, 64, 64, 7L) == 1, "gradient one block high: the middle block");
        check(Kind.parse("checkerboard") == Kind.CHECKER && Kind.parse("horizontal") == Kind.LAYERS && Kind.parse("nope") == null, "pattern names");
        System.out.println("Texture tests passed");
    }
}
