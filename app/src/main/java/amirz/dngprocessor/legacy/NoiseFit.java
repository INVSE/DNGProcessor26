package amirz.dngprocessor.legacy;

/**
 * Calibrates the shutter's noise model on the frame itself.
 *
 * <p>The DNG NoiseProfile (tag 51041) is usually a fixed pair of shot/read
 * coefficients without an ISO term, so it can be several times off for a given
 * exposure. Measuring the slope of {@code var = S*x + O} from a single frame is
 * not reliable: a large share of same-phase neighbour pairs straddle scene
 * texture, which only makes differences larger, and the fitted slope came out
 * negative on every real frame tested. The robust information a frame does
 * carry is the <em>absolute</em> noise level in its flat areas.</p>
 *
 * <p>So this class measures one number, the sigma at the frame's dominant
 * level, using the lower decile of same-phase horizontal differences (set by
 * the flattest decile, i.e. by noise), and rescales the profile by the square of
 * the measured/model ratio. The slope still comes from the profile; only the
 * absolute level is corrected, which is exactly the error measured on the ISO
 * ladder (profile 2-4x high at ISO 25, 1.15-1.3x low at ISO 640).</p>
 */
public final class NoiseFit {
    private static final int LEVEL_BINS = 48;
    private static final int DIFF_BINS = 160;
    private static final double DIFF_SCALE = 800.0; // |d| * 800 -> bin index
    private static final int MIN_SAMPLES = 20000;
    private static final double P10_TO_SIGMA = 0.1778; // 10th pct of |d|, d~N(0,2s^2)
    private static final double MIN_RATIO = 0.25;
    private static final double MAX_RATIO = 4.0;

    private NoiseFit() {
    }

    /** Last rejection reason, for logging during development. */
    public static String lastDiag = "ok";

    private static void bail(String why) {
        lastDiag = why;
        return;
    }

    /**
     * @param raw        RAW16 little-endian samples
     * @param profile    profile to scale (S0, O0, S1, O1, S2, O2), normalized signal
     * @return a rescaled copy of {@code profile}, or null when the frame cannot
     *         be measured (in which case the caller keeps the original)
     */
    public static float[] fit(byte[] raw, int width, int height, int stride,
                              byte[] cfaVal, int[] blackLevel, int whiteLevel,
                              float[] profile) {
        if (raw == null || cfaVal == null || cfaVal.length < 4 || blackLevel == null
                || blackLevel.length < 4 || profile == null || profile.length < 6
                || width < 8 || height < 8) {
            bail("args");
            return null;
        }
        if (stride < width * 2) {
            bail("stride");
            return null;
        }

        int[][] hist = new int[3][DIFF_BINS];
        int[] counts = new int[3];
        double[] levelSum = new double[3];

        for (int y = 0; y + 1 < height; y++) {
            int row = y * stride;
            int phase = ((y & 1) << 1);
            for (int x = 0; x + 2 < width; x++) {
                int p = phase | (x & 1);
                int ch = cfaVal[p] & 3;
                if (ch > 2) {
                    continue;
                }
                int black = blackLevel[p];
                double span = whiteLevel - black;
                if (span < 32.0) {
                    continue;
                }
                int o1 = row + x * 2;
                int o2 = o1 + 4;
                double v1 = (((raw[o1] & 0xFF) | ((raw[o1 + 1] & 0xFF) << 8)) - black) / span;
                double v2 = (((raw[o2] & 0xFF) | ((raw[o2 + 1] & 0xFF) << 8)) - black) / span;
                if (v1 <= 0.0 || v2 <= 0.0 || v1 >= 1.05 || v2 >= 1.05) {
                    continue;
                }
                int d = (int) (Math.abs(v1 - v2) * DIFF_SCALE);
                if (d >= DIFF_BINS) {
                    d = DIFF_BINS - 1;
                }
                hist[ch][d]++;
                counts[ch]++;
                levelSum[ch] += 0.5 * (v1 + v2);
            }
        }

        float[] out = new float[6];
        int measured = 0;
        for (int ch = 0; ch < 3; ch++) {
            float s = profile[2 * ch];
            float o = profile[2 * ch + 1];
            out[2 * ch] = s;
            out[2 * ch + 1] = o;
            if (counts[ch] < MIN_SAMPLES || s < 0f || o < 0f) {
                continue;
            }
            double level = levelSum[ch] / counts[ch];
            double sigmaMeasured = percentileSigma(hist[ch], counts[ch]);
            double sigmaModel = Math.sqrt(Math.max(s * level + o, 1e-12));
            if (!(sigmaMeasured > 0) || !(sigmaModel > 0)) {
                continue;
            }
            double ratio = sigmaMeasured / sigmaModel;
            if (!isFinite(ratio)) {
                continue;
            }
            ratio = Math.max(MIN_RATIO, Math.min(MAX_RATIO, ratio));
            out[2 * ch] = (float) (s * ratio * ratio);
            out[2 * ch + 1] = (float) (o * ratio * ratio);
            measured++;
        }
        if (measured == 0) {
            bail("no channel measurable");
            return null;
        }
        lastDiag = "measured " + measured + "/3";
        return out;
    }

    /** Sigma from the lower decile of a two-sample difference histogram. */
    private static double percentileSigma(int[] hist, int n) {
        int target = Math.max(1, n / 10);
        int cum = 0;
        for (int i = 0; i < DIFF_BINS; i++) {
            cum += hist[i];
            if (cum >= target) {
                return ((i + 0.5) / DIFF_SCALE) / P10_TO_SIGMA;
            }
        }
        return 0.0;
    }

    private static boolean isFinite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }
}
