#version 330 core
uniform sampler2D u_Texture;
uniform vec2 u_TexelSize;
uniform float u_OutlineWidth;
uniform float u_FillOpacity;
uniform float u_OutlineOpacity;
uniform vec3 u_Color;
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

vec3 applyContrast(vec3 color) {
    return clamp((color - vec3(0.5)) * u_Contrast + vec3(0.5), vec3(0.0), vec3(1.0));
}

vec3 tinted(vec3 native, vec3 tint) {
    if (u_Grayscale) {
        float g = dot(native, vec3(0.299, 0.587, 0.114));
        return vec3(g) * tint;
    }
    return native;
}

bool isHandPixel(vec2 uv) { return texture(u_Texture, uv).a > 0.0; }

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);
    bool isHand = isHandPixel(uv);

    if (isHand && u_FillEnabled) {
        vec3 col = applyContrast(tinted(waterColor(), u_Color));
        FragColor = vec4(col, u_FillOpacity);
        return;
    }
    if (!isHand && u_OutlineEnabled) {
        int iWidth = int(ceil(u_OutlineWidth));
        bool has = false;
        for (int ix = -iWidth; ix <= iWidth && !has; ix++) {
            for (int iy = -iWidth; iy <= iWidth && !has; iy++) {
                if (ix == 0 && iy == 0) continue;
                if (length(vec2(float(ix), float(iy))) > u_OutlineWidth) continue;
                vec2 nUv = clamp(uv + vec2(float(ix), float(iy)) * u_TexelSize, uvMin, uvMax);
                if (isHandPixel(nUv)) has = true;
            }
        }
        if (has) {
            vec3 col = applyContrast(tinted(waterColor(), u_Color));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }
    discard;
}
