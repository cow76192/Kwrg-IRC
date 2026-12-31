#version 330

uniform sampler2D Sampler0;

out vec4 fragColor;

// 保留预乘颜色。只把复用的浮点缓冲区中当前图像的范围写入 GUI 纹理。
void main() {
    fragColor = texelFetch(Sampler0, ivec2(gl_FragCoord.xy), 0);
}
