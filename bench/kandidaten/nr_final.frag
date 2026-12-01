#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Noise reduction, last step: (Y', Cb', Cr') back to linear RGB. Wavelet: the coarsest level plus the
// shrunk details. NLM: the filtered image itself (u_acc is then a zero-weight input).
precision highp float;
precision highp int;
uniform highp sampler2D u_a;   // coarsest smooth level or the NLM result
uniform highp sampler2D u_acc; // shrunk details
uniform int u_add;             // 1: add u_acc
out vec4 o_color;

vec3 eotf(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    return mix(pow((c + 0.055) / 1.055, vec3(2.4)), c / 12.92, vec3(lessThanEqual(c, vec3(0.04045))));
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 v = texelFetch(u_a, p, 0);
    if (u_add == 1) v.rgb += texelFetch(u_acc, p, 0).rgb;
    float y = v.r;
    vec3 s = vec3(v.b + y, 0.0, v.g + y);               // R' = Cr + Y, B' = Cb + Y
    s.g = (y - 0.2126 * s.r - 0.0722 * s.b) / 0.7152;    // G' from Y' = 0.2126 R' + 0.7152 G' + 0.0722 B'
    o_color = vec4(eotf(s), v.a);
}
