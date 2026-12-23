#version 130

// PZ Butter, tileVertexDepth: see the .vert file. tileDepth.x is the near depth, tileDepth.y the far one.

uniform sampler2D DIFFUSE;
uniform sampler2D DEPTH;

in vec4 col;
in vec2 texCoord;
in vec2 texCoord2;
flat in vec2 tileDepth;

void main()
{
    vec4 texel = texture2D(DIFFUSE, texCoord.st, 0.0);
    float d = texture2D(DEPTH, texCoord2.st, 0.0).r;
    vec4 c = texel * col;
    c.rgb *= col.a;
    if (texel.a > 0.8 && d > 0.0)
    {
        gl_FragDepth = ((tileDepth.y - tileDepth.x) * d) + tileDepth.x;
        gl_FragColor = c;
    }
    else
    {
        discard;
    }
}
