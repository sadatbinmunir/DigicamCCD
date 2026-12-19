#version 300 es
precision highp float;
precision highp sampler3D;

in vec2 vTexCoord;
layout(location = 0) out vec4 fragColor;

uniform sampler2D uMainTex;
uniform sampler2D uBloomTex;
uniform sampler3D uLut3dTex;
uniform sampler2D uMaskTex;

uniform float uBloomIntensity;
uniform float uBarrelDistortion;
uniform float uFisheyeStrength;
uniform vec2 uCaStrength;
uniform float uVignetteStrength;

uniform int uFlashMode;
uniform float uFlashCoolness;
uniform vec3 uFlashGelColor;
uniform float uFlashGelMix;
uniform int uHasMask;

uniform int uPictureEffect; // 0=Std, 1=Vivid, 2=ToyCam, 3=PartR, 4=PartB, 5=PartY, 6=RichMono, 7=SoftHighKey, 8=Miniature, 9=PopPoster
uniform float uLutMix;
uniform float uContrastBoost;
uniform float uWarmthBias;
uniform int uIsLcdPreview;
uniform vec2 uResolution;

vec2 distortUv(vec2 uv, float k) {
    vec2 d = uv - 0.5;
    float r2 = dot(d, d);
    vec2 warped = d * (1.0 + k * r2) + 0.5;
    return clamp(warped, vec2(0.001), vec2(0.999));
}

vec3 linearToSrgb(vec3 c) {
    return pow(clamp(c, vec3(0.0), vec3(1.0)), vec3(1.0 / 2.2));
}

vec3 rgbToHsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

float hueDistance(float h1, float h2) {
    float d = abs(h1 - h2);
    return min(d, 1.0 - d);
}

