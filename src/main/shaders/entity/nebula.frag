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

const float NB_HSC1 = 443.8975;
const vec3 NB_HSC3 = vec3(0.1031, 0.1030, 0.0973);
float nbPolyDist(vec2 p, float radius, float angleOffset, int sideCount) {
    float a = atan(p.x, p.y) + angleOffset;
    float b = 6.28319/float(sideCount);
    return cos(floor(0.5 + a/b)*b - a)*length(p) - radius;
}
float nbHash11(float p) {
    vec3 p3 = fract(vec3(p)*NB_HSC1);
    p3 += dot(p3, p3.yzx + 19.19);
    return fract((p3.x + p3.y)*p3.z);
}
vec2 nbHash21(float p) {
    vec3 p3 = fract(vec3(p)*NB_HSC3);
    p3 += dot(p3, p3.yzx + 19.19);
    return fract(vec2((p3.x + p3.y)*p3.z, (p3.x + p3.z)*p3.y));
}

vec3 nebulaColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    vec2 uv = vec2(0.5) - (gl_FragCoord.xy/res);
    uv.x *= res.x/res.y;
    uv *= u_Scale;
    float accum = 0.0;
    for (int i = 0; i < 40; i++) {
        float fi = float(i);
        float thisYOffset = mod(nbHash11(fi*0.017)*(iTime + 19.0)*0.2, 4.0) - 2.0;
        vec2 center = (nbHash21(fi)*2.0 - 1.0)*vec2(1.1, 1.0) - vec2(0.0, thisYOffset);
        float radius = 0.5;
        vec2 offset = uv - center;
        float twistFactor = (nbHash11(fi*0.0347)*2.0 - 1.0)*1.9;
        float rotation = 0.1 + iTime*0.2 + sin(iTime*0.1)*0.9 + (length(offset)/radius)*twistFactor;
        accum += pow(smoothstep(radius, 0.0, nbPolyDist(uv - center, 0.1 + nbHash11(fi*2.3)*0.2, rotation, 5) + 0.1), 3.0);
    }
    vec3 subColor = vec3(0.4, 0.8, 0.2);
    vec3 addColor = vec3(0.3, 0.2, 0.1);
    return vec3(1.0) - accum*subColor + addColor;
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
            FragColor = vec4(applyContrast(tinted(nebulaColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(nebulaColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
