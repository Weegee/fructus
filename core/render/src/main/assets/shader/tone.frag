#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Steps 6 to 9, the point operations: Highlights, Shadows (negative), Brightness, Contrast,
// Warmth, Tint, Saturation and Vibrance in linear light. The scales of the sliders were measured
// on the reference phone; sliders.json holds them and the tables, SliderMapping.kt and
// bench/slidermap.py turn slider values into the uniforms below.
// Shadows with a positive value is local and has no effect here (a later pass takes it).
//
// - Highlights and Shadows: a curve m -> m' on the plain mean m of linear R, G, B and a chroma
//   gain s(m): out = m' + s * (rgb - m). The curve and the gain are tables over the sRGB-encoded m.
// - Brightness: the grey curve of the slider on each channel (on the colour patches this fits
//   better than a luminance gain, which crushes saturated blues). + is a cubic on c^(1/2.6),
//   - a table. Contrast: an S-curve on sqrt(Y) applied as a gain on the luminance.
// - Saturation and Vibrance: out = m + s * (rgb - m); Vibrance lets s fall with the saturation
//   of the colour and spares skin hues.
// - Warmth and Tint: channel gains that fade out towards exact greys.
// A stage whose bit in u_stages is clear costs nothing. After any stage a hard clip per channel
// to the range of the Display P3 container follows (see exposure.frag).
precision highp float;
precision highp int;
uniform highp sampler2D u_src;
uniform int u_stages;
uniform vec3 u_luma; // luminance weights of the working primaries
uniform mat3 u_clipTo;
uniform mat3 u_clipFrom;
uniform vec4 u_curve[129];  // x Highlights, y Shadows, z Brightness -; sRGB-coded output over 128 steps of the coded input
uniform vec4 u_chroma[33];  // x Highlights, y Shadows; chroma gain over 32 steps of the coded mean
uniform float u_brightness; // s of the cubic, Brightness +
uniform float u_contrast;   // amplitude of the S-curve
uniform vec3 u_wbGain;      // Warmth and Tint: gains for R, G, B
uniform float u_saturation; // chroma gain, 1.0 changes nothing
uniform vec3 u_vibrance;    // negative amount (-1..0), and a, p of the gain 1 + a * (1 - saturation)^p
out vec4 o_color;

// Bits of u_stages; sliders.json "stages" has the same numbers.
const int HIGHLIGHTS = 1;
const int SHADOWS = 2;
const int BRIGHTNESS_UP = 4;
const int BRIGHTNESS_DOWN = 8;
const int CONTRAST = 16;
const int WARMTH_TINT = 32;
const int SATURATION = 64;
const int VIBRANCE = 128;

const float BRIGHTNESS_GAMMA = 2.6;
const float WB_RAMP = 0.05;        // chroma at which Warmth and Tint act in full
const float SKIN_KEEP_UP = 0.17;   // share of the Vibrance gain left in skin hues
const float SKIN_KEEP_DOWN = 0.20;

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
// GPUs convert to half floats in different ways (to nearest, or toward zero), so without this
// the same shader gives results a few half-float steps apart on different drivers.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

float encode(float c) {
    return c <= 0.0031308 ? c * 12.92 : 1.055 * pow(c, 1.0 / 2.4) - 0.055;
}

vec3 encode3(vec3 c) {
    return vec3(encode(c.r), encode(c.g), encode(c.b));
}

float decode(float e) {
    return e <= 0.04045 ? e / 12.92 : pow((e + 0.055) / 1.055, 2.4);
}

vec4 curveAt(float e) {
    float p = clamp(e, 0.0, 1.0) * 128.0;
    int i = min(int(p), 127);
    return mix(u_curve[i], u_curve[i + 1], p - float(i));
}

vec4 chromaAt(float e) {
    float p = clamp(e, 0.0, 1.0) * 32.0;
    int i = min(int(p), 31);
    return mix(u_chroma[i], u_chroma[i + 1], p - float(i));
}

// Highlights and Shadows: the table of one slot acts on the mean m.
vec3 meanCurve(vec3 c, int slot) {
    float m = (c.r + c.g + c.b) / 3.0;
    if (m <= 0.0) return c;
    float e = encode(min(m, 1.0));
    return vec3(decode(curveAt(e)[slot])) + chromaAt(e)[slot] * (c - vec3(m));
}

