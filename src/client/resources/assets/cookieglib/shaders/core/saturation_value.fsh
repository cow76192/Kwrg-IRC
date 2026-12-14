#version 330

in vec2 localUv;
flat in vec4 settings;

out vec4 fragColor;

void main() {
    // 色相经过饱和度和明度计算后，再与面板背景混合。
    vec3 color = mix(vec3(1.0), settings.rgb, localUv.x) * (1.0 - localUv.y);
    fragColor = vec4(color, settings.a);
}
