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

const mat2 WP_M = mat2(0.80, 0.60, -0.60, 0.80);
float wpHash(vec2 p) {
    float h = dot(p, vec2(127.1, 311.7));
    return -1.0 + 2.0*fract(sin(h)*43758.5453123);
}
float wpNoise(in vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f*f*(3.0 - 2.0*f);
    return mix(mix(wpHash(i + vec2(0,0)), wpHash(i + vec2(1,0)), u.x),
               mix(wpHash(i + vec2(0,1)), wpHash(i + vec2(1,1)), u.x), u.y);
}
float wpFbm(vec2 p) {
    float f = 0.0;
    f += 0.5000*wpNoise(p); p = WP_M*p*2.02;
    f += 0.2500*wpNoise(p); p = WP_M*p*2.03;
    f += 0.1250*wpNoise(p); p = WP_M*p*2.01;
    f += 0.0625*wpNoise(p);
    return f/0.9375;
}
vec2 wpFbm2(in vec2 p) { return vec2(wpFbm(p.xy), wpFbm(p.yx)); }
vec3 wpMap(vec2 p, float iTime) {
    p *= 0.7;
    float f = dot(wpFbm2(1.0*(0.05*iTime + p + wpFbm2(-0.05*iTime + 2.0*(p + wpFbm2(4.0*p))))), vec2(1.0, -1.0));
    float bl = smoothstep(-0.8, 0.8, f);
    float ti = smoothstep(-1.0, 1.0, wpFbm(p));
    return mix(mix(vec3(0.50, 0.00, 0.00), vec3(1.00, 0.75, 0.35), ti), vec3(0.00, 0.00, 0.02), bl);
}

vec3 warpColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    vec2 p = (-res + 2.0*gl_FragCoord.xy)/res.y;
    p *= u_Scale;
    float e = 0.0045;
    vec3 colc = wpMap(p, iTime); float gc = dot(colc, vec3(0.333));
    vec3 cola = wpMap(p + vec2(e, 0.0), iTime); float ga = dot(cola, vec3(0.333));
    vec3 colb = wpMap(p + vec2(0.0, e), iTime); float gb = dot(colb, vec3(0.333));
    vec3 nor = normalize(vec3(ga-gc, e, gb-gc));
    vec3 col = colc;
    col += vec3(1.0, 0.7, 0.6)*8.0*abs(2.0*gc - ga - gb);
    col *= 1.0 + 0.2*nor.y*nor.y;
    col += 0.05*nor.y*nor.y*nor.y;
    return col;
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
            FragColor = vec4(applyContrast(tinted(warpColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(warpColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
