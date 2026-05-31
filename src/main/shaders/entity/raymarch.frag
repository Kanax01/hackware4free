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

float rmHeightMap(in vec2 p) {
    p *= 3.0;
    vec2 h = vec2(p.x + p.y*0.57735, p.y*1.1547);
    vec2 fh = floor(h);
    vec2 f = h - fh; h = fh;
    float c = fract((h.x + h.y)/3.0);
    h = c<0.666 ? c<0.333 ? h : h + 1.0 : h + step(f.yx, f);
    p -= vec2(h.x - h.y*0.5, h.y*0.8660254);
    c = fract(cos(dot(h, vec2(41,289)))*43758.5453);
    p -= p*step(c, 0.5)*2.0;
    p -= vec2(-1, 0);
    c = dot(p, p);
    p -= vec2(1.5, 0.8660254);
    c = min(c, dot(p, p));
    p -= vec2(0, -1.73205);
    c = min(c, dot(p, p));
    return sqrt(c);
}
float rmMap(vec3 p) {
    float c = rmHeightMap(p.xy);
    c = cos(c*6.2831589) + cos(c*6.2831589*2.0);
    c = clamp(c*0.6 + 0.5, 0.0, 1.0);
    return 1.0 - p.z - c*0.025;
}
vec3 rmGetNormal(vec3 p, out float edge) {
    vec2 e = vec2(0.005, 0);
    float d1 = rmMap(p+e.xyy), d2 = rmMap(p-e.xyy);
    float d3 = rmMap(p+e.yxy), d4 = rmMap(p-e.yxy);
    float d5 = rmMap(p+e.yyx), d6 = rmMap(p-e.yyx);
    float d = rmMap(p)*2.0;
    edge = abs(d1+d2-d) + abs(d3+d4-d) + abs(d5+d6-d);
    edge = smoothstep(0.0, 1.0, sqrt(edge/e.x*2.0));
    return normalize(vec3(d1-d2, d3-d4, d5-d6));
}
float rmN3D(vec3 p) {
    const vec3 s = vec3(7,157,113);
    vec3 ip = floor(p); p -= ip;
    vec4 h = vec4(0., s.yz, s.y+s.z) + dot(ip, s);
    p = p*p*(3.0 - 2.0*p);
    h = mix(fract(sin(mod(h, 6.2831589))*43758.5453),
            fract(sin(mod(h+s.x, 6.2831589))*43758.5453), p.x);
    h.xy = mix(h.xz, h.yw, p.y);
    return mix(h.x, h.y, p.z);
}
vec3 rmEnv(vec3 rd, float t) {
    vec3 sRd = rd;
    rd.xy -= t*0.25; rd *= 3.0;
    float c = rmN3D(rd)*0.57 + rmN3D(rd*2.0)*0.28 + rmN3D(rd*4.0)*0.15;
    c = smoothstep(0.4, 1.0, c);
    vec3 col = vec3(c, c*c, c*c*c*c);
    return mix(col, col.yzx, sRd*0.25 + 0.25);
}

vec3 raymarchColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float iTime = u_Time * u_Speed;
    vec2 frag = gl_FragCoord.xy;
    vec3 rd = normalize(vec3(2.0*frag - res, res.y));
    rd.xy *= u_Scale;
    float tm = iTime * 0.5;
    vec2 a = sin(vec2(1.570796, 0) + sin(tm*0.25)*0.3);
    rd.xy = mat2(a, -a.y, a.x)*rd.xy;
    vec3 ro = vec3(tm, cos(tm*0.25), 0.0);
    vec3 lp = ro + vec3(cos(tm*0.5)*0.5, sin(tm*0.5)*0.5, -0.5);
    float d, t = 0.0;
    for (int j = 0; j < 32; j++) {
        d = rmMap(ro + rd*t);
        t += d*0.7;
        if (d < 0.001) break;
    }
    float edge;
    vec3 sp = ro + rd*t;
    vec3 sn = rmGetNormal(sp, edge);
    vec3 ld = lp - sp;
    float c = rmHeightMap(sp.xy);
    vec3 fold = cos(vec3(1, 2, 4)*c*6.2831589);
    float c2 = rmHeightMap((sp.xy + sp.z*0.025)*6.0);
    c2 = clamp(cos(c2*6.2831589*3.0) + 0.5, 0.0, 1.0);
    vec3 oC = vec3(1);
    if (fold.x > 0.0) oC = vec3(1, 0.05, 0.1)*c2;
    if (fold.x < 0.05 && fold.y < 0.0) oC = vec3(1, 0.7, 0.45)*(c2*0.25 + 0.75);
    else if (fold.x < 0.0) oC = vec3(1, 0.8, 0.4)*c2;
    float lDist = max(length(ld), 0.001);
    float atten = 1.0/(1.0 + lDist*0.125);
    ld /= lDist;
    float diff = max(dot(ld, sn), 0.0);
    float spec = pow(max(dot(reflect(-ld, sn), -rd), 0.0), 16.0);
    float fre = pow(clamp(dot(sn, rd) + 1.0, 0.0, 1.0), 3.0);
    vec3 col = oC*(diff + 0.5) + vec3(1.0, 0.7, 0.4)*spec*2.0 + vec3(0.4, 0.7, 1.0)*fre;
    col += (oC*0.5 + 0.5)*rmEnv(reflect(rd, sn), iTime)*6.0;
    col *= 1.0 - edge*0.85;
    col *= atten;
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
            FragColor = vec4(applyContrast(tinted(raymarchColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(raymarchColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
