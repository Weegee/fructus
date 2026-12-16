#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 1: undo the transfer function of the source. Row 0 of every texture is the top row of the image.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform int u_transfer; // 0: sRGB curve (sRGB, Display P3), 1: already linear
uniform ivec2 u_fetch;  // texel of u_src under the target's first texel; (0, 0) unless u_src is a larger image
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

vec3 srgbToLinear(vec3 c) {
    vec3 a = abs(c);
    vec3 lo = a / 12.92;
    vec3 hi = pow((a + 0.055) / 1.055, vec3(2.4));
    return sign(c) * mix(hi, lo, vec3(lessThanEqual(a, vec3(0.04045))));
}

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy) + u_fetch, 0);
    o_color = roundToHalf(vec4(u_transfer == 0 ? srgbToLinear(c.rgb) : c.rgb, c.a));
}
