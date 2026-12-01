#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Analysis, step 1: the guide of the local sliders is computed from the whole image at a fixed size
// (512 px on the long edge). This pass adds one chunk of the source to the analysis image: every
// analysis texel is the plain average of the linear RGB over its block of source texels, the blocks
// partition the source with integer bounds, and each chunk adds the share that lies inside it. The
// sum is in RGBA32F and does not depend on how the source is cut into chunks.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // the chunk, linear RGBA16F
uniform highp sampler2D u_acc; // the sum so far, RGBA32F, analysis size
uniform ivec2 u_chunk;         // first texel of the chunk in the source
uniform ivec2 u_srcSize;
out vec4 o_color;

void main() {
    ivec2 a = ivec2(gl_FragCoord.xy);
    ivec2 asize = textureSize(u_acc, 0);
    ivec2 lo = (a * u_srcSize) / asize;
    ivec2 hi = ((a + 1) * u_srcSize) / asize;
    ivec2 from = max(lo, u_chunk);
    ivec2 to = min(hi, u_chunk + textureSize(u_src, 0));
    vec3 sum = vec3(0.0);
    for (int y = from.y; y < to.y; y++) {
        for (int x = from.x; x < to.x; x++) {
            sum += texelFetch(u_src, ivec2(x, y) - u_chunk, 0).rgb;
        }
    }
    vec3 acc = texelFetch(u_acc, a, 0).rgb;
    o_color = vec4(acc + sum / float((hi.x - lo.x) * (hi.y - lo.y)), 1.0);
}
