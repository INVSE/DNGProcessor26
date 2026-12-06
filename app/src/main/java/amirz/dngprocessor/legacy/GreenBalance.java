package amirz.dngprocessor.legacy;

import java.util.Arrays;

/**
 * Estimates the G1/G2 sensitivity imbalance of a Bayer sensor and builds the
 * low-resolution correction map consumed by stage 1.
 *
 * <p>On some sensors the two green sites do not respond equally. The ratio is
 * smooth across the frame (lens shading, pixel geometry), so a 32x24 map is
 * enough. For every Gr site the four diagonal Gb sites are averaged; only
 * locally flat patches are accumulated, with the flatness threshold derived
 * from the sensor noise model instead of a fixed percentage. The map stores
 * {@code d = (a - 1) * 16}, where {@code a = r^(-0.5 * strength)} and
 * {@code r = Gr / Gb}; the shader multiplies Gr by {@code a} and divides Gb by
 * {@code a}, preserving the mean green level.</p>
 *
 * <p>The estimator is per file: a balanced sensor returns {@code apply=false}
 * and the untouched v5 path. Non-Bayer layouts are rejected.</p>
 */
public final class GreenBalance {
    /** Auto: apply only when the file shows a real imbalance. */
    public static final int MODE_AUTO = 0;
    /** Off: keep the untouched v5 path. */
    public static final int MODE_OFF = 1;
    /** On: force full strength, skipping the decision thresholds. */
    public static final int MODE_ON = 2;

    /** Tiles across the frame. */
    public static final int GW = 32;
    /** Tiles down the frame. */
    public static final int GH = 24;
    public static final int TILE_COUNT = GW * GH;

    /** Reason codes, also written to the log. */
    public static final int OK = 0;
    public static final int NOT_BAYER = 1;
    public static final int FEW_FLAT = 2;
    public static final int SMALL = 3;
    public static final int IMPLAUSIBLE = 4;
    public static final int NOISY = 5;
    public static final int GAIN_MAP = 6;

    /** Signal range considered usable, in normalized units. */
    private static final float LO = 0.04f;
    private static final float HI = 0.85f;
    /** Minimum flat samples for a tile to be trusted. */
    private static final int MIN_SAMPLES = 24;
    /** Minimum share of valid tiles for an estimate. */
    private static final float MIN_COVERAGE = 0.15f;
    /** Decision thresholds on the median |ln(Gr/Gb)|. */
    private static final float SMALL_IMBALANCE = 0.004f;
    private static final float MAX_IMBALANCE = 0.15f;
    private static final float SPLIT_LIMIT = 0.01f;
    /** Smooth onset of the correction. */
    private static final float STRENGTH_FROM = 0.004f;
    private static final float STRENGTH_TO = 0.012f;
    /** Map value clamp in ln space. */
    private static final float MAP_CLAMP = 0.14f;
    /** d = (a - 1) * 16 keeps precision near zero in a half float. */
    private static final float MAP_SCALE = 16f;
    /** Fallback noise model when NoiseProfile is missing. */
    private static final float FALLBACK_SLOPE = 3e-4f;
    private static final float FALLBACK_OFFSET = 2e-5f;

    private GreenBalance() {
    }

    /** A per-file estimation result. */
    public static final class Result {
        public final boolean apply;
        public final float strength;
        /** Row-major GW*GH map of d = (a - 1) * 16, or null when not applied. */
        public final float[] map;
        public final float imbalance;
        public final float coverage;
        public final int reason;

        Result(boolean apply, float strength, float[] map,
               float imbalance, float coverage, int reason) {
            this.apply = apply;
            this.strength = strength;
            this.map = map;
            this.imbalance = imbalance;
            this.coverage = coverage;
            this.reason = reason;
        }
    }

    /**
     * Pixel type for a Bayer layout: 0 = R centre, 1 = Gr (green with red
     * horizontally), 2 = Gb, 3 = B centre, -1 when the layout is not Bayer.
     *
     * <p>This is the same table as {@code demosaic()} in stage 1.3; keep them
     * in sync so the phase used for the estimate matches the render.</p>
     */
    public static int pxType(int x, int y, int cfaPattern) {
        if (cfaPattern < 0 || cfaPattern > 3) {
            return -1;
        }
        int index = (x & 1) | ((y & 1) << 1) | (cfaPattern << 2);
        switch (index) {
            case 0: case 5: case 10: case 15: return 0;
            case 1: case 4: case 11: case 14: return 1;
            case 2: case 7: case 8: case 13: return 2;
            case 3: case 6: case 9: case 12: return 3;
            default: return -1;
        }
    }

