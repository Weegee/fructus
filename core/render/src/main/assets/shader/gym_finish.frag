#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 10 (filter Gym), last pass: skin protection, split toning and a light vignette on linear light.
//   skin weight w: 1 around the skin hue line (Oklab hue u_skinHue +- 22 degrees), falling to 0 at +-46 degrees,
//     and only for moderate chroma and lightness, so sky, plants and clothes are left alone; the window is wide
//     because pale and flushed skin under cool light sits well below the textbook line (a hue of 10 to 25);
//   skin: the tint and the chroma gain do not rotate the hue; lightness changes by the factor 1 - u_skinDark
//     (negative: a healthy glow), chroma grows by u_skinChroma on lit skin and only by u_darkChroma on dark
//     skin, hair and beards (lightness 0.45 to 0.60 blends them), so those do not turn redder; the hue is pulled
//     up to u_skinWarm degrees towards u_warmTarget, in proportion to its distance below the target (the pull
//     starts u_warmRamp.x and is full u_warmRamp.y degrees below it; skin already near the target does not
//     move, so warm-toned hair and tanned skin stay) and never above u_hueMax, the hard limit against orange;
//   everything else: chroma grows by u_chromaGain;
//   detail on skin: the luma of the sharpening is taken back by u_skinKeep on skin and by u_flushKeep more on
//     strongly coloured skin and in very bright areas; the luma of the local contrast (the muscle definition,
//     u_mid is the picture after it) only by the share u_localShare of that (u_base is the picture before both);
//   split toning: offsets of Oklab (a, b), cool in the shadows (not on skin), warm in the highlights, weights as in look.frag.
// All amounts arrive already scaled by the slider (0 means no change).
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear light, after local contrast and sharpening
uniform highp sampler2D u_mid;  // linear light, after the local contrast, before the sharpening
uniform highp sampler2D u_base; // linear light, before both (after the denoise)
uniform float u_localShare;    // share of the skin and flush keep that applies to the local contrast, 0 to 1
uniform float u_skinKeep;      // share of the sharpening taken back on skin, 0 to 1
uniform float u_flushKeep;     // further share on strongly coloured skin and very bright areas
uniform float u_skinHue;       // degrees, centre of the skin window
uniform float u_skinWarm;      // degrees, largest pull of the hue towards u_warmTarget
uniform float u_warmTarget;    // degrees, hue the pull aims at
uniform vec2 u_warmRamp;       // degrees below the target at which the pull starts and reaches its full size
uniform float u_hueMax;        // degrees, skin hue never rises above this
uniform float u_skinDark;      // lightness factor 1 - u_skinDark on skin (negative lightens)
uniform float u_skinChroma;    // chroma gain on lit skin
uniform float u_darkChroma;    // chroma gain on dark skin, hair and beards (lightness below 0.45 to 0.60)
uniform float u_chromaGain;        // chroma gain elsewhere
uniform vec2 u_shadowTint;
uniform vec2 u_highlightTint;
uniform float u_vigA;
uniform float u_vigR0;
uniform float u_vigR1;
uniform ivec2 u_srcSize;       // size of the whole source; u_srcOrigin is the position of this texture in it
uniform ivec2 u_srcOrigin;
out vec4 o_color;

const float PI = 3.14159265358979;

// Round to the nearest half float, ties to even, before the RGBA16F target stores the value.
vec4 roundToHalf(vec4 v) {
    uvec4 u = floatBitsToUint(v);
    vec4 normal = uintBitsToFloat((u + 0xfffu + ((u >> 13) & 1u)) & 0xffffe000u);
    vec4 subnormal = roundEven(v * 16777216.0) / 16777216.0; // multiples of 2^-24
    return mix(subnormal, normal, greaterThanEqual((u >> 23) & 0xffu, uvec4(113u)));
}

