#version 300 es
precision highp float;

in vec2 vTexCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D uMainTex;
uniform vec2 uTexelSize;
uniform float uBloomThreshold;
uniform int uStarburstEnabled;
uniform float uStarburstIntensity;
uniform float uSmearIntensity;

vec3 extractBright(vec2 uv) {
    vec3 c = texture(uMainTex, clamp(uv, vec2(0.001), vec2(0.999))).rgb;
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    float knee = smoothstep(uBloomThreshold - 0.08, uBloomThreshold + 0.18, luma);
    return c * knee;
}

vec3 extractSmearPeak(vec2 uv) {
    vec3 c = texture(uMainTex, clamp(uv, vec2(0.001), vec2(0.999))).rgb;
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    float peak = smoothstep(0.84, 1.08, luma);
    return vec3(1.0, 0.86, 1.02) * peak;
}

void main() {
    vec3 bloom = extractBright(vTexCoord);

    if (uStarburstEnabled == 1) {
        vec3 starAcc = vec3(0.0);
        vec2 d1 = normalize(vec2(1.0, 1.0)) * uTexelSize * 2.5;
        vec2 d2 = normalize(vec2(-1.0, 1.0)) * uTexelSize * 2.5;
        for (int k = 1; k <= 8; k++) {
            float fk = float(k);
            float w = (1.0 - fk / 9.0) * 0.18 * uStarburstIntensity;
            starAcc += extractBright(vTexCoord + d1 * fk) * w;
            starAcc += extractBright(vTexCoord - d1 * fk) * w;
            starAcc += extractBright(vTexCoord + d2 * fk) * w;
            starAcc += extractBright(vTexCoord - d2 * fk) * w;
        }
        bloom += starAcc;
    }

    // Super HAD CCD vertical charge smear from clipped specular highlights
    if (uSmearIntensity > 0.005) {
        vec3 colPeak = vec3(0.0);
        const int SMEAR_TAPS = 20;
        for (int i = 0; i < SMEAR_TAPS; i++) {
            float sy = (float(i) + 0.5) / float(SMEAR_TAPS);
            float dist = abs(sy - vTexCoord.y);
            float falloff = mix(1.0, 0.52, clamp(dist * 1.4, 0.0, 1.0));
            vec3 s = extractSmearPeak(vec2(vTexCoord.x, sy)) * falloff;
            colPeak += s;
        }
        bloom += (colPeak / float(SMEAR_TAPS)) * (uSmearIntensity * 2.4);
    }

    fragColor = vec4(bloom, 1.0);
}
