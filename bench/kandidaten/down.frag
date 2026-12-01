#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Guide, step 1: the analysis image. Averages the luminance of the linear source over the footprint of
// each output texel (n x n bilinear taps spread evenly) and writes the guide signal L in the red channel.
// The analysis size is fixed (512 px on the long edge), so a preview and the export give the same guide.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F, linear filtering
uniform vec2 u_scale;          // source texels per output texel
uniform int u_n;               // taps per axis
uniform int u_domain;          // 0: sRGB code of the luminance (0..1), 1: log2 of the luminance
out vec4 o_color;

float oetf(float y) {
    y = clamp(y, 0.0, 1.0);
    return y <= 0.0031308 ? y * 12.92 : 1.055 * pow(y, 1.0 / 2.4) - 0.055;
}

void main() {
    vec2 size = vec2(textureSize(u_src, 0));
    vec2 centre = gl_FragCoord.xy * u_scale;
    float sum = 0.0;
    for (int j = 0; j < u_n; j++) {
        for (int i = 0; i < u_n; i++) {
            vec2 off = ((vec2(float(i), float(j)) + 0.5) / float(u_n) - 0.5) * u_scale;
            sum += dot(texture(u_src, (centre + off) / size).rgb, vec3(0.2126, 0.7152, 0.0722));
        }
    }
    float y = sum / float(u_n * u_n);
    o_color = vec4(u_domain == 0 ? oetf(y) : log2(max(y, 1.0 / 16384.0)), 0.0, 0.0, 1.0);
}
