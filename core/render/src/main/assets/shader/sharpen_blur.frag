#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 13, passes 2 and 3 of 4 (sharpness): one direction of the Gaussian blur on all four channels;
// chain.json runs it with u_dir (1, 0) and then (0, 1). Taps reach 3 sigma; the edge texel repeats
// outside the texture. A tile is drawn with a margin of at least ceil(3 sigma) texels (Tiling.kt),
// so that its own texels never read the repeated edge unless it is the edge of the image.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform ivec2 u_dir;
uniform float u_sigma; // in texels
out vec4 o_color;

// Round to the nearest half float, ties to even, as linearize.frag does.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 hi = textureSize(u_src, 0) - 1;
    int radius = int(ceil(3.0 * u_sigma));
    float k = -0.5 / (u_sigma * u_sigma);
    vec4 sum = vec4(0.0);
    float weights = 0.0;
    for (int i = -radius; i <= radius; i++) {
        float w = exp(k * float(i * i));
        sum += w * texelFetch(u_src, clamp(p + u_dir * i, ivec2(0), hi), 0);
        weights += w;
    }
    o_color = roundToHalf(sum / weights);
}
