#version 300 es
#define PI 3.1415926535897932384626433832795f
#define hPI 1.57079632679489661923f
#define qPI 0.785398163397448309616f

#ifdef PIPE_ENH
// highp is required: compiling this shader at mediump darkens midtones by up to
// 19 L and highlights by 38 L (measured), so the split is a hard requirement,
// not a preference.
precision highp float;
#else
precision mediump float;
#endif

uniform sampler2D intermediateBuffer;
uniform int intermediateWidth;
uniform int intermediateHeight;

uniform sampler2D blurred;

uniform int yOffset;

uniform int radiusDenoise;
uniform vec2 noiseProfile;
uniform bool lce;

#ifdef PIPE_ENH
// Enhanced NR. Compiled out of the v5 build entirely.
uniform float radiusDenoiseF; // enhanced: continuous radius, no int cast
// Explicit shadow tone for the enhanced path: multiplies Y by
// (1 - strength * exp(-Y / pivot)). 0 strength leaves the tone untouched.
uniform float nrToneStrength;
uniform float nrTonePivot;
uniform float nrToneBlack;   // black point on linear Y, subtracted before the toe
uniform float nrDevK;        // bound on the luma mean, in sigma_Y
// Development probes (all default to the production behaviour):
// Deep-shadow saturation gain: g(L) = mix(g0, 1, smoothstep(3, 10, L*)),
// applied to the signal after the denoiser, so midtones are untouched.
uniform float nrShadowSatGain;
uniform vec2 nrK;             // (kC, kY): soft-weight widths in sigma units, e.g. (1.75, 1.25)

// DNG NoiseProfile propagated to linear XYZ (see legacy/NoiseModel.java).
uniform mat3 nrSensorToXYZ;   // sensor RGB -> XYZ
uniform mat3 nrXYZtoSensor;   // XYZ -> sensor RGB
uniform vec3 nrNoiseA;        // per-channel S / neutral
uniform vec3 nrNoiseB;        // per-channel O / neutral^2
uniform int nrNoiseEnabled;
#endif // PIPE_ENH

// Sensor and picture variables
uniform vec4 toneMapCoeffs; // Coefficients for a polynomial tonemapping curve

// Transform
uniform mat3 XYZtoProPhoto; // Color transform from XYZ to a wide-gamut colorspace
uniform mat3 proPhotoToSRGB; // Color transform from wide-gamut colorspace to sRGB

// Linear-light channel mixer (Aerochrome, infrared). Row-major, uploaded with
// transpose=true. Identity and disabled by default.
uniform mat3 channelMix;
uniform int channelMixEnabled;

uniform vec3 sigma;

// Post processing
uniform float sharpenFactor;
uniform sampler2D saturation;
uniform float satLimit;
uniform sampler2D hist;
uniform float histFactor;
uniform int filmProfile; // 0 off, 1 Portra 400, 2 Velvia 50, 3 HP5 Plus

// Capture One-style three-way color balance (display-referred sRGB).
uniform int colorGradeEnabled;
uniform vec3 shadowTint;
uniform vec3 midTint;
uniform vec3 highTint;
uniform float shadowLift;
uniform float midLift;
uniform float highLift;

// Size
uniform ivec2 outOffset;
// 1,1 for the full-size export; cropSize / previewSize for the live preview.
uniform vec2 renderScale;

// Out
out vec4 color;

vec3[9] load3x3(ivec2 xy, int n) {
    vec3 outputArray[9];
    for (int i = 0; i < 9; i++) {
        outputArray[i] = texelFetch(intermediateBuffer, xy + n * ivec2((i % 3) - 1, (i / 3) - 1), 0).xyz;
    }
    return outputArray;
}

float[9] load3x3z(ivec2 xy) {
    float outputArray[9];
    for (int i = 0; i < 9; i++) {
        outputArray[i] = texelFetch(intermediateBuffer, xy + ivec2((i % 3) - 1, (i / 3) - 1), 0).z;
    }
    return outputArray;
}

float sigmoid(float val, float transfer) {
    if (val > transfer) {
        // This variable maps the cut off point in the linear curve to the sigmoid
        float a = log((1.f + transfer) / (1.f - transfer)) / transfer;

        // Transform val using the sigmoid curve
        val = 2.f / (1.f + exp(-a * val)) - 1.f;
    }
    return val;
}

