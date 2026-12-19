#version 300 es
precision highp float;

in vec2 vTexCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D uMainTex;
uniform vec2 uTexelSize;
uniform float uIsoValue;
uniform float uGrainAmount;
uniform float uShadowGrainBoost;
uniform float uNrStrength;
uniform float uSeed;

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

void main() {
    vec3 center = texture(uMainTex, vTexCoord).rgb;

    // Fast 3x3 BIONZ Bilateral Smoothing Pass
    vec3 nrColor = center;
    if (uNrStrength > 0.001) {
        vec3 acc = vec3(0.0);
        float wSum = 0.0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                vec2 suv = clamp(vTexCoord + vec2(float(dx), float(dy)) * uTexelSize, vec2(0.0), vec2(1.0));
                vec3 s = texture(uMainTex, suv).rgb;
                float diff = dot(s - center, s - center);
                float rangeW = exp(-diff * 48.0);
                float spaceW = (dx == 0 && dy == 0) ? 1.0 : 0.65;
                float w = rangeW * spaceW;
                acc += s * w;
                wSum += w;
            }
        }
        nrColor = mix(center, acc / max(wSum, 0.001), clamp(uNrStrength, 0.0, 0.85));
    }

    // ISO-mapped CCD Luma & Chroma Speckle
    float luma = dot(nrColor, vec3(0.299, 0.587, 0.114));
    float isoScale = clamp(log2(max(uIsoValue, 100.0) / 100.0 + 1.0) * 0.45, 0.35, 1.8);
    float shadowMask = 1.0 + uShadowGrainBoost * (1.0 - smoothstep(0.05, 0.35, luma));

    vec2 pixelCoord = floor(vTexCoord / max(uTexelSize, vec2(1e-5))) + vec2(uSeed * 37.0, uSeed * 91.0);
    float lumaNoise = (hash12(pixelCoord) - 0.5);
    vec3 chromaNoise = vec3(
        hash12(pixelCoord + 13.7) - 0.5,
        hash12(pixelCoord + 29.3) - 0.5,
        hash12(pixelCoord + 51.1) - 0.5
    );

    float strength = uGrainAmount * isoScale * shadowMask;
    vec3 grained = nrColor + vec3(lumaNoise) * (strength * 0.11) + chromaNoise * (strength * 0.055);

    fragColor = vec4(clamp(grained, 0.0, 1.0), 1.0);
}
