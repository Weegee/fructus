#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Guide, step 2: the statistics L and L*L that the guided filter blurs (self-guided: guide = input).
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // RGBA32F, texelFetch only
out vec4 o_color;

void main() {
    float l = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).r;
    o_color = vec4(l, l * l, 0.0, 1.0);
}