#ifdef PIPE_ENH
const vec2 D50xy = vec2(0.345703f, 0.358539f);
// The luma mean may move the pixel by at most nrDevK sigma_Y (runtime uniform).
// Luma kernel width in sigma units (nrK.y) - the same 1.25 the v5 path used.
// Chroma is denoised earlier, in linear sensor RGB, where it is well defined;
// this stage only needs a noise-scaled luma mean so that the shared
// "sharpenFactor < 0" term below keeps v5's exposure-dependent shadow lift.
vec3 nrNoiseSigmaXYZ(vec3 XYZ)
{
    vec3 sensor = clamp(nrXYZtoSensor * XYZ, 0.f, 1.f);
    vec3 varC = max(nrNoiseA * sensor + nrNoiseB, vec3(0.f));
    mat3 mt = transpose(nrSensorToXYZ);
    return sqrt(max(vec3(dot(mt[0] * mt[0], varC),
                         dot(mt[1] * mt[1], varC),
                         dot(mt[2] * mt[2], varC)), vec3(1e-12f)));
}

// Fallback sigma for files without a usable noise model: local patch spread.
vec3 xyYtoXYZnr(vec3 xyY)
{
    vec2 c = xyY.y > 1e-4f ? xyY.xy : D50xy;
    float Y = max(xyY.z, 0.f);
    float k = Y / c.y;
    return vec3(c.x * k, Y, (1.f - c.x - c.y) * k);
}

// Noise-scaled luma mean over a +-2 diamond. Only luminance is averaged, so no
// colour can bleed and no saturation can change.
float nrLumaMean(ivec2 xyPos, vec3 mid, float sigY)
{
    float sum = mid.z;
    float wsum = 1.f;
    for (int dy = -2; dy <= 2; dy++) {
        for (int dx = -2; dx <= 2; dx++) {
            if (dx == 0 && dy == 0) continue;
            if (dx * dx + dy * dy > 8) continue;
            ivec2 c = xyPos + ivec2(dx, dy);
            if (c.x < 0 || c.x >= intermediateWidth
                    || c.y < 0 || c.y >= intermediateHeight - 1) continue;
            float y = texelFetch(intermediateBuffer, c, 0).z;
            float d = (y - mid.z) / max(sigY, 1e-5f) / nrK.y;
            float w = exp(-0.5f * d * d);
            sum += w * y;
            wsum += w;
        }
    }
    return sum / wsum;
}
#endif // PIPE_ENH

