#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;
in vec3 Normal;

out vec2 texCoord;
out vec4 tint;
out vec3 viewNormal;
out float modelHeight;
flat out float scanPhase;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord = UV0;
    tint = Color;
    viewNormal = mat3(ModelViewMat) * Normal;
    modelHeight = float(UV2.x) / 10000.0;
    scanPhase = float(UV2.y) / 10000.0;
}
