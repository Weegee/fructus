#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 4: exposure in linear light, rgb * 2^ev.
precision highp float;
uniform highp sampler2D u_src;
uniform float u_ev;
out vec4 o_color;

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    o_color = vec4(c.rgb * exp2(u_ev), c.a);
}