vec3 processPatch(ivec2 xyPos) {
    vec3[9] impatch = load3x3(xyPos, 2);
    vec3 mid = impatch[4];

    // Take unfiltered xy and z as starting point.
    vec2 xy = mid.xy;
    float z = mid.z;

    // Calculate stddev for patch
#ifdef PIPE_ENH
    vec3 mean = vec3(0.f);
#else
    vec3 mean;
#endif
    for (int i = 0; i < 9; i++) {
        mean += impatch[i];
    }
    mean /= 9.f;
#ifdef PIPE_ENH
    vec3 sigmaLocal = vec3(0.f);
#else
    vec3 sigmaLocal;
#endif
    for (int i = 0; i < 9; i++) {
        vec3 diff = mean - impatch[i];
        sigmaLocal += diff * diff;
    }
    sigmaLocal = max(sqrt(sigmaLocal / 9.f), sigma);

    vec3 minxyz = impatch[0].xyz, maxxyz = minxyz;
    for (int i = 1; i < 9; i++) {
        minxyz = min(minxyz, impatch[i]);
        maxxyz = max(maxxyz, impatch[i]);
    }
    float distxy = distance(minxyz.xy, maxxyz.xy);
    float distz = distance(minxyz.z, maxxyz.z);

    /**
    CHROMA NOISE REDUCE
    **/

    //float Npx = pow(noiseProfile.x * z + noiseProfile.y, 2.f);

    // Thresholds
    float thExclude = 3.5f;
    float thStop = 3.75f;

    // Expand in a plus
    vec3 midDivSigma = mid / sigmaLocal;
    vec3 neighbour;
    vec3 sum = mid;
    int coord, bound, count, totalCount = 1, shiftFactor = 16;
    float dist;

    float lastMinAngle = 0.f;
#ifdef PIPE_ENH
    // The plus-average only helps where the chroma is noise-dominated. Gated by
    // the local green SNR: full radius in shadow, none in daylight.
    // Sensor-domain luminance noise: sigma = sqrt(S*z + O). The chromaticity
    // sigma returned by nrNoiseSigmaXYZ is not a luminance sigma and cannot be
    // compared with z directly (measured: it never crossed the threshold even in
    // full daylight, so the gate stayed open everywhere).
    float sigGate = max(sqrt(max(noiseProfile.x * max(mid.z, 0.f) + noiseProfile.y, 0.f)), 1e-5f);
    float snrGate = mid.z / sigGate;
    float gatePlus = 1.f - smoothstep(1.f, 3.f, snrGate);
    float plusLimit = gatePlus > 0.02f ? float(radiusDenoise) : 0.f;
#else
    float plusLimit = float(radiusDenoise);
#endif
    for (float radius = 1.f; radius <= plusLimit; radius += 1.f) {

        float expansion = radius * 2.f;
        float maxDist = 0.f;

        float minAngle = lastMinAngle;
        float minDist = thStop;

        // Four samples for every radius
        for (float angle = -hPI; angle < hPI; angle += qPI) {
            // Reduce angle as radius grows
            float realAngle = lastMinAngle + angle / pow(radius, 0.5f);
            ivec2 c = xyPos + ivec2(
                int(round(expansion * cos(realAngle))),
                int(round(expansion * sin(realAngle)))
            );

            // Don't go out of bounds
            if (c.x >= 0 && c.x < intermediateWidth && c.y >= 0 && c.y < intermediateHeight - 1) {
                neighbour = texelFetch(intermediateBuffer, c, 0).xyz;
                dist = distance(midDivSigma, neighbour / sigmaLocal);
                if (dist < minDist) {
                    minDist = dist;
                    minAngle = realAngle;
                }
                if (dist < thExclude) {
                    sum += neighbour;
                    totalCount++;
                }
            }
        }
        // No direction left to continue, stop averaging
        if (minDist >= thStop) {
            break;
        }
        // Keep track of the best angle
        lastMinAngle = minAngle;
    }

    // 1.f in the v5 build: the enhanced path fades the noise-scaled luma lift
    // out where the signal is below its own noise.
    float nrFade = 1.f;
#ifdef PIPE_ENH
    // Probe: when the v5 plus-average actually ran, take its result, so the two
    // pipes can be compared with the same mechanism enabled.
    if (plusLimit >= 1.f) {
#ifdef PIPE_ENH
        xy = mix(xy, sum.xy / float(totalCount), gatePlus);
#else
        xy = sum.xy / float(totalCount);
#endif
    }
#endif
#ifdef PIPE_ENH
    // Deviation-only correction: the filter result is treated as an estimate of
    // the noise component, and only that deviation is subtracted from the
    // original pixel. A near-black pixel has a near-zero deviation, so it is
    // left essentially untouched instead of being pulled to a local average.
    float avgZ = mid.z;
    if (radiusDenoiseF > 0.f) {
        // Chroma was denoised in linear sensor RGB by the half-resolution pass;
        // this stage contributes only the noise-scaled luma mean. xy is left as
        // the pixel's own chromaticity: no pull toward any white point.
        vec3 sigXYZ = nrNoiseEnabled == 1
                ? nrNoiseSigmaXYZ(xyYtoXYZnr(mid))
                : max(sigmaLocal, vec3(1e-5f));
        float sigY = max(sigXYZ.y, 1e-5f);
        // The mean may only move luma by a noise-sized amount, and the shared
        // "sharpenFactor < 0" term that consumes it is faded out where the
        // signal is below its own noise: there, a mean is not an estimate.
        avgZ = mid.z + clamp(nrLumaMean(xyPos, mid, sigY) - mid.z,
                -nrDevK * sigY, nrDevK * sigY);
        // The noise-scaled negative-sharpen lift is not used to set the black
        // floor any more; the explicit curve below does that instead.
        nrFade = 0.f;
    }
#else
    xy = sum.xy / float(totalCount);
    float avgZ = sum.z / float(totalCount);
#endif

    /**
    LUMA DENOISE AND SHARPEN
    **/
    float zDiff = 0.f;
    if (sharpenFactor > 0.f) {
        float[9] impz = load3x3z(xyPos);
        float lx = impz[0] - impz[2] + (impz[3] - impz[5]) * 2.f + impz[6] - impz[8];
        float ly = impz[0] - impz[6] + (impz[1] - impz[7]) * 2.f + impz[2] - impz[8];
        float l = sqrt(lx * lx + ly * ly);

        // Sum of difference with all pixels nearby
        float dz = mid.z * 13.f;
        for (int i = 0; i < 9; i++) {
            if (i % 2 == 0) {
                dz -= impz[i];
            } else {
                dz -= 2.f * impz[i];
            }
        }

        // Use this difference to boost pixel sharpness
        zDiff += min(sqrt(l) * 3.f, 1.f) * sharpenFactor * dz;
    } else if (sharpenFactor < 0.f) {
        // nrFade is exactly 1.f in the v5 build, so its arithmetic is unchanged.
        zDiff += sharpenFactor * (z - avgZ) * nrFade;
    }

    if (lce) {
        // Local contrast enhancement
        float zBlurred = texelFetch(blurred, xyPos, 0).x;
        float zBlurDiff = z - zBlurred;
        zDiff += zBlurDiff * max(0.f, 0.35f + min(0.f, sharpenFactor));
    }

    // Histogram equalization
    float zFactor = texture(hist, vec2(z * 0.5f, 0.5f)).x;
    float zFactorDiff = z * zFactor - z;
    zDiff += zFactorDiff * pow(z, 0.5f) * histFactor;

    // Apply sharpening and local contrast increase after hist eq
    z += zDiff;

#ifdef PIPE_ENH
    if (radiusDenoiseF > 0.f) {
        // Bounded noise-scaled luma mean, applied to z only: xy is untouched, so
        // this cannot move colour. Faded out where the signal is below its noise.
        // Sensor-domain luminance sigma: sqrt(S*z + O). Using the chromaticity
        // sigma here made the bound ~30x too wide in daylight and flattened midtone
        // texture (measured: day texHF 0.43, MTF 71%).
        float sigYp = max(sqrt(max(noiseProfile.x * max(mid.z, 0.f) + noiseProfile.y, 0.f)), 1e-5f);
        float yMean = nrLumaMean(xyPos, mid, sigYp);
        float yNew = mid.z + clamp(yMean - mid.z, -nrDevK * sigYp, nrDevK * sigYp);
        // The rule must apply where the signal is BELOW its noise and vanish in
        // daylight. The previous smoothstep was inverted: it averaged at full
        // strength at midday, which is what flattened the midtones.
        // Apply only where the signal is at or below ~1.5 sigma. Started at 3
        // sigma, which lifted blacks above the reference on the ISO 640 frame
        // (clip 0.91 % against the truth's 2.39 %): the extra band 2..3 sigma is
        // too close to black to average without raising it.
        float fade = 1.f - smoothstep(1.f, 2.f, mid.z / sigYp);
        z = mix(z, yNew, fade);
    }
#endif

#ifdef PIPE_ENH
    // Explicit shadow tone on Y. Independent of the denoiser and of any
    // desaturation: strength 0 is the per-ground-truth variant, 0.33 with a
    // pivot near 0.02 reproduces the reference black floor.
    if (radiusDenoiseF > 0.f) {
        float zb = max(z - max(nrToneBlack, 0.f), 0.f);
        float toe = exp(-zb / max(nrTonePivot, 1e-5f));
        z = zb * (1.f - nrToneStrength * toe);
    }
#endif

    /**
    DENOISE BY DESATURATION
    **/
#ifndef PIPE_ENH
    // v5 path only: the enhanced build replaces this with the joint bilateral.
    if (radiusDenoise > 0) {
        // Grayshift xy based on noise level
        float shiftFactor = clamp((distxy - 0.15f) * 1.75f, 0.f, 1.f);

        // Shift towards D50 white
        xy = mix(xy, vec2(0.345703f, 0.358539f), shiftFactor);

        // Reduce z by at most a third
        z *= clamp(1.1f - shiftFactor, 0.67f, 1.f);
    }
#endif

    return vec3(xy, sigmoid(z, 0.25f));
}

