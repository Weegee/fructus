#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Steps 6 to 9, the point operations: Highlights, Shadows (negative), Brightness, Contrast,
// Saturation and Vibrance in linear light. The scales of the sliders were measured
// on the reference phone; sliders.json holds them and the tables, SliderMapping.kt and
// bench/slidermap.py turn slider values into the uniforms below.
// Shadows with a positive value is local and has no effect here (a later pass takes it).
//
// - Highlights and Shadows: a curve m -> m' on the plain mean m of linear R, G, B and a chroma
//   gain s(m): out = m' + s * (rgb - m). The curve and the gain are tables over the sRGB-encoded m.
// - Brightness: a high-key curve H blended in with the strength of the slider; a negative strength
//   extrapolates it. Contrast: an S-curve on the square root of the colour. Both are formulas
//   measured on the reference phone, not tables.
// - Warmth and Tint are not here: they come before Exposure (measured on a pair) and are part of
//   exposure.frag.
// - Saturation: below 0 a mix with the plain mean; above 0 a gain around a pivot grey that is
//   switched off for mid-bright and skin-like colours. Vibrance: a gain on the distance from the
//   mean that falls with the saturation of the colour and spares skin hues.
// The models of Brightness, Contrast, Saturation and Vibrance work in extended linear
// sRGB (values below 0 and above 1 pass through); a source in Display P3 is converted for them.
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
uniform float u_brightness; // strength of the high-key curve, -1..1
uniform float u_contrast;   // strength m of the S-curve, 3.4 * slider / 100
uniform float u_saturation; // 1 + slider / 100 below 0, 1 + 3 * slider / 100 above; 1.0 changes nothing
uniform vec3 u_vibrance;    // x: amount, slider / 100, y and z unused
out vec4 o_color;

// Bits of u_stages; sliders.json "stages" has the same numbers.
const int HIGHLIGHTS = 1;
const int SHADOWS = 2;
const int BRIGHTNESS_UP = 4;
const int BRIGHTNESS_DOWN = 8;
const int CONTRAST = 16;
const int WARMTH_TINT = 32;  // done by the exposure pass; the bit only makes this pass clip
const int SATURATION = 64;
const int VIBRANCE = 128;
const int CLIP = 256;  // clip only: the exposure pass changed the image


// Working primaries to extended linear sRGB: the identity for an sRGB source. A source in Display P3
// is recognised by u_clipTo, which is the identity there and takes sRGB primaries to P3 otherwise.
const mat3 P3_TO_SRGB = mat3(1.224940176, -0.042056955, -0.019637555,
                             -0.224940176, 1.042056955, -0.078636046,
                             0.0, 0.0, 1.0982736);
const mat3 SRGB_TO_P3 = mat3(0.822461969, 0.033194199, 0.017082631,
                             0.177538031, 0.966805801, 0.072397441,
                             0.0, 0.0, 0.910519929);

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

bool isP3Source() {
    return u_clipTo[0][0] > 0.9999;
}

vec3 toSrgb(vec3 c) {
    return isP3Source() ? P3_TO_SRGB * c : c;
}

vec3 fromSrgb(vec3 c) {
    return isP3Source() ? SRGB_TO_P3 * c : c;
}

// Brightness: the high-key curve H on the clamped colour, blended in with strength b (negative values
// extrapolate the same curve); what lies outside 0..1 passes through.
vec3 brightness(vec3 c, float b) {
    vec3 k = clamp(c, 0.0, 1.0);
    float y = (k.r + k.g + k.b) / 3.0;
    if (y <= 0.0) return c;
    float y2 = sqrt(max(1.0 - (y - 1.0) * (y - 1.0), 0.0));
    y2 = mix(y2, smoothstep(0.0, 1.0, y2), 0.5);
    vec3 c3 = k * (y2 / y);
    vec3 arc = sqrt(max(1.0 - (k - 1.0) * (k - 1.0), 0.0));
    c3 = mix(c3, arc, 0.7 * sqrt(y2));
    vec3 h = mix(k, c3, sqrt(y));
    return c + b * (h - k);
}

