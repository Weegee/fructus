#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 2, Noise Reduction, smoothing: one direction of the a trous B3 spline kernel (1 4 6 4 1) / 16
// with holes of u_step texels, on all four channels. The edge texel repeats outside the texture; a
// tile is drawn with a margin that covers the reach of all levels (Tiling.kt).
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform ivec2 u_dir;           // (1, 0) or (0, 1)
uniform int u_step;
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
    ivec2 hi = textureSize(u_src, 0) - 1;
    vec4 sum = 6.0 * texelFetch(u_src, p, 0);
    for (int i = 1; i <= 2; i++) {
        float w = i == 1 ? 4.0 : 1.0;
        sum += w * texelFetch(u_src, clamp(p + i * u_step * u_dir, ivec2(0), hi), 0);
        sum += w * texelFetch(u_src, clamp(p - i * u_step * u_dir, ivec2(0), hi), 0);
    }
    o_color = roundToHalf(sum / 16.0);
}