vec3 xyYtoXYZ(vec3 xyY) {
    vec3 result = vec3(0.f, xyY.z, 0.f);
    if (xyY.y > 0.f) {
        result.x = xyY.x * xyY.z / xyY.y;
        result.z = (1.f - xyY.x - xyY.y) * xyY.z / xyY.y;
    }
    return clamp(result, 0.f, 1.f);
}

vec3 tonemap(vec3 rgb) {
    vec3 sorted = rgb;

    float tmp;
    int permutation = 0;

    // Sort the RGB channels by value
    if (sorted.z < sorted.y) {
        tmp = sorted.z;
        sorted.z = sorted.y;
        sorted.y = tmp;
        permutation |= 1;
    }
    if (sorted.y < sorted.x) {
        tmp = sorted.y;
        sorted.y = sorted.x;
        sorted.x = tmp;
        permutation |= 2;
    }
    if (sorted.z < sorted.y) {
        tmp = sorted.z;
        sorted.z = sorted.y;
        sorted.y = tmp;
        permutation |= 4;
    }

    vec2 minmax;
    minmax.x = sorted.x;
    minmax.y = sorted.z;

    // Apply tonemapping curve to min, max RGB channel values
    minmax = pow(minmax, vec2(3.f)) * toneMapCoeffs.x +
        pow(minmax, vec2(2.f)) * toneMapCoeffs.y +
        minmax * toneMapCoeffs.z +
        toneMapCoeffs.w;

    // Rescale middle value
    float newMid;
    if (sorted.z == sorted.x) {
        newMid = minmax.y;
    } else {
        float yprog = (sorted.y - sorted.x) / (sorted.z - sorted.x);
        newMid = minmax.x + (minmax.y - minmax.x) * yprog;
    }

    vec3 finalRGB;
    switch (permutation) {
        case 0: // b >= g >= r
            finalRGB.r = minmax.x;
            finalRGB.g = newMid;
            finalRGB.b = minmax.y;
            break;
        case 1: // g >= b >= r
            finalRGB.r = minmax.x;
            finalRGB.b = newMid;
            finalRGB.g = minmax.y;
            break;
        case 2: // b >= r >= g
            finalRGB.g = minmax.x;
            finalRGB.r = newMid;
            finalRGB.b = minmax.y;
            break;
        case 3: // g >= r >= b
            finalRGB.b = minmax.x;
            finalRGB.r = newMid;
            finalRGB.g = minmax.y;
            break;
        case 6: // r >= b >= g
            finalRGB.g = minmax.x;
            finalRGB.b = newMid;
            finalRGB.r = minmax.y;
            break;
        case 7: // r >= g >= b
            finalRGB.b = minmax.x;
            finalRGB.g = newMid;
            finalRGB.r = minmax.y;
            break;
    }
    return finalRGB;
}

