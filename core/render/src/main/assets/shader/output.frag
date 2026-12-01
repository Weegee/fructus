#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 15: bring colours into range without changing the hue, apply the sRGB curve, add
// dither of one 8-bit step and write exact 8-bit levels. The dither depends on the position
// in the whole image (u_origin + texel), so tiles and a single pass give the same bytes.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform int u_transfer; // 0: sRGB curve, 1: linear
uniform vec3 u_luma;
uniform ivec2 u_origin;
uniform float u_ditherAmount; // 1.0: one 8-bit step peak to peak, 0.0: none
uniform int u_premul; // 1: write premultiplied colours (the preview, read straight into a bitmap); the export leaves it 0
out vec4 o_color;

vec3 linearToSrgb(vec3 c) {
    vec3 lo = c * 12.92;
    vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
    return mix(hi, lo, vec3(lessThanEqual(c, vec3(0.0031308))));
}

// Move an out-of-range colour towards the grey of the same luminance until it fits.
vec3 fitGamut(vec3 c, vec3 luma) {
    float y = clamp(dot(c, luma), 0.0, 1.0);
    float lo = min(c.r, min(c.g, c.b));
    float hi = max(c.r, max(c.g, c.b));
    float t = 1.0;
    if (lo < 0.0) t = min(t, y / (y - lo));
    if (hi > 1.0) t = min(t, (1.0 - y) / (hi - y));
    return clamp(vec3(y) + (c - vec3(y)) * max(t, 0.0), 0.0, 1.0);
}

uint hash(uvec2 p) {
    uint h = p.x * 0x8da6b343u ^ p.y * 0xd8163841u;
    h ^= h >> 16;
    h *= 0x7feb352du;
    h ^= h >> 15;
    h *= 0x846ca68bu;
    h ^= h >> 16;
    return h;
}

float quantize(float v, uint seed) {
    float noise = (float(seed >> 8) / 16777216.0 - 0.5) * u_ditherAmount;
    return clamp(floor(v * 255.0 + 0.5 + noise), 0.0, 255.0) / 255.0;
}

void main() {
    ivec2 d = ivec2(gl_FragCoord.xy);
    vec4 c = texelFetch(u_src, d, 0);
    vec3 rgb = fitGamut(c.rgb, u_luma);
    if (u_transfer == 0) rgb = linearToSrgb(rgb);
    uint h = hash(uvec2(u_origin + d));
    o_color = vec4(
        quantize(rgb.r, h),
        quantize(rgb.g, h * 0x9e3779b9u + 1u),
        quantize(rgb.b, h * 0x85ebca6bu + 2u),
        floor(clamp(c.a, 0.0, 1.0) * 255.0 + 0.5) / 255.0 // alpha without dither
    );
    if (u_premul != 0 && o_color.a < 1.0) o_color.rgb = floor(o_color.rgb * 255.0 * o_color.a + 0.5) / 255.0;
}
