#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 2, Noise Reduction: soft-thresholds the detail between two a trous levels with a threshold of
// u_k * u_c * local noise level, per channel (Y', Cb', Cr'), and adds it to the sum so far. u_k is
// larger for chroma than for luma; u_c is the standard deviation of white noise at this level
// relative to the noise level of the image.
precision highp float;
precision highp int;
uniform highp sampler2D u_a;     // smooth level l
uniform highp sampler2D u_b;     // smooth level l + 1
uniform highp sampler2D u_acc;   // sum of the shrunk details so far
uniform highp sampler2D u_level; // local noise level per channel
uniform vec3 u_k;                // threshold in units of the expected noise
uniform float u_c;
uniform int u_first;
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
    vec3 d = texelFetch(u_a, p, 0).rgb - texelFetch(u_b, p, 0).rgb;
    vec3 t = u_k * u_c * texelFetch(u_level, p, 0).rgb;
    vec3 shrunk = sign(d) * max(abs(d) - t, 0.0);
    vec3 acc = u_first == 1 ? vec3(0.0) : texelFetch(u_acc, p, 0).rgb;
    o_color = roundToHalf(vec4(acc + shrunk, texelFetch(u_a, p, 0).a));
}
