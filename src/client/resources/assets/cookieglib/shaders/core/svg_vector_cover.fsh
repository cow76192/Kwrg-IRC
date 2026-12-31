#version 330

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;

flat in vec4 vClip;
flat in vec4 vColor;
flat in vec4 vMeta;

out vec4 fragColor;

// 渐变记录可跨行，每项由四个头部纹素和每个色标两个纹素组成。
vec4 entry(int index) {
    int width = textureSize(Sampler1, 0).x;
    return texelFetch(Sampler1, ivec2(index % width, index / width), 0);
}

// 与 SvgGradient.Kind 共用坐标系和类型编号，圆锥外或负半径区域不着色。
vec4 gradientColor(int base) {
    vec4 x = entry(base), y = entry(base + 1);
    vec4 geometry = entry(base + 2), info = entry(base + 3);
    float u = gl_FragCoord.x * x.x + (gl_FragCoord.y * x.y + x.z);
    float t = u;
    int kind = int(info.w);
    if (kind != 0) {
        float v = gl_FragCoord.x * y.x + (gl_FragCoord.y * y.y + y.z);
        float k = geometry.x;
        if (kind == 1) t = sqrt(u * u + v * v);
        else if (kind == 2) t = u * u + v * v < 1.0 ? -1.0 : 1.0;
        else if (kind == 3) t = u + sqrt(k - v * v);
        else if (kind == 4) t = u + v * v / u;
        else if (kind == 5) t = sqrt(u * u + v * v) - u * k;
        else t = geometry.y * sqrt(u * u - v * v) - u * k;
        if ((kind == 4 || kind == 6) && t <= 0.0) return vec4(0.0);
        t = t * geometry.y + geometry.z;
    }
    if (isnan(t) || isinf(t)) return vec4(0.0);
    if (info.y == 1.0) t = fract(t);
    else if (info.y == 2.0) t = 1.0 - abs(mod(t, 2.0) - 1.0);

    // pad 保留范围外的原始位置。起点有重合色标时，起始圆内侧必须取第一个颜色。
    // 按偏移二分查找相邻色标，色标之外延续首尾颜色。
    int lo = base + 4, hi = lo + (int(info.x) - 1) * 2;
    for (int i = 0; i < 12 && hi - lo > 2; ++i) {
        int mid = lo + ((hi - lo) / 4) * 2;
        if (entry(mid).x <= t) lo = mid;
        else hi = mid;
    }
    float left = entry(lo).x, right = entry(hi).x;
    float f = t >= right ? 1.0 : (t <= left ? 0.0 : (t - left) / (right - left));
    vec4 result = mix(entry(lo + 1), entry(hi + 1), f);
    if (info.z != 0.0) {
        vec3 rgb = result.rgb;
        result.rgb = mix(rgb * 12.92, 1.055 * pow(rgb, vec3(1.0 / 2.4)) - 0.055,
                         greaterThan(rgb, vec3(0.0031308)));
    }
    return result;
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 w = texelFetch(Sampler0, pixel, 0);
    int ch = int(vMeta.x + 0.5);
    float winding = ch == 0 ? w.r : (ch == 1 ? w.g : (ch == 2 ? w.b : w.a));
    float coverage;
    if (vMeta.y > 0.5) {
        // evenodd 填充规则：奇绕数覆盖 1、偶绕数覆盖 0，边界保持线性抗锯齿过渡。
        float m = mod(abs(winding), 2.0);
        coverage = min(m, 2.0 - m);
    } else {
        coverage = clamp(abs(winding), 0.0, 1.0);
    }
    // 子像素轴对齐矩形视口裁剪（用于根元素与嵌套 <svg> 的 overflow:hidden）。
    vec2 p0 = vec2(pixel);
    vec2 p1 = p0 + 1.0;
    vec2 clipOverlap = max(vec2(0.0), min(p1, vClip.zw) - max(p0, vClip.xy));
    coverage *= clipOverlap.x * clipOverlap.y;
    if (coverage <= 1e-5) discard;
    vec4 color = vColor;
    if (vMeta.z > 0.0) color *= gradientColor(int(vMeta.z) - 1);
    float alpha = color.a * coverage;
    fragColor = vec4(color.rgb * alpha, alpha);
}
