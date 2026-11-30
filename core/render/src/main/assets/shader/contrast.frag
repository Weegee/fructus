#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 8: contrast as a power curve in log space around 18.45 % grey, applied to the luminance
// so that hue and saturation stay; u_contrast is the slope in log space, 1.0 changes nothing.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform float u_contrast;
uniform vec3 u_luma; // luminance weights of the working primaries
out vec4 o_color;

const float PIVOT = 0.1845;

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
    float y = dot(c.rgb, u_luma);
    vec3 rgb = c.rgb;
    if (u_contrast != 1.0 && y > 0.0) {
        float yOut = PIVOT * exp2(u_contrast * log2(y / PIVOT));
        rgb *= yOut / y;
    }
    o_color = roundToHalf(vec4(rgb, c.a));
}
