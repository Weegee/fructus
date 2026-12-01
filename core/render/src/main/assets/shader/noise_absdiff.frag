#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 2, Noise Reduction, noise level 1 of 3: the absolute detail of the finest level per channel.
precision highp float;
precision highp int;
uniform highp sampler2D u_a; // level 0 (noise_prep)
uniform highp sampler2D u_b; // level 1
out vec4 o_color;

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    o_color = roundToHalf(vec4(abs(texelFetch(u_a, p, 0).rgb - texelFetch(u_b, p, 0).rgb), 1.0));
}
