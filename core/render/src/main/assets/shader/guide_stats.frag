#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Guide, step 1: the statistics L and L*L that the guided filter smooths (He et al., "Guided Image
// Filtering", self-guided). L is the sRGB code (0..1) of the luminance of the analysis image.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // analysis image, linear RGB in RGBA32F
uniform vec3 u_luma;
out vec4 o_color;

float oetf(float y) {
    y = clamp(y, 0.0, 1.0);
    return y <= 0.0031308 ? y * 12.92 : 1.055 * pow(y, 1.0 / 2.4) - 0.055;
}

void main() {
    float l = oetf(dot(texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).rgb, u_luma));
    o_color = vec4(l, l * l, 0.0, 1.0);
}
