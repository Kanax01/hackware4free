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

vec4 textureRND2D(vec2 uv) {
    uv = floor(fract(uv) * 1000.0);
    float v = uv.x + uv.y * 1000.0;
    return fract(1e5 * sin(vec4(v * 0.01, (v + 200.0) * 0.01, (v + 1000.0) * 0.01, (v + 1001.0) * 0.01)));
}

float valueNoise2(vec2 p) {
    vec2 f = fract(p * 1000.0);
    vec4 r = textureRND2D(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(r.x, r.y, f.x), mix(r.z, r.w, f.x), f.y);
}

vec2 random2f(vec2 seed) {
    float rnd1 = fract(valueNoise2(seed * 1.337));
    float rnd2 = fract(valueNoise2(seed * 2.173));
    return vec2(rnd1, rnd2);
}

float rand(vec2 co) {
    return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453);
}

vec3 tile_color;
const float tile_height = 0.35;

float voronoi(vec2 x) {
    vec2 p = floor(x);
    vec2 f = fract(x);
    vec3 res = vec3(1.0);
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 b = vec2(i, j);
            vec2 r = b - f + random2f(p + b) - 0.5;
            float d = dot(r, r);
            if (d < res.x) {
                res.xyz = vec3(d, res.xy);
                tile_color = rand(p + b) < 0.5 ? vec3(0.77, 0.87, 0.9) : vec3(0.9);
            } else if (d < res.y) {
                res.yz = vec2(d, res.y);
            }
        }
    }
    return clamp(sqrt(max(res.y, 0.0)) - sqrt(max(res.x, 0.0)), 0.0, tile_height);
}

vec3 normal(vec2 p) {
    float d = 0.001;
    float d2 = 0.01;
    vec3 dx = vec3(d2, 0.0, voronoi(p + vec2(d2, 0.0))) - vec3(-d, 0.0, voronoi(p + vec2(-d, 0.0)));
    vec3 dy = vec3(0.0, d2, voronoi(p + vec2(0.0, d2))) - vec3(0.0, -d, voronoi(p + vec2(0.0, -d)));
    vec3 n = cross(dx, dy);
    float len = length(n);
    return len > 1e-6 ? n / len : vec3(0.0, 0.0, 1.0);
}

float hivePattern(vec2 fragCoord) {
    vec2 res = max(u_Resolution, vec2(1.0));
    vec2 p = vec2(sin((u_Time * u_Speed)), -cos((u_Time * u_Speed))) + (3.0 * fragCoord) / res.y;
    p *= u_Scale;
    float cell = voronoi(p);
    float light_intensity = 0.75 / tile_height;
    vec3 light = normalize(vec3(1.0, 0.1, 1.0)) * light_intensity;
    float shade = dot(light, normal(p)) + 0.5;
    vec3 color = vec3(shade * cell) * tile_color;
    float intensity = clamp(dot(color, vec3(0.299, 0.587, 0.114)), 0.0, 1.0);
    return applyContrast(intensity);
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    float pattern = hivePattern(v_TexCoord * u_Resolution);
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
