#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:globals.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV1;
layout(location = 4) in float LineWidth;

// Match the color-only fragment shader's interface, including on Vulkan.
layout(location = 0) out vec4 vertexColor;

vec4 projectLineVector(vec4 vector) {
    vec4 view = ModelViewMat * vector;
    // Match vanilla's slight camera-space shrink so outlines sit in front of surfaces.
    view.xyz *= 255.0 / 256.0;
    return ProjMat * view;
}

void main() {
    vec4 clip = projectLineVector(vec4(Position, 1.0));
    uint zBits = (uint(UV1.x) & 0xffffu) | (uint(UV1.y) << 16);
    vec4 delta = projectLineVector(vec4(UV0, uintBitsToFloat(zBits), 0.0));
    // The perspective derivative has the same direction at both ends without dividing by w.
    vec2 tangent = (delta.xy * clip.w - clip.xy * delta.w) * ScreenSize;
    float tangentLength = length(tangent);
    vec2 offset = tangentLength > 0.0
            ? vec2(-tangent.y, tangent.x) * (LineWidth / tangentLength) / ScreenSize
            : vec2(0.0);
    if ((gl_VertexIndex & 1) != 0) offset = -offset;
    gl_Position = vec4(clip.xy + offset * clip.w, clip.zw);
    vertexColor = Color;
}
