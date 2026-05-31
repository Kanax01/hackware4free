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

const float SG_PI = 3.14159;
float sgSig(float x) { return x/(1.0 + abs(x)); }
float sgIter(vec2 p, vec4 a, vec4 wt, vec4 ws, float t, float m, float stereo) {
    float wp = 0.2;
    vec4 phase = vec4(mod(t, wp), mod(t+wp*0.25, wp), mod(t+wp*0.5, wp), mod(t+wp*0.75, wp))/wp;
    float zoom = 1.0/(1.0 + 0.5*(p.x*p.x + p.y*p.y));
    vec4 scale = zoom*pow(vec4(2.0), -4.0*phase);
    vec4 ms = 0.5 - 0.5*cos(2.0*SG_PI*phase);
    vec4 pan = stereo/scale*(1.0-phase)*(1.0-phase);
    vec4 v = ms*sin(wt*(t+m) + (m+ws*scale)*((p.x+pan)*cos((t+m)*a) + p.y*sin((t+m)*a)));
    return sgSig(v.x+v.y+v.z+v.w+m);
}
vec3 sgScene(float gt, vec2 uv, vec4 a0, vec4 wt0, vec4 ws0, float blur) {
    float tm = mod(0.0411*gt, 1.0);
    tm = sin(2.0*SG_PI*tm*tm);
    float t = 0.04*gt + 0.05*tm;
    float stereo = sgSig(2.0*(sin(1.325*t*cos(0.5*t)) + sin(-0.7*t*sin(0.77*t))));
    uv += 0.5*sin(0.33*t)*vec2(cos(t), sin(t));
    float p0 = sgIter(uv, a0, wt0, ws0, t, 0.0, stereo);
    float p1 = sgIter(uv, a0, wt0, ws0, t, p0, stereo);
    float p2 = sgSig(p0/(p1+blur));
    float p3 = sgIter(uv, a0, wt0, ws0, t, p2, stereo);
    float p4 = sgSig(p3/(p2+blur));
    float p5 = sgIter(uv, a0, wt0, ws0, t, p4, stereo);
    float p6 = sgSig(p4/(p5+blur));
    float p7 = sgIter(uv, a0, wt0, ws0, t, p6, stereo);
    float p8 = sgSig(p4/(p2+blur));
    float p9 = sgSig(p8/(p7+blur));
    float p10 = sgIter(uv, a0, wt0, ws0, t, p8, stereo);
    float p11 = sgIter(uv, a0, wt0, ws0, t, p9, stereo);
    float p12 = sgSig(p11/(p10+blur));
    float p13 = sgIter(uv, a0, wt0, ws0, t, p12, stereo);
    vec3 accent = vec3(1.0, 0.2, 0.0);
    float r = sgSig(p0+p1+p5+p7+p10+p11+p13);
    float g = sgSig(p0-p1+p3+p7+p10+p11);
    float b = sgSig(p0+p1+p3+p5+p11+p13);
    vec3 c = max(vec3(0.0), 0.4 + 0.6*vec3(r,g,b));
    float eps = 0.4;
    float canary = min(abs(p1), abs(p2));
    canary = min(canary, abs(p5));
    canary = min(canary, abs(p7));
    canary = min(canary, abs(p10));
    float m = max(0.0, eps-canary)/eps;
    m = sgSig((m-0.5)*700.0/(1.0+10.0*blur))*0.5 + 0.5;
    vec3 m3 = m*(1.0-accent);
    c *= 0.8*(1.0-m3) + 0.3;
    return c;
}

vec3 sigmoidsColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    float s = min(res.x, res.y);
    vec2 uv = (2.0*gl_FragCoord.xy - res)/s;
    uv *= u_Scale;
    float blur = 0.5*(uv.x*uv.x + uv.y*uv.y);
    vec4 a0 = SG_PI*vec4(0.1, -0.11, 0.111, -0.1111);
    vec4 wt0 = 2.0*SG_PI*vec4(0.3);
    vec4 ws0 = 2.5*vec4(11., 13., 11., 5.);
    float t = 1100.0 + iTime;
    vec3 c = sgScene(t, uv, a0, wt0, ws0, blur);
    return c;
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
            FragColor = vec4(applyContrast(tinted(sigmoidsColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(sigmoidsColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
