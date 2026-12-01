#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Noise estimate, step 1: |finest wavelet level| per channel. Its local mean gives the local noise level.
precision highp float;
precision highp int;
uniform highp sampler2D u_a; // smooth level 0
uniform highp sampler2D u_b; // smooth level 1
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    o_color = vec4(abs(texelFetch(u_a, p, 0).rgb - texelFetch(u_b, p, 0).rgb), 1.0);
}
