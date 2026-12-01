#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Guide, step 4: the smoothed coefficients (a, b) in a 16-bit float texture with linear filtering, so
// the apply passes upsample them bilinearly (fast guided filter, He and Sun 2015). b is stored divided
// by u_bscale to keep its range small for the half float.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // blurred (a, b), RGBA32F
uniform float u_bscale;
out vec4 o_color;

void main() {
    vec2 ab = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).rg;
    o_color = vec4(ab.x, ab.y / u_bscale, 0.0, 1.0);
}
