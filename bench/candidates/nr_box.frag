#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Noise estimate, step 2: box mean of one axis (run twice). With u_final = 1 the mean becomes the noise
// level: for Gaussian noise the finest B3 level has std 0.89 sigma and mean |d| = 0.7979 * 0.89 sigma,
// so sigma = 1.408 * mean |d|. Capped at u_cap so strong edges do not look like noise.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // RGBA32F
uniform ivec2 u_dir;
uniform int u_radius;
uniform int u_final;
uniform float u_cap;
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 hi = textureSize(u_src, 0) - 1;
    vec3 sum = vec3(0.0);
    for (int i = -u_radius; i <= u_radius; i++) {
        sum += texelFetch(u_src, clamp(p + i * u_dir, ivec2(0), hi), 0).rgb;
    }
    vec3 mean = sum / float(2 * u_radius + 1);
    o_color = vec4(u_final == 1 ? min(mean * 1.408, vec3(u_cap)) : mean, 1.0);
}
