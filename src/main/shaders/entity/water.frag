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
uniform bool u_Grayscale;
in vec2 v_TexCoord;
out vec4 FragColor;

#define TAU 6.28318530718
#define MAX_ITER 5

vec3 waterColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    float time = iTime * 0.5 + 23.0;
    vec2 uv = gl_FragCoord.xy / res;
    vec2 p = mod(uv * TAU * u_Scale, TAU) - 250.0;
    vec2 i = p;
    float c = 1.0;
    float inten = 0.005;
    for (int n = 0; n < MAX_ITER; n++) {
        float t = time * (1.0 - (3.5 / float(n + 1)));
        i = p + vec2(cos(t - i.x) + sin(t + i.y), sin(t - i.y) + cos(t + i.x));
        c += 1.0 / length(vec2(p.x / (sin(i.x + t) / inten), p.y / (cos(i.y + t) / inten)));
    }
    c /= float(MAX_ITER);
    c = 1.17 - pow(c, 1.4);
    vec3 colour = vec3(pow(abs(c), 8.0));
    return clamp(colour + vec3(0.0, 0.35, 0.5), 0.0, 1.0);
}

vec3 applyContrast(vec3 c) { return clamp((c - vec3(0.5)) * u_Contrast + vec3(0.5), vec3(0.0), vec3(1.0)); }

vec3 tinted(vec3 native, vec3 tint) {
    if (u_Grayscale) {
        float g = dot(native, vec3(0.299, 0.587, 0.114));
        return vec3(g) * tint;
    }
    return native;
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);
    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;
    vec4 center = texture(u_Texture, uv);

    if (center.a > 0.0) {
        if (u_FillEnabled) {
            vec3 col = applyContrast(tinted(waterColor(), center.rgb));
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
                vec2 nUv = clamp(uv + vec2(float(ix), float(iy)) * u_TexelSize, uvMin, uvMax);
                vec4 s = texture(u_Texture, nUv);
                if (s.a > maxAlpha) { maxAlpha = s.a; outlineColor = s.rgb; }
            }
        }
        if (maxAlpha > 0.0) {
            vec3 col = applyContrast(tinted(waterColor(), outlineColor));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }
    discard;
}
