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

mat2 rotP(float a) { float c = cos(a), s = sin(a); return mat2(c, s, -s, c); }
vec2 pmodP(vec2 p, float r) {
    const float PI = 3.14159265359;
    float a = atan(p.x, p.y) + PI / r;
    float n = 6.28318530718 / r;
    a = floor(a / n) * n;
    return p * rotP(-a);
}
float boxP(vec3 p, vec3 b) { vec3 d = abs(p) - b; return min(max(d.x, max(d.y, d.z)), 0.0) + length(max(d, 0.0)); }
float ifsBoxP(vec3 p, float t) {
    for (int i = 0; i < 5; i++) {
        p = abs(p) - 1.0;
        p.xy *= rotP(t * 0.3);
        p.xz *= rotP(t * 0.1);
    }
    p.xz *= rotP(t);
    return boxP(p, vec3(0.4, 0.8, 0.3));
}
float mapP(vec3 p, float t) {
    vec3 p1 = p;
    p1.x = mod(p1.x - 5.0, 10.0) - 5.0;
    p1.y = mod(p1.y - 5.0, 10.0) - 5.0;
    p1.z = mod(p1.z, 16.0) - 8.0;
    p1.xy = pmodP(p1.xy, 5.0);
    return ifsBoxP(p1, t);
}

vec3 phantomColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    vec2 p = (gl_FragCoord.xy * 2.0 - res.xy) / min(res.x, res.y);
    p *= u_Scale;
    vec3 cPos = vec3(0.0, 0.0, -3.0 * iTime);
    vec3 cDir = normalize(vec3(0.0, 0.0, -1.0));
    vec3 cUp = vec3(sin(iTime), 1.0, 0.0);
    vec3 cSide = cross(cDir, cUp);
    vec3 ray = normalize(cSide * p.x + cUp * p.y + cDir);
    float acc = 0.0, acc2 = 0.0, t = 0.0;
    for (int i = 0; i < 99; i++) {
        vec3 pos = cPos + ray * t;
        float dist = mapP(pos, iTime);
        dist = max(abs(dist), 0.02);
        float a = exp(-dist * 3.0);
        if (mod(length(pos) + 24.0 * iTime, 30.0) < 3.0) { a *= 2.0; acc2 += a; }
        acc += a;
        t += dist * 0.5;
    }
    return vec3(acc * 0.01, acc * 0.011 + acc2 * 0.002, acc * 0.012 + acc2 * 0.005);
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
            FragColor = vec4(applyContrast(tinted(phantomColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(phantomColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
