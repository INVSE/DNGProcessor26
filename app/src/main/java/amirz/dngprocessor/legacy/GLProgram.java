package amirz.dngprocessor.legacy;

import android.util.Log;
import android.util.Rational;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;

import amirz.dngprocessor.legacy.generic.GLProgramBase;
import amirz.dngprocessor.legacy.generic.GLSquare;
import amirz.dngprocessor.legacy.generic.GLTex;
import amirz.dngprocessor.legacy.math.BlockDivider;
import amirz.dngprocessor.legacy.math.Histogram;

import static amirz.dngprocessor.legacy.Constants.BLOCK_HEIGHT;
import static android.opengl.GLES20.*;
import static javax.microedition.khronos.opengles.GL10.GL_TEXTURE_2D;
import static javax.microedition.khronos.opengles.GL10.GL_TEXTURE_MAG_FILTER;
import static javax.microedition.khronos.opengles.GL10.GL_TEXTURE_MIN_FILTER;

public class GLProgram extends GLProgramBase {
    private static final String TAG = "GLProgram";

    private final GLSquare mSquare = new GLSquare();
    private final int mProgramSensorPreProcess;
    private final int mProgramSensorGreenDemosaic;
    private final int mProgramSensorToIntermediate;
    private final int mProgramSensorRatio;
    private final int mProgramRatioBilateral;
    private final int mProgramIntermediateAnalysis;
    private final int mProgramIntermediateBlur;
    private final int mProgramIntermediateToSRGB;
    private final int mProgramIntermediateToSRGBEnh;
    private final int mProgramResample;

    private final int[] fbo = new int[1];
    private int inWidth, inHeight, cfaPattern;
    private GLTex mSensorUI, mGainMap, mSensor, mSensorG, mIntermediate, mBlurred;
    private GLTex mRatioA, mRatioB;
    private GLTex mGreenBalance;
    private GLTex mFullRes, mXPass;
    private int mFilteredOutHeight;
    private GLTex mHistTex, mSaturationTex;
    private boolean mOutputTexturesReady;
    private float[] sigma;
    private float[] hist;

    public GLProgram() {
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, fbo, 0);

        int vertexShader = loadShader(GL_VERTEX_SHADER, Shaders.VS);

        mProgramSensorPreProcess = createProgram(vertexShader, Shaders.FS_PREPROCESS);
        mProgramSensorGreenDemosaic = createProgram(vertexShader, Shaders.FS_GREENDEMOSAIC);
        mProgramSensorToIntermediate = createProgram(vertexShader, Shaders.FS_INTERMEDIATE);
        mProgramSensorRatio = createProgram(vertexShader, Shaders.FS_RATIO_DEMOSAIC);
        mProgramRatioBilateral = createProgram(vertexShader, Shaders.FS_RATIO_BILATERAL);
        mProgramIntermediateAnalysis = createProgram(vertexShader, Shaders.FS_ANALYSIS);
        mProgramIntermediateBlur = createProgram(vertexShader, Shaders.FS_BLUR);
        mProgramIntermediateToSRGB = createProgram(vertexShader, Shaders.FS_OUTPUT);
        mProgramIntermediateToSRGBEnh = createProgram(vertexShader, Shaders.FS_OUTPUT_ENH);
        mProgramResample = createProgram(vertexShader, Shaders.FS_RESAMPLE);

