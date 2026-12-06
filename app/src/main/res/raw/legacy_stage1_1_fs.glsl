#version 300 es

precision mediump float;
precision mediump usampler2D;

uniform usampler2D rawBuffer;
uniform int rawWidth;
uniform int rawHeight;

uniform sampler2D gainMap;
uniform usampler2D hotPixels;
uniform ivec2 hotPixelsSize;

// G1/G2 balance: a 32x24 map of d = (a - 1) * 16 in R16F.
uniform highp sampler2D grgbMap;
uniform int grgbMode;

// Sensor and picture variables
uniform int cfaPattern; // The Color Filter Arrangement pattern used
uniform vec4 blackLevel; // Blacklevel to subtract for each channel, given in CFA order
uniform float whiteLevel; // Whitelevel of sensor

// Out
out float intermediate;

// Same table as demosaic() in stage 1.3: 0 = R, 1 = Gr, 2 = Gb, 3 = B.
int pxType(ivec2 p) {
    int index = (p.x & 1) | ((p.y & 1) << 1) | (cfaPattern << 2);
    switch (index) {
        case 0: case 5: case 10: case 15: return 0;
        case 1: case 4: case 11: case 14: return 1;
        case 2: case 7: case 8: case 13: return 2;
        case 3: case 6: case 9: case 12: return 3;
        default: return -1;
    }
}

void main() {
    ivec2 xy = ivec2(gl_FragCoord.xy);

    float v;
    int pxInfo = int(texelFetch(hotPixels, xy % hotPixelsSize, 0).x);
    if (pxInfo == 0) {
        v = float(texelFetch(rawBuffer, xy, 0).x);
    } else {
        uint vx;
        int c;
        if ((pxInfo & 1) > 0) {
            // HORIZONTAL INTERPOLATE
            for (int j = -2; j <= 2; j += 4) {
                vx += texelFetch(rawBuffer, xy + ivec2(j, 0), 0).x;
            }
            c += 2;
        }
        if ((pxInfo & 2) > 0) {
            // VERTICAL INTERPOLATE
            for (int j = -2; j <= 2; j += 4) {
                vx += texelFetch(rawBuffer, xy + ivec2(0, j), 0).x;
            }
            c += 2;
        }
        v = float(vx) / float(c);
    }

    vec2 xyInterp = vec2(float(xy.x) / float(rawWidth), float(xy.y) / float(rawHeight));
    vec4 gains = texture(gainMap, xyInterp);
    int index = (xy.x & 1) | ((xy.y & 1) << 1);  // bits [0,1] are blacklevel offset
    float bl = 0.f;
    float g = 1.f;
    switch (index) {
        case 0: bl = blackLevel.x; g = gains.x; break;
        case 1: bl = blackLevel.y; g = gains.y; break;
        case 2: bl = blackLevel.z; g = gains.z; break;
        case 3: bl = blackLevel.w; g = gains.w; break;
    }

    float value = g * (v - bl) / (whiteLevel - bl);
    if (grgbMode == 1) {
        int type = pxType(ivec2(gl_FragCoord.xy));
        if (type == 1 || type == 2) {
            // The estimator used the same raw array, so rawWidth/rawHeight
            // match its tile grid and coordinate system.
            highp float d = texture(grgbMap,
                    gl_FragCoord.xy / vec2(float(rawWidth), float(rawHeight))).r;
            highp float a = 1.0 + d * (1.0 / 16.0);
            value *= (type == 1) ? a : 1.0 / a;
        }
    }
    intermediate = value;
}
