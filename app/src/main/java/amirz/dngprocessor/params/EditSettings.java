package amirz.dngprocessor.params;

import amirz.dngprocessor.legacy.GreenBalance;

import java.util.Arrays;

/**
 * User-tunable look parameters shared by the live preview and the final render.
 *
 * <p>All fields affect only the v5 output stage, so a preview can re-render them
 * from a cached intermediate without decoding the DNG again.</p>
 */
public final class EditSettings {
    public static final int SATURATION_STEPS = 8;
    public static final int WHEEL_COUNT = 3;
    public static final int WHEEL_SHADOWS = 0;
    public static final int WHEEL_MIDTONES = 1;
    public static final int WHEEL_HIGHLIGHTS = 2;

    /** One of the {@link Base} values: none, a film, or a channel mix. */
    public int base = Base.NONE;
    /** One of the {@link Punch} steps; replaces the old preset + LCE pair. */
    public int punch = Punch.STANDARD;
    public final float[] saturationMap = new float[SATURATION_STEPS];
    public float satLimit = 0.95f;
    public int denoiseFactor = 100;
    /** 0 = v5 denoiser, 1 = experimental enhanced NR. */
    public int nrMode;
    public float nrKc = 2.5f;
    public float nrKy = 1.25f;
    /** Deep-shadow chroma gain, 1 = untouched. */
    public float shadowSatGain = 0.5f;
    /** G1/G2 balance: auto (default), off, or forced on for debugging. */
    public int greenBalanceMode = GreenBalance.MODE_AUTO;
    /** Use the separable tent resample when the output is scaled. */
    public boolean resizeFiltered = true;
    public final float[] wheelHue = new float[WHEEL_COUNT];
    public final float[] wheelSat = new float[WHEEL_COUNT];
    public final float[] wheelLum = new float[WHEEL_COUNT];

    public EditSettings() {
        Arrays.fill(saturationMap, 1f);
    }

    public EditSettings copy() {
        EditSettings copy = new EditSettings();
        copy.base = base;
        copy.punch = punch;
        System.arraycopy(saturationMap, 0, copy.saturationMap, 0, SATURATION_STEPS);
        copy.satLimit = satLimit;
        copy.denoiseFactor = denoiseFactor;
        copy.nrMode = nrMode;
        copy.nrKc = nrKc;
        copy.nrKy = nrKy;
        copy.shadowSatGain = shadowSatGain;
        copy.greenBalanceMode = greenBalanceMode;
        copy.resizeFiltered = resizeFiltered;
        System.arraycopy(wheelHue, 0, copy.wheelHue, 0, WHEEL_COUNT);
        System.arraycopy(wheelSat, 0, copy.wheelSat, 0, WHEEL_COUNT);
        System.arraycopy(wheelLum, 0, copy.wheelLum, 0, WHEEL_COUNT);
        return copy;
    }

    public boolean sameLook(EditSettings other) {
        if (other == null
                || base != other.base
                || punch != other.punch
                || Float.compare(satLimit, other.satLimit) != 0
                || denoiseFactor != other.denoiseFactor
                || nrMode != other.nrMode
                || Float.compare(nrKc, other.nrKc) != 0
                || Float.compare(nrKy, other.nrKy) != 0) {
            return false;
        }
        for (int i = 0; i < SATURATION_STEPS; i++) {
            if (Float.compare(saturationMap[i], other.saturationMap[i]) != 0) {
                return false;
            }
        }
        for (int i = 0; i < WHEEL_COUNT; i++) {
            if (Float.compare(wheelHue[i], other.wheelHue[i]) != 0
                    || Float.compare(wheelSat[i], other.wheelSat[i]) != 0
                    || Float.compare(wheelLum[i], other.wheelLum[i]) != 0) {
                return false;
            }
        }
        return true;
    }
}