void main() {
    float activeDistort = uBarrelDistortion + uFisheyeStrength;
    vec2 uv = distortUv(vTexCoord, activeDistort);

    // 25mm Lateral Purple/Magenta Chromatic Aberration at frame corners
    vec2 rad = uv - 0.5;
    float r2 = dot(rad, rad);
    vec2 caShift = rad * r2 * uCaStrength;
    float rCh = texture(uMainTex, clamp(uv + caShift, vec2(0.001), vec2(0.999))).r;
    float gCh = texture(uMainTex, uv).g;
    float bCh = texture(uMainTex, clamp(uv - caShift, vec2(0.001), vec2(0.999))).b;
    vec3 col = vec3(rCh, gCh, bCh);

    // Screen-blend CCD Halation Bloom
    vec3 bloom = texture(uBloomTex, uv).rgb * uBloomIntensity;
    col = 1.0 - (1.0 - clamp(col, 0.0, 1.0)) * (1.0 - clamp(bloom, 0.0, 1.0));

    // Split-Temperature Flash White Balance & Optional Flash Gels
    if (uFlashMode == 1) {
        float fgMask = (uHasMask == 1) ? texture(uMaskTex, uv).r : smoothstep(0.55, 0.1, length(rad));
        vec3 coolFg = vec3(1.0 - 0.08 * uFlashCoolness, 1.0, 1.0 + 0.14 * uFlashCoolness);
        vec3 warmBg = vec3(1.16, 0.96, 0.72);
        vec3 wbTint = mix(warmBg, coolFg, fgMask);
        if (uFlashGelMix > 0.001) {
            wbTint = mix(wbTint, uFlashGelColor, fgMask * uFlashGelMix);
        }
        col *= wbTint;
    }

    // Encode to sRGB before 3D LUT lookup
    vec3 srgb = linearToSrgb(col);
    srgb.r = clamp(srgb.r + uWarmthBias * 0.35, 0.0, 1.0);
    srgb.b = clamp(srgb.b - uWarmthBias * 0.25, 0.0, 1.0);

    // 3D BIONZ LUT lookup (32x32x32)
    vec3 lutCoord = srgb * (31.0 / 32.0) + (0.5 / 32.0);
    vec3 lutColor = texture(uLut3dTex, lutCoord).rgb;
    srgb = mix(srgb, lutColor, uLutMix);

    // Firm S-Curve micro-contrast
    srgb = clamp((srgb - 0.5) * uContrastBoost + 0.5, 0.0, 1.0);

    // Picture Effects
    if (uPictureEffect == 1) { // Vivid
        float l = dot(srgb, vec3(0.299, 0.587, 0.114));
        srgb = clamp(mix(vec3(l), srgb, 1.32), 0.0, 1.0);
    } else if (uPictureEffect == 2) { // Toy Camera
        srgb = clamp(vec3(srgb.r * 1.08 + 0.03, srgb.g * 1.02, srgb.b * 0.92 + 0.04), 0.0, 1.0);
    } else if (uPictureEffect >= 3 && uPictureEffect <= 5) { // Partial Color R/B/Y
        vec3 hsv = rgbToHsv(srgb);
        float targetHue = (uPictureEffect == 3) ? 0.0 : ((uPictureEffect == 4) ? 0.62 : 0.14);
        float tol = (uPictureEffect == 5) ? 0.08 : 0.11;
        float keep = (1.0 - smoothstep(tol * 0.5, tol, hueDistance(hsv.x, targetHue))) * smoothstep(0.18, 0.42, hsv.y);
        float gray = dot(srgb, vec3(0.299, 0.587, 0.114));
        srgb = mix(vec3(gray), srgb, keep);
    } else if (uPictureEffect == 6) { // Rich-Tone Monochrome
        float gray = dot(srgb, vec3(0.27, 0.59, 0.14));
        float contrastGray = smoothstep(0.03, 0.96, gray);
        contrastGray = clamp((contrastGray - 0.5) * 1.28 + 0.5, 0.0, 1.0);
        vec3 coolShadow = vec3(0.95, 0.97, 1.03);
        vec3 warmPaper = vec3(1.02, 1.00, 0.96);
        srgb = clamp(vec3(contrastGray) * mix(coolShadow, warmPaper, contrastGray), 0.0, 1.0);
    } else if (uPictureEffect == 7) { // Soft High-Key
        srgb = pow(clamp(srgb, 0.0, 1.0), vec3(0.76));
        srgb = mix(srgb, vec3(0.92, 0.97, 0.99), 0.14);
        float l = dot(srgb, vec3(0.299, 0.587, 0.114));
        srgb = clamp(mix(vec3(l), srgb, 0.86) + 0.05, 0.0, 1.0);
    } else if (uPictureEffect == 8) { // Miniature (vibrant tilt-shift boost)
        float l = dot(srgb, vec3(0.299, 0.587, 0.114));
        srgb = clamp(mix(vec3(l), srgb, 1.38), 0.0, 1.0);
        srgb = clamp((srgb - 0.5) * 1.10 + 0.5, 0.0, 1.0);
    } else if (uPictureEffect == 9) { // Pop Posterization
        float l = dot(srgb, vec3(0.299, 0.587, 0.114));
        vec3 vivid = clamp(mix(vec3(l), srgb, 1.45), 0.0, 1.0);
        vec3 poster = floor(vivid * 5.0 + 0.5) / 5.0;
        srgb = mix(vivid, poster, 0.72);
    }

    // Corner Vignetting (boosted in Toy Camera & Fisheye)
    float vigPow = uVignetteStrength + ((uPictureEffect == 2) ? 0.38 : 0.0) + (uFisheyeStrength * 0.4);
    float vig = 1.0 - smoothstep(0.18, 0.78, length(rad)) * clamp(vigPow, 0.0, 0.85);
    srgb *= vig;

    // Optional 230k-Dot 3.0" Viewfinder LCD Simulation (never on exported files)
    if (uIsLcdPreview == 1) {
        srgb = clamp((srgb - 0.5) * 1.12 + 0.5, 0.0, 1.0);
        float scan = 0.96 + 0.04 * sin(vTexCoord.y * uResolution.y * 0.75);
        srgb *= scan;
    }

    fragColor = vec4(srgb, 1.0);
}
