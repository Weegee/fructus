#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 2, Noise Reduction, last pass: the coarsest smooth level plus the shrunk details, (Y', Cb', Cr')
// back to linear RGB. A colour that leaves the range because the chroma moved is brought back at
// constant luminance towards grey, as the output pass does, not clipped per channel.
precision highp float;
precision highp int;
uniform highp sampler2D u_a;   // coarsest smooth level
uniform highp sampler2D u_acc; // shrunk details
uniform vec3 u_luma;
out vec4 o_color;

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

vec3 eotf(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    return mix(pow((c + 0.055) / 1.055, vec3(2.4)), c / 12.92, vec3(lessThanEqual(c, vec3(0.04045))));
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 v = texelFetch(u_a, p, 0);
    v.rgb += texelFetch(u_acc, p, 0).rgb;
    float y = clamp(v.r, 0.0, 1.0);
    vec3 s = vec3(v.b + v.r, 0.0, v.g + v.r);            // R' = Cr + Y, B' = Cb + Y
    s.g = (v.r - u_luma.r * s.r - u_luma.b * s.b) / u_luma.g;
    // Fit the encoded colour into 0..1 at the luminance y (towards the grey y).
    float lo = min(s.r, min(s.g, s.b));
    float hi = max(s.r, max(s.g, s.b));
    float t = 1.0;
    if (lo < 0.0) t = min(t, y / (y - lo));
    if (hi > 1.0) t = min(t, (1.0 - y) / (hi - y));
    s = vec3(y) + (s - vec3(y)) * max(t, 0.0);
    o_color = roundToHalf(vec4(eotf(s), v.a));
}
