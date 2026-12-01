#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Local Laplacian, step 2: the remapped image r(i; g) for one intensity sample g. Details smaller than
// u_sr around g get gain k(g) and the offset a(g); larger steps keep slope 1 beyond u_sr. With the
// tables of the measured model this is the model with a multi-scale mean instead of one blur radius.
// Remapping and the pyramid scheme follow Paris et al. 2011 and Aubry et al. 2014 (papers, no code).
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // luminance code, R32F
uniform float u_g;
uniform float u_sr;
uniform float u_A[8];
uniform float u_K[8];
out vec4 o_color;

float table(float t[8], float m) {
    float x = clamp((m * 255.0 - 8.0) / 32.0, 0.0, 7.0);
    int i = min(int(x), 6);
    return mix(t[i], t[i + 1], x - float(i));
}

void main() {
    float i = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).r;
    float d = i - u_g;
    float ad = abs(d);
    float k = table(u_K, u_g);
    float dd = ad < u_sr ? k * ad : k * u_sr + (ad - u_sr);
    o_color = vec4(u_g + table(u_A, u_g) + sign(d) * dd, 0.0, 0.0, 1.0);
}
