package amirz.dngprocessor.legacy.params;

import amirz.dngprocessor.legacy.GreenBalance;

public class ProcessParams {
    public float sharpenFactor;
    public float histFactor;

    public int denoiseFactor;
    /**
     * 0 = v5 denoiser, 1 = experimental soft-weighted NR in the output shader.
     * Default 0 keeps the reference path pixel-identical.
     */
    public int nrMode;
    /** Soft-weight widths in sigma units for the enhanced NR. */
    public float nrKc = 2.5f;
    public float nrKy = 1.25f;
    /** Bound on the noise-scaled luma mean, in sigma_Y. */
    public float nrDevK = 0f;
    /** Explicit shadow tone: y' = max(y - black, 0) * (1 - strength * exp(-y'/pivot)). */
    public float shadowToneStrength = 0.41f;
    public float shadowTonePivot = 0.03f;
    public float shadowToneBlack = 0.0005f;
    /**
     * Chroma gain in the deepest shadows: g(L) = mix(gain, 1, smoothstep(3, 10, L*)).
     * Applied after the denoiser; 1 leaves the signal untouched.
     */
    public float shadowSatGain = 0.5f;
    /** G1/G2 balance: {@link GreenBalance#MODE_AUTO}, OFF or ON. */
    public int greenBalanceMode = GreenBalance.MODE_AUTO;
    /** Resample with the separable tent; false keeps the legacy point path. */
    public boolean resizeFiltered = true;
    public float[] saturationMap;
    public float satLimit;
    public boolean lce;
    /** Film look id shared with the output shader; 0 is off. */
    public int filmProfile;
    /** Capture One-style color balance wheels: shadows, midtones, highlights. */
    public float[] wheelHue = new float[3];
    public float[] wheelSat = new float[3];
    public float[] wheelLum = new float[3];
    /**
     * Row-major 3x3 mix applied to linear sRGB before the saturation map.
     * Identity by default, so the v5 reference path is unchanged.
     */
    public float[] channelMatrix = {
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
    };
    public boolean channelMixEnabled;

    public ProcessParams() {
    }
}
