#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Steps 6 and 11 (Shadows +, Brilliance; Definition): the measured model of the reference phone,
// out = m + a(m) + k(m) * (in - m) in sRGB codes of the luminance, with m the local mean from the
// edge-aware guide (guide_*.frag, computed once from the whole image at a fixed analysis size, so
// tiles, preview and export agree). a and k are tables at the local means 8, 40, ..., 232 (codes),
// interpolated linearly; Definition uses a = 0 and one k.
// The colour keeps its chromaticity: the linear RGB is scaled by Y_out / Y. Where that would push a
// channel over 1 the scale stops at the largest one that keeps all channels in range, so a saturated
// colour keeps its saturation and hue and only gets less bright; it is never clipped per channel or
// pulled to grey. A soft floor keeps dark colours from being crushed to exactly black.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear RGBA16F; texel (0, 0) is source texel u_srcOrigin
uniform highp sampler2D u_ab;  // guide (a, b) of the luminance code over the whole source, RGBA16F, read with guide() only
uniform ivec2 u_srcOrigin;     // first texel of u_src in the source
uniform ivec2 u_srcSize;       // size of the source the guide belongs to
uniform vec3 u_luma;
uniform float u_A[8];          // offsets a(m) in units of the code range 0..1
uniform float u_K[8];          // gains k(m)
uniform float u_detailCap;           // largest extra detail gain in codes / 255 (Definition); 0: none
out vec4 o_color;

const float TOE = 0.02;        // below this code the result falls off smoothly towards 0

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

float oetf(float y) {
    y = clamp(y, 0.0, 1.0);
    return y <= 0.0031308 ? y * 12.92 : 1.055 * pow(y, 1.0 / 2.4) - 0.055;
}

float eotf(float c) {
    c = clamp(c, 0.0, 1.0);
    return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4);
}

float table(float t[8], float m) {
    float x = clamp((m * 255.0 - 8.0) / 32.0, 0.0, 7.0);
    int i = min(int(x), 6);
    return mix(t[i], t[i + 1], x - float(i));
}

// Bilinear sample of the guide at the point uv (0..1 over the whole source), clamped at the edge, from four
// texelFetch reads and highp weights. The guide is RGBA32F, which filters in hardware only with
// OES_texture_float_linear, and GPUs quantise the weights of their filter differently, so the shader does it.
vec2 guide(vec2 uv) {
    ivec2 size = textureSize(u_ab, 0);
    vec2 t = uv * vec2(size) - 0.5;
    vec2 f = floor(t);
    vec2 w = t - f;
    ivec2 i0 = clamp(ivec2(f), ivec2(0), size - 1);
    ivec2 i1 = clamp(ivec2(f) + 1, ivec2(0), size - 1);
    vec2 a = mix(texelFetch(u_ab, ivec2(i0.x, i0.y), 0).rg, texelFetch(u_ab, ivec2(i1.x, i0.y), 0).rg, w.x);
    vec2 b = mix(texelFetch(u_ab, ivec2(i0.x, i1.y), 0).rg, texelFetch(u_ab, ivec2(i1.x, i1.y), 0).rg, w.x);
    return mix(a, b, w.y);
}

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    float y = dot(c.rgb, u_luma);
    float l = oetf(y);
    vec2 ab = guide((vec2(u_srcOrigin) + gl_FragCoord.xy) / vec2(u_srcSize));
    float m = ab.x * l + ab.y;
    float d = l - m;
    float boost = (table(u_K, m) - 1.0) * d;
    if (u_detailCap > 0.0) boost = sign(boost) * u_detailCap * (1.0 - exp(-abs(boost) / u_detailCap));
    float lo = m + table(u_A, m) + d + boost;
    if (lo < TOE) lo = TOE * exp(lo / TOE - 1.0);
    float yo = eotf(lo);
    vec3 rgb = vec3(yo);
    if (y > 1.0 / 65536.0) {
        float ratio = min(yo / y, max(1.0 / max(max(c.r, c.g), max(c.b, 1e-6)), 1.0));
        rgb = c.rgb * ratio;
    }
    o_color = roundToHalf(vec4(rgb, c.a));
}
