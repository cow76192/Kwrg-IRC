#version 330
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
in vec2 paintUv;
in vec2 maskUv;
flat in float opacity;
out vec4 fragColor;

void main() {
    if (any(lessThan(paintUv, vec2(0))) || any(greaterThan(paintUv, vec2(1)))) discard;
    vec4 paint = texture(Sampler0, paintUv);
    paint.a *= texture(Sampler1, maskUv).a * opacity;
    fragColor = paint;
}
