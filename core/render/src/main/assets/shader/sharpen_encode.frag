#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 13, pass 1 of 4 (sharpness): the signal the unsharp mask works on. Writes the colours with the
// sRGB curve applied and, in alpha, the luma Y' of those encoded colours. The original alpha comes
// back from the geometry result in the last pass.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;  // linear light, RGBA16F
uniform vec3 u_luma;
out vec4 o_color;

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
// GPUs convert to half floats in different ways (to nearest, or toward zero), so without this
// the same shader gives results a few half-float steps apart on different drivers.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

vec3 linearToSrgb(vec3 c) {
    vec3 a = abs(c);
    vec3 lo = a * 12.92;
    vec3 hi = 1.055 * pow(a, vec3(1.0 / 2.4)) - 0.055;
    return sign(c) * mix(hi, lo, vec3(lessThanEqual(a, vec3(0.0031308))));
}

void main() {
    vec3 e = linearToSrgb(texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).rgb);
    o_color = roundToHalf(vec4(e, dot(e, u_luma)));
}
