#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Sampler0;
layout(std140) uniform SvgDash {
    vec4 header;
    vec4 segments[16];
};
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 p = gl_FragCoord.xy;
    float distanceSquared = 1e20;
    for (int i = 0; i < int(header.x); i++) {
        vec2 origin = segments[i].xy;
        vec2 edge = segments[i].zw - origin;
        vec2 delta = p - origin;
        float t = clamp(dot(delta, edge) / max(dot(edge, edge), 1e-8), 0.0, 1.0);
        delta -= edge * t;
        distanceSquared = min(distanceSquared, dot(delta, delta));
    }
    // 描边比一个像素更窄时，同时考虑两侧的边缘，避免细线过亮。
    float edgeDistance = 0.5 - sqrt(distanceSquared);
    float coverage = clamp(edgeDistance + header.y, 0.0, 1.0) - max(edgeDistance - header.y, 0.0);
    vec4 paint = texelFetch(Sampler0, ivec2(p), 0);
    fragColor = vec4(paint.rgb, paint.a * coverage);
}
