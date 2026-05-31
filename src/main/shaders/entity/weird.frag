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

mat2 wdRot(float a) { float c = cos(a), s = sin(a); return mat2(c, -s, s, c); }
float wdMap(vec3 p, float t) {
    p.xz *= wdRot(t*0.4); p.xy *= wdRot(t*0.3);
    vec3 q = p*2.0 + t;
    return length(p + vec3(sin(t*0.7)))*log(length(p) + 1.0) + sin(q.x + sin(q.z + sin(q.y)))*5.5 - 1.0;
}

vec3 weirdColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    vec2 p = gl_FragCoord.xy/res.y - vec2(0.9, 0.5);
    p *= u_Scale;
    vec3 cl = vec3(0.0);
    float d = 0.9;
    for (int i = 0; i <= 5; i++) {
        vec3 pp = vec3(0, 0, 5.0) + normalize(vec3(p, -1.0))*d;
        float rz = wdMap(pp, iTime);
        float f = clamp((rz - wdMap(pp + 0.1, iTime))*0.5, -0.1, 1.0);
        vec3 l = vec3(0.1, 0.3, 0.4) + vec3(5.0, 2.5, 3.0)*f;
        cl = cl*l + (1.0 - smoothstep(0.0, 2.5, rz))*0.7*l;
        d += min(rz, 1.0);
    }
    return cl;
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
            FragColor = vec4(applyContrast(tinted(weirdColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(weirdColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
