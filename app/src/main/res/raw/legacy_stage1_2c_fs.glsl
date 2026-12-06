#version 300 es

precision highp float;

uniform sampler2D ratioBuffer;
uniform int ratioWidth;
uniform int ratioHeight;

// Green-channel noise model of the frame (var = S * g + O), in normalized
// signal units, used to derive the noise variance of R-G and B-G.
uniform vec2 nrGreenNoise;
uniform float nrRatioRadius;

out vec4 chroma;

const float MIN_G = 1e-4f;
// Pooling radius on the half-resolution lattice, in half-res pixels. It is
// scaled per pixel by the signal-to-noise ratio: pooling buys sqrt(N), which is
// what the shadows need, while midday detail cannot afford it.
const float R_MIN = 3.0;
const float R_MAX = 9.0;

vec4 fetchRatio(ivec2 c) {
    return texelFetch(ratioBuffer, c, 0);
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 mid = fetchRatio(p);
    vec2 vMid = mid.xy;                       // (R-G, B-G), linear sensor units
    float gMid = max(mid.z, MIN_G);

    // Noise variance of one green sample, and of the ratio (R-G)/G.
    float noiseVar = 2.f * max(nrGreenNoise.x * gMid + nrGreenNoise.y, 1e-10f);
    float noiseVarRatio = noiseVar / (gMid * gMid);

    // Per-pixel radius: full size where the green SNR is below 1, minimum size
    // where it is above 4.
    float snr = gMid / sqrt(max(noiseVar * 0.5f, 1e-12f));
    float R = mix(R_MAX, R_MIN, smoothstep(1.0f, 4.0f, snr));
    R = min(R, max(nrRatioRadius * 3.0f, R_MIN));

    // Ratio space: pooling (R-G)/G has no first-order dependence on the local
    // green level, so the pooled value can be multiplied back by this pixel's
    // own green without moving the hue of the neighbourhood.
    vec2 cMid = vMid / gMid;
    vec2 sum = vec2(0.f);
    vec2 sumSq = vec2(0.f);
    float wsum = 0.f;

    int Ri = int(ceil(R));
    int step = Ri > 4 ? 2 : 1;
    for (int dy = -Ri; dy <= Ri; dy += step) {
        for (int dx = -Ri; dx <= Ri; dx += step) {
            float d2pix = float(dx * dx + dy * dy);
            if (d2pix > R * R) {
                continue;
            }
            ivec2 c = clamp(p + ivec2(dx, dy), ivec2(0), ivec2(ratioWidth - 1, ratioHeight - 1));
            vec4 n = fetchRatio(c);
            float gN = max(n.z, MIN_G);
            // Luma-guided weight only: chroma magnitude must not gate the window,
            // or the filter could not pool the very pixels it needs to average.
            float dG = abs(gN - gMid) / (0.10f * gMid + MIN_G);
            float w = exp(-0.5f * dG * dG);
            vec2 r = n.xy / gN;
            sum += w * r;
            sumSq += w * r * r;
            wsum += w;
        }
    }

    vec2 mean = sum / max(wsum, 1e-6f);
    vec2 varLocal = max(sumSq / max(wsum, 1e-6f) - mean * mean, vec2(0.f));

    // Wiener-style compression of the deviation from the local mean. The
    // variance of the *pooled* estimate is noiseVar/N with N the effective
    // sample count (the weight sum), which is used directly instead of spending
    // a second pass to measure the variance of the pooled field: N is available
    // analytically here. Where the local variance is indistinguishable from the
    // pooled noise the pixel takes the mean; where it is real colour it is kept.
    // The target is the neighbourhood mean, never a fixed point.
    vec2 noiseVarPooled = vec2(noiseVarRatio) / max(wsum, 1.f);
    vec2 w = clamp(vec2(1.f) - noiseVarPooled / max(varLocal, vec2(1e-12f)), 0.f, 1.f);
    vec2 outRatio = mean + w * (cMid - mean);

    // Shadow mask: 1 where the chroma is noise-dominated (pooled value wins),
    // 0 where it is real colour (the demosaiced value is kept).
    float mask = 1.f - smoothstep(1.f, 3.f, snr);

    // Back to green-relative differences using this pixel's own green, which is
    // what the caller adds to the full-resolution green.
    chroma = vec4(outRatio * gMid, gMid, mask);
}