    /**
     * @param raw        little-endian 16-bit CFA samples
     * @param width      raw array width
     * @param height     raw array height
     * @param cfaPattern 0=RGGB, 1=GRBG, 2=GBRG, 3=BGGR
     * @param black4     black level by pixel parity ((y&amp;1)&lt;&lt;1 | (x&amp;1)), or null
     * @param whiteLevel sensor white level
     * @param noiseS     NoiseProfile slope for green, 0 when the tag is absent
     * @param noiseO     NoiseProfile offset for green, 0 when the tag is absent
     * @param force      skip the decision thresholds (debug "On" mode)
     */
    public static Result estimate(byte[] raw, int width, int height, int cfaPattern,
                                  int[] black4, int whiteLevel,
                                  float noiseS, float noiseO, boolean force) {
        if (raw == null || width < 5 || height < 5
                || raw.length < (long) width * height * 2) {
            return reject(NOT_BAYER);
        }
        if (whiteLevel <= 1) {
            return reject(NOT_BAYER);
        }

        int grX = -1;
        int grY = -1;
        boolean hasGb = false;
        for (int py = 0; py < 2; py++) {
            for (int px = 0; px < 2; px++) {
                int type = pxType(px, py, cfaPattern);
                if (type == 1) {
                    grX = px;
                    grY = py;
                } else if (type == 2) {
                    hasGb = true;
                }
            }
        }
        if (grX < 0 || !hasGb) {
            return reject(NOT_BAYER);
        }

        double[][] sumGr = new double[2][TILE_COUNT];
        double[][] sumGb = new double[2][TILE_COUNT];
        int[][] count = new int[2][TILE_COUNT];

        for (int y = 2 + grY; y < height - 2; y += 4) {
            for (int x = 2 + grX; x < width - 2; x += 4) {
                float gr = norm(raw, width, x, y, black4, whiteLevel);
                if (gr < LO || gr > HI) {
                    continue;
                }
                float d0 = norm(raw, width, x - 1, y - 1, black4, whiteLevel);
                float d1 = norm(raw, width, x + 1, y - 1, black4, whiteLevel);
                float d2 = norm(raw, width, x - 1, y + 1, black4, whiteLevel);
                float d3 = norm(raw, width, x + 1, y + 1, black4, whiteLevel);
                float m = 0.25f * (d0 + d1 + d2 + d3);
                if (m < LO || m > HI) {
                    continue;
                }

                float max = Math.max(Math.max(d0, d1), Math.max(d2, d3));
                float min = Math.min(Math.min(d0, d1), Math.min(d2, d3));
                float sigma = (float) Math.sqrt(Math.max(noiseVar(m, noiseS, noiseO), 1e-8f));
                if (max - min > 5f * sigma) {
                    continue; // edge or texture
                }
                if (Math.abs(d0 + d3 - d1 - d2) * 0.5f > 3f * sigma) {
                    continue; // directional gradient
                }

                int tile = (y * GH / height) * GW + (x * GW / width);
                int half = ((x >> 1) + (y >> 1)) & 1;
                sumGr[half][tile] += gr;
                sumGb[half][tile] += m;
                count[half][tile]++;
            }
        }

        float[] logRatio = new float[TILE_COUNT];
        boolean[] valid = new boolean[TILE_COUNT];
        float[] abs = new float[TILE_COUNT];
        float[] split = new float[TILE_COUNT];
        int absCount = 0;
        int splitCount = 0;

        for (int tile = 0; tile < TILE_COUNT; tile++) {
            int n = count[0][tile] + count[1][tile];
            if (n < MIN_SAMPLES) {
                continue;
            }
            double grSum = sumGr[0][tile] + sumGr[1][tile];
            double gbSum = sumGb[0][tile] + sumGb[1][tile];
            logRatio[tile] = (float) Math.log(grSum / gbSum);
            valid[tile] = true;
            abs[absCount++] = Math.abs(logRatio[tile]);

            if (count[0][tile] >= 8 && count[1][tile] >= 8) {
                double l0 = Math.log(sumGr[0][tile] / sumGb[0][tile]);
                double l1 = Math.log(sumGr[1][tile] / sumGb[1][tile]);
                split[splitCount++] = (float) Math.abs(l0 - l1);
            }
        }

        float coverage = absCount / (float) TILE_COUNT;
        if (absCount == 0 || (!force && coverage < MIN_COVERAGE)) {
            return reject(FEW_FLAT, coverage);
        }

        float imbalance = median(abs, absCount);
        if (!force) {
            if (imbalance < SMALL_IMBALANCE) {
                return reject(SMALL, coverage);
            }
            if (imbalance > MAX_IMBALANCE) {
                return reject(IMPLAUSIBLE, coverage);
            }
            if (splitCount > 0 && median(split, splitCount) > SPLIT_LIMIT) {
                return reject(NOISY, coverage);
            }
        }

        float strength = force ? 1f : smoothstep(STRENGTH_FROM, STRENGTH_TO, imbalance);
        fill(logRatio, valid);
        blur(logRatio);

        float[] map = new float[TILE_COUNT];
        for (int tile = 0; tile < TILE_COUNT; tile++) {
            float l = Math.max(-MAP_CLAMP, Math.min(MAP_CLAMP, logRatio[tile]));
            float a = (float) Math.exp(-0.5f * strength * l);
            map[tile] = (a - 1f) * MAP_SCALE;
        }
        return new Result(true, strength, map, imbalance, coverage, OK);
    }

