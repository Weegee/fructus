#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Sharpness, pass 2 and 3: one direction of the Gaussian blur on all four channels. Run once with
// u_dir = (1, 0) and once with (0, 1). Taps reach 3 sigma; the edge texel repeats outside the image.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform ivec2 u_dir;
uniform float u_sigma; // in texels
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 hi = textureSize(u_src, 0) - 1;
    int radius = int(ceil(3.0 * u_sigma));
    float k = -0.5 / (u_sigma * u_sigma);
    vec4 sum = vec4(0.0);
    float weights = 0.0;
    for (int i = -radius; i <= radius; i++) {
        float w = exp(k * float(i * i));
        sum += w * texelFetch(u_src, clamp(p + u_dir * i, ivec2(0), hi), 0);
        weights += w;
    }
    o_color = sum / weights;
}
