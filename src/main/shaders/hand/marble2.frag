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

vec3 marble2Color() {
    vec2 res = max(u_Resolution, vec2(1.0));
    vec2 uv = (2.0 * gl_FragCoord.xy - res.xy) / min(res.x, res.y);
    uv *= u_Scale;
    float t = u_Time * u_Speed;
    for (float i = 1.0; i < 10.0; i++) {
        uv.x += 0.6 / i * cos(i * 2.5 * uv.y + t);
        uv.y += 0.6 / i * cos(i * 1.5 * uv.x + t);
    }
    return vec3(0.1) / max(abs(sin(t - uv.y - uv.x)), 0.001);
}

vec3 applyContrast(vec3 c) { return clamp((c - vec3(0.5)) * u_Contrast + vec3(0.5), vec3(0.0), vec3(1.0)); }
vec3 tinted(vec3 n, vec3 t) {
    if (u_Grayscale) { float g = dot(n, vec3(0.299, 0.587, 0.114)); return vec3(g) * t; }
    return n;
}
bool isHandPixel(vec2 uv) { return texture(u_Texture, uv).a > 0.0; }

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);
    bool isHand = isHandPixel(uv);
    if (isHand && u_FillEnabled) {
        FragColor = vec4(applyContrast(tinted(marble2Color(), u_Color)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(marble2Color(), u_Color)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
