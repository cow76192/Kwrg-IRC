#version 330

uniform sampler2D Sampler0;
#ifdef VERTICAL
uniform sampler2D Sampler1;
#endif
layout(std140) uniform SvgBlur {
    vec4 kernel;
};

out vec4 fragColor;

// 颜色空间变换只作用于原色，透明度和两次卷积始终保持预乘。
vec4 convertSpace(vec4 color, bool toLinear) {
    if (color.a <= 0.0) return vec4(0);
    vec3 c = clamp(color.rgb / color.a, 0.0, 1.0);
    if (toLinear) {
        c = mix(pow((c + 0.055) / 1.055, vec3(2.4)), c / 12.92, lessThanEqual(c, vec3(0.04045)));
    } else {
        c = mix(1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, 12.92 * c, lessThanEqual(c, vec3(0.0031308)));
    }
    return vec4(c * color.a, color.a);
}

// 从颜色纹理到最终混合都保持预乘，避免双线性过滤把透明边缘压暗。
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
            if (kernel.z > 0.0) sampleColor = convertSpace(sampleColor, true);
#endif
            sum += sampleColor * weight;
        }
    }
    vec4 result = sum / normalization;
#ifdef VERTICAL
    vec4 source = texelFetch(Sampler1, pixel, 0);
    bool linearMerge = kernel.w > 0.0;
    if (kernel.z != kernel.w) result = convertSpace(result, linearMerge);
    if (linearMerge) source = convertSpace(source, true);
    result = source + result * (1.0 - source.a);
    if (linearMerge) result = convertSpace(result, false);
#endif
    fragColor = result;
}
