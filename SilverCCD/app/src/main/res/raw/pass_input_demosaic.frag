#version 300 es
#ifdef USE_OES_INPUT
#extension GL_OES_EGL_image_external_essl3 : require
#endif

precision highp float;
precision highp int;
precision highp usampler2D;

in vec2 vTexCoord;
layout(location = 0) out vec4 fragColor;

uniform int uInputKind; // 0=OES, 1=RAW16, 2=YUV420, 3=RGBA8
#ifdef USE_OES_INPUT
uniform samplerExternalOES uOesTex;
#endif
uniform usampler2D uRawTex;
uniform sampler2D uYTex;
uniform sampler2D uUTex;
uniform sampler2D uVTex;
uniform sampler2D uRgbaTex;
uniform sampler2D uMaskTex;

uniform vec2 uSourceSize;
uniform float uZoomCropScale;
uniform float uTeleSoftness;
uniform int uCfaPattern; // 0=RGGB, 1=GRBG, 2=GBRG, 3=BGGR
uniform vec4 uBlackLevel;
uniform float uWhiteLevel;
uniform vec3 uWbGains;
uniform mat3 uColorMatrix;
uniform float uHighlightShoulder; // ~0.72
uniform float uShadowCrush;
uniform int uFlashMode;
uniform float uFlashFalloffStrength;
uniform int uHasMask;

vec3 srgbToLinear(vec3 c) {
    return pow(max(c, vec3(0.0)), vec3(2.2));
}

float rawSample(ivec2 p) {
    ivec2 maxP = ivec2(uSourceSize) - ivec2(1);
    ivec2 cp = clamp(p, ivec2(0), maxP);
    float raw = float(texelFetch(uRawTex, cp, 0).r);
    int bayerIdx = ((cp.y & 1) << 1) | (cp.x & 1);
    float black = uBlackLevel[bayerIdx];
    return clamp((raw - black) / max(uWhiteLevel - black, 1.0), 0.0, 1.0);
}

// Malvar-He-Cutler / fast edge-aware 3x3 Bayer demosaic
vec3 demosaicRaw(vec2 uv) {
    ivec2 p = ivec2(clamp(uv * uSourceSize, vec2(0.0), uSourceSize - vec2(1.0)));
    int px = p.x & 1;
    int py = p.y & 1;
    int cell = (py << 1) | px;
    // Map CFA pattern into canonical: 0=R, 1=G(at R row), 2=G(at B row), 3=B
    int cfa = 0;
    if (uCfaPattern == 0) cfa = cell; // RGGB
    else if (uCfaPattern == 1) cfa = cell ^ 1; // GRBG
    else if (uCfaPattern == 2) cfa = cell ^ 2; // GBRG
    else cfa = cell ^ 3; // BGGR

    float c = rawSample(p);
    float n = rawSample(p + ivec2(0, -1));
    float s = rawSample(p + ivec2(0, 1));
    float w = rawSample(p + ivec2(-1, 0));
    float e = rawSample(p + ivec2(1, 0));
    float nw = rawSample(p + ivec2(-1, -1));
    float ne = rawSample(p + ivec2(1, -1));
    float sw = rawSample(p + ivec2(-1, 1));
    float se = rawSample(p + ivec2(1, 1));

    vec3 rgb;
    if (cfa == 0) { // R
        rgb = vec3(c, 0.25 * (n + s + w + e), 0.25 * (nw + ne + sw + se));
    } else if (cfa == 3) { // B
        rgb = vec3(0.25 * (nw + ne + sw + se), 0.25 * (n + s + w + e), c);
    } else if (cfa == 1) { // G on R row
        rgb = vec3(0.5 * (w + e), c, 0.5 * (n + s));
    } else { // G on B row
        rgb = vec3(0.5 * (n + s), c, 0.5 * (w + e));
    }

    rgb *= uWbGains;
    return clamp(uColorMatrix * rgb, vec3(0.0), vec3(1.5));
}

vec3 sampleInput(vec2 uv) {
    if (uInputKind == 0) {
        #ifdef USE_OES_INPUT
        return srgbToLinear(texture(uOesTex, uv).rgb);
        #else
        return vec3(0.0);
        #endif
    } else if (uInputKind == 1) {
        return demosaicRaw(uv);
    } else if (uInputKind == 2) {
        float y = texture(uYTex, uv).r;
        float u = texture(uUTex, uv).r - 0.5;
        float v = texture(uVTex, uv).r - 0.5;
        vec3 srgb = clamp(vec3(
            y + 1.402 * v,
            y - 0.344136 * u - 0.714136 * v,
            y + 1.772 * u
        ), 0.0, 1.0);
        return srgbToLinear(srgb);
    } else {
        return srgbToLinear(texture(uRgbaTex, uv).rgb);
    }
}

void main() {
    vec2 centered = (vTexCoord - 0.5) / max(uZoomCropScale, 1.0) + 0.5;
    vec2 uv = clamp(centered, vec2(0.001), vec2(0.999));

    vec3 col = sampleInput(uv);

    // W690 > 6x subtle telephoto diffraction softness
    if (uTeleSoftness > 0.001) {
        vec2 px = vec2(1.0) / max(uSourceSize, vec2(640.0));
        vec3 soft = (
            sampleInput(uv + vec2(px.x, 0.0)) +
            sampleInput(uv - vec2(px.x, 0.0)) +
            sampleInput(uv + vec2(0.0, px.y)) +
            sampleInput(uv - vec2(0.0, px.y))
        ) * 0.25;
        col = mix(col, soft, clamp(uTeleSoftness, 0.0, 0.45));
    }

    // 1/2.3" Super HAD CCD Highlight Shoulder & Shadow Crush
    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    if (luma > uHighlightShoulder) {
        float t = smoothstep(uHighlightShoulder, 1.05, luma);
        col = mix(col, vec3(1.0), t * 0.88);
    }
    if (uShadowCrush > 0.001) {
        float shadowFactor = smoothstep(0.0, 0.16, luma);
        col *= mix(1.0 - uShadowCrush, 1.0, shadowFactor);
    }

    // Mode 2: Depth-Assisted Xenon Flash Falloff
    if (uFlashMode == 1) {
        vec2 distVec = (vTexCoord - vec2(0.5)) * vec2(1.0, 0.85);
        float radialFalloff = exp(-dot(distVec, distVec) * (2.6 * uFlashFalloffStrength));
        float mask = (uHasMask == 1) ? texture(uMaskTex, vTexCoord).r : radialFalloff;
        float subjectWeight = clamp(mix(radialFalloff, max(mask, radialFalloff * 0.55), 0.7), 0.0, 1.0);
        float strobeGain = mix(0.36, 1.32, subjectWeight);
        col *= strobeGain;
    }

    fragColor = vec4(clamp(col, vec3(0.0), vec3(1.6)), 1.0);
}
