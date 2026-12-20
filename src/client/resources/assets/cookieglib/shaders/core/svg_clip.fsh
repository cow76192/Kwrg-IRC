#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
layout(location = 0) in vec2 paintUv;
layout(location = 1) in vec2 maskUv;
layout(location = 2) flat in float opacity;
layout(location = 0) out vec4 fragColor;

void main() {
    if (any(lessThan(paintUv, vec2(0))) || any(greaterThan(paintUv, vec2(1)))) discard;
    vec4 paint = texture(Sampler0, paintUv);
    paint.a *= texture(Sampler1, maskUv).a * opacity;
    fragColor = paint;
}
