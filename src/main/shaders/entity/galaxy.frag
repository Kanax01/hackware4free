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

const int ITERATIONS = 14;
const int VOL_STEPS = 5;
const float STEP_SIZE = 0.39;
const float ZOOM = 0.9;
const float TILE_SIZE = 0.85;
const float BRIGHTNESS = 0.003;
const float DIST_FADING = 0.56;
const float SATURATION = 0.8;
const float TRANSVERSE_SPEED = ZOOM * 2.0;
const float CLOUD_INTENSITY = 0.11;

vec3 applyContrast(vec3 color) {
    return clamp((color - vec3(0.5)) * u_Contrast + vec3(0.5),
                 vec3(0.0), vec3(1.0));
}

float field(vec3 p, float timeValue) {
    float strength = 7.0 + 0.03 * log(1e-6 + fract(sin(timeValue) * 4373.11));
    float accum = 0.0;
    float prev = 0.0;
    float tw = 0.0;

    float mag = max(dot(p, p), 1e-6);
    p = abs(p) / mag + vec3(-0.5, -0.8 + 0.1 * sin(timeValue * 0.7 + 2.0),
                            -1.1 + 0.3 * cos(timeValue * 0.3));
    float w = 1.0;
    accum += w * exp(-strength * pow(abs(mag - prev), 2.3));
    tw += w;
    prev = mag;

    return max(0.0, 5.0 * accum / max(tw, 0.0001) - 0.7);
}

vec3 galaxyColor(vec2 fragCoord, float timeValue) {
    vec2 resolution = max(u_Resolution, vec2(1.0));
    vec2 uv2 = 2.0 * fragCoord / resolution - 1.0;
    float longSide = max(resolution.x, resolution.y);
    vec2 uvs = uv2 * (resolution / longSide);

    vec2 mouse = vec2(sin(timeValue) / 48.0, cos(timeValue) / 48.0);
    float formuparam = 0.79;

    vec2 uv = uvs;

    float a_xz = 0.9;
    float a_yz = -0.6;
    float a_xy = 0.9 + timeValue * 0.08;

    mat2 rot_xz = mat2(cos(a_xz), sin(a_xz), -sin(a_xz), cos(a_xz));
    mat2 rot_yz = mat2(cos(a_yz), sin(a_yz), -sin(a_yz), cos(a_yz));
    mat2 rot_xy = mat2(cos(a_xy), sin(a_xy), -sin(a_xy), cos(a_xy));

    vec3 dir = vec3(uv * ZOOM, 1.0);
    vec3 from = vec3(0.0);
    from.x -= 5.0 * (mouse.x - 0.5);
    from.y -= 5.0 * (mouse.y - 0.5);

    vec3 forward = vec3(0.0, 0.0, 1.0);
    from.x += TRANSVERSE_SPEED * cos(0.01 * timeValue) + 0.001 * timeValue;
    from.y += TRANSVERSE_SPEED * sin(0.01 * timeValue) + 0.001 * timeValue;
    from.z += 0.003 * timeValue;

    dir.xy *= rot_xy;
    forward.xy *= rot_xy;
    dir.xz *= rot_xz;
    forward.xz *= rot_xz;
    dir.yz *= rot_yz;
    forward.yz *= rot_yz;

    from.xy *= -rot_xy;
    from.xz *= rot_xz;
    from.yz *= rot_yz;

    float speed = 0.01 * cos(timeValue * 0.02 + 0.78539816339);
    float zooom = (timeValue - 3311.0) * speed;
    from += forward * zooom;

    float sampleShift = mod(zooom, STEP_SIZE);
    float zoffset = -sampleShift;
    sampleShift /= STEP_SIZE;

    float s = 0.24;
    float s3 = s + STEP_SIZE * 0.5;

    vec3 v = vec3(0.0);
    vec3 backCol2 = vec3(0.0);
    vec3 tileVec = vec3(TILE_SIZE);

    for (int r = 0; r < VOL_STEPS; r++) {
        vec3 p2 = from + (s + zoffset) * dir;
        vec3 p3 = from + (s3 + zoffset) * dir;

        p2 = abs(tileVec - mod(p2, tileVec * 2.0));
        p3 = abs(tileVec - mod(p3, tileVec * 2.0));

        float t3 = field(p3, timeValue);

        float pa = 0.0;
        float a = 0.0;
        for (int i = 0; i < ITERATIONS; i++) {
            float denom = max(dot(p2, p2), 1e-6);
            p2 = abs(p2) / denom - formuparam;
            float D = abs(length(p2) - pa);
            a += (i > 7) ? min(12.0, D) : D;
            pa = length(p2);
        }

        a = a * a * a;

        float s1 = s + zoffset;
        float fade = pow(DIST_FADING, max(0.0, float(r) - sampleShift));
        v += fade;

        if (r == 0) fade *= (1.0 - sampleShift);
        if (r == VOL_STEPS - 1) fade *= sampleShift;

        vec3 weight = vec3(s1, s1 * s1, s1 * s1 * s1 * s1);
        v += weight * a * BRIGHTNESS * fade;

        backCol2 += vec3(1.8 * t3 * t3 * t3, 1.4 * t3 * t3, t3) * fade;

        s += STEP_SIZE;
        s3 += STEP_SIZE;
    }

    v = mix(vec3(length(v)), v, SATURATION);
    vec3 forCol2 = v * 0.01;
    backCol2 *= CLOUD_INTENSITY;
    backCol2.b *= 1.8;
    backCol2.r *= 0.05;

    backCol2.b = 0.5 * mix(backCol2.g, backCol2.b, 0.8);
    backCol2.g = 0.0;
    backCol2.bg = mix(backCol2.gb, backCol2.bg, 0.5 * (cos(timeValue * 0.01) + 1.0));

    return clamp(forCol2 + backCol2, 0.0, 1.0);
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    vec3 galaxy = galaxyColor(v_TexCoord * u_Resolution, u_Time * u_Speed);
    vec4 center = texture(u_Texture, uv);

    if (center.a > 0.0) {
        if (u_FillEnabled) {
            vec3 tinted = mix(center.rgb, galaxy, 0.65);
            tinted = applyContrast(tinted);
            FragColor = vec4(tinted, center.a * u_FillOpacity);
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
            vec3 tinted = mix(outlineColor, galaxy, 0.5);
            tinted = applyContrast(tinted);
            FragColor = vec4(tinted, u_OutlineOpacity);
            return;
        }
    }

    discard;
}
