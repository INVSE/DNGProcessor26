package amirz.dngprocessor.legacy;

/**
 * Converts a DNG NoiseProfile into linear-XYZ noise coefficients.
 *
 * <p>The profile describes the sensor signal before white balance:
 * {@code var(s) = S * s + O}, where {@code s} is the raw signal normalized to
 * [0, 1] with black at 0 and white at 1 (DNG spec, tag 51041). Stage 1 produces
 * exactly that signal, but stage 1.3 divides it by the per-channel neutral
 * point and then applies {@code sensorToXYZ}. This class folds both operations
 * into the coefficients the output shader needs:</p>
 *
 * <pre>
 *   var_c = A[c] * c[c] + B[c]
 *   A[c]  = S[c] / neutral[c]
 *   B[c]  = O[c] / neutral[c]^2
 * </pre>
 *
 * <p>where {@code c} is the sensor signal after the neutral division. The
 * shader reconstructs {@code c = xyzToSensor * XYZ} and propagates the
 * per-channel variance through {@code sensorToXYZ}.</p>
 */
public final class NoiseModel {
    private static final float EPS = 1e-6f;

    /** Sensor RGB to XYZ, row-major. */
    public final float[] sensorToXYZ;
    /** XYZ to sensor RGB, row-major. */
    public final float[] xyzToSensor;
    /** Per-channel S / neutral. */
    public final float[] noiseA;
    /** Per-channel O / neutral^2. */
    public final float[] noiseB;
    private final boolean valid;

    private NoiseModel(float[] sensorToXYZ, float[] xyzToSensor,
                       float[] noiseA, float[] noiseB, boolean valid) {
        this.sensorToXYZ = sensorToXYZ;
        this.xyzToSensor = xyzToSensor;
        this.noiseA = noiseA;
        this.noiseB = noiseB;
        this.valid = valid;
    }

    public static NoiseModel invalid() {
        return new NoiseModel(new float[9], new float[9], new float[3], new float[3], false);
    }

    /**
     * @param sensorToXYZ row-major sensor RGB to XYZ transform used by stage 1.3
     * @param neutral     per-channel neutral point used by stage 1.3
     * @param profile     DNG NoiseProfile values (S0, O0, S1, O1, S2, O2)
     */
    public static NoiseModel create(float[] sensorToXYZ, float[] neutral, float[] profile) {
        if (sensorToXYZ == null || sensorToXYZ.length != 9
                || neutral == null || neutral.length < 3
                || profile == null || profile.length < 6) {
            return invalid();
        }

        float[] inverse = invert3x3(sensorToXYZ);
        if (inverse == null) {
            return invalid();
        }

        float[] a = new float[3];
        float[] b = new float[3];
        for (int c = 0; c < 3; c++) {
            float n = neutral[c];
            float s = profile[2 * c];
            float o = profile[2 * c + 1];
            if (!(n > EPS) || !isFinite(n) || !(s >= 0f) || !(o >= 0f)
                    || !isFinite(s) || !isFinite(o)) {
                return invalid();
            }
            a[c] = s / n;
            b[c] = o / (n * n);
        }

        return new NoiseModel(sensorToXYZ.clone(), inverse, a, b, true);
    }

    public boolean isValid() {
        return valid;
    }

    /**
     * Variance of X, Y and Z for a linear XYZ sample, ignoring cross terms.
     * Mirrors the shader arithmetic and exists so the coefficient derivation
     * can be checked on the JVM.
     */
    public float[] varianceXYZ(float x, float y, float z) {
        if (!valid) {
            return new float[3];
        }

        float[] sensor = new float[3];
        for (int i = 0; i < 3; i++) {
            sensor[i] = xyzToSensor[3 * i] * x
                    + xyzToSensor[3 * i + 1] * y
                    + xyzToSensor[3 * i + 2] * z;
            sensor[i] = Math.max(0f, Math.min(1f, sensor[i]));
        }

        float[] variance = new float[3];
        for (int i = 0; i < 3; i++) {
            float sum = 0f;
            for (int c = 0; c < 3; c++) {
                float varC = Math.max(0f, noiseA[c] * sensor[c] + noiseB[c]);
                float m = sensorToXYZ[3 * i + c];
                sum += m * m * varC;
            }
            variance[i] = sum;
        }
        return variance;
    }

    /**
     * Inverts a row-major 3x3 matrix. Returns null for a singular or
     * non-finite matrix.
     */
    public static float[] invert3x3(float[] m) {
        if (m == null || m.length != 9) {
            return null;
        }
        float a = m[0], b = m[1], c = m[2];
        float d = m[3], e = m[4], f = m[5];
        float g = m[6], h = m[7], i = m[8];

        float det = a * (e * i - f * h)
                - b * (d * i - f * g)
                + c * (d * h - e * g);
        if (!(Math.abs(det) > 1e-9f) || !isFinite(det)) {
            return null;
        }
        float invDet = 1f / det;

        float[] out = new float[9];
        out[0] = (e * i - f * h) * invDet;
        out[1] = (c * h - b * i) * invDet;
        out[2] = (b * f - c * e) * invDet;
        out[3] = (f * g - d * i) * invDet;
        out[4] = (a * i - c * g) * invDet;
        out[5] = (c * d - a * f) * invDet;
        out[6] = (d * h - e * g) * invDet;
        out[7] = (b * g - a * h) * invDet;
        out[8] = (a * e - b * d) * invDet;
        return out;
    }

    private static boolean isFinite(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v);
    }
}
