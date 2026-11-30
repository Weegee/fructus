#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// One triangle that covers the whole target; fragments address texels with gl_FragCoord.
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
