package amirz.dngprocessor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceFragment;
import android.preference.SwitchPreference;
import android.text.TextUtils;

import amirz.dngprocessor.params.Base;
import amirz.dngprocessor.params.EditSettings;
import amirz.dngprocessor.params.Punch;
import amirz.dngprocessor.legacy.GreenBalance;
import amirz.dngprocessor.scheduler.DngParseService;
import amirz.dngprocessor.util.LocaleHelper;
import amirz.dngprocessor.util.NotifHandler;
import amirz.dngprocessor.util.Path;
import amirz.dngprocessor.util.Utilities;
import amirz.library.settings.GlobalPreferences;

public class Preferences extends GlobalPreferences {
    private static final Preferences sInstance = new Preferences();

    public static Preferences global() {
        return sInstance;
    }

    /*
     * FILES
     */

    public final BooleanRef backgroundProcess =
            new BooleanRef(R.string.pref_background_process,
                    R.bool.pref_background_process_default);

    public final BooleanRef deleteOriginal =
            new BooleanRef(R.string.pref_delete_original,
                    R.bool.pref_delete_original_default);

    public final BooleanRef suffix =
            new BooleanRef(R.string.pref_suffix,
                    R.bool.pref_suffix_default);

    public final StringRef savePath =
            new StringRef(R.string.pref_save_path,
                    R.string.pref_save_path_default);

    public final BooleanRef durableWrite =
            new BooleanRef(R.string.pref_durable_write,
                    R.bool.pref_durable_write_default);

    /*
     * SATURATION
     */