// Source: https://lolengine.net/blog/2013/07/27/rgb-to-hsv-in-glsl
// All components are in the range [0…1], including hue.
vec3 rgb2hsv(vec3 c) {
    vec4 K = vec4(0.f, -1.f / 3.f, 2.f / 3.f, -1.f);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));

    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return vec3(abs(q.z + (q.w - q.y) / (6.f * d + e)), d / (q.x + e), q.x);
}

// All components are in the range [0…1], including hue.
vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.f, 2.f / 3.f, 1.f / 3.f, 3.f);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.f - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.f, 1.f), c.y);
}

vec3 saturate(vec3 rgb) {
    float maxv = max(max(rgb.r, rgb.g), rgb.b);
    float minv = min(min(rgb.r, rgb.g), rgb.b);
    if (maxv > minv) {
        vec3 hsv = rgb2hsv(rgb);
        // Assume saturation map is either constant or has 8+1 values, where the last wraps around
        float f = texture(saturation, vec2(hsv.x * (16.f / 18.f) + (1.f / 18.f), 0.5f)).x;
        hsv.y = sigmoid(hsv.y * f, satLimit);
        rgb = hsv2rgb(hsv);
    }
    return rgb;
}

// Apply gamma correction using sRGB gamma curve
float gammaEncode(float x) {
    return x <= 0.0031308f
        ? x * 12.92f
        : 1.055f * pow(x, 0.4166667f) - 0.055f;
}

