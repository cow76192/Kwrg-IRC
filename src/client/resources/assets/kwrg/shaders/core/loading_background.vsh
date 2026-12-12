#version 330 core
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) out vec2 screenUv;

void main() {
    // One oversized triangle covers the viewport without a vertex buffer.
    screenUv = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2);
    gl_Position = vec4(screenUv * 2.0 - 1.0, 0.0, 1.0);
}
