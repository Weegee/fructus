#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Steps 4 and 5: Warmth and Tint, then black point and exposure in linear light. Black point:
// c' = (c - b) / (1 - b); exposure: c' * 2^EV. Warmth and Tint come first because the phone applies
// them to the colour before the exposure (measured on one pair, Exposure +50 with Warmth +50; the other
// order is 2.3 code steps off on average, this one 0.6).
// The result is not clipped: the measured pipeline keeps values below 0 and above 1 (extended range)
// through the point sliders and clips once at the end, to the range of the Display P3 container. That
// clip is a stage of the tone pass (CLIP in u_stages, set whenever this pass changes anything), so a
// source in Display P3 and one in sRGB are clipped the same way. Without an edit the pass is the identity.
// Warmth and Tint are a shift of I and Q in the fourth root of the colour, weighted with the chroma of the
// pixel itself; a white-balance matrix does not fit. u_wbShift is that shift (x, y), computed from the sliders
// in sliders.json. The model works in extended linear sRGB; a source in Display P3 is converted for it.
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform float u_blackPoint;
uniform float u_ev;
uniform int u_stages;
uniform vec3 u_wbGain;      // Warmth and Tint: shift of I, Q in the chroma plane (x, y); z unused
uniform mat3 u_clipTo;      // identity for a source in Display P3
out vec4 o_color;

const int WARMTH_TINT = 32;  // bit of u_stages; sliders.json "stages" has the same number

const mat3 P3_TO_SRGB = mat3(1.224940176, -0.042056955, -0.019637555,
                             -0.224940176, 1.042056955, -0.078636046,
                             0.0, 0.0, 1.0982736);
const mat3 SRGB_TO_P3 = mat3(0.822461969, 0.033194199, 0.017082631,
                             0.177538031, 0.966805801, 0.072397441,
                             0.0, 0.0, 0.910519929);

// The primaries of the warmth model: q_j = sum_i p_i * M[i][j], and the inverse. The columns of the
// constructor are the rows of M.
const mat3 WB_PRIMARIES = mat3(0.61543, 0.11483, 0.01154,
                               0.36748, 0.79794, 0.06408,
                               0.01696, 0.08778, 0.92441);
const mat3 WB_PRIMARIES_INV = mat3(1.777442929, -0.255294214, -0.004491988,
                                   -0.822227513, 1.380953885, -0.085463181,
                                   0.045466513, -0.126448591, 1.089968891);
// YIQ of the fourth root, and its inverse (the columns are those of the matrices).
const mat3 YIQ = mat3(0.299, 0.5957, 0.2115,
                      0.587, -0.2745, -0.5226,
                      0.114, -0.3213, 0.3111);
const mat3 YIQ_INV = mat3(1.000095621, 0.999972794, 0.999889291,
                          0.956207238, -0.272057729, -1.107088396,
                          0.621081597, -0.647409344, 1.704613048);

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
// GPUs convert to half floats in different ways (to nearest, or toward zero), so without this
// the same shader gives results a few half-float steps apart on different drivers.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

// Warmth and Tint: shift (I, Q) of the pixel in the fourth-root YIQ of the matrixed colour towards
// (I + dI, Q + dQ) with the weight chroma^0.4.
vec3 warmthTint(vec3 c, vec2 shift) {
    vec3 q = WB_PRIMARIES * c;
    vec3 k = clamp(q, 0.0, 1.0);
    vec3 yiq = YIQ * sqrt(sqrt(k));
    float chroma = min(1.0, 2.0 * length(yiq.yz));
    float w = chroma > 0.0 ? pow(chroma, 0.4) : 0.0;
    yiq.yz += w * shift;
    vec3 r = max(YIQ_INV * yiq, 0.0);
    r = r * r;
    r = r * r;
    return WB_PRIMARIES_INV * (r + (q - k));
}

void main() {
    vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    vec3 rgb = c.rgb;
    if ((u_stages & WARMTH_TINT) != 0) {
        bool p3 = u_clipTo[0][0] > 0.9999;
        rgb = p3 ? P3_TO_SRGB * rgb : rgb;
        rgb = warmthTint(rgb, u_wbGain.xy);
        rgb = p3 ? SRGB_TO_P3 * rgb : rgb;
    }
    if (u_blackPoint != 0.0 || u_ev != 0.0) {
        rgb = (rgb - u_blackPoint) / (1.0 - u_blackPoint) * exp2(u_ev);
    }
    o_color = roundToHalf(vec4(rgb, c.a));
}
