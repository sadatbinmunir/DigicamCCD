#version 300 es
precision highp float;

in vec2 vTexCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D uMainTex;
uniform sampler2D uPipTex;
uniform sampler2D uDateAtlasTex;

uniform int uFlipY;
uniform int uPipEnabled;
uniform vec4 uPipRect; // x, y, width, height in normalized upright [0..1] (y=0 bottom)
uniform int uDateMode; // 0=OFF, 1=DATE, 2=DATE_TIME
uniform int uDateChars[16];
uniform int uDateCharCount;
uniform vec3 uDateColor;

void main() {
    vec2 uv = (uFlipY == 1) ? vec2(vTexCoord.x, 1.0 - vTexCoord.y) : vTexCoord;
    vec3 col = texture(uMainTex, uv).rgb;

    // Dual-Camera VGA PiP Frame (top-left/right in upright coordinates)
    if (uPipEnabled == 1) {
        vec2 minP = uPipRect.xy;
        vec2 maxP = uPipRect.xy + uPipRect.zw;
        if (uv.x >= minP.x && uv.x <= maxP.x &&
            uv.y >= minP.y && uv.y <= maxP.y) {
            vec2 pipUv = (uv - minP) / uPipRect.zw;
            float border = step(0.03, pipUv.x) * step(pipUv.x, 0.97) *
                           step(0.04, pipUv.y) * step(pipUv.y, 0.96);
            vec3 pipRgb = texture(uPipTex, vec2(1.0 - pipUv.x, 1.0 - pipUv.y)).rgb;
            col = mix(vec3(0.84, 0.87, 0.92), pipRgb, border);
        }
    }

    // Burned-in Glowing Amber 7-Segment Date/Time Stamp (bottom-right: uv.y near 0.038)
    if (uDateMode > 0 && uDateCharCount > 0) {
        float charW = 0.020;
        float charH = 0.046;
        float totalW = float(uDateCharCount) * charW;
        vec2 origin = vec2(0.955 - totalW, 0.038);
        vec2 rel = uv - origin;
        if (rel.x >= 0.0 && rel.x < totalW && rel.y >= 0.0 && rel.y < charH) {
            int idx = clamp(int(floor(rel.x / charW)), 0, 15);
            int glyph = uDateChars[idx];
            if (glyph >= 0 && glyph < 16) {
                vec2 glyphLocal = vec2(fract(rel.x / charW), 1.0 - (rel.y / charH));
                int gx = glyph & 3;
                int gy = glyph >> 2;
                vec2 atlasUv = (vec2(float(gx), float(gy)) + glyphLocal) * 0.25;
                vec2 glyphSample = texture(uDateAtlasTex, atlasUv).rg;
                vec3 amberGlow = uDateColor * (glyphSample.g * 0.80);
                vec3 amberCore = mix(uDateColor, vec3(1.0, 0.94, 0.78), glyphSample.r * 0.72);
                col = clamp(col + amberGlow, 0.0, 1.0);
                col = mix(col, amberCore, clamp(glyphSample.r * 0.95, 0.0, 1.0));
            }
        }
    }

    fragColor = vec4(col, 1.0);
}
