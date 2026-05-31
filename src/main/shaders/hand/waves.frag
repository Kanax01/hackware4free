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

vec3 wavesColor(vec3 baseColor) {
    vec2 res = max(u_Resolution, vec2(1.0));
    vec2 uv  = (gl_FragCoord.xy - res * 0.5) / max(min(res.x, res.y), 1.0);
    uv *= u_Scale * 2.0;
    float t = u_Time * u_Speed;
    float v = 0.0;
    for (int i = 0; i < 4; i++) {
        float fi = float(i);
        vec2 c = vec2(sin(fi * 2.13) * 1.5, cos(fi * 1.87) * 1.5);
        float d = length(uv - c);
        v += sin(d * 6.0 - t * (1.0 + 0.3 * fi)) / (1.0 + d);
    }
    v *= 0.28;
    return baseColor * (0.5 + 0.65 * v);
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
        vec3 col = applyContrast(wavesColor(u_Color));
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
            vec3 col = applyContrast(wavesColor(u_Color));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }

    discard;
}