#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Sampler0;

layout(location = 0) in vec2 localUv;
layout(location = 1) flat in vec4 settings;

layout(location = 0) out vec4 fragColor;

// 黄金角方向表。质量改变时重新分布半径，着色器无需逐像素计算三角函数。
const vec2 SAMPLE_DIRECTIONS[32] = vec2[32](
    vec2(1.000000, 0.000000),
    vec2(-0.737369, 0.675490),
    vec2(0.087426, -0.996171),
    vec2(0.608439, 0.793601),
    vec2(-0.984713, -0.174182),
    vec2(0.843755, -0.536728),
    vec2(-0.259604, 0.965715),
    vec2(-0.460907, -0.887448),
    vec2(0.939321, 0.343039),
    vec2(-0.924346, 0.381556),
    vec2(0.423846, -0.905734),
    vec2(0.299284, 0.954164),
    vec2(-0.865211, -0.501408),
    vec2(0.976676, -0.214719),
    vec2(-0.575129, 0.818062),
    vec2(-0.128511, -0.991708),
    vec2(0.764649, 0.644447),
    vec2(-0.999146, 0.041318),
    vec2(0.708829, -0.705380),
    vec2(-0.046191, 0.998933),
    vec2(-0.640709, -0.767784),
    vec2(0.991069, 0.133347),
    vec2(-0.820858, 0.571132),
    vec2(0.219481, -0.975617),
    vec2(0.497181, 0.867647),
    vec2(-0.952693, -0.303935),
    vec2(0.907791, -0.419423),
    vec2(-0.386061, 0.922473),
    vec2(-0.338452, -0.940984),
    vec2(0.885189, 0.465231),
    vec2(-0.966970, 0.254890),
    vec2(0.540838, -0.841127)
);

vec3 sampleBackdrop(vec2 uv, vec2 radius, int count) {
    vec3 sum = textureLod(Sampler0, uv, 0.0).rgb;
    float radialStep = 1.0 / float(count);
    for (int i = 0; i < count; i++) {
        float radialPosition = (float(i) + 0.5) * radialStep;
        vec2 offset = SAMPLE_DIRECTIONS[i] * radius * radialPosition;
        sum += textureLod(Sampler0, uv + offset, 0.0).rgb;
    }
    return sum / float(count + 1);
}

#ifdef COOKIE_GLASS
float roundedDistance(vec2 offset, vec2 halfSize, float radius) {
    vec2 edge = abs(offset) - halfSize + radius;
    return min(max(edge.x, edge.y), 0.0) + length(max(edge, 0.0)) - radius;
}

vec2 roundedNormal(vec2 offset, vec2 halfSize, float radius) {
    vec2 edge = abs(offset) - halfSize + radius;
    vec2 outside = max(edge, 0.0);
    if (dot(outside, outside) > 0.000001) {
        return normalize(outside) * sign(offset);
    }
    return edge.x > edge.y
        ? vec2(offset.x < 0.0 ? -1.0 : 1.0, 0.0)
        : vec2(0.0, offset.y <= 0.0 ? -1.0 : 1.0);
}

float grainAt(vec2 pixel) {
    vec3 hash = fract(vec3(pixel.xyx) * 0.1031);
    hash += dot(hash, hash.yzx + 33.33);
    return (fract((hash.x + hash.y) * hash.z) - 0.5) * 0.014;
}
#endif

void main() {
    vec2 inverseSize = 1.0 / vec2(textureSize(Sampler0, 0));
    vec2 screenUv = gl_FragCoord.xy * inverseSize;
    int count = int(round(settings.g * 255.0));
    float blurPixels = round(settings.b * 255.0);

#ifdef COOKIE_GLASS
    // 在帧缓冲坐标中求局部方向，兼容 OpenGL、Vulkan 以及 GUI 的旋转和缩放。
    vec2 uGradient = vec2(dFdx(localUv.x), dFdy(localUv.x));
    vec2 vGradient = vec2(dFdx(localUv.y), dFdy(localUv.y));
    vec2 cardSize = 1.0 / max(vec2(length(uGradient), length(vGradient)), vec2(0.00001));
    vec2 halfSize = cardSize * 0.5;
    vec2 offset = (localUv - 0.5) * cardSize;
    float radius = min(cardSize.y * settings.r * 0.5, min(halfSize.x, halfSize.y));
    float distance = roundedDistance(offset, halfSize, radius);
    float mask = 1.0 - smoothstep(-0.75, 0.75, distance);
    if (mask <= 0.001) {
        discard;
    }

    // 沿倒角法线偏移背景取样，再为边缘加入轻微色散。
    vec2 normal = roundedNormal(offset, halfSize, radius);
    float bevelWidth = max(4.0, cardSize.y * 0.22);
    float bevelBand = smoothstep(-bevelWidth, 0.0, distance);
    vec2 refraction = vec2(0.0);
    if (bevelBand > 0.0) {
        refraction = normalize(normal.x * normalize(uGradient) + normal.y * normalize(vGradient));
        screenUv -= refraction * (bevelBand * bevelWidth * 0.35) * inverseSize;
    }

    float blurRadius = blurPixels > 0.0 ? blurPixels : max(8.0, cardSize.y * 0.22);
    vec3 blurred = sampleBackdrop(screenUv, blurRadius * inverseSize, count);
    if (bevelBand > 0.01) {
        vec2 shift = refraction * (bevelBand * max(1.5, bevelWidth * 0.14)) * inverseSize;
        float red = textureLod(Sampler0, screenUv + shift, 0.0).r;
        float blue = textureLod(Sampler0, screenUv - shift, 0.0).b;
        blurred = mix(blurred, vec3(red, blurred.g, blue), 0.35 * bevelBand);
    }

    // 保留原毛玻璃的背景色调、顶部微光、倒角高光与磨砂颗粒。
    float luminance = dot(blurred, vec3(0.299, 0.587, 0.114));
    vec3 vibrant = mix(vec3(luminance), blurred, 1.18);
    float tint = mix(0.12, 0.28, smoothstep(0.35, 0.85, luminance));
    vec3 glass = mix(vibrant, vec3(0.06, 0.09, 0.14), tint);
    float sheen = pow(1.0 - localUv.y, 3.8) * 0.05;
    float glare = (1.0 - smoothstep(0.0, 0.55, localUv.x * 0.45 + localUv.y)) * 0.025;
    glass += vec3(0.90, 0.96, 1.0) * (sheen + glare);

    float rimWidth = max(1.0, cardSize.y * 0.035);
    float rimMask = smoothstep(-rimWidth, -0.35, distance)
        * (1.0 - smoothstep(-0.35, 0.45, distance));
    float rimLight = clamp(dot(normal, normalize(vec2(-0.25, -0.97))) * 0.5 + 0.5, 0.0, 1.0);
    float rimIntensity = mix(0.03, 0.14, pow(rimLight, 1.8));
    glass += vec3(0.92, 0.97, 1.0) * (rimMask * rimIntensity);

    fragColor = vec4(clamp(glass + grainAt(gl_FragCoord.xy), 0.0, 1.0), mask * settings.a);
#else
    vec3 blurred = sampleBackdrop(screenUv, blurPixels * inverseSize, count);
    fragColor = vec4(blurred, settings.a);
#endif
}
