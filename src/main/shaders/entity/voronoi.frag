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

vec2 hash22(vec2 p) {
    float n = sin(dot(p, vec2(41.0, 289.0)));
    p = fract(vec2(2097152.0, 262144.0) * n);
    return cos(p * 6.283 + (u_Time * u_Speed)) * 0.5;
}

float smoothVoronoi(vec2 p, float falloff) {
    vec2 ip = floor(p);
    vec2 fp = fract(p);
    float res = 0.0;
    for (int j = -1; j <= 2; j++) {
        for (int i = -1; i <= 2; i++) {
            vec2 b = vec2(i, j);
            vec2 r = b - fp + hash22(ip + b);
            float d = max(dot(r, r), 1e-4);
            res += 1.0 / pow(d, falloff);
        }
    }
    return pow(1.0 / max(res, 1e-6), 0.5 / max(falloff, 1e-6));
}

float voronoiPattern(vec2 fragCoord) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 uv = (fragCoord - 0.5 * resolution) / resolution.y;
    uv *= u_Scale;
    float value = smoothVoronoi(uv * 2.0, 4.0) * 0.66 + smoothVoronoi(uv * 6.0, 4.0) * 0.34;
    float freq = 12.0;
    float smoothFactor = resolution.y * 0.0125;
    float gradient = length(vec2(value - smoothVoronoi(uv - vec2(0.001, 0.0), 4.0),
                                  value - smoothVoronoi(uv - vec2(0.0, 0.001), 4.0))) / 0.001;
    gradient = 1.0 / max(gradient, 0.001);
    float contour = clamp(cos(value * freq * 3.14159 * 2.0) * gradient * smoothFactor, 0.0, 1.0);
    return applyContrast(contour);
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    float pattern = voronoiPattern(v_TexCoord * u_Resolution);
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
