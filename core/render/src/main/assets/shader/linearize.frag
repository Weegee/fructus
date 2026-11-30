#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 1: undo the transfer function of the source. Row 0 of every texture is the top row of the image.
precision highp float;
uniform highp sampler2D u_src;
uniform int u_transfer; // 0: sRGB curve (sRGB, Display P3), 1: already linear
out vec4 o_color;

vec3 srgbToLinear(vec3 c) {
    vec3 a = abs(c);
    vec3 lo = a / 12.92;
    vec3 hi = pow((a + 0.055) / 1.055, vec3(2.4));
    return sign(c) * mix(hi, lo, vec3(lessThanEqual(a, vec3(0.04045))));
}

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    o_color = vec4(u_transfer == 0 ? srgbToLinear(c.rgb) : c.rgb, c.a);
}
