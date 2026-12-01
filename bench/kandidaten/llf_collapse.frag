#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Local Laplacian, step 4: collapses the output pyramid, level = Laplacian + upsampled coarser result.
precision highp float;
precision highp int;
uniform highp sampler2D u_lap;    // output Laplacian of this level
uniform highp sampler2D u_coarse; // collapsed result of the next coarser level
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 size = textureSize(u_coarse, 0);
    vec2 q = gl_FragCoord.xy / vec2(textureSize(u_lap, 0)) * vec2(size) - 0.5;
    vec2 f = fract(q);
    ivec2 i0 = ivec2(floor(q));
    ivec2 hi = size - 1;
    float a = texelFetch(u_coarse, clamp(i0, ivec2(0), hi), 0).r;
    float b = texelFetch(u_coarse, clamp(i0 + ivec2(1, 0), ivec2(0), hi), 0).r;
    float c = texelFetch(u_coarse, clamp(i0 + ivec2(0, 1), ivec2(0), hi), 0).r;
    float d = texelFetch(u_coarse, clamp(i0 + ivec2(1, 1), ivec2(0), hi), 0).r;
    o_color = vec4(texelFetch(u_lap, p, 0).r + mix(mix(a, b, f.x), mix(c, d, f.x), f.y), 0.0, 0.0, 1.0);
}