// Apply gamma correction to each color channel in RGB pixel
vec3 gammaCorrectPixel(vec3 rgb) {
    vec3 ret;
    ret.r = gammaEncode(rgb.r);
    ret.g = gammaEncode(rgb.g);
    ret.b = gammaEncode(rgb.b);
    return ret;
}

vec3 colorGrade(vec3 c) {
    float l = dot(c, vec3(0.2126f, 0.7152f, 0.0722f));
    float wS = 1.f - smoothstep(0.f, 0.5f, l);
    float wH = smoothstep(0.5f, 1.f, l);
    float wM = max(0.f, 1.f - wS - wH);

    c += vec3(shadowLift * wS + midLift * wM + highLift * wH);
    c *= mix(vec3(1.f), shadowTint, wS);
    c *= mix(vec3(1.f), midTint, wM);
    c *= mix(vec3(1.f), highTint, wH);
    return clamp(c, 0.f, 1.f);
}

#include film

vec3 renderPixel(ivec2 xy) {
    // Sharpen and denoise value
    vec3 intermediate = processPatch(xy);

    // Convert to XYZ space
    vec3 XYZ = xyYtoXYZ(intermediate);

    // Convert to ProPhoto space
    vec3 proPhoto = clamp(XYZtoProPhoto * XYZ, 0.f, 1.f);

    // Convert to sRGB space
    vec3 sRGB = clamp(proPhotoToSRGB * proPhoto, 0.f, 1.f);

    // Optional channel mix, before saturation: this is where a film-like
    // spectral response (Aerochrome, IR) is applied.
    if (channelMixEnabled == 1) {
        sRGB = clamp(channelMix * sRGB, 0.f, 1.f);
    }

    // Add saturation
    sRGB = saturate(sRGB);

    // Apply tonemap after gamma correction, then the optional film-stock look.
    vec3 encoded = tonemap(gammaCorrectPixel(sRGB));
    encoded = filmEmulate(encoded, filmProfile, xy);
    if (colorGradeEnabled == 1) {
        encoded = colorGrade(encoded);
    }
#ifdef PIPE_ENH
    if (nrShadowSatGain < 0.999f) {
        // gamma-decode inline: the shared helper is not present in this stage
        vec3 dec = mix(encoded / 12.92f,
                pow(max(encoded + 0.055f, vec3(0.f)) / 1.055f, vec3(2.4f)),
                step(vec3(0.04045f), encoded));
        // Signal-domain L* of the encoded pixel: recover linear luma, then the
        // Lab lightness. Nothing here reads a noise estimate.
        float Ylin = dot(dec, vec3(0.2126729f, 0.7151522f, 0.0721750f));
        float Lstar = Ylin > 0.008856f
                ? 116.f * pow(Ylin, 1.f / 3.f) - 16.f
                : 903.3f * Ylin;
        float g = mix(nrShadowSatGain, 1.f, smoothstep(3.f, 10.f, Lstar));
        float Yenc = dot(encoded, vec3(0.2126f, 0.7152f, 0.0722f));
        encoded = vec3(Yenc) + (encoded - vec3(Yenc)) * g;
    }
#endif
    color = vec4(encoded, 1.f);
    return encoded;
}

ivec2 clampCoord(vec2 p) {
    return ivec2(clamp(floor(p), vec2(2.f),
            vec2(float(intermediateWidth - 3), float(intermediateHeight - 3))));
}

void main() {
    if (renderScale.x <= 1.01f && renderScale.y <= 1.01f) {
        ivec2 xy = ivec2(gl_FragCoord.xy) + outOffset;
        xy.y += yOffset;
        color = vec4(renderPixel(xy), 1.f);
    } else {
        vec2 frag = gl_FragCoord.xy + vec2(0.f, float(yOffset));
        vec2 base = frag * renderScale + vec2(outOffset);
        vec2 step = renderScale * 0.5f;
        vec3 sum = renderPixel(clampCoord(base + vec2(-step.x, -step.y)));
        sum += renderPixel(clampCoord(base + vec2(step.x, -step.y)));
        sum += renderPixel(clampCoord(base + vec2(-step.x, step.y)));
        sum += renderPixel(clampCoord(base + vec2(step.x, step.y)));
        color = vec4(sum * 0.25f, 1.f);
    }
}
}