    private static Result reject(int reason) {
        return reject(reason, 0f);
    }

    private static Result reject(int reason, float coverage) {
        return new Result(false, 0f, null, 0f, coverage, reason);
    }

    private static float norm(byte[] raw, int width, int x, int y,
                              int[] black4, int whiteLevel) {
        int off = (y * width + x) * 2;
        int value = (raw[off] & 0xFF) | ((raw[off + 1] & 0xFF) << 8);
        int black = black4 == null ? 0 : black4[((y & 1) << 1) | (x & 1)];
        int range = whiteLevel - black;
        if (range <= 0) {
            return -1f;
        }
        return (value - black) / (float) range;
    }

    private static float noiseVar(float m, float s, float o) {
        return (s > 0f) ? s * m + o : FALLBACK_SLOPE * m + FALLBACK_OFFSET;
    }

    static float smoothstep(float a, float b, float x) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }

    private static float median(float[] values, int count) {
        float[] copy = Arrays.copyOf(values, count);
        Arrays.sort(copy);
        return copy[count / 2];
    }

    /** Fills empty tiles from valid 8-neighbours, ring by ring. */
    private static void fill(float[] logRatio, boolean[] valid) {
        float[] next = new float[logRatio.length];
        boolean[] nextValid = new boolean[valid.length];
        for (int pass = 0; pass < GW + GH; pass++) {
            boolean changed = false;
            System.arraycopy(logRatio, 0, next, 0, logRatio.length);
            System.arraycopy(valid, 0, nextValid, 0, valid.length);
            for (int y = 0; y < GH; y++) {
                for (int x = 0; x < GW; x++) {
                    int tile = y * GW + x;
                    if (valid[tile]) {
                        continue;
                    }
                    float sum = 0f;
                    int n = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = x + dx;
                            int ny = y + dy;
                            if (nx < 0 || ny < 0 || nx >= GW || ny >= GH) {
                                continue;
                            }
                            int neighbour = ny * GW + nx;
                            if (valid[neighbour]) {
                                sum += logRatio[neighbour];
                                n++;
                            }
                        }
                    }
                    if (n > 0) {
                        next[tile] = sum / n;
                        nextValid[tile] = true;
                        changed = true;
                    }
                }
            }
            System.arraycopy(next, 0, logRatio, 0, logRatio.length);
            System.arraycopy(nextValid, 0, valid, 0, valid.length);
            if (!changed) {
                break;
            }
        }
    }

    /** One separable [1 2 1]/4 pass with edge clamping. */
    private static void blur(float[] logRatio) {
        float[] tmp = new float[logRatio.length];
        for (int y = 0; y < GH; y++) {
            for (int x = 0; x < GW; x++) {
                int xm = Math.max(x - 1, 0);
                int xp = Math.min(x + 1, GW - 1);
                tmp[y * GW + x] = 0.25f * (logRatio[y * GW + xm]
                        + 2f * logRatio[y * GW + x] + logRatio[y * GW + xp]);
            }
        }
        for (int y = 0; y < GH; y++) {
            int ym = Math.max(y - 1, 0);
            int yp = Math.min(y + 1, GH - 1);
            for (int x = 0; x < GW; x++) {
                logRatio[y * GW + x] = 0.25f * (tmp[ym * GW + x]
                        + 2f * tmp[y * GW + x] + tmp[yp * GW + x]);
            }
        }
    }

    public static String reasonName(int reason) {
        switch (reason) {
            case OK: return "OK";
            case NOT_BAYER: return "NOT_BAYER";
            case FEW_FLAT: return "FEW_FLAT";
            case SMALL: return "SMALL";
            case IMPLAUSIBLE: return "IMPLAUSIBLE";
            case NOISY: return "NOISY";
            case GAIN_MAP: return "GAIN_MAP";
            default: return "UNKNOWN";
        }
    }
}
