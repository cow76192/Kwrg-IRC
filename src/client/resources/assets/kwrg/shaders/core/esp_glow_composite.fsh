#version 330

uniform sampler2D InSampler;
uniform sampler2D MaskSampler;

layout(std140) uniform EspGlow {
    vec4 Tint;
    ivec4 GlowShape;
};

in vec2 texCoord;
out vec4 fragColor;

void main() {
    if (texture(MaskSampler, texCoord).a > 0.0) discard;

    ivec2 size = textureSize(InSampler, 0);
    ivec2 pixel = ivec2(texCoord * vec2(size));
    int radius = GlowShape.x;
    float hardEdge = 0.0;
    float halo = 0.0;
    for (int y = -radius; y <= radius; ++y) {
        ivec2 p = clamp(pixel + ivec2(0, y), ivec2(0), size - 1);
        vec2 horizontal = texelFetch(InSampler, p, 0).rg;
        if (abs(y) <= 1) hardEdge = max(hardEdge, horizontal.r);
        float weight = 1.0 - smoothstep(0.0, float(radius + 1), float(abs(y)));
        halo = max(halo, horizontal.g * weight);
    }
    fragColor = vec4(Tint.rgb, Tint.a * max(hardEdge, halo * 0.62));
}
