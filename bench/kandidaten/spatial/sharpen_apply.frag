#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Sharpness, pass 4: out = in + amount * (in - blur), with a threshold and an optional limit on
// the halo. Candidates by uniform:
//   u_mode 0: on the luma Y' only; the change is added to all three channels (a, c)
//   u_mode 1: on each channel (b)
//   u_threshold: details below this size are left alone, larger ones lose it (coring), in the
//   unit of the domain (codes / 255 when encoded)
//   u_halo > 0 (c): the result stays within [min - k * range, max + k * range] of the Y' in a
//   (2 * u_haloRadius + 1)^2 window; k = u_halo
//   u_limit > 0 (d): the detail in - blur is cut to +-u_limit before the amount applies, so the
//   halo at a large edge is at most amount * u_limit
precision highp float;
precision highp int;
uniform highp sampler2D u_src;   // linear light, carries alpha
uniform highp sampler2D u_enc;   // sharpen_encode: colours and Y'
uniform highp sampler2D u_blur;  // the same, blurred
uniform int u_mode;
uniform int u_encoded;
uniform float u_amount;
uniform float u_threshold;
uniform float u_halo;
uniform float u_limit;
uniform int u_haloRadius;
out vec4 o_color;

vec3 srgbToLinear(vec3 c) {
    vec3 a = abs(c);
    vec3 lo = a / 12.92;
    vec3 hi = pow((a + 0.055) / 1.055, vec3(2.4));
    return sign(c) * mix(hi, lo, vec3(lessThanEqual(a, vec3(0.04045))));
}

vec3 coring(vec3 d, float t) {
    return sign(d) * max(abs(d) - t, 0.0);
}

vec3 detail(vec3 d) {
    d = coring(d, u_threshold);
    return u_limit > 0.0 ? clamp(d, -u_limit, u_limit) : d;
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 s = texelFetch(u_src, p, 0);
    vec4 e = texelFetch(u_enc, p, 0);
    vec4 b = texelFetch(u_blur, p, 0);
    vec3 res;
    if (u_mode == 1) {
        res = e.rgb + u_amount * detail(e.rgb - b.rgb);
    } else {
        float y = e.a + u_amount * detail(vec3(e.a - b.a)).x;
        if (u_halo > 0.0) {
            ivec2 hi = textureSize(u_enc, 0) - 1;
            float mn = e.a;
            float mx = e.a;
            for (int j = -u_haloRadius; j <= u_haloRadius; j++) {
                for (int i = -u_haloRadius; i <= u_haloRadius; i++) {
                    float v = texelFetch(u_enc, clamp(p + ivec2(i, j), ivec2(0), hi), 0).a;
                    mn = min(mn, v);
                    mx = max(mx, v);
                }
            }
            y = clamp(y, mn - u_halo * (mx - mn), mx + u_halo * (mx - mn));
        }
        res = e.rgb + (y - e.a);
    }
    o_color = vec4(u_encoded != 0 ? srgbToLinear(res) : res, s.a);
}
