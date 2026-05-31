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

vec3 marbleColor(vec3 baseColor) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 uv = (2.0 * gl_FragCoord.xy - resolution.xy)
             / max(min(resolution.x, resolution.y), 1.0);
    uv *= u_Scale;
    float time = u_Time * u_Speed;

    for (float i = 1.0; i < 6.0; i++) {
        uv.x += 0.5 / i * cos(i * 2.0 * uv.y + time);
        uv.y += 0.5 / i * cos(i * 1.5 * uv.x + time);
    }

    float wave = abs(sin(time - uv.y - uv.x)) + 0.15;
    return baseColor / wave;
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
            vec3 col = applyContrast(marbleColor(center.rgb));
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
            vec3 col = applyContrast(marbleColor(outlineColor));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }

    discard;
}
