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
in vec2 v_TexCoord;
out vec4 FragColor;

float applyContrast(float value) {
    return clamp((value - 0.5) * u_Contrast + 0.5, 0.0, 1.0);
}

vec3 applyContrastV(vec3 color) {
    return clamp((color - vec3(0.5)) * u_Contrast + vec3(0.5),
                 vec3(0.0), vec3(1.0));
}

vec3 applyPattern(vec3 baseColor, float intensity) {
    float factor = 0.6 + 0.4 * intensity;
    return baseColor * factor;
}

const mat2 FLOW_M = mat2(0.80, 0.60, -0.60, 0.80);

float flowNoise(vec2 p) {
    return sin(p.x) * sin(p.y);
}

float fbm4(vec2 p) {
    float f = 0.0;
    f += 0.5 * flowNoise(p); p = FLOW_M * p * 2.02;
    f += 0.25 * flowNoise(p); p = FLOW_M * p * 2.03;
    f += 0.125 * flowNoise(p); p = FLOW_M * p * 2.01;
    f += 0.0625 * flowNoise(p);
    return f / 0.9375;
}

float fbm6(vec2 p) {
    float f = 0.0;
    f += 0.5 * (0.5 + 0.5 * flowNoise(p)); p = FLOW_M * p * 2.02;
    f += 0.25 * (0.5 + 0.5 * flowNoise(p)); p = FLOW_M * p * 2.03;
    f += 0.125 * (0.5 + 0.5 * flowNoise(p)); p = FLOW_M * p * 2.01;
    f += 0.0625 * (0.5 + 0.5 * flowNoise(p)); p = FLOW_M * p * 2.04;
    f += 0.03125 * (0.5 + 0.5 * flowNoise(p)); p = FLOW_M * p * 2.01;
    f += 0.015625 * (0.5 + 0.5 * flowNoise(p));
    return f / 0.96875;
}

vec2 fbm4_2(vec2 p) {
    return vec2(fbm4(p), fbm4(p + vec2(7.8)));
}

vec2 fbm6_2(vec2 p) {
    return vec2(fbm6(p + vec2(16.8)), fbm6(p + vec2(11.5)));
}

float flowFunction(vec2 q, out vec4 ron) {
    q += 0.03 * sin(vec2(0.27, 0.23) * (u_Time * u_Speed) + length(q) * vec2(4.1, 4.3));
    vec2 o = fbm4_2(0.9 * q);
    o += 0.04 * sin(vec2(0.12, 0.14) * (u_Time * u_Speed) + length(o));
    vec2 n = fbm6_2(3.0 * o);
    ron = vec4(o, n);
    float f = 0.5 + 0.5 * fbm4(1.8 * q + 6.0 * n);
    return mix(f, f * f * f * 3.5, f * abs(n.x));
}

float flowPattern(vec2 fragCoord) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 p = (2.0 * fragCoord - resolution) / resolution.y;
    p *= u_Scale;
    vec4 on = vec4(0.0);
    float f = flowFunction(p, on);
    vec3 col = vec3(0.0);
    col = mix(vec3(0.9, 0.7, 0.1), vec3(0.1, 0.5, 0.05), f);
    col = mix(col, vec3(0.3, 0.3, 0.1), dot(on.zw, on.zw));
    col = mix(col, vec3(0.4, 0.3, 0.3), 0.2 + 0.5 * on.y * on.y);
    col = mix(col, vec3(0.7, 0.2, 0.1), 0.5 * smoothstep(1.2, 1.3, abs(on.z) + abs(on.w)));
    col = clamp(col * f * 2.0, 0.0, 1.0);
    vec3 lin = vec3(0.70, 0.90, 0.95) * (on.y * 0.5 + 0.5)
             + vec3(0.15, 0.10, 0.05) * clamp(0.3 + 0.7 * dot(normalize(vec3(on.xy, 1.0)), vec3(0.9, 0.2, -0.4)), 0.0, 1.0);
    col *= 1.2 * lin;
    col = 1.0 - col;
    col = 1.1 * col * col;
    float intensity = clamp(dot(col, vec3(0.299, 0.587, 0.114)), 0.0, 1.0);
    return applyContrast(intensity);
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    float pattern = flowPattern(v_TexCoord * u_Resolution);
    vec4 center = texture(u_Texture, uv);

    if (center.a > 0.0) {
        if (u_FillEnabled) {
            vec3 col = applyContrastV(applyPattern(center.rgb, pattern));
            FragColor = vec4(col, u_FillOpacity);
            return;
        }
        discard;
    }

    if (u_OutlineEnabled) {
        float maxAlpha = 0.0;
        vec3 outlineColor = vec3(0.0);
        int iWidth = int(ceil(u_OutlineWidth));
        for (int ix = -iWidth; ix <= iWidth; ix++) {
            for (int iy = -iWidth; iy <= iWidth; iy++) {
                if (ix == 0 && iy == 0) continue;
                if (length(vec2(float(ix), float(iy))) > u_OutlineWidth) continue;
                vec2 neighborUv = clamp(
                    uv + vec2(float(ix), float(iy)) * u_TexelSize,
                    uvMin, uvMax);
                vec4 s = texture(u_Texture, neighborUv);
                if (s.a > maxAlpha) {
                    maxAlpha = s.a;
                    outlineColor = s.rgb;
                }
            }
        }
        if (maxAlpha > 0.0) {
            vec3 col = applyContrastV(applyPattern(outlineColor, pattern));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }
    discard;
}