vec3 toOklab(vec3 c) {
    vec3 l = vec3(dot(vec3(0.4122214708, 0.5363325363, 0.0514459929), c),
                  dot(vec3(0.2119034982, 0.6806995451, 0.1073969566), c),
                  dot(vec3(0.0883024619, 0.2817188376, 0.6299787005), c));
    l = sign(l) * pow(abs(l), vec3(1.0 / 3.0));
    return vec3(dot(vec3(0.2104542553, 0.7936177850, -0.0040720468), l),
                dot(vec3(1.9779984951, -2.4285922050, 0.4505937099), l),
                dot(vec3(0.0259040371, 0.7827717662, -0.8086757660), l));
}

vec3 fromOklab(vec3 o) {
    vec3 l = vec3(o.x + 0.3963377774 * o.y + 0.2158037573 * o.z,
                  o.x - 0.1055613458 * o.y - 0.0638541728 * o.z,
                  o.x - 0.0894841775 * o.y - 1.2914855480 * o.z);
    l = l * l * l;
    return vec3(dot(vec3(4.0767416621, -3.3077115913, 0.2309699292), l),
                dot(vec3(-1.2684380046, 2.6097574011, -0.3413193965), l),
                dot(vec3(-0.0041960863, -0.7034186147, 1.7076147010), l));
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 src = texelFetch(u_src, p, 0);
    vec3 lab = toOklab(src.rgb);
    float chroma = length(lab.yz);
    float hue = degrees(atan(lab.z, lab.y));
    float away = abs(mod(hue - u_skinHue + 180.0, 360.0) - 180.0);
    float w = (1.0 - smoothstep(22.0, 46.0, away))
            * smoothstep(0.008, 0.025, chroma) * (1.0 - smoothstep(0.14, 0.20, chroma))
            * smoothstep(0.10, 0.22, lab.x) * (1.0 - smoothstep(0.90, 0.97, lab.x));
    float flush = w * smoothstep(0.09, 0.14, chroma);
    float bright = smoothstep(0.82, 0.95, lab.x);
    float keep = clamp(u_skinKeep * w + u_flushKeep * max(flush, bright), 0.0, 1.0);
    float baseL = toOklab(texelFetch(u_base, p, 0).rgb).x;
    float midL = toOklab(texelFetch(u_mid, p, 0).rgb).x;
    float l = (baseL + (midL - baseL) * (1.0 - keep * u_localShare) + (lab.x - midL) * (1.0 - keep)) * (1.0 - u_skinDark * w);
    float lit = smoothstep(0.45, 0.60, lab.x);
    vec2 ab = lab.yz * mix(u_chromaGain, mix(u_darkChroma, u_skinChroma, lit), w);
    // The cool shadow tint stays off skin: on pale skin it takes a third of the chroma and turns it grey.
    ab += (1.0 - l) * (1.0 - l) * u_shadowTint * (1.0 - w) + l * l * u_highlightTint;
    // On skin the hue of the input stays, but for the pull towards the target: keep the chroma of the toned colour,
    // turn it to the pulled hue. The pull fades out as set by u_warmRamp.
    float pull = u_skinWarm * smoothstep(u_warmRamp.x, u_warmRamp.y, u_warmTarget - hue);
    float warmHue = min(hue + pull, max(u_hueMax, hue));
    vec2 kept = length(ab) * vec2(cos(radians(warmHue)), sin(radians(warmHue)));
    ab = mix(ab, kept, w);
    vec3 rgb = fromOklab(vec3(l, ab));
    if (u_vigA != 0.0) {
        vec2 d = vec2(u_srcOrigin + p) + 0.5 - vec2(u_srcSize) * 0.5;
        float r = length(d) / (0.5 * length(vec2(u_srcSize)));
        float t = clamp((r - u_vigR0) / (u_vigR1 - u_vigR0), 0.0, 1.0);
        rgb *= 1.0 - u_vigA * (0.5 - 0.5 * cos(PI * t));
    }
    o_color = roundToHalf(vec4(rgb, src.a));
}
