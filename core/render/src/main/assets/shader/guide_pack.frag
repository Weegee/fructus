#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Guide, step 7: the smoothed coefficients (a, b) in a 16-bit float texture with linear filtering, so
// local.frag upsamples them bilinearly to every source texel (fast guided filter, He and Sun 2015).
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // blurred (a, b), RGBA32F
out vec4 o_color;

void main() {
    o_color = vec4(texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).rg, 0.0, 1.0);
}
