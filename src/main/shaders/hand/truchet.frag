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

float truchetHash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}
vec3 truchetColor(vec3 baseColor) {
    vec2 res = max(u_Resolution, vec2(1.0));
    vec2 uv  = gl_FragCoord.xy / max(min(res.x, res.y), 1.0) * u_Scale * 8.0;
    float t  = u_Time * u_Speed * 0.5;
    uv += vec2(t, t * 0.5);
    vec2 cell  = floor(uv);
    vec2 local = fract(uv);
    float h    = truchetHash(cell);
    vec2 p     = h > 0.5 ? vec2(local.x, 1.0 - local.y) : local;
    float d    = abs(min(length(p) - 0.5, length(p - vec2(1.0)) - 0.5));
    float line = 1.0 - smoothstep(0.0, 0.08, d);
    return baseColor * (0.2 + 0.85 * line);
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
        vec3 col = applyContrast(truchetColor(u_Color));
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
            vec3 col = applyContrast(truchetColor(u_Color));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }

    discard;
}