#version 330 core
uniform sampler2D u_Texture;
uniform vec2 u_TexelSize;
uniform float u_OutlineWidth;
uniform float u_FillOpacity;
uniform float u_OutlineOpacity;
uniform vec3 u_Color;
uniform bool u_FillEnabled;
uniform bool u_OutlineEnabled;
uniform float u_Time;
uniform float u_Scale;
uniform float u_Contrast;
uniform float u_Speed;
uniform vec2 u_Resolution;
in vec2 v_TexCoord;
out vec4 FragColor;

vec3 whirlColor(vec3 baseColor) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 uv = (2.0 * gl_FragCoord.xy - resolution.xy)
             / max(min(resolution.x, resolution.y), 1.0);
    uv *= u_Scale;
    float time = u_Time * u_Speed;

    float angle = atan(uv.y, uv.x);
    float radius = length(uv);

    float twist = sin(radius * 10.0 - angle * 5.0 + time * 3.0);
    float ring = sin(radius * 8.0 - time * 2.0) * 0.5 + 0.5;

    float pattern = twist * 0.5 + ring * 0.5;
    vec3 col = baseColor * (0.4 + 0.6 * pattern);

    float highlight = pow(max(0.0, sin(angle * 3.0 + time * 4.0)), 4.0) * 0.3;
    col += baseColor * highlight;

    return col;
}

vec3 applyContrast(vec3 color) {
    return clamp((color - vec3(0.5)) * u_Contrast + vec3(0.5),
                 vec3(0.0), vec3(1.0));
}

bool isHandPixel(vec2 uv) {
    return texture(u_Texture, uv).a > 0.0;
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    bool isHand = isHandPixel(uv);

    if (isHand && u_FillEnabled) {
        vec3 col = applyContrast(whirlColor(u_Color));
        FragColor = vec4(col, u_FillOpacity);
        return;
    }

    if (!isHand && u_OutlineEnabled) {
        int iWidth = int(ceil(u_OutlineWidth));
        bool hasHandNeighbor = false;
        for (int ix = -iWidth; ix <= iWidth && !hasHandNeighbor; ix++) {
            for (int iy = -iWidth; iy <= iWidth && !hasHandNeighbor; iy++) {
                if (ix == 0 && iy == 0) continue;
                if (length(vec2(float(ix), float(iy))) > u_OutlineWidth) continue;
                vec2 neighborUv = clamp(
                    uv + vec2(float(ix), float(iy)) * u_TexelSize,
                    uvMin, uvMax);
                if (isHandPixel(neighborUv)) hasHandNeighbor = true;
            }
        }
        if (hasHandNeighbor) {
            vec3 col = applyContrast(whirlColor(u_Color));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }

    discard;
}
