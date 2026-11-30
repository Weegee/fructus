#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 12: quarter turns, mirroring, crop and straightening.
// Without an angle (u_straight 0) all of it is exact: the target texel d reads the source texel
// u_offset + d.x * u_axisX + d.y * u_axisY.
// With an angle (u_straight 1) each target texel is one resample of the source in linear light:
// u_shift and u_rot give its upright point (Geometry.kt), clamped to the image; u_offset, u_axisX
// and u_axisY then map upright texel coordinates to source texel coordinates of the whole image, and
// u_region (the first texel of this texture in the image) to coordinates of this texture, so that the
// position does not depend on how the output is cut into tiles.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform int u_straight;
uniform ivec2 u_offset;
uniform ivec2 u_axisX;
uniform ivec2 u_axisY;
uniform ivec2 u_region; // first texel of this texture in the source (with an angle)
uniform ivec2 u_origin; // first texel of this tile in the output
uniform vec2 u_rot;     // cos and sin of the angle, clockwise
uniform vec2 u_shift;   // output texel centre to the image centre: (left + 0.5 - W/2, top + 0.5 - H/2)
uniform vec2 u_centre;  // image centre in texel coordinates: (W/2 - 0.5, H/2 - 0.5)
uniform vec2 u_max;     // largest upright texel coordinate: (W - 1, H - 1)
out vec4 o_color;

// Lanczos-3: the usual choice for photo resampling, sharp with little ringing. Its 6 x 6 taps
// fit one pass, and the result is clamped at 0 below so that a negative lobe cannot dip under black.
float lanczos3(float x) {
    x = abs(x);
    if (x < 1e-5) return 1.0;
    if (x >= 3.0) return 0.0;
    float px = 3.14159265358979 * x;
    return 3.0 * sin(px) * sin(px / 3.0) / (px * px);
}

// Round to the nearest half float, ties to even, as linearize.frag does: GPUs convert in different
// ways, and a sum that should be exactly 1 but comes out a hair under would otherwise store 1 - 2^-11.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

void main() {
    ivec2 d = ivec2(gl_FragCoord.xy);
    if (u_straight == 0) {
        o_color = texelFetch(u_src, u_offset + d.x * u_axisX + d.y * u_axisY, 0);
        return;
    }
    // The sum of two whole numbers and a half-integer shift is exact, so the point does not
    // depend on how the output is cut into tiles.
    vec2 v = vec2(d + u_origin) + u_shift;
    vec2 p = vec2(u_rot.x * v.x + u_rot.y * v.y, -u_rot.y * v.x + u_rot.x * v.y) + u_centre;
    p = clamp(p, vec2(0.0), u_max);
    vec2 s = vec2(u_offset) + p.x * vec2(u_axisX) + p.y * vec2(u_axisY) - vec2(u_region);
    ivec2 base = ivec2(floor(s));
    vec2 f = s - vec2(base);
    float wx[6];
    float wy[6];
    float sx = 0.0;
    float sy = 0.0;
    for (int k = 0; k < 6; k++) {
        wx[k] = lanczos3(f.x - float(k - 2));
        wy[k] = lanczos3(f.y - float(k - 2));
        sx += wx[k];
        sy += wy[k];
    }
    ivec2 last = textureSize(u_src, 0) - 1;
    vec4 acc = vec4(0.0);
    for (int j = 0; j < 6; j++) {
        for (int i = 0; i < 6; i++) {
            vec4 c = texelFetch(u_src, clamp(base + ivec2(i - 2, j - 2), ivec2(0), last), 0);
            acc += wx[i] * wy[j] * vec4(c.rgb * c.a, c.a); // premultiplied, so clear texels add no colour
        }
    }
    acc /= sx * sy;
    vec3 rgb = acc.a > 1e-6 ? acc.rgb / acc.a : vec3(0.0);
    o_color = roundToHalf(vec4(max(rgb, vec3(0.0)), clamp(acc.a, 0.0, 1.0)));
}