vec3 gainTo(vec3 c, float y, float yOut) {
    return y > 1e-6 ? c * (yOut / y) : c;
}

// Largest chroma gain s with m + s * d inside the range of the container.
float gamutLimit(float m, vec3 d) {
    vec3 pm = u_clipTo * vec3(m);
    vec3 pd = u_clipTo * d;
    float limit = 1e9;
    for (int k = 0; k < 3; k++) {
        if (pd[k] > 1e-6) limit = min(limit, (1.0 - pm[k]) / pd[k]);
        else if (pd[k] < -1e-6) limit = min(limit, -pm[k] / pd[k]);
    }
    return max(limit, 1.0);
}

// Skin hues in the plane of the linear mean opponents: 1 inside the band, 0 outside.
float skinBand(vec3 c) {
    float x = (2.0 * c.r - c.g - c.b) * 0.40824829;
    float y = (c.g - c.b) * 0.70710678;
    if (x == 0.0 && y == 0.0) return 0.0;
    float angle = degrees(atan(y, x));
    return smoothstep(-8.0, 12.0, angle) * (1.0 - smoothstep(30.0, 55.0, angle));
}

void main() {
    vec4 px = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    vec3 c = px.rgb;
    if (u_stages != 0) {
        if ((u_stages & HIGHLIGHTS) != 0) c = meanCurve(c, 0);
        if ((u_stages & SHADOWS) != 0) c = meanCurve(c, 1);
        if ((u_stages & BRIGHTNESS_UP) != 0) {
            vec3 x = pow(clamp(c, 0.0, 1.0), vec3(1.0 / BRIGHTNESS_GAMMA));
            vec3 xo = clamp(x + u_brightness * x * (1.0 - x) * (1.0 + BRIGHTNESS_GAMMA * x), 0.0, 1.0);
            c = pow(xo, vec3(BRIGHTNESS_GAMMA));
        } else if ((u_stages & BRIGHTNESS_DOWN) != 0) {
            vec3 e = encode3(clamp(c, 0.0, 1.0));
            c = vec3(decode(curveAt(e.r).z), decode(curveAt(e.g).z), decode(curveAt(e.b).z));
        }
        if ((u_stages & CONTRAST) != 0) {
            float y = dot(c, u_luma);
            float x = sqrt(clamp(y, 0.0, 1.0));
            float xo = clamp(x + u_contrast * x * (1.0 - x) * (2.0 * x - 1.0), 0.0, 1.0);
            c = gainTo(c, y, xo * xo);
        }
        if ((u_stages & WARMTH_TINT) != 0) {
            float chroma = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
            c *= mix(vec3(1.0), u_wbGain, min(1.0, chroma / WB_RAMP));
        }
        if ((u_stages & SATURATION) != 0) {
            float m = (c.r + c.g + c.b) / 3.0;
            vec3 d = c - vec3(m);
            float s = u_saturation > 1.0 ? min(u_saturation, gamutLimit(m, d)) : u_saturation;
            c = vec3(m) + s * d;
        }
        if ((u_stages & VIBRANCE) != 0) {
            float m = (c.r + c.g + c.b) / 3.0;
            vec3 d = c - vec3(m);
            float hi = max(c.r, max(c.g, c.b));
            float sat = hi > 0.0 ? (hi - min(c.r, min(c.g, c.b))) / hi : 0.0;
            float skin = skinBand(c);
            float s = 1.0;
            if (u_vibrance.x < 0.0) {
                s += u_vibrance.x * (0.65 + 0.2 * smoothstep(0.85, 1.0, sat)) * (1.0 - (1.0 - SKIN_KEEP_DOWN) * skin);
            } else {
                s += u_vibrance.y * pow(max(1.0 - sat, 0.0), u_vibrance.z) * (1.0 - (1.0 - SKIN_KEEP_UP) * skin);
            }
            c = vec3(m) + s * d;
        }
        c = u_clipFrom * clamp(u_clipTo * c, 0.0, 1.0);
    }
    o_color = roundToHalf(vec4(c, px.a));
}
