package amirz.dngprocessor.legacy;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class GreenBalanceTest {
    private static final int WHITE = 4095;

    /** The document's table test: every layout has one of each type, and Gr diagonal is Gb. */
    @Test
    public void pixelTypeTableCoversAllBayerLayouts() {
        for (int cfa = 0; cfa < 4; cfa++) {
            int mask = 0;
            for (int y = 0; y < 2; y++) {
                for (int x = 0; x < 2; x++) {
                    mask |= 1 << GreenBalance.pxType(x, y, cfa);
                }
            }
            assertEquals("cfa " + cfa, 0b1111, mask);

            for (int y = 2; y < 4; y++) {
                for (int x = 2; x < 4; x++) {
                    if (GreenBalance.pxType(x, y, cfa) == 1) {
                        for (int dy = -1; dy <= 1; dy += 2) {
                            for (int dx = -1; dx <= 1; dx += 2) {
                                assertEquals("cfa " + cfa,
                                        2, GreenBalance.pxType(x + dx, y + dy, cfa));
                            }
                        }
                    }
                }
            }
        }
        assertEquals(-1, GreenBalance.pxType(0, 0, 4));
    }

    @Test
    public void detectsGbrgImbalanceAndBuildsMap() {
        byte[] raw = raw(2, 1024, 768, 1000, 1075, 500);
        GreenBalance.Result result = GreenBalance.estimate(raw, 1024, 768, 2,
                new int[]{0, 0, 0, 0}, WHITE, 0f, 0f, false);

        assertTrue(GreenBalance.reasonName(result.reason), result.apply);
        assertEquals(0.0723f, result.imbalance, 0.005f);
        assertEquals(1f, result.strength, 0.001f);
        assertTrue(result.coverage > 0.5f);

        // d = (sqrt(r) - 1) * 16; the map is blurred but the frame is uniform.
        float expected = (float) ((1.0 / Math.sqrt(1000.0 / 1075.0) - 1.0) * 16.0);
        for (float d : result.map) {
            assertEquals(expected, d, 0.02f);
        }
    }

    @Test
    public void detectsRggbImbalance() {
        byte[] raw = raw(0, 1024, 768, 930, 1000, 500);
        GreenBalance.Result result = GreenBalance.estimate(raw, 1024, 768, 0,
                new int[]{0, 0, 0, 0}, WHITE, 0f, 0f, false);

        assertTrue(GreenBalance.reasonName(result.reason), result.apply);
        assertEquals(0.0723f, result.imbalance, 0.005f);
    }

    @Test
    public void leavesBalancedSensorOnV5Path() {
        byte[] raw = raw(2, 1024, 768, 1000, 1000, 500);
        GreenBalance.Result result = GreenBalance.estimate(raw, 1024, 768, 2,
                new int[]{0, 0, 0, 0}, WHITE, 0f, 0f, false);

        assertFalse(result.apply);
        assertEquals(GreenBalance.SMALL, result.reason);
        assertNull(result.map);
    }

    @Test
    public void rejectsNonBayerLayout() {
        byte[] raw = raw(2, 1024, 768, 1000, 1075, 500);
        GreenBalance.Result result = GreenBalance.estimate(raw, 1024, 768, 4,
                new int[]{0, 0, 0, 0}, WHITE, 0f, 0f, false);

        assertFalse(result.apply);
        assertEquals(GreenBalance.NOT_BAYER, result.reason);
    }

    @Test
    public void refusesTextureFrames() {
        // A busy frame: the four diagonal Gb samples of every Gr fall into
        // different 2x2 groups, so no tile reaches the flat-sample minimum.
        byte[] raw = new byte[1024 * 768 * 2];
        for (int y = 0; y < 768; y++) {
            for (int x = 0; x < 1024; x++) {
                int type = GreenBalance.pxType(x, y, 2);
                int value = type == 1 ? 1000
                        : type == 2 ? 700 + ((x >> 1) & 1) * 300 + ((y >> 1) & 1) * 150
                        : 500;
                int off = (y * 1024 + x) * 2;
                raw[off] = (byte) value;
                raw[off + 1] = (byte) (value >>> 8);
            }
        }
        GreenBalance.Result result = GreenBalance.estimate(raw, 1024, 768, 2,
                new int[]{0, 0, 0, 0}, WHITE, 0f, 0f, false);

        assertFalse(result.apply);
        assertEquals(GreenBalance.FEW_FLAT, result.reason);
    }

    @Test
    public void forcedModeAppliesSmallImbalance() {
        byte[] raw = raw(2, 1024, 768, 1000, 1004, 500);

        GreenBalance.Result auto = GreenBalance.estimate(raw, 1024, 768, 2,
                new int[]{0, 0, 0, 0}, WHITE, 0f, 0f, false);
        assertEquals(GreenBalance.SMALL, auto.reason);

        GreenBalance.Result forced = GreenBalance.estimate(raw, 1024, 768, 2,
                new int[]{0, 0, 0, 0}, WHITE, 0f, 0f, true);
        assertTrue(forced.apply);
        assertEquals(1f, forced.strength, 0.001f);
        assertNotNull(forced.map);
    }

    /** Builds one frame in the requested Bayer layout; non-green sites are flat. */
    private static byte[] raw(int cfaPattern, int width, int height,
                              int gr, int gb, int other) {
        byte[] raw = new byte[width * height * 2];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int type = GreenBalance.pxType(x, y, cfaPattern);
                int value = type == 1 ? gr : type == 2 ? gb : other;
                int off = (y * width + x) * 2;
                raw[off] = (byte) value;
                raw[off + 1] = (byte) (value >>> 8);
            }
        }
        return raw;
    }
}
