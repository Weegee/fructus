#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// A trous wavelet, one axis: the B3 spline kernel (1 4 6 4 1) / 16 with u_step texels between the taps.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // RGBA32F
uniform ivec2 u_dir;           // (1, 0) or (0, 1)
uniform int u_step;
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 hi = textureSize(u_src, 0) - 1;
    vec4 sum = 6.0 * texelFetch(u_src, p, 0);
    for (int i = 1; i <= 2; i++) {
        float w = i == 1 ? 4.0 : 1.0;
        sum += w * texelFetch(u_src, clamp(p + i * u_step * u_dir, ivec2(0), hi), 0);
        sum += w * texelFetch(u_src, clamp(p - i * u_step * u_dir, ivec2(0), hi), 0);
    }
    o_color = sum / 16.0;
}
