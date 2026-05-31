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

float v2GF;
float v2SFract(float x, float sm) {
    const float sf = 0.5;
    vec2 u = vec2(x, fwidth(x)*sf*sm);
    u.x = fract(u.x);
    u += (1.0 - 2.0*u)*step(u.y, u.x);
    return clamp(1.0 - u.x/u.y, 0.0, 1.0);
}
float v2SFloor(float x) { return x - v2SFract(x, 1.0); }
vec3 v2RotHue(vec3 p, float a) {
    vec2 cs = sin(vec2(1.570796, 0) + a);
    mat3 hr = mat3(0.299, 0.587, 0.114, 0.299, 0.587, 0.114, 0.299, 0.587, 0.114) +
              mat3(0.701, -0.587, -0.114, -0.299, 0.413, -0.114, -0.300, -0.588, 0.886) * cs.x +
              mat3(0.168, 0.330, -0.497, -0.328, 0.035, 0.292, 1.250, -1.050, -0.203) * cs.y;
    return clamp(p*hr, 0.0, 1.0);
}
vec2 v2Hash22(vec2 p, float iTime) {
    float n = sin(dot(p, vec2(41, 289)));
    p = fract(vec2(2097152, 262144)*n);
    return cos(p*6.283 + iTime)*0.5;
}
vec3 v2Hash33(vec3 p) {
    float n = sin(dot(p, vec3(7, 157, 113)));
    return fract(vec3(2097152, 262144, 32768)*n)*2.0 - 1.0;
}
float v2TetraNoise(in vec3 p) {
    vec3 i = floor(p + dot(p, vec3(0.333333))); p -= i - dot(i, vec3(0.166666));
    vec3 i1 = step(p.yzx, p), i2 = max(i1, 1.0-i1.zxy); i1 = min(i1, 1.0-i1.zxy);
    vec3 p1 = p - i1 + 0.166666, p2 = p - i2 + 0.333333, p3 = p - 0.5;
    vec4 v = max(0.5 - vec4(dot(p,p), dot(p1,p1), dot(p2,p2), dot(p3,p3)), 0.0);
    vec4 d = vec4(dot(p, v2Hash33(i)), dot(p1, v2Hash33(i+i1)), dot(p2, v2Hash33(i+i2)), dot(p3, v2Hash33(i+1.0)));
    return clamp(dot(d, v*v*v*8.0)*1.732 + 0.5, 0.0, 1.0);
}
float v2SmoothVoronoi(vec2 p, float falloff, float iTime) {
    vec2 ip = floor(p); p -= ip;
    float d = 1.0, res = 0.0;
    for (int i = -1; i <= 2; i++) {
        for (int j = -1; j <= 2; j++) {
            vec2 b = vec2(i, j);
            vec2 v = b - p + v2Hash22(ip + b, iTime);
            d = max(dot(v, v), 1e-8);
            res += 1.0/pow(d, falloff);
        }
    }
    return pow(1.0/res, 0.5/falloff);
}
float v2Func2D(vec2 p, float iTime) {
    return v2SmoothVoronoi(p*2.0, 4.0, iTime)*0.66 + v2SmoothVoronoi(p*6.0, 4.0, iTime)*0.34;
}
float v2Func(vec2 p, float iTime, vec2 res) {
    float f = v2Func2D(p, iTime);
    vec2 e = vec2(8.0/res.y, 0);
    float fxr = v2Func2D(p - e.xy, iTime);
    float fyb = v2Func2D(p - e.yx, iTime);
    v2GF = length(f - vec2(fxr, fyb));
    const float palNum = 12.0;
    return v2SFract(f*palNum, 4.0);
}
vec3 v2Env(vec3 rd) {
    float c = v2TetraNoise(rd*3.0)*0.57 + v2TetraNoise(rd*6.0)*0.28 + v2TetraNoise(rd*12.0)*0.15;
    c = smoothstep(0.4, 1.0, c);
    vec3 col = vec3(c*c*c, c*c, c);
    return mix(col, col.zxy, rd*0.25 + 0.25);
}

vec3 voronoi2Color() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    vec2 u = (gl_FragCoord.xy - res*0.5)/res.y;
    u *= u_Scale;
    float f = v2Func(u, iTime, res);
    float ssd = v2Func2D(u, iTime);
    vec2 e = vec2(2.0/450.0, 0);
    float fxl = v2Func(u + e.xy*1.5, iTime, res);
    float fxr = v2Func(u - e.xy, iTime, res);
    float fyt = v2Func(u + e.yx*1.5, iTime, res);
    float fyb = v2Func(u - e.yx, iTime, res);
    vec3 col = vec3(0.5);
    const float palNum2 = 12.0;
    float fi = (1.0 - clamp(v2SFloor(ssd*palNum2)/(palNum2 - 1.0), 0.0, 1.0));
    fi = mod(fi, 4.0/12.0);
    if (fi > 3.0/12.0) col *= 0.25;
    else if (fi > 2.0/12.0) {
        col *= vec3(1, 0.18, 0.28);
        col = v2RotHue(col, mod(iTime*0.25, 6.2831853) + length(u*vec2(2.5, 4.5)));
    }
    vec3 u3 = vec3(u, f);
    col = min(col*0.8 + v2TetraNoise(u3*128.0)*0.4, 1.0);
    col += vec3(0.5, 0.7, 1.0)*(max(f - fyt, 0.0) + max(f - fxl, 0.0))*ssd*2.0;
    vec3 rd = normalize(vec3(u, 1.0));
    vec3 n = normalize(vec3(0, 0, -1) + vec3(fxr - fxl, fyb - fyt, 0)/e.x/1.4*0.01);
    vec3 ld = vec3(0.25, 0.25, -1.0) - vec3(u, 0);
    float dist = length(ld);
    float atten = 1.0/(1.0 + dist*dist*0.25);
    ld /= dist;
    float diff = max(dot(ld, n), 0.0);
    diff = pow(diff, 4.0)*0.66 + pow(diff, 8.0)*0.34;
    float spec = pow(max(dot(reflect(ld, n), rd), 0.0), 8.0);
    float fres = pow(clamp(dot(rd, n) + 1.0, 0.0, 1.0), 3.0);
    col = col*(diff*2.0 + 0.125) + vec3(1, 0.7, 0.3)*spec*2.0 + vec3(0.25, 0.5, 1.0)*fres*2.0;
    col += (col*0.65 + 0.35)*v2Env(reflect(rd, vec3(0, 0, -1)*0.25 + n*0.75))*2.0;
    col *= atten*(vec3(f, pow(f, 1.1), pow(f, 1.2))*0.85 + 0.15);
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
            FragColor = vec4(applyContrast(tinted(voronoi2Color(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(voronoi2Color(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
