#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Candidate (a) for Noise Reduction, wavelet shrinkage: soft-thresholds the detail between two
// a trous levels with a threshold of u_k * c_level * local noise level, per channel (Y', Cb', Cr'), and
// adds it to the accumulated result. u_k is larger for chroma than for luma.
precision highp float;
precision highp int;
uniform highp sampler2D u_a;     // smooth level l
uniform highp sampler2D u_b;     // smooth level l + 1
uniform highp sampler2D u_acc;   // sum of the shrunk details so far
uniform highp sampler2D u_sigma; // local noise level per channel
uniform vec3 u_k;                // threshold in units of the expected noise at this level
uniform float u_c;               // std of white noise at this level relative to sigma (0.89, 0.20, ...)
uniform int u_first;
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec3 d = texelFetch(u_a, p, 0).rgb - texelFetch(u_b, p, 0).rgb;
    vec3 t = u_k * u_c * texelFetch(u_sigma, p, 0).rgb;
    vec3 shrunk = sign(d) * max(abs(d) - t, 0.0);
    vec3 acc = u_first == 1 ? vec3(0.0) : texelFetch(u_acc, p, 0).rgb;
    o_color = vec4(acc + shrunk, texelFetch(u_a, p, 0).a);
}
