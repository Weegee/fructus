#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Steps 4 and 5: black point and exposure in linear light, then a hard clip per channel to the
// working range. Black point: c' = (c - b) / (1 - b); exposure: c' * 2^EV.
// The clip is the range of the Display P3 container (measured on the reference phone for sRGB and
// P3 sources alike): u_clipTo takes the working primaries to P3 and u_clipFrom back, both are the
// identity for a P3 source. Without an edit the pass is the identity.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform float u_blackPoint;
uniform float u_ev;
uniform mat3 u_clipTo;
uniform mat3 u_clipFrom;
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

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    vec3 rgb = c.rgb;
    if (u_blackPoint != 0.0 || u_ev != 0.0) {
        rgb = (rgb - u_blackPoint) / (1.0 - u_blackPoint) * exp2(u_ev);
        rgb = u_clipFrom * clamp(u_clipTo * rgb, 0.0, 1.0);
    }
    o_color = roundToHalf(vec4(rgb, c.a));
}