    public final FloatRef saturationRed =
            new FloatRef(R.string.pref_saturation_r,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationYellow =
            new FloatRef(R.string.pref_saturation_y,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationGreen =
            new FloatRef(R.string.pref_saturation_g,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationCyan =
            new FloatRef(R.string.pref_saturation_c,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationBlue =
            new FloatRef(R.string.pref_saturation_b,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationIndigo =
            new FloatRef(R.string.pref_saturation_i,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationViolet =
            new FloatRef(R.string.pref_saturation_v,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationMagenta =
            new FloatRef(R.string.pref_saturation_m,
                    R.integer.pref_saturation_default);

    public final FloatRef saturationLimit =
            new FloatRef(R.string.pref_saturation_limit,
                    R.integer.pref_saturation_limit_default);

    public final FloatRef wheelShadowHue =
            new FloatRef(R.string.pref_wheel_shadow_hue, R.integer.pref_wheel_hue_default);
    public final FloatRef wheelShadowSat =
            new FloatRef(R.string.pref_wheel_shadow_sat, R.integer.pref_wheel_sat_default);
    public final FloatRef wheelShadowLum =
            new FloatRef(R.string.pref_wheel_shadow_lum, R.integer.pref_wheel_lum_default);
    public final FloatRef wheelMidHue =
            new FloatRef(R.string.pref_wheel_mid_hue, R.integer.pref_wheel_hue_default);
    public final FloatRef wheelMidSat =
            new FloatRef(R.string.pref_wheel_mid_sat, R.integer.pref_wheel_sat_default);
    public final FloatRef wheelMidLum =
            new FloatRef(R.string.pref_wheel_mid_lum, R.integer.pref_wheel_lum_default);
    public final FloatRef wheelHighHue =
            new FloatRef(R.string.pref_wheel_high_hue, R.integer.pref_wheel_hue_default);
    public final FloatRef wheelHighSat =
            new FloatRef(R.string.pref_wheel_high_sat, R.integer.pref_wheel_sat_default);
    public final FloatRef wheelHighLum =
            new FloatRef(R.string.pref_wheel_high_lum, R.integer.pref_wheel_lum_default);

    /*
     * PIPELINE
     */

    public final StringRef processMode =
            new StringRef(R.string.pref_post_process,
                    R.string.pref_post_process_default);

    public final BooleanRef noiseReduce =
            new BooleanRef(R.string.pref_noise_reduce,
                    R.bool.pref_noise_reduce_default);

    public final BooleanRef nrEnhanced =
            new BooleanRef(R.string.pref_nr_enhanced,
                    R.bool.pref_nr_enhanced_default);

    public final FloatRef nrKc =
            new FloatRef(R.string.pref_nr_kc, R.integer.pref_nr_kc_default);

    public final FloatRef nrKy =
            new FloatRef(R.string.pref_nr_ky, R.integer.pref_nr_ky_default);

    /** Stored as text, like the other numeric knobs. */
    public final FloatRef shadowSatGain =
            new FloatRef(R.string.pref_nr_shadow_sat, R.string.pref_nr_shadow_sat_default_text);
    public final StringRef greenBalanceMode =
            new StringRef(R.string.pref_green_balance_mode,
                    R.string.pref_green_balance_mode_default);

    public final StringRef resizeMode =
            new StringRef(R.string.pref_resize_mode,
                    R.string.pref_resize_mode_default);

    public final BooleanRef lce =
            new BooleanRef(R.string.pref_lce,
                    R.bool.pref_lce_default);

    public final BooleanRef forwardMatrix =
            new BooleanRef(R.string.pref_forward_matrix,
                    R.bool.pref_forward_matrix_default);

    public final BooleanRef gainMap =
            new BooleanRef(R.string.pref_gain_map,
                    R.bool.pref_gain_map_default);

    /*
     * FILM EMULATION
     */

    public final StringRef filmProfile =
            new StringRef(R.string.pref_film_profile,
                    R.string.pref_film_profile_default);

    public final BooleanRef filmSuffix =
            new BooleanRef(R.string.pref_film_suffix,
                    R.bool.pref_film_suffix_default);

    /*
     * CHANNEL MIX
     */

    public final IntegerRef channelMix =
            new IntegerRef(R.string.pref_channel_mix,
                    R.integer.pref_channel_mix_default);

    /*
     * LOOK MODEL
     */

    public final IntegerRef base =
            new IntegerRef(R.string.pref_base, R.integer.pref_base_default);

    public final IntegerRef punch =
            new IntegerRef(R.string.pref_punch, R.integer.pref_punch_default);

    public enum PostProcessMode {
        Disabled,
        Natural,
        Boosted
    }

    /**
     * Order defines the profile id passed to the tone map shader; do not reorder.
     */
    public enum FilmProfile {
        Off,
        Portra400,
        Velvia50,
        HP5Plus
    }

    public static class Fragment extends PreferenceFragment {
        private static final int REQUEST_IMAGE = 2;
        private boolean mDeleteConfirmed;

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            Activity activity = getActivity();

            getPreferenceManager().setSharedPreferencesName(activity.getPackageName());
            addPreferencesFromResource(R.xml.preferences);

            final SwitchPreference delete =
                    (SwitchPreference) findPreference(getString(R.string.pref_delete_original));
            delete.setOnPreferenceChangeListener((preference, value) -> {
                if (!Boolean.TRUE.equals(value) || mDeleteConfirmed) {
                    return true;
                }
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.delete_confirm_title)
                        .setMessage(R.string.delete_confirm_body)
                        .setPositiveButton(R.string.delete_confirm_enable, (dialog, which) -> {
                            mDeleteConfirmed = true;
                            delete.setChecked(true);
                            mDeleteConfirmed = false;
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return false;
            });

            findPreference(getString(R.string.pref_manual_select))
                    .setOnPreferenceClickListener(p -> {
                        requestImage();
                        return false;
                    });

            findPreference(getString(R.string.pref_reprocess))
                    .setOnPreferenceClickListener(p -> {
                        String uri = Utilities.prefs(activity)
                                .getString(activity.getString(R.string.pref_reprocess), "");
                        if (!TextUtils.isEmpty(uri)) {
                            DngParseService.runForUri(activity, Uri.parse(uri));
                        }
                        return false;
                    });

            findPreference(getString(R.string.pref_language))
                    .setOnPreferenceChangeListener((p, value) -> {
                        LocaleHelper.setLanguage(activity, (String) value);
                        // Use the application context here: the activity still carries the old locale
                        // until it is recreated.
                        NotifHandler.createChannel(
                                LocaleHelper.wrap(activity.getApplicationContext()));
                        new Handler(Looper.getMainLooper()).post(activity::recreate);
                        // Let ListPreference close its dialog and update the summary;
                        // LocaleHelper already persisted the same value.
                        return true;
                    });
        }

        private void requestImage() {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            picker.setType(Path.MIME_RAW);
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(picker, REQUEST_IMAGE);
        }

        @Override
        public void onActivityResult(int requestCode, int resultCode, Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
            if (requestCode != REQUEST_IMAGE || resultCode != Activity.RESULT_OK || data == null) {
                return;
            }

            Activity activity = getActivity();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    process(activity, clip.getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                process(activity, data.getData());
            }
        }

        private void process(Activity activity, Uri uri) {
            try {
                activity.getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // MediaStore grants may not be persistable; reading still works.
            }
            DngParseService.runForUri(activity, uri);
        }
    }

    public static PostProcessMode postProcess() {
        return PostProcessMode.valueOf(global().processMode.get());
    }

    public static FilmProfile filmProfile() {
        try {
            return FilmProfile.valueOf(global().filmProfile.get());
        } catch (IllegalArgumentException e) {
            // A value left over from a different build must not fail a conversion.
            return FilmProfile.Off;
        }
    }

    /**
     * Reloads the in-memory preference refs from SharedPreferences. Called before
     * a preview or a conversion so both read the same values.
     */
    public static void reload(Context context) {
        global().applyAll(Utilities.prefs(context), context.getResources());
    }

    /**
     * Snapshot of the user-tunable look currently stored in preferences.
     */
    public static EditSettings editSettings() {
        Preferences pref = global();
        EditSettings settings = new EditSettings();
        settings.base = readBase(pref);
        settings.punch = readPunch(pref);
        settings.saturationMap[0] = pref.saturationRed.get();
        settings.saturationMap[1] = pref.saturationYellow.get();
        settings.saturationMap[2] = pref.saturationGreen.get();
        settings.saturationMap[3] = pref.saturationCyan.get();
        settings.saturationMap[4] = pref.saturationBlue.get();
        settings.saturationMap[5] = pref.saturationIndigo.get();
        settings.saturationMap[6] = pref.saturationViolet.get();
        settings.saturationMap[7] = pref.saturationMagenta.get();
        settings.satLimit = pref.saturationLimit.get();
        settings.denoiseFactor = pref.noiseReduce.get() ? 100 : 0;
        settings.nrMode = pref.nrEnhanced.get() ? 1 : 0;
        settings.nrKc = clampNr(pref.nrKc.get());
        settings.nrKy = clampNr(pref.nrKy.get());
        settings.shadowSatGain = clampGain(pref.shadowSatGain.get());
        settings.greenBalanceMode = greenBalanceMode(pref.greenBalanceMode.get());
        settings.resizeFiltered = !"legacy".equals(pref.resizeMode.get());
        settings.wheelHue[EditSettings.WHEEL_SHADOWS] = pref.wheelShadowHue.get();
        settings.wheelSat[EditSettings.WHEEL_SHADOWS] = pref.wheelShadowSat.get();
        settings.wheelLum[EditSettings.WHEEL_SHADOWS] = pref.wheelShadowLum.get();
        settings.wheelHue[EditSettings.WHEEL_MIDTONES] = pref.wheelMidHue.get();
        settings.wheelSat[EditSettings.WHEEL_MIDTONES] = pref.wheelMidSat.get();
        settings.wheelLum[EditSettings.WHEEL_MIDTONES] = pref.wheelMidLum.get();
        settings.wheelHue[EditSettings.WHEEL_HIGHLIGHTS] = pref.wheelHighHue.get();
        settings.wheelSat[EditSettings.WHEEL_HIGHLIGHTS] = pref.wheelHighSat.get();
        settings.wheelLum[EditSettings.WHEEL_HIGHLIGHTS] = pref.wheelHighLum.get();
        return settings;
    }

    /**
     * Hidden experimental knobs: never let a stale XML value (or NaN) leave a
     * wild threshold behind. Defaults are 2.5 / 1.25.
     */
    /** Deep-shadow chroma gain is clamped to [0, 1]; 1 leaves the signal alone. */
    private static float clampGain(float value) {
        if (!(value >= 0f)) {
            return 1f;
        }
        return Math.min(value, 1f);
    }

    private static float clampNr(float value) {
        if (!(value >= 0.5f)) {
            return 0.5f;
        }
        return Math.min(value, 5f);
    }

    private static int greenBalanceMode(String value) {
        if ("off".equals(value)) {
            return GreenBalance.MODE_OFF;
        }
        if ("on".equals(value)) {
            return GreenBalance.MODE_ON;
        }
        return GreenBalance.MODE_AUTO;
    }

    private static int readBase(Preferences pref) {
        int stored = Math.round(pref.base.get());
        if (stored >= 0 && stored < Base.COUNT) {
            return stored;
        }
        // First run after the look-model update: channels win over film when a
        // legacy install somehow had both selected.
        int channel = Math.round(pref.channelMix.get());
        if (channel > 0) {
            return Base.fromChannel(channel);
        }
        return Base.fromFilm(filmProfile().ordinal());
    }

    private static int readPunch(Preferences pref) {
        int stored = Math.round(pref.punch.get());
        if (stored >= 0 && stored < Punch.COUNT) {
            return stored;
        }
        return Punch.fromLegacy(postProcess().ordinal(), pref.lce.get());
    }

    private static int legacyPostProcess(int punch) {
        if (punch == Punch.OFF) {
            return PostProcessMode.Disabled.ordinal();
        }
        return punch == Punch.STRONG
                ? PostProcessMode.Boosted.ordinal()
                : PostProcessMode.Natural.ordinal();
    }

    /**
     * The v5 reference look: neutral base, Standard punch, default levels.
     * This is what the embedded upstream renderer produces without adjustments.
     */
    public static EditSettings v5Baseline() {
        EditSettings settings = new EditSettings();
        settings.base = Base.NONE;
        settings.punch = Punch.STANDARD;
        settings.satLimit = 0.95f;
        settings.denoiseFactor = 100;
        return settings;
    }

    /**
     * Persists a look and refreshes the in-memory refs in one step.
     */
    public static void saveEditSettings(Context context, EditSettings settings) {
        SharedPreferences.Editor editor = Utilities.prefs(context).edit();
        int base = Math.max(0, Math.min(Base.COUNT - 1, settings.base));
        int punch = Math.max(0, Math.min(Punch.COUNT - 1, settings.punch));
        editor.putString(context.getString(R.string.pref_base), Integer.toString(base));
        editor.putString(context.getString(R.string.pref_punch), Integer.toString(punch));

        // Mirror the derived values into the old keys so a downgrade still
        // opens a sensible look instead of an arbitrary one.
        PostProcessMode[] modes = PostProcessMode.values();
        FilmProfile[] films = FilmProfile.values();
        editor.putString(context.getString(R.string.pref_film_profile),
                films[Base.filmProfile(base)].name());
        editor.putString(context.getString(R.string.pref_channel_mix),
                Integer.toString(Base.channelMix(base)));
        editor.putString(context.getString(R.string.pref_post_process),
                modes[legacyPostProcess(punch)].name());
        editor.putBoolean(context.getString(R.string.pref_lce), false);
        editor.putString(context.getString(R.string.pref_saturation_r),
                Float.toString(settings.saturationMap[0]));
        editor.putString(context.getString(R.string.pref_saturation_y),
                Float.toString(settings.saturationMap[1]));
        editor.putString(context.getString(R.string.pref_saturation_g),
                Float.toString(settings.saturationMap[2]));
        editor.putString(context.getString(R.string.pref_saturation_c),
                Float.toString(settings.saturationMap[3]));
        editor.putString(context.getString(R.string.pref_saturation_b),
                Float.toString(settings.saturationMap[4]));
        editor.putString(context.getString(R.string.pref_saturation_i),
                Float.toString(settings.saturationMap[5]));
        editor.putString(context.getString(R.string.pref_saturation_v),
                Float.toString(settings.saturationMap[6]));
        editor.putString(context.getString(R.string.pref_saturation_m),
                Float.toString(settings.saturationMap[7]));
        editor.putString(context.getString(R.string.pref_saturation_limit),
                Float.toString(settings.satLimit));
        editor.putBoolean(context.getString(R.string.pref_noise_reduce),
                settings.denoiseFactor > 0);
        editor.putBoolean(context.getString(R.string.pref_nr_enhanced),
                settings.nrMode > 0);
        editor.putString(context.getString(R.string.pref_wheel_shadow_hue),
                Float.toString(settings.wheelHue[EditSettings.WHEEL_SHADOWS]));
        editor.putString(context.getString(R.string.pref_wheel_shadow_sat),
                Float.toString(settings.wheelSat[EditSettings.WHEEL_SHADOWS]));
        editor.putString(context.getString(R.string.pref_wheel_shadow_lum),
                Float.toString(settings.wheelLum[EditSettings.WHEEL_SHADOWS]));
        editor.putString(context.getString(R.string.pref_wheel_mid_hue),
                Float.toString(settings.wheelHue[EditSettings.WHEEL_MIDTONES]));
        editor.putString(context.getString(R.string.pref_wheel_mid_sat),
                Float.toString(settings.wheelSat[EditSettings.WHEEL_MIDTONES]));
        editor.putString(context.getString(R.string.pref_wheel_mid_lum),
                Float.toString(settings.wheelLum[EditSettings.WHEEL_MIDTONES]));
        editor.putString(context.getString(R.string.pref_wheel_high_hue),
                Float.toString(settings.wheelHue[EditSettings.WHEEL_HIGHLIGHTS]));
        editor.putString(context.getString(R.string.pref_wheel_high_sat),
                Float.toString(settings.wheelSat[EditSettings.WHEEL_HIGHLIGHTS]));
        editor.putString(context.getString(R.string.pref_wheel_high_lum),
                Float.toString(settings.wheelLum[EditSettings.WHEEL_HIGHLIGHTS]));
        editor.apply();
        reload(context);
    }

    /**
     * File-name tag for an applied film profile id, e.g. {@code Portra400}. Empty when
     * the profile is off or the id is out of range.
     */
    public static String filmFileTag(int profileId) {
        FilmProfile[] profiles = FilmProfile.values();
        if (profileId <= 0 || profileId >= profiles.length) {
            return "";
        }
        return profiles[profileId].name();
    }
}
