#version 330

uniform sampler2D Sampler0;

in vec2 texCoord;
in vec4 tint;
in vec3 viewNormal;
in float modelHeight;
flat in float scanPhase;

out vec4 fragColor;

void main() {
    float coverage = texture(Sampler0, texCoord).a;
    if (coverage < 0.1) discard;

    float cell = abs(fract(modelHeight * 20.0 - scanPhase) - 0.5);
    float stripe = 1.0 - smoothstep(0.12, 0.16 + min(fwidth(modelHeight * 20.0), 0.34), cell);
    float sweepDistance = abs(fract(modelHeight - scanPhase + 0.5) - 0.5);
    float sweep = 1.0 - smoothstep(0.02, 0.13, sweepDistance);
    float rim = 1.0 - abs(normalize(viewNormal).z);
    vec3 surfaceColor = tint.rgb * (0.76 + 0.16 * stripe + 0.17 * sweep + 0.10 * rim);
    float opacity = 0.25 + 0.12 * stripe + 0.29 * sweep + 0.12 * rim;
    fragColor = vec4(surfaceColor, tint.a * coverage * opacity);
}
