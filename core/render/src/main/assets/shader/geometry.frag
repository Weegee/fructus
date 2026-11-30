#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 12: quarter turns, mirroring and crop without an angle, all exact. The target texel d
// reads the source texel u_offset + d.x * u_axisX + d.y * u_axisY.
precision highp float;
uniform highp sampler2D u_src;
uniform ivec2 u_offset;
uniform ivec2 u_axisX;
uniform ivec2 u_axisY;
out vec4 o_color;

void main() {
    ivec2 d = ivec2(gl_FragCoord.xy);
    o_color = texelFetch(u_src, u_offset + d.x * u_axisX + d.y * u_axisY, 0);
}
