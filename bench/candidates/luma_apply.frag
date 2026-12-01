#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Last step of the luminance candidates that work on a luminance code image (local Laplacian): puts
// the new luminance back by scaling the linear RGB with Y_out / Y, which keeps the hue.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F
uniform highp sampler2D u_luma; // new luminance code, R32F
out vec4 o_color;

float eotf(float c) {
    c = clamp(c, 0.0, 1.0);
    return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4);
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 c = texelFetch(u_src, p, 0);
    float y = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
    float yo = eotf(texelFetch(u_luma, p, 0).r);
    vec3 rgb = y > 1.0 / 65536.0 ? c.rgb * (yo / y) : vec3(yo);
    o_color = vec4(rgb, c.a);
}
