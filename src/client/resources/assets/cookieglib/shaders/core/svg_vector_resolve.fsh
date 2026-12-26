#version 330

uniform sampler2D Sampler0;

out vec4 fragColor;

// 将预乘透明度累积结果还原为非预乘 RGBA，与 GUI_TEXTURED 混合管线保持一致，避免透明边缘发黑。
void main() {
    vec4 c = texelFetch(Sampler0, ivec2(gl_FragCoord.xy), 0);
    if (c.a <= 1e-5) {
        fragColor = vec4(0.0);
    } else {
        fragColor = vec4(clamp(c.rgb / c.a, 0.0, 1.0), clamp(c.a, 0.0, 1.0));
    }
}
