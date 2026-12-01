#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Guide, step 3: guided filter coefficients (He et al., "Guided Image Filtering", self-guided).
// a = var / (var + eps), b = mean * (1 - a). Edges stronger than sqrt(eps) keep a close to 1.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // blurred (L, L*L), RGBA32F
uniform float u_eps;
out vec4 o_color;

void main() {
    vec2 s = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0).rg;
    float variance = max(s.y - s.x * s.x, 0.0);
    float a = variance / (variance + u_eps);
    o_color = vec4(a, s.x * (1.0 - a), 0.0, 1.0);
}
