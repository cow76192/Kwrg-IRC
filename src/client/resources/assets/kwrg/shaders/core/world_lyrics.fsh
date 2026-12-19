#version 330

uniform sampler2D Sampler0;

in vec2 texCoord;
in vec4 glowColor;
in vec2 glowParams;

out vec4 fragColor;

void main() {
    // Distance to the whole glyph in font pixels. A bright tube sits inside a broad colored bloom.
    float d = texture(Sampler0, texCoord).r * 24.0;
    float strength = glowParams.x;
    float spread = glowParams.y;
    float tube = 1.0 - smoothstep(0.05, 1.0, d);
    float radius = d / max(spread, 0.01);
    float rim = exp(-1.1 * radius);
    float bloom = exp(-0.055 * radius * radius) * (1.0 - smoothstep(8.0, 11.0, radius));
    float halo = spread > 0.0 ? 0.44 * rim + 0.28 * bloom : 0.72 * tube;
    vec3 light = glowColor.rgb * halo + vec3(0.32 * tube);
    fragColor = vec4(light * strength, 0.58 * tube * min(strength, 1.0)) * glowColor.a;
}
