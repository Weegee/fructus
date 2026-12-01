#version 300 es
// SPDX-License-Identifier: GPL-3.0-or-later
// Step 10 (filter): one parametric point operation on linear light, run by every look with its own numbers
// (shader/looks/*.json). Grain and vignette sit in the frame of the source. Order: channel mixer, Oklab, tone curve on L, chroma gain and hue shift per
// hue sector, white balance and split toning on a and b, grain, fade, vignette, then the blend with the
// unfiltered pixel by u_blend. Colours that leave the sRGB range are fitted by the output pass.
precision highp float;
precision highp int;
uniform highp sampler2D u_src; // linear light, RGBA16F or RGBA32F
uniform vec3 u_mix0;           // rows of the 3x3 channel mixer in linear light
uniform vec3 u_mix1;
uniform vec3 u_mix2;
uniform float u_tone[33];      // Oklab L out for L in = i / 32, linear between the nodes
uniform vec3 u_chromaL;        // chroma gain at L = 0, 0.5, 1, linear between
uniform float u_sectorC[12];   // chroma gain per hue sector; sector i is centred on 30 * i degrees
uniform float u_sectorH[12];   // hue shift per sector in degrees
uniform vec2 u_wb;             // white balance and tint: offset of Oklab (a, b) everywhere
uniform vec2 u_shadowTint;     // offset of (a, b) weighted by (1 - L)^2
uniform vec2 u_highlightTint;  // offset of (a, b) weighted by L^2
uniform float u_fade;          // 0..1: mixes u_fadeColor into the linear image (lifted blacks)
uniform vec3 u_fadeColor;
uniform float u_grain;         // amplitude of the luminance grain in Oklab L
uniform float u_grainSize;     // grain cell in output pixels
uniform float u_vigA;          // vignette: g = 1 - A * w, w the cosine ramp from r0 to r1
uniform float u_vigR0;
uniform float u_vigR1;
uniform ivec2 u_srcSize;       // size of the whole source; u_srcOrigin is the position of this texture in it
uniform ivec2 u_srcOrigin;
uniform float u_blend;         // 0..1: blend with the unfiltered image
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

float tone(float l) {
    float x = clamp(l, 0.0, 1.0) * 32.0;
    int i = min(int(x), 31);
    return mix(u_tone[i], u_tone[i + 1], x - float(i));
}

float chromaByL(float l) {
    float x = clamp(l, 0.0, 1.0) * 2.0;
    return x < 1.0 ? mix(u_chromaL.x, u_chromaL.y, x) : mix(u_chromaL.y, u_chromaL.z, x - 1.0);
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

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 src = texelFetch(u_src, p, 0);
    vec3 rgb = vec3(dot(u_mix0, src.rgb), dot(u_mix1, src.rgb), dot(u_mix2, src.rgb));
    vec3 lab = toOklab(rgb);
    float lIn = lab.x;
    float l = tone(lIn);
    // Chroma and hue by sector, linear between the sector centres.
    float chroma = length(lab.yz);
    float hue = degrees(atan(lab.z, lab.y));
    float pos = (hue < 0.0 ? hue + 360.0 : hue) / 30.0;
    int i0 = int(floor(pos)) % 12;
    int i1 = (i0 + 1) % 12;
    float f = pos - floor(pos);
    float gain = chromaByL(lIn) * mix(u_sectorC[i0], u_sectorC[i1], f);
    float shift = mix(u_sectorH[i0], u_sectorH[i1], f);
    float h = radians(hue + shift);
    vec2 ab = chroma * gain * vec2(cos(h), sin(h));
    float ws = (1.0 - l) * (1.0 - l);
    ab += u_wb + ws * u_shadowTint + l * l * u_highlightTint;
    if (u_grain > 0.0) {
        vec2 cell = floor(vec2(u_srcOrigin + p) / max(u_grainSize, 1.0));
        float n = float(hash(uvec2(cell)) >> 8) / 8388608.0 - 1.0;
        l += n * u_grain * (0.35 + 2.6 * l * (1.0 - l));
    }
    rgb = fromOklab(vec3(l, ab));
    rgb = mix(rgb, u_fadeColor, u_fade);
    if (u_vigA != 0.0) {
        vec2 d = vec2(u_srcOrigin + p) + 0.5 - vec2(u_srcSize) * 0.5;
        float r = length(d) / (0.5 * length(vec2(u_srcSize)));
        float t = clamp((r - u_vigR0) / (u_vigR1 - u_vigR0), 0.0, 1.0);
        rgb *= 1.0 - u_vigA * (0.5 - 0.5 * cos(PI * t));
    }
    o_color = roundToHalf(vec4(mix(src.rgb, rgb, u_blend), src.a));
}
