#version 330 core
uniform sampler2D u_Texture;
uniform sampler2D u_MainDepth;
uniform vec2 u_TexelSize;
uniform float u_OutlineWidth;
uniform float u_FillOpacity;
uniform float u_OutlineOpacity;
uniform bool u_FillEnabled;
uniform bool u_OutlineEnabled;
uniform float u_Time;
uniform float u_Scale;
uniform float u_Contrast;
uniform float u_Speed;
uniform vec2 u_Resolution;
in vec2 v_TexCoord;
out vec4 FragColor;

float applyContrast(float value) {
    return clamp((value - 0.5) * u_Contrast + 0.5, 0.0, 1.0);
}

vec3 applyContrastV(vec3 color) {
    return clamp((color - vec3(0.5)) * u_Contrast + vec3(0.5),
                 vec3(0.0), vec3(1.0));
}

vec3 applyPattern(vec3 baseColor, float intensity) {
    float factor = 0.6 + 0.4 * intensity;
    return baseColor * factor;
}

float hash11(float t) {
    return fract(sin(t * 613.2) * 614.8);
}

vec2 hash12(vec2 t) {
    return vec2(fract(sin(dot(t, vec2(23.3, 45.1))) * 12345.6) - 0.5,
                fract(sin(dot(t, vec2(63.2, 18.1))) * 34567.8) - 0.5);
}

vec2 hash12Polar(float t) {
    float angle = fract(sin(t * 213.3) * 314.8) * 6.28318530718;
    float radius = fract(sin(t * 591.1) * 647.2);
    return vec2(sin(angle), cos(angle)) * radius;
}

float explosion(vec2 uv, float t) {
    float fract_t = fract(t);
    float floor_t = floor(t);
    float power = 0.3 + hash11(floor_t);
    float sparks = 0.0;
    for (int i = 0; i < 50; i++) {
        vec2 dir = hash12Polar(float(i) * floor_t);
        float inv_d = 1.0 / (length(uv - dir * sqrt(fract_t)) + 1e-3);
        float brightness = mix(0.3, 0.09, smoothstep(0.0, 0.1, fract_t));
        brightness *= (1.0 - (0.5 + 0.5 * hash11(float(i))) * fract_t);
        float sparkling = 0.5 + 0.5 * sin((u_Time * u_Speed) * 10.2 + floor_t * float(i));
        sparks += power * brightness * sparkling * (1.0 / 50.0) * inv_d;
    }
    return sparks;
}

float fireworksPattern(vec2 fragCoord) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 uv = (fragCoord - 0.5 * resolution) / resolution.y;
    uv *= u_Scale;
    float col = 0.0;
    for (int i = 0; i < 5; i++) {
        float t = (u_Time * u_Speed) * (0.3 + 0.4 * hash11(float(i))) + float(i) / 5.0;
        vec2 center = hash12(vec2(float(i) + 10.0, float(i) * 3.0));
        col += explosion(uv - center, t);
    }
    col = clamp(col, 0.0, 1.0);
    return applyContrast(col);
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    float pattern = fireworksPattern(v_TexCoord * u_Resolution);
    vec4 center = texture(u_Texture, uv);

    if (center.a > 0.0) {
        if (u_FillEnabled) {
            vec3 col = applyContrastV(applyPattern(center.rgb, pattern));
            FragColor = vec4(col, u_FillOpacity);
            return;
        }
        discard;
    }

    if (u_OutlineEnabled) {
        float maxAlpha = 0.0;
        vec3 outlineColor = vec3(0.0);
        int iWidth = int(ceil(u_OutlineWidth));
        for (int ix = -iWidth; ix <= iWidth; ix++) {
            for (int iy = -iWidth; iy <= iWidth; iy++) {
                if (ix == 0 && iy == 0) continue;
                if (length(vec2(float(ix), float(iy))) > u_OutlineWidth) continue;
                vec2 neighborUv = clamp(
                    uv + vec2(float(ix), float(iy)) * u_TexelSize,
                    uvMin, uvMax);
                vec4 s = texture(u_Texture, neighborUv);
                if (s.a > maxAlpha) {
                    maxAlpha = s.a;
                    outlineColor = s.rgb;
                }
            }
        }
        if (maxAlpha > 0.0) {
            vec3 col = applyContrastV(applyPattern(outlineColor, pattern));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }
    discard;
}
