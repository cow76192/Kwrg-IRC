#version 330 core
#extension GL_ARB_separate_shader_objects : require

#include <kwrg:loading_scene.glsl>

layout(location = 0) in vec2 faceUv;
layout(location = 1) flat in vec3 normal;
layout(location = 2) flat in vec3 tint;
layout(location = 3) flat in float emitter;
layout(location = 4) flat in float isTile;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 edges = min(faceUv, 1.0 - faceUv);
    float edge = min(edges.x, edges.y);
    float rim = 1.0 - smoothstep(0.035, 0.14, edge);
    vec3 color = tint * (terrainLight(normal) + emitter * (0.62 + 0.42 * rim));
    if (isTile > 0.5) {
        color += vec3(0.03, 0.55, 0.78) * Browser.y * Browser.x * rim;
        color *= 1.0 - 0.18 * rim * (1.0 - Browser.y);
    }
    fragColor = vec4(expose(color), 1.0 - smoothstep(0.02, 0.58, ServerFlight.x));
}
