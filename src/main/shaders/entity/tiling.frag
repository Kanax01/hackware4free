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

const float TL_PI = 3.14159;
const float TL_TWO_PI = 6.283185;
float tlPolyDF(vec2 p, int N) {
    float a = atan(p.y, p.x) + TL_PI*0.5;
    float r = TL_TWO_PI/float(N);
    return cos(floor(0.5 + a/r)*r - a)*length(p);
}
float tlMap(float v, float a, float b, float c, float d) { return c + (d - c)*((v - a)/(b - a)); }
float tlMapCap(float v, float a, float b, float c, float d) {
    float x = tlMap(v, a, b, c, d);
    x = max(min(c, d), x); x = min(max(c, d), x);
    return x;
}
mat2 tlRot(float a) { return mat2(cos(a), -sin(a), sin(a), cos(a)); }
float tlMinAngDiff(float a, float b) {
    a = mod(a, TL_TWO_PI); if (a > TL_PI) a -= TL_TWO_PI;
    b = mod(b, TL_TWO_PI); if (b > TL_PI) b -= TL_TWO_PI;
    float d = abs(a - b);
    return min(d, TL_TWO_PI - d);
}

vec3 tilingColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    float t = u_Time * u_Speed;
    vec2 st = gl_FragCoord.xy/res;
    st.x *= res.x/res.y;
    st *= u_Scale;
    float divisions = 4.0;
    vec2 mst = st * divisions;
    float cellx = floor(mst.x);
    float celly = floor(mst.y);
    mst = mod(mst, 1.0);
    float tt = t - (sin(cellx*0.3) + cos(celly*0.3))*0.5;
    float squareProgress = mod(tt*0.3, 1.0);
    float squareEntryProgress = tlMapCap(squareProgress, 0.0, 0.6, 0.0, 1.0);
    float squareExitProgress = tlMapCap(squareProgress, 0.9, 0.999, 0.0, 1.0);
    squareExitProgress = pow(squareExitProgress, 3.0);
    float borderProgress = tlMapCap(squareEntryProgress, 0.0, 0.55, 0.0, 1.0);
    borderProgress = pow(borderProgress, 1.5);
    float fillProgress = tlMapCap(squareEntryProgress, 0.4, 0.9, 0.0, 1.0);
    fillProgress = pow(fillProgress, 4.0);
    mst = mst*2.0 - 1.0;
    mst = tlRot(cellx*TL_PI*0.5 + celly*TL_PI*0.5 + TL_PI*0.25)*mst;
    float d = tlPolyDF(mst, 4);
    float r = tlMap(squareExitProgress, 0.0, 1.0, 0.7, 0.0);
    float innerCut = tlMap(fillProgress, 0.0, 1.0, 0.9, 0.0001);
    float buf = 1.01;
    float shape = smoothstep(r*buf, r, d) - smoothstep(r*innerCut, r*innerCut/buf, d);
    float sta = atan(mst.y, mst.x);
    float targetAngle = tlMap(borderProgress, 0.0, 1.0, 0.0, TL_PI) + TL_PI*0.251;
    float adiff = tlMinAngDiff(sta, targetAngle);
    float arange = tlMap(borderProgress, 0.0, 1.0, 0.0, TL_PI);
    float amask = 1.0 - smoothstep(arange, arange, adiff);
    shape *= amask;
    return vec3(shape) * (vec3(1.0 - st.x, st.y, st.y) + vec3(0.2));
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
            FragColor = vec4(applyContrast(tinted(tilingColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(tilingColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
