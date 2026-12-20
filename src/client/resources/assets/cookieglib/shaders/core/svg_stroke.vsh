#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 0) out vec2 uv;
layout(location = 1) flat out vec4 tint;
layout(location = 2) flat out float level;

void main() {
    // GUI 顶点深度固定为零，第三个位置分量用于传递描边覆盖率的采样位置。
    gl_Position = ProjMat * ModelViewMat * vec4(Position.xy, 0.0, 1.0);
    uv = UV0;
    tint = Color;
    level = clamp(Position.z, 0.0, 4.0);
}
