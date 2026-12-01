#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Sharpness, pass 1: the signal the unsharp mask works on. Writes the colours in the encoded
// domain (sRGB curve) and the luma Y' of those encoded colours in alpha. With u_encoded = 0 the
// colours stay linear (candidate for comparison only).
precision highp float;
precision highp int;
uniform highp sampler2D u_src;  // linear light, RGBA16F
uniform vec3 u_luma;
uniform int u_encoded;
out vec4 o_color;

vec3 linearToSrgb(vec3 c) {
    vec3 a = abs(c);
    vec3 lo = a * 12.92;
    vec3 hi = 1.055 * pow(a, vec3(1.0 / 2.4)) - 0.055;
    return sign(c) * mix(hi, lo, vec3(lessThanEqual(a, vec3(0.0031308))));
}

void main() {
    vec3 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).rgb;
    vec3 e = u_encoded != 0 ? linearToSrgb(c) : c;
    o_color = vec4(e, dot(e, u_luma));
}
