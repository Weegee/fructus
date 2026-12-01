#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 2, Noise Reduction, noise level 2 and 3 of 3: a box mean over 2 * u_radius + 1 texels in one
// direction. The second pass (u_final 1) scales the mean of |detail| to the standard deviation of
// Gaussian noise (1.408 times) and caps it at u_cap, so a textured area does not count as noise.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform ivec2 u_dir;
uniform int u_radius;
uniform int u_final;
uniform float u_cap;           // codes / 255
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
    vec3 sum = vec3(0.0);
    for (int i = -u_radius; i <= u_radius; i++) {
        sum += texelFetch(u_src, clamp(p + i * u_dir, ivec2(0), hi), 0).rgb;
    }
    vec3 mean = sum / float(2 * u_radius + 1);
    o_color = roundToHalf(vec4(u_final == 1 ? min(mean * 1.408, vec3(u_cap)) : mean, 1.0));
}
