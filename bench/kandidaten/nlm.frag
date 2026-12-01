#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Candidate (b) for Noise Reduction: non-local means with a small window. Patch (2 * u_patch + 1)^2
// in (Y', Cb', Cr') codes, search window (2 * u_search + 1)^2. The patch distance is measured in units
// of the local noise level times u_h per channel (chroma gets a larger u_h), so the luminance edges
// protect the chroma channels. Weight exp(-max(D - 2, 0)): the 2 removes the bias that noise itself
// puts into the distance. After Buades, Coll and Morel 2005 (paper, no code).
precision highp float;
precision highp int;
uniform highp sampler2D u_src;   // (Y', Cb', Cr') RGBA32F
uniform highp sampler2D u_sigma; // local noise level per channel
uniform vec3 u_h;
uniform int u_patch;
uniform int u_search;
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 hi = textureSize(u_src, 0) - 1;
    vec3 h2 = max(u_h * texelFetch(u_sigma, p, 0).rgb, vec3(1.0 / 4096.0));
    h2 = h2 * h2;
    int pn = (2 * u_patch + 1) * (2 * u_patch + 1);
    vec4 centre = texelFetch(u_src, p, 0);
    vec3 sum = vec3(0.0);
    float wsum = 0.0;
    for (int j = -u_search; j <= u_search; j++) {
        for (int i = -u_search; i <= u_search; i++) {
            ivec2 q = p + ivec2(i, j);
            vec3 dist = vec3(0.0);
            for (int v = -u_patch; v <= u_patch; v++) {
                for (int u = -u_patch; u <= u_patch; u++) {
                    vec3 d = texelFetch(u_src, clamp(p + ivec2(u, v), ivec2(0), hi), 0).rgb
                           - texelFetch(u_src, clamp(q + ivec2(u, v), ivec2(0), hi), 0).rgb;
                    dist += d * d;
                }
            }
            float dn = dot(dist / (float(pn) * h2), vec3(1.0 / 3.0));
            float w = exp(-max(dn - 2.0, 0.0));
            sum += w * texelFetch(u_src, clamp(q, ivec2(0), hi), 0).rgb;
            wsum += w;
        }
    }
    o_color = vec4(sum / wsum, centre.a);
}
