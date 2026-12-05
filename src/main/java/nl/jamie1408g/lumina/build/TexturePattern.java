package nl.jamie1408g.lumina.build;

/**
 * Texture mode: which of the chosen blocks goes where, for wall textures and the like. Plain Java
 * (no Bukkit), so it can be tested on its own. The blocks are numbered 0..n-1 in the order they were
 * added; each has a share: how much of it there is (random, gradient) or how thick its band is
 * (stripes, checkerboard). The same position and seed always give the same block, so the preview
 * shows exactly what will be built.
 */
public final class TexturePattern {

    public enum Kind {
        RANDOM("Random mix", "Blocks mixed at random;", "more share = more of that block"),
        LAYERS("Horizontal stripes", "Bands from bottom to top, in order;", "share = how many blocks thick"),
        STRIPES("Vertical stripes", "Bands side by side along the wall, in order;", "share = how many blocks wide"),
        CHECKER("Checkerboard", "Blocks take turns, block by block;", "share = how many in a row"),
        GRADIENT("Gradient", "First block at the bottom, last at the top,", "blended where they meet; share = band height");

        public final String title;
        public final String line1;
        public final String line2;

        Kind(String title, String line1, String line2) {
            this.title = title;
            this.line1 = line1;
            this.line2 = line2;
        }

        public static Kind parse(String s) {
            for (Kind k : values()) {
                if (k.name().equalsIgnoreCase(s) || k.title.replace(" ", "-").equalsIgnoreCase(s)) {
                    return k;
                }
            }
            return switch (s.toLowerCase(java.util.Locale.ROOT)) {
                case "random", "mix" -> RANDOM;
                case "layers", "horizontal", "rows" -> LAYERS;
                case "stripes", "vertical", "columns" -> STRIPES;
                case "checker", "checkerboard", "checkers" -> CHECKER;
                case "gradient", "fade" -> GRADIENT;
                default -> null;
            };
        }
    }

    private TexturePattern() {
    }

    /**
     * Which block (0..shares.length-1) goes at x,y,z. minY and maxY: the lowest and highest y of the
     * whole shape (for the gradient). Shares below 1 count as 1.
     */
    public static int pick(Kind kind, int[] shares, int x, int y, int z, int minY, int maxY, long seed) {
        int n = shares.length;
        if (n <= 1) {
            return 0;
        }
        int total = 0;
        for (int sh : shares) {
            total += Math.max(1, sh);
        }
        return switch (kind) {
            case RANDOM -> at(shares, (int) Math.floorMod(hash(x, y, z, seed), (long) total));
            case LAYERS -> at(shares, Math.floorMod(y, total));
            case STRIPES -> at(shares, Math.floorMod(x + z, total));
            case CHECKER -> at(shares, Math.floorMod(x + y + z, total));
            case GRADIENT -> {
                int height = Math.max(1, maxY - minY + 1);
                double t = (y - minY + 0.5) / height; // 0 at the bottom, 1 at the top
                double band = (double) total / n;
                double jitter = ((hash(x, y, z, seed) >>> 11) * 0x1.0p-53 - 0.5) * band; // blends the edges
                double u = t * total + jitter;
                int i = (int) Math.floor(Math.max(0, Math.min(total - 1, u)));
                yield at(shares, i);
            }
        };
    }

    /** The block whose part of 0..total-1 holds i. */
    private static int at(int[] shares, int i) {
        for (int k = 0; k < shares.length; k++) {
            i -= Math.max(1, shares[k]);
            if (i < 0) {
                return k;
            }
        }
        return shares.length - 1;
    }

    static long hash(int x, int y, int z, long seed) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return h;
    }
}
