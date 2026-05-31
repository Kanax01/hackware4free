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

float squaresPattern(vec2 fragCoord) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    float aspect = resolution.y / max(resolution.x, 1.0);
    vec2 uv = fragCoord / resolution.x;
    uv -= vec2(0.5, 0.5 * aspect);
    uv *= u_Scale;
    float rot = radians(45.0);
    mat2 m = mat2(cos(rot), -sin(rot), sin(rot), cos(rot));
    uv = m * uv;
    uv += vec2(0.5, 0.5 * aspect);
    uv.y += 0.5 * (1.0 - aspect);
    vec2 pos = 10.0 * uv;
    vec2 rep = fract(pos);
    float dist = 2.0 * min(min(rep.x, 1.0 - rep.x), min(rep.y, 1.0 - rep.y));
    float squareDist = length((floor(pos) + vec2(0.5)) - vec2(5.0));
    float edge = ((u_Time * u_Speed) - squareDist * 0.5) * 0.5;
    edge = 2.0 * fract(edge * 0.5);
    float value = fract(dist * 2.0);
    value = mix(value, 1.0 - value, step(1.0, edge));
    edge = pow(abs(1.0 - edge), 2.0);
    value = smoothstep(edge - 0.05, edge, 0.95 * value);
    value += squareDist * 0.1;
    return applyContrast(clamp(value, 0.0, 1.0));
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    float pattern = squaresPattern(v_TexCoord * u_Resolution);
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
