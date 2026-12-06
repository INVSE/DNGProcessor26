#version 300 es

// Separable tent resample used by the "filtered" output path. The source is
// already tone-mapped sRGB, so averaging here does not mix linear and
// non-linear quantities. One pass per axis; the Y pass renders the output
// rows in blocks, hence yOffset.

precision highp float;

uniform sampler2D src;
uniform ivec2 dir;      // (1,0) for X, (0,1) for Y
uniform float scale;    // source / destination along this axis
uniform int yOffset;    // first output row of this block (Y pass)

out vec4 color;

void main() {
    ivec2 o = ivec2(gl_FragCoord.xy);
    int line = (dir.x == 1) ? o.x : o.y + yOffset;
    float c = (float(line) + 0.5) * scale;

    ivec2 size = textureSize(src, 0);
    int maxIndex = size.x * dir.x + size.y * dir.y - 1;
    float halfWidth = max(scale, 1.0);
    int radius = int(ceil(halfWidth));

    vec4 acc = vec4(0.0);
    float weightSum = 0.0;
    for (int i = -radius; i <= radius; i++) {
        int index = int(floor(c)) + i;
        float w = max(0.0, 1.0 - abs(float(index) + 0.5 - c) / halfWidth);
        if (w <= 0.0) {
            continue;
        }
        index = clamp(index, 0, maxIndex);
        ivec2 p = (dir.x == 1) ? ivec2(index, o.y) : ivec2(o.x, index);
        acc += w * texelFetch(src, p, 0);
        weightSum += w;
    }
    color = acc / weightSum;
}
