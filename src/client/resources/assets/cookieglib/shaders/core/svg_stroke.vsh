#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
out vec2 uv;
flat out vec4 tint;
flat out float level;

void main() {
    // GUI 顶点深度固定为零，第三个位置分量用于传递描边覆盖率的采样位置。
    gl_Position = ProjMat * ModelViewMat * vec4(Position.xy, 0.0, 1.0);
    uv = UV0;
    tint = Color;
    level = clamp(Position.z, 0.0, 4.0);
}
