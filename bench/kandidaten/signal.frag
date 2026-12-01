#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Local Laplacian, step 1: the sRGB code of the luminance of the linear source (0..1), in R32F.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F
out vec4 o_color;

float oetf(float y) {
    y = clamp(y, 0.0, 1.0);
    return y <= 0.0031308 ? y * 12.92 : 1.055 * pow(y, 1.0 / 2.4) - 0.055;
}

void main() {
    vec3 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).rgb;
    o_color = vec4(oetf(dot(c, vec3(0.2126, 0.7152, 0.0722))), 0.0, 0.0, 1.0);
}
