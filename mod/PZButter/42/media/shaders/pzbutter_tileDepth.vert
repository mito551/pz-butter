#version 330

// PZ Butter, tileVertexDepth: a map tile with its depth picture. The tile's near and far depth come with the vertices
// (third texture coordinate), so tiles that lie at different depths can share one shader start.

layout (location = 0) in vec2 vPos;
layout (location = 1) in vec2 vUV;
layout (location = 2) in vec4 vCol;
layout (location = 3) in vec2 vUV2;
layout (location = 4) in vec2 vDepth;

uniform mat4 ModelViewProjection;

out vec4 col;
out vec2 texCoord;
out vec2 texCoord2;
flat out vec2 tileDepth;

void main (void)
{
    gl_Position = ModelViewProjection * vec4(vPos.x, vPos.y, vDepth.x, 1);
    texCoord = vUV;
    texCoord2 = vUV2;
    tileDepth = vDepth;
    col = vCol;
}
