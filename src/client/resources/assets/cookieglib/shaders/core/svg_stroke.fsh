#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Sampler0;
layout(location = 0) in vec2 uv;
layout(location = 1) flat in vec4 tint;
layout(location = 2) flat in float level;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 samples = texture(Sampler0, uv);
    int upper = min(int(level), 3);
    float lowerCoverage = upper == 0 ? 0.0 : samples[upper - 1];
    float coverage = mix(lowerCoverage, samples[upper], level - float(upper));
    fragColor = vec4(tint.rgb, tint.a * coverage);
}
