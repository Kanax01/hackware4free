#version 330 core
uniform sampler2D u_Texture;
uniform sampler2D u_MainDepth;
uniform vec2 u_TexelSize;
uniform float u_GlowWidth;
uniform float u_GlowOpacity;
uniform float u_GlowFalloff;
uniform int u_GlowMode;      // 0=SOFT 1=PULSE 2=NEON 3=RING 4=SPIKE 5=ELECTRIC
uniform float u_GlowInward;  // 0..1 â€” how far the glow bleeds INWARD from the outline
uniform int u_GlowSmooth;    // 0/1 â€” apply Hermite smoothstep to final glow intensity
uniform int u_GlowAdditive;  // 0/1 — accumulate donor contributions (1) vs take max (0)
uniform int u_GlowDirCount;  // 1..MAX_GLOW_DIRECTIONS
uniform int u_GlowStepCount; // 1..MAX_GLOW_STEPS
uniform float u_GlowThreshold; // 0..1 minimum donor alpha to count
uniform float u_Time;        // seconds, for animated modes
in vec2 v_TexCoord;
out vec4 FragColor;

const float TAU = 6.28318530718;
const int MAX_GLOW_DIRECTIONS = 32;
const int MAX_GLOW_STEPS = 12;

// Scan radius `r` around uv in DIRECTION_COUNT directions, looking for
// pixels whose alpha satisfies `wantOpaque` (true: opaque donor; false: transparent donor).
// Returns the best alpha-weighted contribution + the donor color.
void scan(vec2 uv, vec2 uvMin, vec2 uvMax, float radius, float falloffPow,
          bool wantOpaque, vec3 fallbackColor,
          out float bestContribution, out vec3 bestColor) {
    bestContribution = 0.0;
    bestColor = fallbackColor;
    int dirCount = clamp(u_GlowDirCount, 1, MAX_GLOW_DIRECTIONS);
    int stepCount = clamp(u_GlowStepCount, 1, MAX_GLOW_STEPS);
    bool additive = (u_GlowAdditive == 1);
    float threshold = wantOpaque ? clamp(u_GlowThreshold, 0.0, 1.0) : 0.0;
    float accum = 0.0;
    vec3 accumColor = vec3(0.0);
    int contributors = 0;
    for (int stepIndex = 1; stepIndex <= MAX_GLOW_STEPS; stepIndex++) {
        if (stepIndex > stepCount) break;
        float t = (float(stepIndex) - 0.5) / float(stepCount);
        float dist = radius * t;
        float falloff = pow(clamp(1.0 - t, 0.0, 1.0), max(falloffPow, 0.001));
        for (int dirIndex = 0; dirIndex < MAX_GLOW_DIRECTIONS; dirIndex++) {
            if (dirIndex >= dirCount) break;
            float angle = TAU * float(dirIndex) / float(dirCount);
            vec2 offset = vec2(cos(angle), sin(angle)) * dist;
            vec2 sampleUv = clamp(uv + offset * u_TexelSize, uvMin, uvMax);
            vec4 sampleColor = texture(u_Texture, sampleUv);
            bool isOpaque = sampleColor.a > 0.0;
            if (wantOpaque != isOpaque) continue;
            if (wantOpaque && sampleColor.a < threshold) continue;
            float weight = wantOpaque ? sampleColor.a : 1.0;
            float contribution = weight * falloff;
            if (additive) {
                accum += contribution;
                accumColor += (wantOpaque ? sampleColor.rgb : fallbackColor) * contribution;
                contributors++;
            } else if (contribution > bestContribution) {
                bestContribution = contribution;
                bestColor = wantOpaque ? sampleColor.rgb : fallbackColor;
            }
        }
    }
    if (additive && contributors > 0) {
        // Normalize by total samples (not just contributors) so additive matches max in scale.
        float totalSamples = float(dirCount * stepCount);
        bestContribution = clamp(accum / totalSamples * 4.0, 0.0, 1.0);
        bestColor = accumColor / max(accum, 1e-5);
    }
}

void main() {
    vec2 uvMin = u_TexelSize * 0.5;
    vec2 uvMax = vec2(1.0) - uvMin;
    vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

    // Hands stay above ESP glow.
    float mainDepth = texture(u_MainDepth, uv).r;
    if (mainDepth < 0.999) discard;

    vec4 here = texture(u_Texture, uv);
    bool inside = here.a > 0.0;

    float radius = max(u_GlowWidth, 0.001);
    float outerFalloff = max(u_GlowFalloff, 0.001);
    float inwardAmount = max(u_GlowInward, 0.0);

    // OUTWARD pass â€” only for pixels OUTSIDE the silhouette.
    float outerGlow = 0.0;
    vec3 outerColor = vec3(0.0);
    if (!inside) {
        scan(uv, uvMin, uvMax, radius, outerFalloff, true, vec3(0.0), outerGlow, outerColor);
    }

    // INWARD pass â€” only for pixels INSIDE the silhouette and when bleed is enabled.
    // Scan for nearby transparent pixels (= outline edge). Donor color = our own pixel.
    float innerGlow = 0.0;
    vec3 innerColor = here.rgb;
    if (inside && inwardAmount > 0.0001) {
        float innerRadius = radius * inwardAmount;
        // Inward bleed uses a steeper falloff so it stays close to the edge.
        scan(uv, uvMin, uvMax, innerRadius, outerFalloff * 1.4, false, here.rgb,
             innerGlow, innerColor);
    }

    // Mode-specific modulation
    float modeMul = 1.0;
    if (u_GlowMode == 1) {
        // PULSE â€” overall opacity pulses with time.
        modeMul = 0.45 + 0.55 * (0.5 + 0.5 * sin(u_Time * 3.5));
    } else if (u_GlowMode == 2) {
        // NEON â€” sharper edge, brighter close to silhouette (hot core).
        float t = clamp(outerGlow, 0.0, 1.0);
        outerGlow = pow(t, 0.55);  // bend curve up near 1
        modeMul = 1.15;
    } else if (u_GlowMode == 3) {
        // RING â€” annular: kill the inner core, keep a band.
        float t = clamp(outerGlow, 0.0, 1.0);
        outerGlow = smoothstep(0.15, 0.55, t) * (1.0 - smoothstep(0.75, 1.0, t));
    } else if (u_GlowMode == 4) {
        // SPIKE â€” angular modulation: 6-armed star pattern.
        float angleFromCenter = atan(v_TexCoord.y - 0.5, v_TexCoord.x - 0.5);
        float spikes = 0.55 + 0.45 * cos(angleFromCenter * 6.0);
        outerGlow *= spikes;
    } else if (u_GlowMode == 5) {
        // ELECTRIC â€” noisy flicker; outer + small high-freq jitter.
        float n = fract(sin(dot(v_TexCoord * vec2(312.7, 197.3) + u_Time * 1.2,
                              vec2(12.9898, 78.233))) * 43758.5453);
        modeMul = 0.6 + 0.4 * step(0.35, n);
    }

    float glow = max(outerGlow, innerGlow * 0.85);
    vec3 glowColor = outerGlow >= innerGlow * 0.85 ? outerColor : innerColor;

    glow *= modeMul;
    if (u_GlowSmooth == 1) {
        // Hermite smoothstep â€” softens the linear falloff into an S-curve.
        glow = smoothstep(0.0, 1.0, clamp(glow, 0.0, 1.0));
    }
    if (glow <= 0.001) discard;
    FragColor = vec4(glowColor, glow * u_GlowOpacity);
}