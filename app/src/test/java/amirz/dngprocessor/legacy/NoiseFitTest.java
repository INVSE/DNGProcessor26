package amirz.dngprocessor.legacy;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Checks that the noise model measured from a frame reproduces the coefficients
 * that produced that frame.
 */
public class NoiseFitTest {
    // CFA pattern of a 2x2 block: R, G, G, B.
    private static final byte[] RGGB = new byte[] {0, 1, 1, 2};

    /**
     * Builds a synthetic raw frame whose per-channel variance is exactly
     * S * x + O (x normalized to [0, 1]) and returns the bytes a DNG reader
     * would hand to {@link NoiseFit}.
     */
    private static byte[] synth(int width, int height, int white, float[] profile,
                                int black, long seed) {
        byte[] raw = new byte[width * height * 2];
        Random rnd = new Random(seed);
        int stride = width * 2;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int phase = ((y & 1) << 1) | (x & 1);
                int ch = RGGB[phase];
                // Spread the signal over the whole range so the fit has leverage.
                // Constant along a row: the fit compares same-row neighbours, so
                // the scene must not vary between them.
                double level = 0.02 + 0.9 * ((y * 17) % 100) / 100.0;
                float s = profile[2 * ch];
                float o = profile[2 * ch + 1];
                double sigma = Math.sqrt(s * level + o);
                double v = level + sigma * rnd.nextGaussian();
                int code = black + (int) Math.round(Math.max(0.0, Math.min(1.0, v)) * (white - black));
                int off = y * stride + x * 2;
                raw[off] = (byte) (code & 0xFF);
                raw[off + 1] = (byte) ((code >> 8) & 0xFF);
            }
        }
        return raw;
    }

    @Test
    public void recoversShotAndReadNoise() {
        // Guide numbers of the Sony DNGs used for the render checks, scaled up so
        // that quantization at 14 bit is negligible compared to the noise.
        float[] profile = new float[] {3.3e-4f, 1.8e-5f, 3.0e-4f, 1.5e-5f, 9.7e-4f, 1.6e-4f};
        int width = 512;
        int height = 512;
        byte[] raw = synth(width, height, 16383, profile, 256, 7L);

        float[] fit = NoiseFit.fit(raw, width, height, width * 2, RGGB,
                new int[] {256, 256, 256, 256}, 16383, profile);

        assertNotNull(fit);
        for (int ch = 0; ch < 3; ch++) {
            float s = profile[2 * ch];
            float o = profile[2 * ch + 1];
            assertEquals("S channel " + ch, s, fit[2 * ch], s * 0.35f);
            // The read-noise term is small; an absolute tolerance keeps the test
            // from being dominated by its own relative error.
            assertEquals("O channel " + ch, o, fit[2 * ch + 1], Math.max(o * 0.6f, 4e-5f));
        }
    }

    @Test
    public void rejectsShortBuffersAndBadLeverage() {
        byte[] raw = new byte[4 * 4 * 2];
        float[] profile = new float[] {3.3e-4f, 1.8e-5f, 3.0e-4f, 1.5e-5f, 9.7e-4f, 1.6e-4f};
        assertNull(NoiseFit.fit(null, 4, 4, 8, RGGB, new int[] {0, 0, 0, 0}, 1023, profile));
        assertNull(NoiseFit.fit(raw, 4, 4, 8, null, new int[] {0, 0, 0, 0}, 1023, profile));
        assertNull(NoiseFit.fit(raw, 4, 4, 8, RGGB, null, 1023, profile));
        assertNull(NoiseFit.fit(raw, 4, 4, 2, RGGB, new int[] {0, 0, 0, 0}, 1023, profile));
        assertNull(NoiseFit.fit(raw, 4, 4, 8, RGGB, new int[] {0, 0, 0, 0}, 1023, null));
        // A flat frame has no samples above black, so nothing can be measured.
        assertNull(NoiseFit.fit(new byte[256 * 256 * 2], 256, 256, 512, RGGB,
                new int[] {0, 0, 0, 0}, 1023, profile));
    }

    @Test
    public void coefficientsAreNonNegative() {
        float[] profile = new float[] {3.3e-4f, 1.8e-5f, 3.0e-4f, 1.5e-5f, 9.7e-4f, 1.6e-4f};
        byte[] raw = synth(256, 256, 1023, profile, 0, 11L);
        float[] fit = NoiseFit.fit(raw, 256, 256, 512, RGGB,
                new int[] {0, 0, 0, 0}, 1023, profile);
        if (fit != null) {
            for (float v : fit) {
                assertTrue(v >= 0f);
            }
        }
    }
}
