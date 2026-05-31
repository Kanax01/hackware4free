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

float starField(vec2 position) {
    float t = (u_Time * u_Speed) / 100.0;
    float scale = max(abs(u_Scale), 0.001);
    vec2 center1 = vec2(0.5 - (sin(t)/100.0) + tan(2.0*position.y), 0.5 - (cos(t)/135.0));
    vec2 center2 = vec2(0.0 + (sin(t)/100.0), 1.0 + (cos(t)/135.0)) - tan(2.0*(1.0-position.y));
    vec2 center3 = vec2(1.0 - (sin(t)/100.0) + tan(2.0*(1.0-position.y)), 0.0 + (cos(t)/135.0));
    float dist1 = distance(position, center1);
    float dist2 = distance(position, center2);
    float dist3 = distance(position, center3);
    float val = (sin(3.14159*(dist1+t/50.0)*10.0) + cos(3.14159*(dist2+t/50.0)*10.0) + sin(3.14159*(dist3+t/50.0)*10.0)) / 3.0;
    val = 1.0 - abs(val);
    val = pow(max(val, 0.0), 500.0 / scale);
    return clamp(val, 0.0, 1.0);
}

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

float starsPattern(vec2 fragCoord) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 position = fragCoord / resolution;
    position.y = position.y * 0.5 + 0.25;
    position = mix(vec2(0.5), position, u_Scale);
    float w1 = starField(position);
    float w2 = starField(position + vec2(0.001, 0.001));
    float w3 = starField(position + vec2(-0.002, 0.002));
    float w4 = starField(position + vec2(-0.001, -0.001));
    vec3 col = vec3(w1 - w4*w1, w1 - w2*w1, w1 - w3*w1);
    float intensity = clamp(dot(col, vec3(0.299, 0.587, 0.114)), 0.0, 1.0);
    return applyContrast(intensity);
}

bool isHandPixel(vec2 uv) {
    return texture(u_Texture, uv).a > 0.0;
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    bool isHand = isHandPixel(uv);
    float pattern = starsPattern(v_TexCoord * u_Resolution);

    if (isHand && u_FillEnabled) {
        vec3 col = applyContrastV(applyPattern(u_Color, pattern));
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
            vec3 col = applyContrastV(applyPattern(u_Color, pattern));
            FragColor = vec4(col, u_OutlineOpacity);
            return;
        }
    }

    discard;
}
