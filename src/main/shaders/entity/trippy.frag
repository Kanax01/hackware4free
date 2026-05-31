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

vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.0, 2.0/3.0, 1.0/3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

vec3 trippyColor(vec3 baseColor) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 uv = (2.0 * gl_FragCoord.xy - resolution.xy)
             / max(min(resolution.x, resolution.y), 1.0);
    uv *= u_Scale;
    float time = u_Time * u_Speed;

    float wave1 = sin(uv.x * 4.0 + time) * cos(uv.y * 3.0 - time * 0.7);
    float wave2 = sin(uv.y * 5.0 + time * 1.3) * cos(uv.x * 2.0 + time * 0.5);
    float wave3 = sin(length(uv) * 6.0 - time * 2.0);

    float hueShift = (wave1 + wave2 + wave3) * 0.15 + time * 0.1;

    float baseLum = dot(baseColor, vec3(0.299, 0.587, 0.114));
    float baseHue = fract(hueShift);
    vec3 rainbow = hsv2rgb(vec3(baseHue, 0.8, baseLum * 1.5 + 0.3));

    return mix(baseColor, rainbow, 0.75);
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
            vec3 col = applyContrast(trippyColor(center.rgb));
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
            vec3 col = applyContrast(trippyColor(outlineColor));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }

    discard;
}
