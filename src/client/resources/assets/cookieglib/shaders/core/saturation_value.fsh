#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 localUv;
layout(location = 1) flat in vec4 settings;

layout(location = 0) out vec4 fragColor;

void main() {
    // 色相经过饱和度和明度计算后，再与面板背景混合。
    vec3 color = mix(vec3(1.0), settings.rgb, localUv.x) * (1.0 - localUv.y);
    fragColor = vec4(color, settings.a);
}
