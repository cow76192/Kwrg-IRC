#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Sampler0;
#ifdef VERTICAL
uniform sampler2D Sampler1;
#endif
layout(std140) uniform SvgBlur {
    vec4 kernel;
};

layout(location = 0) out vec4 fragColor;

// 模糊时使用预乘透明度，直到最后一次合成才还原颜色，避免透明边缘变暗。
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 size = textureSize(Sampler0, 0);
    int radius = int(kernel.x);
    float normalization = 0.0;
    vec4 sum = vec4(0.0);
    for (int i = -radius; i <= radius; ++i) {
        float weight = exp(-float(i * i) * kernel.y);
        normalization += weight;
#ifdef VERTICAL
        ivec2 p = pixel + ivec2(0, i);
#else
        ivec2 p = pixel + ivec2(i, 0);
#endif
        if (all(greaterThanEqual(p, ivec2(0))) && all(lessThan(p, size))) {
            vec4 sampleColor = texelFetch(Sampler0, p, 0);
#ifndef VERTICAL
            sampleColor.rgb *= sampleColor.a;
#endif
            sum += sampleColor * weight;
        }
    }
    vec4 result = sum / normalization;
#ifdef VERTICAL
    vec4 source = texelFetch(Sampler1, pixel, 0);
    result = vec4(source.rgb * source.a, source.a) + result * (1.0 - source.a);
    result.rgb /= max(result.a, 0.00001);
#endif
    fragColor = result;
}
