#version 330

in vec4 Bounds;
in vec4 Clip;
in vec4 Color;
in vec2 Meta;

layout(std140) uniform SvgRaster {
    vec4 viewport;
};

flat out vec4 vClip;
flat out vec4 vColor;
flat out vec2 vMeta;

void main() {
    int corner = gl_VertexID == 0 ? 0
            : (gl_VertexID == 1 || gl_VertexID == 4 ? 1
            : (gl_VertexID == 2 || gl_VertexID == 3 ? 2 : 3));
    vec2 p = vec2((corner & 1) == 0 ? Bounds.x : Bounds.z, (corner & 2) == 0 ? Bounds.y : Bounds.w);
    vec2 ndc = (p / viewport.xy) * 2.0 - 1.0;
    gl_Position = vec4(ndc, 0.0, 1.0);
    vClip = Clip;
    vColor = Color;
    vMeta = Meta;
}
