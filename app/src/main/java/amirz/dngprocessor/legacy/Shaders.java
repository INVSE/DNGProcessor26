package amirz.dngprocessor.legacy;

import android.content.Context;
import android.content.res.Resources;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

import amirz.dngprocessor.R;

public class Shaders {
    public static String VS;

    // Mosaiced
    public static String FS_PREPROCESS;
    public static String FS_GREENDEMOSAIC;

    // Demosaicing
    public static String FS_INTERMEDIATE;
    public static String FS_RATIO_DEMOSAIC;
    public static String FS_RATIO_BILATERAL;

    // Demosaiced
    public static String FS_ANALYSIS;
    public static String FS_BLUR;
    public static String FS_OUTPUT;
    /** Same stage-3 source, compiled with PIPE_ENH. */
    public static String FS_OUTPUT_ENH;
    public static String FS_RESAMPLE;

    public static void load(Context context) {
        Resources res = context.getResources();

        VS = readRaw(res, R.raw.legacy_passthrough_vs);

        FS_PREPROCESS = readRaw(res, R.raw.legacy_stage1_1_fs);
        FS_GREENDEMOSAIC = readRaw(res, R.raw.legacy_stage1_2_fs);
        FS_INTERMEDIATE = readRaw(res, R.raw.legacy_stage1_3_fs);
        FS_RATIO_DEMOSAIC = readRaw(res, R.raw.legacy_stage1_2b_fs);
        FS_RATIO_BILATERAL = readRaw(res, R.raw.legacy_stage1_2c_fs);
        FS_ANALYSIS = readRaw(res, R.raw.legacy_stage2_1_fs);
        FS_BLUR = readRaw(res, R.raw.legacy_stage2_2_fs);
        FS_RESAMPLE = readRaw(res, R.raw.legacy_resample_fs);
        String fsOutput = readRaw(res, R.raw.legacy_stage3_1_fs);

        // The legacy shader loader has no general import map. Expand the one
        // include used by the output shader: the shared film-emulation code.
        String film = readRaw(res, R.raw.import_film);
        if (fsOutput != null && film != null) {
            fsOutput = fsOutput.replace("#include film", film);
        }

        // The v5 and enhanced NR paths compile from the same source. The v5
        // build keeps the original arithmetic and precision bit for bit; the
        // enhanced build may use highp and its own code paths.
        FS_OUTPUT = injectDefine(fsOutput, "PIPE_V5");
        FS_OUTPUT_ENH = injectDefine(fsOutput, "PIPE_ENH");
    }

    private static String readRaw(Resources res, int resId) {
        try (InputStream inputStream = res.openRawResource(resId)) {
            InputStreamReader inputStreamReader = new InputStreamReader(inputStream);
            BufferedReader bufferedReader = new BufferedReader(inputStreamReader);

            StringBuilder text = new StringBuilder();
            String line;
            while ((line = bufferedReader.readLine()) != null) {
                text.append(line);
                text.append('\n');
            }

            return text.toString();
        } catch (IOException e) {
            return null;
        }
    }

    private static String injectDefine(String shader, String define) {
        if (shader == null) {
            return null;
        }
        // Keep a real newline after #version: a literal backslash-n would make
        // the version directive invalid and the driver would fall back to ES 1.00.
        String version = "#version 300 es";
        if (!shader.startsWith(version)) {
            return shader;
        }
        return version + "\n#define " + define + " 1" + shader.substring(version.length());
    }
}
