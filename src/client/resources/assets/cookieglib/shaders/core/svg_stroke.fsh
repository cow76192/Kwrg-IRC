#version 330

uniform sampler2D Sampler0;
in vec2 uv;
flat in vec4 tint;
flat in float level;
out vec4 fragColor;

void main() {
    vec4 samples = texture(Sampler0, uv);
    int upper = min(int(level), 3);
    float lowerCoverage = upper == 0 ? 0.0 : samples[upper - 1];
    float coverage = mix(lowerCoverage, samples[upper], level - float(upper));
    fragColor = vec4(tint.rgb, tint.a * coverage);
}
