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

float ctNs;
float ctSFract(float x, float sm) {
    const float sf = 1.0;
    vec2 u = vec2(x, fwidth(x)*sf*sm);
    u.x = fract(u.x);
    u += (1.0 - 2.0*u)*step(u.y, u.x);
    return clamp(1.0 - u.x/u.y, 0.0, 1.0);
}
float ctSFloor(float x) { return x - ctSFract(x, 1.0); }
vec3 ctRotHue(vec3 p, float a) {
    vec2 cs = sin(vec2(1.570796, 0) + a);
    mat3 hr = mat3(0.299, 0.587, 0.114, 0.299, 0.587, 0.114, 0.299, 0.587, 0.114) +
              mat3(0.701, -0.587, -0.114, -0.299, 0.413, -0.114, -0.300, -0.588, 0.886) * cs.x +
              mat3(0.168, 0.330, -0.497, -0.328, 0.035, 0.292, 1.250, -1.050, -0.203) * cs.y;
    return clamp(p*hr, 0.0, 1.0);
}
vec3 ctHash33(vec3 p) {
    float n = sin(dot(p, vec3(7, 157, 113)));
    return fract(vec3(2097152, 262144, 32768)*n)*2.0 - 1.0;
}
float ctTetraNoise(in vec3 p) {
    vec3 i = floor(p + dot(p, vec3(1.0/3.0))); p -= i - dot(i, vec3(1.0/6.0));
    vec3 i1 = step(p.yzx, p), i2 = max(i1, 1.0 - i1.zxy); i1 = min(i1, 1.0 - i1.zxy);
    vec3 p1 = p - i1 + 1.0/6.0, p2 = p - i2 + 1.0/3.0, p3 = p - 0.5;
    vec4 v = max(0.5 - vec4(dot(p,p), dot(p1,p1), dot(p2,p2), dot(p3,p3)), 0.0);
    vec4 d = vec4(dot(p, ctHash33(i)), dot(p1, ctHash33(i+i1)), dot(p2, ctHash33(i+i2)), dot(p3, ctHash33(i+1.0)));
    return clamp(dot(d, v*v*v*8.0)*1.732 + 0.5, 0.0, 1.0);
}
float ctFunc(vec2 p, float iTime) {
    float n = ctTetraNoise(vec3(p.x*4.0, p.y*4.0, 0.0) - vec3(0, 0.25, 0.5)*iTime);
    float taper = 0.1 + dot(p, p*vec2(0.35, 1.0));
    n = max(n - taper, 0.0)/max(1.0 - taper, 0.0001);
    ctNs = n;
    const float palNum = 9.0;
    return n*0.25 + clamp(ctSFloor(n*(palNum - 0.001))/(palNum - 1.0), 0.0, 1.0)*0.75;
}

vec3 contourColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    vec2 u = (gl_FragCoord.xy - res*0.5)/res.y;
    u *= u_Scale;
    float f = ctFunc(u, iTime);
    float ssd = ctNs;
    vec2 e = vec2(1.5/res.y, 0);
    float fxl = ctFunc(u + e.xy, iTime);
    float fxr = ctFunc(u - e.xy, iTime);
    float fyt = ctFunc(u + e.yx, iTime);
    float fyb = ctFunc(u - e.yx, iTime);
    vec3 col = pow(min(vec3(1.5, 1, 1)*(f*0.7 + ssd*0.35), 1.0), vec3(1, 2.0, 10.0)*2.0) + 0.01;
    col = ctRotHue(col, -0.25 + 0.4*length(u));
    col *= max(1.0 - (abs(fxl - fxr) + abs(fyt - fyb))*5.0, 0.0);
    fxl = ctFunc(u + e.xy*1.5, iTime);
    fyt = ctFunc(u + e.yx*1.5, iTime);
    col += vec3(0.5, 0.7, 1.0)*(max(f - fyt, 0.0) + max(f - fxl, 0.0))*ssd*10.0;
    return sqrt(clamp(col, 0.0, 1.0));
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
            FragColor = vec4(applyContrast(tinted(contourColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(contourColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
