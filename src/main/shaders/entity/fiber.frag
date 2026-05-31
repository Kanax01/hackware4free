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

vec3 fiberColor() {
    vec2 res = max(u_Resolution, vec2(1.0));
    vec2 R = res.xy;
    float T = u_Time * u_Speed;
    float t = 0.0, v;
    vec3 p, r = normalize(vec3((gl_FragCoord.xy * 2.0 - R.xy) * u_Scale, R.x));
    vec4 O = vec4(0.0);
    r.xy *= mat2(cos(T * 0.2 + vec4(0.0, 11.0, 33.0, 0.0)));
    for (int i = 0; i < 80; i++) {
        p = t * r;
        p.xy *= mat2(cos(p.z + vec4(0.0, 11.0, 33.0, 0.0)));
        p += vec3(vec2(0.02, sin(p.z * 0.1 + 5.0) * 0.42)
               * mat2(cos(20.0 * sin(T * 0.1 + length(vec3(p.xy, p.z + T * 0.2))) * 0.05 + vec4(0.0, 11.0, 33.0, 0.0))),
               T * 0.1);
        p.x -= T * 0.1;
        p = fract(p.zxy - 0.5) - 0.5;
        for (int j = 0; j < 10; j++) {
            p = abs(p.xzy);
            p *= 1.5;
            p.x -= 0.1;
        }
        v = abs(min(length(p.xz * 0.5 + p.x * 0.75), length(p.zy * 0.15 + p.y * 0.5)) + 0.04) / 200.0;
        t += v;
        O.rgb += exp(vec3(0.2, 0.4, 1.1) + vec3(0.9, 0.5, 0.5)
            * cos(6.28 * (sin(length(p * 0.02) + p.z + r * 0.05) + p.z * 0.4))) / max(v, 1e-6);
    }
    return (tanh(O / 3e7) * 35.0).rgb;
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
            FragColor = vec4(applyContrast(tinted(fiberColor(), center.rgb)), u_FillOpacity);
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
            FragColor = vec4(applyContrast(tinted(fiberColor(), outCol)), u_OutlineOpacity);
            return;
        }
    }
    discard;
}
