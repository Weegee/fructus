#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Guide, steps 2, 3, 5 and 6: one direction of a Gaussian blur on the analysis image. The edge texel
// repeats outside the image. Two blurs of sigma / sqrt(2) in a row blur like one of sigma.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // RGBA32F
uniform ivec2 u_dir;
uniform int u_radius;
uniform float u_sigma;         // in analysis texels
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
