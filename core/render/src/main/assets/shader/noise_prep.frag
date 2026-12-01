#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 2, Noise Reduction (a trous wavelet shrinkage), pass 1: linear RGB to (Y', Cb', Cr') of the
// sRGB-encoded values (codes / 255, chroma signed). Noise is measured and removed in codes, as the
// measurements quote it. The next passes (noise_*.frag) smooth this image level by level, take the
// detail between two levels, shrink it with a threshold from the local noise level and add it up.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F
uniform vec3 u_luma;
out vec4 o_color;

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

vec3 oetf(vec3 y) {
    y = clamp(y, 0.0, 1.0);
    return mix(1.055 * pow(y, vec3(1.0 / 2.4)) - 0.055, y * 12.92, vec3(lessThanEqual(y, vec3(0.0031308))));
}

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    vec3 s = oetf(c.rgb);
    float y = dot(s, u_luma);
    o_color = roundToHalf(vec4(y, s.b - y, s.r - y, c.a));
}
