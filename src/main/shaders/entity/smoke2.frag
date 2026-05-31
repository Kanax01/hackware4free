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

vec3 smoke2Color() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float T = u_Time * u_Speed;
    vec4 o = vec4(0.0);
    float d = 0.0, a, e = 0.0, s = 0.0;
    vec2 u = (gl_FragCoord.xy + gl_FragCoord.xy - res.xy) / res.y;
    u *= u_Scale;
    float t = T;
    u += vec2(cos(t * 0.1) * 0.3, cos(t * 0.3) * 0.1);
    vec3 p;
    t = T * 4.0;
    for (int i = 0; i < 64; i++) {
        s = min(0.03 + 0.2 * abs(s), e = max(0.5 * e, 0.01));
        d += s;
        o += 1.0 / (s + e * 3.0);
        p = vec3(u * d, d + T);
        float orbDist = length(p - vec3(
            sin(sin(t * 0.2) + t * 0.4) * 6.0,
            1.0 + sin(sin(t * 0.5) + t * 0.2) * 4.0,
            12.0 + T + cos(t * 0.3) * 8.0));
        e = orbDist - 0.1;
        p.xy *= mat2(cos(0.1 * t + p.z / 8.0 + vec4(0.0, 33.0, 11.0, 0.0)));
        s = 4.0 - abs(p.y);
        for (a = 0.8; a < 32.0; a += a) {
            p += cos(0.7 * t + p.yzx) * 0.2;
            s -= abs(dot(sin(0.1 * t + p * a), vec3(0.6))) / a;
        }
    }
    return tanh(o / 10.0).rgb;
}

vec3 applyContrast(vec3 c) { return clamp((c - vec3(0.5)) * u_Contrast + vec3(0.5), vec3(0.0), vec3(1.0)); }
vec3 tinted(vec3 n, vec3 t) {
    if (u_Grayscale) { float g = dot(n, vec3(0.299, 0.587, 0.114)); return vec3(g) * t; }
    return n;
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);
    if (texture(u_MainDepth, uv).r < 0.999) discard;
    vec4 center = texture(u_Texture, uv);
    if (center.a > 0.0) {
        if (u_FillEnabled) {
            FragColor = vec4(applyContrast(tinted(smoke2Color(), center.rgb)), u_FillOpacity);
            return;
        }
        discard;
    }
    if (u_OutlineEnabled) {
        float maxA = 0.0;
        vec3 outCol = vec3(0.0);
        int iWidth = int(ceil(u_OutlineWidth));
        for (int ix = -iWidth; ix <= iWidth; ix++) {
            for (int iy = -iWidth; iy <= iWidth; iy++) {
                if (ix == 0 && iy == 0) continue;
                if (length(vec2(float(ix), float(iy))) > u_OutlineWidth) continue;
                vec2 nUv = clamp(uv + vec2(float(ix), float(iy)) * u_TexelSize, uvMin, uvMax);
                vec4 s = texture(u_Texture, nUv);
                if (s.a > maxA) { maxA = s.a; outCol = s.rgb; }
            }
        }
        if (maxA > 0.0) {
            FragColor = vec4(applyContrast(tinted(smoke2Color(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
