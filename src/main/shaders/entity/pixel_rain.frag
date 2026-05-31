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

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(23.34, 45.32))) * 12345.6789);
}

float snowLayer(vec2 uv, float scale) {
    float w = smoothstep(20.0, 0.0, -uv.y * (scale / 10.0));
    if (w < 0.1) return 0.0;
    vec2 shifted = uv;
    shifted += (u_Time * u_Speed) / scale;
    shifted.y += (u_Time * u_Speed) * 2.0 / scale;
    shifted.x += sin(shifted.y + (u_Time * u_Speed) * 0.5) / scale;
    shifted *= scale;
    vec2 cell = floor(shifted);
    vec2 frac_s = fract(shifted);
    float rnd = hash(cell + scale);
    vec2 jitter = vec2(hash(cell + 13.37), hash(cell + 37.13)) - 0.5;
    vec2 p = jitter - frac_s;
    float d = length(p);
    float k = smoothstep(0.5, 0.0, d);
    return k * w;
}

float pixelRainPattern(vec2 fragCoord) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 uv = (fragCoord * 2.0 - resolution) / max(min(resolution.x, resolution.y), 1.0);
    uv *= u_Scale;
    float c = smoothstep(1.0, 0.3, clamp(uv.y * 0.3 + 0.9, 0.0, 0.75));
    float scales[7] = float[](30.0, 20.0, 15.0, 10.0, 8.0, 6.0, 5.0);
    for (int i = 0; i < 7; i++) {
        c += snowLayer(uv, scales[i]) * (0.3 + 0.1 * float(i));
    }
    c += snowLayer(uv, 0.88);
    return applyContrast(clamp(c, 0.0, 1.0));
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    float pattern = pixelRainPattern(v_TexCoord * u_Resolution);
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
