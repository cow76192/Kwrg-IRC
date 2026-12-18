#version 330

uniform sampler2D InSampler;

layout(std140) uniform EspGlow {
    vec4 Tint;
    ivec4 GlowShape;
};

in vec2 texCoord;
out vec4 fragColor;

void main() {
    ivec2 size = textureSize(InSampler, 0);
    ivec2 pixel = ivec2(texCoord * vec2(size));
    int radius = GlowShape.x;
    float hardEdge = 0.0;
    float halo = 0.0;
    for (int x = -radius; x <= radius; ++x) {
        ivec2 p = clamp(pixel + ivec2(x, 0), ivec2(0), size - 1);
        float silhouette = texelFetch(InSampler, p, 0).a;
        if (abs(x) <= 1) hardEdge = max(hardEdge, silhouette);
        float weight = 1.0 - smoothstep(0.0, float(radius + 1), float(abs(x)));
        halo = max(halo, silhouette * weight);
    }
    fragColor = vec4(hardEdge, halo, 0.0, 1.0);
}