// Contrast: two S-curves in the square root of the colour that pivot about 0.5 with strength m q,
// q = y (1 - y) for the square root y of the mean; one shifts each channel, the other adds the
// luma-weighted offset to all three. The second gets more weight the more colourful the pixel is.
vec3 contrast(vec3 c, float m) {
    vec3 k = clamp(c, 0.0, 1.0);
    float mean = (k.r + k.g + k.b) / 3.0;
    float y = sqrt(mean);
    float q = y * (1.0 - y);
    vec3 s = sqrt(k);
    vec3 d = k - vec3(y);
    float w = 0.8 + dot(d, d);
    vec3 a = s + m * q * (s - 0.5);
    vec3 b = s + vec3(m * q * (dot(s, vec3(0.299, 0.587, 0.114)) - 0.5));
    vec3 o = max(mix(a, b, w), 0.0);
    return c + (o * o - k);
}

// Saturation: amt below 1 mixes with the plain mean; above 1 the gain min(amt, 3) around a pivot
// grey, damped for mid-bright colours and skin-like hues.
vec3 saturation(vec3 c, float amt) {
    if (amt <= 1.0) {
        float m = (c.r + c.g + c.b) / 3.0;
        return vec3(m) + amt * (c - vec3(m));
    }
    vec3 k = clamp(c, 0.0, 1.0);
    float pivot = dot(c, vec3(0.3, 0.5, 0.2));
    float y = dot(k, vec3(0.4, 0.2, 0.1));
    float sum = k.r + k.g + k.b;
    float skin = sum > 0.0 ? smoothstep(0.2, 0.4, (k.r - k.b) / sum) : 0.0;
    float d = (1.0 - 4.0 * y * (1.0 - y)) * (1.0 - 0.8 * skin);
    d = min(1.0, d + max(amt - 2.5, 0.0) / 5.0);
    float g = min(amt, 3.0);
    return mix(c, vec3(pivot) + g * (c - vec3(pivot)), d);
}

// Vibrance: a gain on the distance from the mean that falls with the largest per-channel saturation
// S and is cut back in skin hues.
vec3 vibrance(vec3 c, float a) {
    vec3 k = clamp(c, 1e-4, 0.9999);
    float g = (k.r + k.g + k.b) / 3.0;
    vec3 sat = max((k - g) / (1.0 - g), (g - k) / g);
    float s = max(sat.r, max(sat.g, sat.b));
    float skin = 0.15 + 0.7 * clamp(4.0 * min(k.r - k.g, 2.0 * k.g - k.b) * (1.0 - sat.r) / g, 0.0, 1.0);
    float boost;
    if (a > 0.0) {
        boost = 3.0 * a + (-1.5 * a - 4.5 * a * a) * s + (-0.5 * a + 4.5 * a * a * a) * s * s
              + (4.5 * a * a - 4.5 * a * a * a - a) * s * s * s;
    } else {
        boost = max(a, -1.0) * (s * (s - 1.0) + 1.0);
    }
    vec3 o = clamp(k + (k - g) * boost * (1.0 - skin), 0.0, 1.0);
    return c + (o - k);
}

void main() {
    vec4 px = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
    vec3 c = px.rgb;
    if (u_stages != 0) {
        if ((u_stages & HIGHLIGHTS) != 0) c = meanCurve(c, 0);
        if ((u_stages & SHADOWS) != 0) c = meanCurve(c, 1);
        bool model = (u_stages & (BRIGHTNESS_UP | BRIGHTNESS_DOWN | CONTRAST | SATURATION | VIBRANCE)) != 0;
        if (model) c = toSrgb(c);
        if ((u_stages & (BRIGHTNESS_UP | BRIGHTNESS_DOWN)) != 0) c = brightness(c, u_brightness);
        if ((u_stages & CONTRAST) != 0) c = contrast(c, u_contrast);
        if ((u_stages & SATURATION) != 0) c = saturation(c, u_saturation);
        if ((u_stages & VIBRANCE) != 0) c = vibrance(c, u_vibrance.x);
        if (model) c = fromSrgb(c);
        c = u_clipFrom * clamp(u_clipTo * c, 0.0, 1.0);
    }
    o_color = roundToHalf(vec4(c, px.a));
}
