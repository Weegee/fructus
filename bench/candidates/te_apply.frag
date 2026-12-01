#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Candidate (a), tone equalizer: the gain in EV depends only on the guided-filter mask of the log
// luminance, so local contrast ratios stay as they are. The idea follows darktable's tone equalizer
// (GPL-3.0-or-later; mask from a guided filter, exposure offset per mask level); no code is copied.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F
uniform highp sampler2D u_ab;  // guide (a, b / u_bscale) of log2 luminance, RGBA16F, linear filtering
uniform float u_bscale;
uniform float u_strength;      // EV at full effect; negative darkens the shadows
uniform int u_shape;           // 0: Shadows, 1: Brilliance
out vec4 o_color;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 c = texelFetch(u_src, p, 0);
    float y = max(dot(c.rgb, vec3(0.2126, 0.7152, 0.0722)), 1.0 / 16384.0);
    vec2 ab = texture(u_ab, gl_FragCoord.xy / vec2(textureSize(u_src, 0))).rg;
    float m = ab.x * log2(y) + ab.y * u_bscale;          // mask, log2 luminance
    float x = m - log2(0.18);                           // EV relative to middle grey
    float lift = 1.0 - smoothstep(-1.5, 1.2, x);        // 1 in the shadows, 0 above the mid tones
    float shape = lift;
    if (u_shape == 1) {
        // Brilliance: lift the darks and pull the highlights down; the other way round for a negative strength,
        // where the darkening is centred on the dark mid tones so that the darkest shadows are not crushed.
        float darks = u_strength < 0.0 ? smoothstep(-4.0, -1.5, x) * (1.0 - smoothstep(-0.3, 1.2, x))
                                       : 1.0 - smoothstep(-0.5, 0.9, x);
        shape = darks - 0.35 * smoothstep(1.2, 1.9, x);
    }
    o_color = vec4(c.rgb * exp2(u_strength * shape), c.a);
}
