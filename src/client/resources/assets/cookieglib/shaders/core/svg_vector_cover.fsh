#version 330

uniform sampler2D Sampler0;

flat in vec4 vClip;
flat in vec4 vColor;
flat in vec2 vMeta;

out vec4 fragColor;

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
    float alpha = vColor.a * coverage;
    fragColor = vec4(vColor.rgb * alpha, alpha);
}
