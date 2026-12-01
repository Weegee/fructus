#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Candidate (c) for Shadows and Brilliance, candidate (b) for Definition: the measured model
// out = m + a(m) + k(m) * (in - m) in sRGB codes of the luminance, with m from the edge-aware guide.
// a and k are tables at the local means 8, 40, ..., 232 (codes), interpolated linearly. Definition
// uses a = 0 and one k. The colour keeps its hue: the linear RGB is scaled by the luminance ratio.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F
uniform highp sampler2D u_ab;  // guide (a, b / u_bscale) of the luminance code, RGBA16F, linear filtering
uniform float u_bscale;
uniform float u_A[8];          // offsets a(m), in units of the 0..1 code range
uniform float u_K[8];          // gains k(m)
out vec4 o_color;

float oetf(float y) {
    y = clamp(y, 0.0, 1.0);
    return y <= 0.0031308 ? y * 12.92 : 1.055 * pow(y, 1.0 / 2.4) - 0.055;
}

float eotf(float c) {
    c = clamp(c, 0.0, 1.0);
    return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4);
}

float table(float t[8], float m) {
    float x = clamp((m * 255.0 - 8.0) / 32.0, 0.0, 7.0);
    int i = min(int(x), 6);
    return mix(t[i], t[i + 1], x - float(i));
}

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    float y = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
    float l = oetf(y);
    vec2 ab = texture(u_ab, gl_FragCoord.xy / vec2(textureSize(u_src, 0))).rg;
    float m = ab.x * l + ab.y * u_bscale;
    float lo = m + table(u_A, m) + table(u_K, m) * (l - m);
    float yo = eotf(lo);
    vec3 rgb = y > 1.0 / 65536.0 ? c.rgb * (yo / y) : vec3(yo);
    o_color = vec4(rgb, c.a);
}
