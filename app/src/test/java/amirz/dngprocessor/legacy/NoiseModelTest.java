package amirz.dngprocessor.legacy;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NoiseModelTest {
    private static final float[] IDENTITY = new float[] {
            1, 0, 0,
            0, 1, 0,
            0, 0, 1
    };

    @Test
    public void identityTransformUsesProfileDirectly() {
        float[] profile = new float[] {2f, 0.5f, 3f, 0.25f, 4f, 0.125f};
        NoiseModel model = NoiseModel.create(IDENTITY, new float[] {1, 1, 1}, profile);

        assertTrue(model.isValid());
        assertArrayEquals(new float[] {2f, 3f, 4f}, model.noiseA, 1e-6f);
        assertArrayEquals(new float[] {0.5f, 0.25f, 0.125f}, model.noiseB, 1e-6f);

        float[] variance = model.varianceXYZ(0.1f, 0.2f, 0.3f);
        assertEquals(0.1f * 2f + 0.5f, variance[0], 1e-6f);
        assertEquals(0.2f * 3f + 0.25f, variance[1], 1e-6f);
        assertEquals(0.3f * 4f + 0.125f, variance[2], 1e-6f);
    }

    @Test
    public void neutralScalesCoefficients() {
        float[] profile = new float[] {2f, 0.5f, 3f, 0.25f, 4f, 0.125f};
        NoiseModel model = NoiseModel.create(IDENTITY, new float[] {2, 2, 2}, profile);

        assertTrue(model.isValid());
        assertArrayEquals(new float[] {1f, 1.5f, 2f}, model.noiseA, 1e-6f);
        assertArrayEquals(new float[] {0.125f, 0.0625f, 0.03125f}, model.noiseB, 1e-6f);
    }

    @Test
    public void permutationTransformMovesVariance() {
        float[] swapXY = new float[] {
                0, 1, 0,
                1, 0, 0,
                0, 0, 1
        };
        float[] profile = new float[] {2f, 0f, 3f, 0f, 4f, 0f};
        NoiseModel model = NoiseModel.create(swapXY, new float[] {1, 1, 1}, profile);

        assertTrue(model.isValid());
        float[] variance = model.varianceXYZ(0.1f, 0.2f, 0.3f);
        // The inverse swaps the first two sensor channels: (0.2, 0.1, 0.3),
        // so varC = (0.4, 0.3, 1.2) and X/Y are swapped again by M.
        assertEquals(0.1f * 3f, variance[0], 1e-6f);
        assertEquals(0.2f * 2f, variance[1], 1e-6f);
        assertEquals(0.3f * 4f, variance[2], 1e-6f);
    }

    @Test
    public void shortProfileIsRejected() {
        NoiseModel model = NoiseModel.create(IDENTITY, new float[] {1, 1, 1}, new float[] {2f, 0.5f});
        assertFalse(model.isValid());
        assertArrayEquals(new float[3], model.varianceXYZ(0.1f, 0.2f, 0.3f), 0f);
    }

    @Test
    public void nonPositiveNeutralIsRejected() {
        assertFalse(NoiseModel.create(IDENTITY, new float[] {1, 0, 1},
                new float[] {2f, 0.5f, 3f, 0.25f, 4f, 0.125f}).isValid());
    }

    @Test
    public void singularTransformIsRejected() {
        float[] singular = new float[] {
                1, 2, 3,
                2, 4, 6,
                0, 0, 1
        };
        assertNull(NoiseModel.invert3x3(singular));
        assertFalse(NoiseModel.create(singular, new float[] {1, 1, 1},
                new float[] {2f, 0.5f, 3f, 0.25f, 4f, 0.125f}).isValid());
    }

    @Test
    public void inverseRoundTrips() {
        float[] m = new float[] {
                1.2f, 0.3f, -0.1f,
                0.2f, 1.5f, 0.4f,
                0.0f, 0.1f, 1.1f
        };
        float[] inv = NoiseModel.invert3x3(m);
        assertNotNull(inv);

        float[] product = new float[9];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                float sum = 0f;
                for (int k = 0; k < 3; k++) {
                    sum += m[3 * row + k] * inv[3 * k + col];
                }
                product[3 * row + col] = sum;
            }
        }
        assertArrayEquals(IDENTITY, product, 1e-5f);
    }
}
