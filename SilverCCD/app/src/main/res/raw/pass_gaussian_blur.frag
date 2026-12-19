#version 300 es
precision highp float;

in vec2 vTexCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D uInputTex;
uniform vec2 uDirection;
uniform vec2 uTexelSize;
uniform float uBlurRadius;

void main() {
    const float weights[5] = float[](0.227027, 0.1945946, 0.1216216, 0.054054, 0.016216);
    vec2 stepUv = uDirection * uTexelSize * uBlurRadius;
    vec3 result = texture(uInputTex, vTexCoord).rgb * weights[0];
    for (int i = 1; i < 5; i++) {
        vec2 offset = stepUv * float(i);
        result += texture(uInputTex, clamp(vTexCoord + offset, vec2(0.001), vec2(0.999))).rgb * weights[i];
        result += texture(uInputTex, clamp(vTexCoord - offset, vec2(0.001), vec2(0.999))).rgb * weights[i];
    }
    fragColor = vec4(result, 1.0);
}
