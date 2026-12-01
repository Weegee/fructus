#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Not a step of the chain: shows the finished 8-bit picture on the display surface of the live preview. The picture
// has row 0 on top and the default framebuffer has it at the bottom, so it is read upside down; u_size is the
// size of the surface, so a picture of another size is scaled (linear filter) and never cut.
precision highp float;
uniform highp sampler2D u_src;
uniform vec2 u_size;
out vec4 o_color;

void main() {
    o_color = texture(u_src, vec2(gl_FragCoord.x / u_size.x, 1.0 - gl_FragCoord.y / u_size.y));
}
