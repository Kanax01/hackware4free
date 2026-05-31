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
uniform float u_Speed;
uniform vec3 u_GradientColorA;
uniform vec3 u_GradientColorB;
uniform float u_GradientSteps;       // 0 or 1 = smooth, >=2 = N stepped bands
uniform float u_GradientAngle;       // degrees
uniform float u_GradientWavelength;  // pixels per full cycle
in vec2 v_TexCoord;
out vec4 FragColor;

vec3 sampleGradient(vec2 fragPos) {
    float angleRad = radians(u_GradientAngle);
    vec2 dir = vec2(cos(angleRad), sin(angleRad));
    float wavelen = max(u_GradientWavelength, 1.0);
    float t = dot(fragPos, dir) / wavelen + u_Time * u_Speed;
    float f = fract(t);
    f = abs(f * 2.0 - 1.0); // triangle wave 0..1..0 for ping-pong
    if (u_GradientSteps >= 2.0) {
        float steps = u_GradientSteps;
        f = floor(f * steps) / max(steps - 1.0, 1.0);
    }
    return mix(u_GradientColorA, u_GradientColorB, f);
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    vec4 center = texture(u_Texture, uv);
    vec2 fragPos = uv / u_TexelSize;
    vec3 gradColor = sampleGradient(fragPos);

    if (center.a > 0.0) {
        if (u_FillEnabled) {
            FragColor = vec4(gradColor, u_FillOpacity);
            return;
        }
        discard;
    }

    if (u_OutlineEnabled) {
        float maxAlpha = 0.0;
        int iWidth = int(ceil(u_OutlineWidth));
        for (int ix = -iWidth; ix <= iWidth; ix++) {
            for (int iy = -iWidth; iy <= iWidth; iy++) {
                if (ix == 0 && iy == 0) continue;
                if (length(vec2(float(ix), float(iy))) > u_OutlineWidth) continue;
                vec2 nUv = clamp(uv + vec2(float(ix), float(iy)) * u_TexelSize,
                                 uvMin, uvMax);
                float a = texture(u_Texture, nUv).a;
                if (a > maxAlpha) maxAlpha = a;
            }
        }
        if (maxAlpha > 0.0) {
            FragColor = vec4(gradColor, u_OutlineOpacity);
            return;
        }
    }

    discard;
}
