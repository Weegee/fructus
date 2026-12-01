#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 14: vignette, a gain on linear light that depends on the distance from the centre of the
// whole output image (after crop and straightening). r = distance in pixels / half diagonal,
// t = (r - r0) / (r1 - r0) clipped to 0..1, w = (1 - cos(pi t)) / 2.
//   u_mode 0 darkens: g = 1 - u_strength * w
//   u_mode 1 brightens: g = 2^(u_strength * w)
// u_full is the size of the whole output, u_origin the position of this tile in it, so tiles and a
// single pass give the same result. Values above the range are fitted by the output pass.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform ivec2 u_full;
uniform ivec2 u_origin;
uniform int u_mode;
uniform float u_strength;
uniform float u_r0;
uniform float u_r1;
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
    vec4 c = texelFetch(u_src, p, 0);
    vec2 d = vec2(u_origin + p) + 0.5 - vec2(u_full) * 0.5;
    float r = length(d) / (0.5 * length(vec2(u_full)));
    float t = clamp((r - u_r0) / (u_r1 - u_r0), 0.0, 1.0);
    float w = 0.5 - 0.5 * cos(3.14159265358979 * t);
    float g = u_mode == 0 ? 1.0 - u_strength * w : exp2(u_strength * w);
    o_color = roundToHalf(vec4(c.rgb * g, c.a));
}
