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

float veinsHash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}
float veinsNoise(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(veinsHash(i),                veinsHash(i + vec2(1.0, 0.0)), f.x),
               mix(veinsHash(i + vec2(0.0, 1.0)), veinsHash(i + vec2(1.0)),    f.x), f.y);
}
vec3 veinsColor(vec3 baseColor) {
    vec2 res = max(u_Resolution, vec2(1.0));
    vec2 uv  = (gl_FragCoord.xy - res * 0.5) / max(min(res.x, res.y), 1.0);
    uv *= u_Scale * 3.0;
    float t = u_Time * u_Speed * 0.3;
    float n = 0.0, amp = 0.5;
    for (int i = 0; i < 4; i++) {
        n += amp * veinsNoise(uv + vec2(t, -t * 0.6));
        uv *= 2.0;
        amp *= 0.5;
    }
    float v = 1.0 - abs(2.0 * n - 1.0);
    v = pow(v, 3.0);
    return baseColor * (0.15 + 1.6 * v);
}

vec3 applyContrast(vec3 color) {
    return clamp((color - vec3(0.5)) * u_Contrast + vec3(0.5),
                 vec3(0.0), vec3(1.0));
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    vec4 center = texture(u_Texture, uv);

    if (center.a > 0.0) {
        if (u_FillEnabled) {
            vec3 col = applyContrast(veinsColor(center.rgb));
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
            vec3 col = applyContrast(veinsColor(outlineColor));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }

    discard;
}