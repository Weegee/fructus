#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Local Laplacian, step 3: adds the Laplacian coefficient of the remapped pyramid k to the output
// Laplacian of this level, weighted by how close the input's Gaussian value is to sample g_k
// (a hat function on the N samples; Aubry et al. 2014, interpolation between the remapped pyramids).
precision highp float;
precision highp int;
uniform highp sampler2D u_gi;  // Gaussian level of the input
uniform highp sampler2D u_gk;  // Gaussian level of the remapped image k
uniform highp sampler2D u_gk1; // the next coarser level of the same pyramid
uniform highp sampler2D u_acc; // output Laplacian so far
uniform int u_k;
uniform int u_n;
uniform int u_top;             // 1: coarsest level, the Gaussian value is the coefficient
uniform int u_first;           // 1: start the accumulation
out vec4 o_color;

// Bilinear sample with texelFetch: R32F is not guaranteed to be filterable.
float bilerp(highp sampler2D t, vec2 uv) {
    ivec2 size = textureSize(t, 0);
    vec2 q = uv * vec2(size) - 0.5;
    vec2 f = fract(q);
    ivec2 i0 = ivec2(floor(q));
    ivec2 hi = size - 1;
    float a = texelFetch(t, clamp(i0, ivec2(0), hi), 0).r;
    float b = texelFetch(t, clamp(i0 + ivec2(1, 0), ivec2(0), hi), 0).r;
    float c = texelFetch(t, clamp(i0 + ivec2(0, 1), ivec2(0), hi), 0).r;
    float d = texelFetch(t, clamp(i0 + ivec2(1, 1), ivec2(0), hi), 0).r;
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    float g = texelFetch(u_gi, p, 0).r;
    float w = max(0.0, 1.0 - abs(g * float(u_n - 1) - float(u_k)));
    float lap = texelFetch(u_gk, p, 0).r;
    if (u_top == 0) lap -= bilerp(u_gk1, gl_FragCoord.xy / vec2(textureSize(u_gk, 0)));
    float acc = u_first == 1 ? 0.0 : texelFetch(u_acc, p, 0).r;
    o_color = vec4(acc + w * lap, 0.0, 0.0, 1.0);
}
