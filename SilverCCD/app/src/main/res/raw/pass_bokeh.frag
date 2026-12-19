#version 300 es
precision highp float;

in vec2 vTexCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D uMainTex;
uniform sampler2D uMaskTex;
uniform vec2 uTexelSize;
uniform float uBokehRadius;
uniform float uMaskFeather;
uniform float uBokehSpecularBoost;
uniform int uMiniatureMode;
uniform float uMiniatureBandCenter;

const float GOLDEN_ANGLE = 2.39996323;

void main() {
    vec4 centerSample = texture(uMainTex, vTexCoord);
    float centerMask;
    if (uMiniatureMode == 1) {
        float bandDist = abs(vTexCoord.y - uMiniatureBandCenter);
        centerMask = 1.0 - smoothstep(0.11, 0.34, bandDist);
    } else {
        centerMask = smoothstep(0.32 - uMaskFeather, 0.76 + uMaskFeather, texture(uMaskTex, vTexCoord).r);
    }

    // Keep sharp subject / focal band untouched
    if (uBokehRadius <= 0.05 || centerMask >= 0.98) {
        fragColor = centerSample;
        return;
    }

    float bgFactor = 1.0 - centerMask;
    float radiusPx = uBokehRadius * bgFactor;

    vec3 accColor = centerSample.rgb * 0.25;
    float totalWeight = 0.25;

    const int TAPS = 28;
    for (int i = 1; i <= TAPS; i++) {
        float fi = float(i) / float(TAPS);
        float r = sqrt(fi) * radiusPx;
        float angle = float(i) * GOLDEN_ANGLE;

        // Subtle 6-blade hexagonal aperture shaping
        float hexMod = 0.92 + 0.08 * cos(6.0 * angle);
        vec2 offset = vec2(cos(angle), sin(angle)) * (r * hexMod) * uTexelSize;
        vec2 sampleUv = clamp(vTexCoord + offset, vec2(0.001), vec2(0.999));

        vec3 sCol = texture(uMainTex, sampleUv).rgb;
        float bgSafeWeight = 1.0;
        if (uMiniatureMode == 0) {
            float sMask = smoothstep(0.35, 0.78, texture(uMaskTex, sampleUv).r);
            // Prevent sharp foreground edges bleeding onto blurred background
            bgSafeWeight = 1.0 - sMask * 0.88;
        }
        float luma = dot(sCol, vec3(0.2126, 0.7152, 0.0722));
        float specularWeight = 1.0 + uBokehSpecularBoost * pow(clamp(luma, 0.0, 1.4), 2.2);

        float w = bgSafeWeight * specularWeight;
        accColor += sCol * w;
        totalWeight += w;
    }

    vec3 blurred = accColor / max(totalWeight, 0.001);
    vec3 finalRgb = mix(blurred, centerSample.rgb, centerMask);
    fragColor = vec4(finalRgb, 1.0);
}
