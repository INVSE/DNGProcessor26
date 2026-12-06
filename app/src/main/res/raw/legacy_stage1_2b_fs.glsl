#version 300 es

precision highp float;

uniform sampler2D rawBuffer;
uniform sampler2D greenBuffer;
uniform int rawWidth;
uniform int rawHeight;

// Sensor and picture variables
uniform int cfaPattern; // The Color Filter Arrangement pattern used

// Out: (R-G, B-G, G, 1) of the 2x2 block, at half resolution. Differences from
// green are used, not ratios: they upsample additively, while a ratio taken
// from a neighbour with a different green would be extrapolated wildly in the
// shadows. RGBA16F because 3-channel float targets are not reliable everywhere.
out vec4 chroma;

float[9] load3x3(int x, int y, sampler2D buf) {
    float outputArray[9];
    for (int i = 0; i < 9; i++) {
        outputArray[i] = texelFetch(buf, ivec2(x + (i % 3) - 1, y + (i / 3) - 1), 0).x;
    }
    return outputArray;
}

int ind(int x, int y) {
    int dim = 3;
    return x + dim / 2 + (y + dim / 2) * dim;
}

// Same bilinear demosaic as stage 1.3; this pass only needs its ratio output.
vec3 demosaic(int x, int y, float[9] inputArray, float[9] greenArray) {
    int index = (x & 1) | ((y & 1) << 1);
    index |= (cfaPattern << 2);
    vec3 pRGB;
    int pxType = -1;
    switch (index) {
        case 0:
        case 5:
        case 10:
        case 15:
            pxType = 0;
            break;
        case 1:
        case 4:
        case 11:
        case 14:
            pxType = 1;
            break;
        case 2:
        case 7:
        case 8:
        case 13:
            pxType = 2;
            break;
        case 3:
        case 6:
        case 9:
        case 12:
            pxType = 3;
            break;
    }

    pRGB.g = greenArray[ind(0, 0)];
    float minG = 0.01f;

    if (pxType == 0 || pxType == 3) {
        float p = inputArray[ind(0, 0)];

        float crosstl = inputArray[ind(-1, -1)] / max(greenArray[ind(-1, -1)], minG),
            crosstr = inputArray[ind(1, -1)] / max(greenArray[ind(1, -1)], minG),
            crossbl = inputArray[ind(-1, 1)] / max(greenArray[ind(-1, 1)], minG),
            crossbr = inputArray[ind(1, 1)] / max(greenArray[ind(1, 1)], minG);

        float cross = 0.25f * max(pRGB.g, minG) * (crosstl + crosstr + crossbl + crossbr);
        if (pxType == 0) {
            pRGB.r = p;
            pRGB.b = cross;
        } else {
            pRGB.r = cross;
            pRGB.b = p;
        }
    } else if (pxType == 1 || pxType == 2) {
        float horzl = inputArray[ind(-1, 0)] / max(greenArray[ind(-1, 0)], minG),
            horzr = inputArray[ind(1, 0)] / max(greenArray[ind(1, 0)], minG);
        float horz = 0.5f * max(pRGB.g, minG) * (horzl + horzr);

        float vertt = inputArray[ind(0, -1)] / max(greenArray[ind(0, -1)], minG),
            vertb = inputArray[ind(0, 1)] / max(greenArray[ind(0, 1)], minG);
        float vert = 0.5f * max(pRGB.g, minG) * (vertt + vertb);

        if (pxType == 1) {
            pRGB.r = horz;
            pRGB.b = vert;
        } else {
            pRGB.r = vert;
            pRGB.b = horz;
        }
    }

    return pRGB;
}

void main() {
    ivec2 hxy = ivec2(gl_FragCoord.xy);
    int x = clamp(hxy.x * 2 + 1, 1, rawWidth - 2);
    int y = clamp(hxy.y * 2 + 1, 1, rawHeight - 2);

    float[9] rawPatch = load3x3(x, y, rawBuffer);
    float[9] greenPatch = load3x3(x, y, greenBuffer);
    vec3 sensor = demosaic(x, y, rawPatch, greenPatch);

    chroma = vec4(clamp(sensor.r - sensor.g, -1.f, 1.f),
                  clamp(sensor.b - sensor.g, -1.f, 1.f), sensor.g, 1.f);
}
