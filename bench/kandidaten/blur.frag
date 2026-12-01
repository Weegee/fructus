#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// One axis of a Gaussian blur on all four channels, edge texels repeated; texelFetch only.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // RGBA32F
uniform ivec2 u_dir;           // (1, 0) or (0, 1)
uniform int u_radius;
uniform float u_sigma;
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 hi = textureSize(u_src, 0) - 1;
    vec4 sum = vec4(0.0);
    float wsum = 0.0;
    for (int i = -u_radius; i <= u_radius; i++) {
        float w = exp(-0.5 * float(i * i) / (u_sigma * u_sigma));
        sum += w * texelFetch(u_src, clamp(p + i * u_dir, ivec2(0), hi), 0);
        wsum += w;
    }
    o_color = sum / wsum;
}
