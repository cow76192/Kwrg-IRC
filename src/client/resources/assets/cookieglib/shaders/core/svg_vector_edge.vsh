#version 330

in vec4 Edge;
in vec4 Quad;
in vec2 Meta;

layout(std140) uniform SvgRaster {
    vec4 viewport;
};

flat out vec4 vEdge;
flat out vec4 vMask;

void main() {
    // 两个三角形拼出单条边的影响矩形：顶点序 (0,1,2) 与 (2,1,3)。
    int corner = gl_VertexID == 0 ? 0
            : (gl_VertexID == 1 || gl_VertexID == 4 ? 1
            : (gl_VertexID == 2 || gl_VertexID == 3 ? 2 : 3));
    vec2 p = vec2((corner & 1) == 0 ? Quad.x : Quad.z, (corner & 2) == 0 ? Quad.y : Quad.w);
    vec2 ndc = (p / viewport.xy) * 2.0 - 1.0;
    gl_Position = vec4(ndc, 0.0, 1.0);
    vEdge = Edge;
    int ch = int(Meta.y + 0.5);
    vMask = vec4(
            ch == 0 ? Meta.x : 0.0,
            ch == 1 ? Meta.x : 0.0,
            ch == 2 ? Meta.x : 0.0,
            ch == 3 ? Meta.x : 0.0);
}
