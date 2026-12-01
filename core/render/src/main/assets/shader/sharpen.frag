#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 13, pass 4 of 4 (sharpness): unsharp mask on the luma of the encoded colours.
// Y' = Y'in + amount * clamp(Y'in - blur, -limit, limit); the change is added to R, G and B, which
// are then taken back to linear light. The cut of the detail to +-limit keeps the halo at a large
// edge at amount * limit (candidate d of docs/entwicklung/entscheidungen/sharpness.md); there is no
// threshold for the Sharpness slider (u_threshold stays 0). The Gym filter (step 10) runs the same pass
// with a threshold: details below it are left alone and larger ones lose it. Alpha comes from the geometry result.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;   // geometry result, linear light, carries alpha
uniform highp sampler2D u_enc;   // sharpen_encode: encoded colours and Y'
uniform highp sampler2D u_blur;  // the same, blurred
uniform float u_amount;
uniform float u_limit;           // in encoded units (codes / 255)
uniform float u_threshold;       // in encoded units; 0 for the Sharpness slider
out vec4 o_color;

// Round to the nearest half float, ties to even, as linearize.frag does.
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
    ivec2 p = ivec2(gl_FragCoord.xy);
    float alpha = texelFetch(u_src, p, 0).a;
    vec4 e = texelFetch(u_enc, p, 0);
    float blur = texelFetch(u_blur, p, 0).a;
    float d = e.a - blur;
    d = sign(d) * max(abs(d) - u_threshold, 0.0);
    float change = u_amount * clamp(d, -u_limit, u_limit);
    o_color = roundToHalf(vec4(srgbToLinear(e.rgb + change), alpha));
}
