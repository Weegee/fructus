#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Noise reduction, step 1: linear RGB to (Y', Cb', Cr') of the sRGB-encoded values (0..1, chroma
// signed) in RGBA32F. Noise is measured and removed in codes, as the measurements quote it.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F
out vec4 o_color;

vec3 oetf(vec3 y) {
    y = clamp(y, 0.0, 1.0);
    return mix(1.055 * pow(y, vec3(1.0 / 2.4)) - 0.055, y * 12.92, vec3(lessThanEqual(y, vec3(0.0031308))));
}

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    vec3 s = oetf(c.rgb);
    float y = dot(s, vec3(0.2126, 0.7152, 0.0722));
    o_color = vec4(y, s.b - y, s.r - y, c.a);
}
