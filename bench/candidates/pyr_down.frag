#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Gaussian pyramid: the 5 x 5 binomial filter (1 4 6 4 1) and a step of two texels, edge texels repeated.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // R32F
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy) * 2;
    ivec2 hi = textureSize(u_src, 0) - 1;
    float sum = 0.0;
    for (int j = -2; j <= 2; j++) {
        float wy = j == 0 ? 6.0 : (abs(j) == 1 ? 4.0 : 1.0);
        for (int i = -2; i <= 2; i++) {
            float wx = i == 0 ? 6.0 : (abs(i) == 1 ? 4.0 : 1.0);
            sum += wx * wy * texelFetch(u_src, clamp(p + ivec2(i, j), ivec2(0), hi), 0).r;
        }
    }
    o_color = vec4(sum / 256.0, 0.0, 0.0, 1.0);
}
