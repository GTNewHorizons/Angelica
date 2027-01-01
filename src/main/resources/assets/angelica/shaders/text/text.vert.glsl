#version 330 core

layout(location = 0) in vec2 a_Position;
layout(location = 1) in vec2 a_TexCoord0;
layout(location = 2) in vec4 a_Color;
layout(location = 3) in vec4 a_Glyph;

uniform mat4 u_MVPMatrix;
uniform vec3 u_Lightmap;
uniform sampler2D lightmap;
uniform vec2 textOrigin;
uniform vec2 textSize;
uniform float padding;
uniform float italic;

out vec2 glyphPoint;
flat out vec4 glyphBox;
flat out vec4 glyphUV;
flat out vec4 tint;
flat out float glyphKind;
flat out int isShadow;

void main() {
    // Quads share the font index buffer. Recover the corner before adding room for the halo.
    vec2 corner = vec2((gl_VertexID >> 1) & 1, gl_VertexID & 1);
    vec2 size = max(abs(a_Glyph.zw), vec2(0.001));
    vec2 origin = a_Position - corner * size - vec2(italic * (1.0 - 2.0 * corner.y), 0.0);
    glyphBox = vec4(origin - textOrigin, size);
    glyphUV = vec4(a_TexCoord0 - corner * a_Glyph.xy, a_Glyph.xy);
    glyphKind = a_Glyph.w < 0.0 ? 0.5 : 1.0;
    isShadow = a_Glyph.z < 0.0 ? 1 : 0;
    tint = a_Color;
    if (u_Lightmap.z > 0.5) tint.rgb *= textureLod(lightmap, u_Lightmap.xy, 0.0).rgb;
    vec2 edge = glyphBox.xy + corner * size;
    float margin = edge.x <= 0.0 || edge.x >= textSize.x - 1.0 ? padding : min(padding, 3.0);
    glyphPoint = edge + (2.0 * corner - 1.0) * vec2(margin + abs(italic), padding);
    gl_Position = u_MVPMatrix * vec4(glyphPoint + textOrigin, 0.0, 1.0);
}