        // Link first program
        useProgram(mProgramSensorPreProcess);
    }

    public void setIn(byte[] in, int inWidth, int inHeight, int cfaPattern) {
        this.inWidth = inWidth;
        this.inHeight = inHeight;
        this.cfaPattern = cfaPattern;

        // First texture is just for normalization
        mSensor = new GLTex(inWidth, inHeight, 1, GLTex.Format.Float16, null);

        // Now create the input texture and bind it to TEXTURE0
        ByteBuffer buffer = ByteBuffer.allocateDirect(in.length);
        buffer.put(in);
        buffer.flip();

        mSensorUI = new GLTex(inWidth, inHeight, 1, GLTex.Format.UInt16, buffer);
        mSensorUI.bind(GL_TEXTURE0);

        seti("rawBuffer", 0);
        seti("rawWidth", inWidth);
        seti("rawHeight", inHeight);

        mSensor.setFrameBuffer();
    }

    public void setGainMap(float[] gainMap, int[] gainMapSize) {
        seti("gainMap", 2);
        if (gainMap == null) {
            gainMap = new float[] { 1.f, 1.f, 1.f, 1.f };
            gainMapSize = new int[] { 1, 1 };
        }

        mGainMap = new GLTex(gainMapSize[0], gainMapSize[1], 4, GLTex.Format.Float16,
                FloatBuffer.wrap(gainMap), GL_LINEAR, GL_CLAMP_TO_EDGE);
        mGainMap.bind(GL_TEXTURE2);
    }

    public void setBlackWhiteLevel(int[] blackLevel, int whiteLevel) {
        setf("blackLevel", blackLevel[0], blackLevel[1], blackLevel[2], blackLevel[3]);
        setf("whiteLevel", whiteLevel);
    }

    public void sensorPreProcess(short[] hotPixels, int[] hotPixelsSize) {
        seti("cfaPattern", cfaPattern);
        seti("hotPixels", 4);
        seti("hotPixelsSize", hotPixelsSize);

        if (mGreenBalance != null) {
            mGreenBalance.bind(GL_TEXTURE5);
            seti("grgbMap", 5);
            seti("grgbMode", 1);
        } else {
            seti("grgbMode", 0);
        }

        GLTex hotPx = new GLTex(hotPixelsSize[0], hotPixelsSize[1], 1, GLTex.Format.UInt16,
                ShortBuffer.wrap(hotPixels), GL_NEAREST, GL_REPEAT);
        hotPx.bind(GL_TEXTURE4);

        drawBlocks(inWidth, inHeight);

        if (mGreenBalance != null) {
            mGreenBalance.delete();
            mGreenBalance = null;
        }
        mSensorUI.delete();
        mGainMap.delete();
        hotPx.delete();
    }

    public void greenDemosaic() {
        useProgram(mProgramSensorGreenDemosaic);

        seti("rawBuffer", 0);
        seti("rawWidth", inWidth);
        seti("rawHeight", inHeight);

        mSensorG = new GLTex(inWidth, inHeight, 1, GLTex.Format.Float16, null);

        // Load old texture
        mSensor.bind(GL_TEXTURE0);

        // Configure frame buffer
        mSensorG.setFrameBuffer();

        seti("cfaPattern", cfaPattern);
        drawBlocks(inWidth, inHeight);
    }

    /**
     * Half-resolution chroma denoise in linear sensor RGB, before the sensor
     * signal is converted to xyY. Works on R/G and B/G ratios so the green
     * (luminance-carrying) channel is never filtered here.
     *
     * @param neutralRatio camera neutral as (R/G, B/G)
     * @param greenNoise   (S, O) of the green channel, measured from the raw data
     */
    public void sensorChromaDenoise(float[] neutralRatio, float[] greenNoise, float radius) {
        int hw = Math.max(1, (inWidth + 1) / 2);
        int hh = Math.max(1, (inHeight + 1) / 2);

        useProgram(mProgramSensorRatio);
        seti("rawBuffer", 0);
        seti("greenBuffer", 2);
        seti("rawWidth", inWidth);
        seti("rawHeight", inHeight);
        seti("cfaPattern", cfaPattern);

        mRatioA = new GLTex(hw, hh, 4, GLTex.Format.Float16, null);
        mSensor.bind(GL_TEXTURE0);
        mSensorG.bind(GL_TEXTURE2);
        mRatioA.setFrameBuffer();
        drawBlocks(hw, hh);

        useProgram(mProgramRatioBilateral);
        seti("ratioBuffer", 5);
        seti("ratioWidth", hw);
        seti("ratioHeight", hh);
        setf("nrNeutralRatio", neutralRatio[0], neutralRatio[1]);
        setf("nrGreenNoise", greenNoise[0], greenNoise[1]);
        setf("nrRatioRadius", radius);

        mRatioB = new GLTex(hw, hh, 4, GLTex.Format.Float16, null, GL_LINEAR);
        mRatioA.bind(GL_TEXTURE5);
        mRatioB.setFrameBuffer();
        drawBlocks(hw, hh);
    }

    /**
     * Uploads the G1/G2 correction map used by the pre-process stage.
     * The texture is consumed and deleted by {@link #sensorPreProcess}.
     */
    public void setGreenBalance(GreenBalance.Result result) {
        if (result == null || !result.apply) {
            mGreenBalance = null;
            return;
        }
        mGreenBalance = new GLTex(GreenBalance.GW, GreenBalance.GH, 1, GLTex.Format.Float16,
                FloatBuffer.wrap(result.map), GL_LINEAR, GL_CLAMP_TO_EDGE);
    }

    public void prepareToIntermediate() {
        useProgram(mProgramSensorToIntermediate);

        seti("rawBuffer", 0);
        seti("greenBuffer", 2);
        seti("rawWidth", inWidth);
        seti("rawHeight", inHeight);

        // Second texture for per-CFA pixel data
        mIntermediate = new GLTex(inWidth, inHeight, 3, GLTex.Format.Float16, null);

        // Load mosaic and green raw texture
        mSensor.bind(GL_TEXTURE0);
        mSensorG.bind(GL_TEXTURE2);

        if (mRatioB != null) {
            mRatioB.bind(GL_TEXTURE5);
            seti("ratioBuffer", 5);
            seti("nrChromaEnabled", 1);
        } else {
            seti("nrChromaEnabled", 0);
        }

        // Configure frame buffer
        mIntermediate.setFrameBuffer();
    }

    public void setNeutralPoint(Rational[] neutralPoint, byte[] cfaVal) {
        setf("neutralLevel",
                neutralPoint[cfaVal[0]].floatValue(),
                neutralPoint[cfaVal[1]].floatValue(),
                neutralPoint[cfaVal[2]].floatValue(),
                neutralPoint[cfaVal[3]].floatValue());

        setf("neutralPoint",
                neutralPoint[0].floatValue(),
                neutralPoint[1].floatValue(),
                neutralPoint[2].floatValue());
    }

    public void setTransforms1(float[] sensorToXYZ) {
        setf("sensorToXYZ", sensorToXYZ);
    }

    public void sensorToIntermediate() {
        seti("cfaPattern", cfaPattern);
        drawBlocks(inWidth, inHeight);

        mSensor.delete();
        mSensorG.delete();
    }

    public void setOutOffset(int offsetX, int offsetY) {
        seti("outOffset", offsetX, offsetY);
    }

    public void analyzeIntermediate(int w, int h, int samplingFactor) {
        // Analyze
        useProgram(mProgramIntermediateAnalysis);

        w /= samplingFactor;
        h /= samplingFactor;

        GLTex analyzeTex = new GLTex(w, h, 4, GLTex.Format.Float16, null);

        // Load intermediate buffer as texture
        mIntermediate.bind(GL_TEXTURE0);

        // Configure frame buffer
        analyzeTex.setFrameBuffer();

        glViewport(0, 0, w, h);
        seti("samplingFactor", samplingFactor);
        draw();

        int whPixels = w * h;
        float[] f = new float[whPixels * 4];
        FloatBuffer fb = ByteBuffer.allocateDirect(f.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.mark();

        glReadPixels(0, 0, w, h, GL_RGBA, GL_FLOAT, fb.reset());
        fb.get(f);

        // Calculate a histogram on the result
        Histogram histParser = new Histogram(f, whPixels);
        sigma = histParser.sigma;
        hist = histParser.hist;

        Log.d(TAG, "Sigma " + Arrays.toString(sigma));
    }

    public void blurIntermediate() {
        int w = mIntermediate.getWidth();
        int h = mIntermediate.getHeight();

        useProgram(mProgramIntermediateBlur);

        mIntermediate.bind(GL_TEXTURE0);
        seti("sampleBuf", 0);
        seti("blurBuf", 0);
        seti("bufSize", w, h);

        seti("dir", 1, 0); // Right
        setf("ch", 0, 1); // xy[Y]

        GLTex temp = new GLTex(w, h, 1, GLTex.Format.Float16, null);
        temp.setFrameBuffer();
        drawBlocks(w, h);

        temp.bind(GL_TEXTURE0);
        seti("dir", 0, 1); // Down
        setf("ch", 1, 0); // [Y]00

        mBlurred = new GLTex(w, h, 1, GLTex.Format.Float16, null);
        mBlurred.setFrameBuffer();
        drawBlocks(w, h);

        temp.delete();
    }

    public void prepareForOutput(float histFactor, float satLimit,
                                 float renderScaleX, float renderScaleY, int nrMode) {
        // Now switch to the last program. nrMode selects the exact-v5 build
        // or the enhanced build; they come from the same source with different
        // defines.
        useProgram(nrMode == 1 ? mProgramIntermediateToSRGBEnh : mProgramIntermediateToSRGB);

        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0]);

        // Load intermediate buffers as textures
        mIntermediate.bind(GL_TEXTURE0);
        if (!mOutputTexturesReady) {
            // The intermediate does not change between look previews, so the
            // mip chain only has to be generated once per opened document.
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST_MIPMAP_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST_MIPMAP_NEAREST);
            mOutputTexturesReady = true;
        }
        seti("intermediateBuffer", 0);

        seti("intermediateWidth", inWidth);
        seti("intermediateHeight", inHeight);
        setf("sigma", sigma);

        seti("blurred", 2);
        mBlurred.bind(GL_TEXTURE2);

        if (mHistTex == null) {
            mHistTex = new GLTex(hist.length, 1, 1, GLTex.Format.Float16,
                    FloatBuffer.wrap(hist), GL_LINEAR, GL_CLAMP_TO_EDGE);
        }
        mHistTex.bind(GL_TEXTURE4);
        seti("hist", 4);

        Log.d(TAG, "Hist factor " + histFactor);
        setf("histFactor", Math.max(histFactor, 0f));

        Log.d(TAG, "Saturation limit " + satLimit);
        setf("satLimit", satLimit);
        setf("renderScale", renderScaleX, renderScaleY);
    }

    /**
     * First half of the filtered output path: renders the tone-mapped image at
     * full intermediate size, then applies the horizontal tent pass into a
     * {@code outWidth x renderHeight} buffer. The vertical pass runs per block
     * from {@link #filteredOutputBlock}.
     */
    public void beginFilteredOutput(int renderWidth, int renderHeight,
                                    int outWidth, int outHeight) {
        mFilteredOutHeight = outHeight;

        mFullRes = new GLTex(renderWidth, renderHeight, 4, GLTex.Format.Byte8, null);
        mFullRes.setFrameBuffer();
        setf("renderScale", 1f, 1f);
        seti("yOffset", 0);
        drawBlocks(renderWidth, renderHeight);

        mXPass = new GLTex(outWidth, renderHeight, 4, GLTex.Format.Byte8, null);
        mXPass.setFrameBuffer();

        useProgram(mProgramResample);
        mFullRes.bind(GL_TEXTURE0);
        seti("src", 0);
        seti("dir", 1, 0);
        setf("scale", renderWidth / (float) outWidth);
        seti("yOffset", 0);
        glViewport(0, 0, outWidth, renderHeight);
        draw();
    }

    /** Vertical tent pass for one output block. */
    public void filteredOutputBlock(int outWidth, int y, int height) {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0]);

        useProgram(mProgramResample);
        mXPass.bind(GL_TEXTURE0);
        seti("src", 0);
        seti("dir", 0, 1);
        setf("scale", mXPass.getHeight() / (float) mFilteredOutHeight);
        seti("yOffset", y);
        glViewport(0, 0, outWidth, height);
        draw();
    }

    public void endFilteredOutput() {
        if (mFullRes != null) {
            mFullRes.delete();
            mFullRes = null;
        }
        if (mXPass != null) {
            mXPass.delete();
            mXPass = null;
        }
    }

    public void setLCE(boolean lce) {
        seti("lce", lce ? 1 : 0);
    }

    public void setToneMapCoeffs(float[] toneMapCoeffs) {
        setf("toneMapCoeffs", toneMapCoeffs);
    }

    public void setTransforms2(float[] XYZtoProPhoto, float[] proPhotoToSRGB) {
        setf("XYZtoProPhoto", XYZtoProPhoto);
        setf("proPhotoToSRGB", proPhotoToSRGB);
    }

    /**
     * Linear-light channel mixer. The matrix is row-major and is uploaded with
     * the same transpose convention as the two colour transforms above.
     */
    public void setChannelMix(float[] matrix, boolean enabled) {
        seti("channelMixEnabled", enabled ? 1 : 0);
        setf("channelMix", matrix);
    }

    public void setDenoiseFactor(int denoiseFactor) {
        float radius = (float) denoiseFactor * (float) Math.sqrt(sigma[0] + sigma[1]);
        // Keep the original double-precision expression for the v5 uniform so
        // the reference path rounds exactly as before.
        int legacyRadius = (int) ((float) denoiseFactor * Math.sqrt(sigma[0] + sigma[1]));
        Log.d(TAG, "Denoise radius " + legacyRadius + " enhanced " + Math.min(radius, 24f));
        seti("radiusDenoise", legacyRadius);
        // Enhanced mode uses the continuous radius; capped so a noisy frame
        // cannot turn the ring search into a full-image blur.
        setf("radiusDenoiseF", Math.min(radius, 24f));
    }

    public void setSharpenFactor(float sharpenFactor) {
        sharpenFactor -= 7f * Math.hypot(sigma[0], sigma[1]);
        Log.d(TAG, "Sharpen " + sharpenFactor);
        setf("sharpenFactor", Math.max(sharpenFactor, -0.25f));
    }

    public void setSaturation(float[] saturation) {
        float[] sat = new float[saturation.length + 1];
        System.arraycopy(saturation, 0, sat, 0, saturation.length);
        sat[saturation.length] = saturation[0];

        // A look change replaces this tiny texture; delete the old one or a
        // slider drag would leak one texture per frame.
        if (mSaturationTex != null) {
            mSaturationTex.delete();
        }
        mSaturationTex = new GLTex(sat.length, 1, 1, GLTex.Format.Float16,
                FloatBuffer.wrap(sat), GL_LINEAR, GL_CLAMP_TO_EDGE);
        mSaturationTex.bind(GL_TEXTURE6);
        seti("saturation", 6);
    }

    public void setFilmProfile(int filmProfile) {
        seti("filmProfile", filmProfile);
    }

    /**
     * Three-way color balance. Hue/saturation build an RGB tint normalized to
     * unit luma; luminance is an additive lift in display space. Neutral wheels
     * set colorGradeEnabled=0, keeping the export path pixel-identical.
     */
    public void setColorWheels(float[] hue, float[] sat, float[] lum) {
        boolean enabled = false;
        for (int i = 0; i < 3; i++) {
            float h = hue[i] % 360f;
            if (h < 0f) {
                h += 360f;
            }
            float s = Math.max(0f, Math.min(1f, sat[i]));
            float[] rgb = hsvToRgb(h, 1f, 1f);
            float luma = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2];
            if (luma < 0.001f) {
                luma = 0.001f;
            }
            for (int c = 0; c < 3; c++) {
                rgb[c] = 1f + (rgb[c] / luma - 1f) * s;
            }
            if (s > 0.0001f || Math.abs(lum[i]) > 0.0001f) {
                enabled = true;
            }
            switch (i) {
                case 0:
                    setf("shadowTint", rgb[0], rgb[1], rgb[2]);
                    setf("shadowLift", lum[0] * 0.25f);
                    break;
                case 1:
                    setf("midTint", rgb[0], rgb[1], rgb[2]);
                    setf("midLift", lum[1] * 0.25f);
                    break;
                default:
                    setf("highTint", rgb[0], rgb[1], rgb[2]);
                    setf("highLift", lum[2] * 0.25f);
                    break;
            }
        }
        seti("colorGradeEnabled", enabled ? 1 : 0);
    }

    private static float[] hsvToRgb(float h, float s, float v) {
        float c = v * s;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float m = v - c;
        float r;
        float g;
        float b;
        if (h < 60f) {
            r = c; g = x; b = 0f;
        } else if (h < 120f) {
            r = x; g = c; b = 0f;
        } else if (h < 180f) {
            r = 0f; g = c; b = x;
        } else if (h < 240f) {
            r = 0f; g = x; b = c;
        } else if (h < 300f) {
            r = x; g = 0f; b = c;
        } else {
            r = c; g = 0f; b = x;
        }
        return new float[] {r + m, g + m, b + m};
    }

    public void intermediateToOutput(int outWidth, int y, int height) {
        glViewport(0, 0, outWidth, height);
        seti("yOffset", y);
        draw();
    }

    private void drawBlocks(int w, int h) {
        BlockDivider divider = new BlockDivider(h, BLOCK_HEIGHT);
        int[] row = new int[2];
        while (divider.nextBlock(row)) {
            glViewport(0, row[0], w, row[1]);
            draw();
        }
    }

    private void draw() {
        mSquare.draw(vPosition());
        glFlush();
    }
}
