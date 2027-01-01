#version 330 core

// One quad per 32x32 tile of the HUD cache; unmarked tiles collapse to nothing.
uniform sampler2D u_Texture;
uniform sampler2D u_Occupancy;

out vec2 v_TexCoord;

const int TILE = 32;
const ivec2 CORNERS[6] = ivec2[](ivec2(0, 0), ivec2(1, 0), ivec2(1, 1), ivec2(0, 0), ivec2(1, 1), ivec2(0, 1));

void main() {
    int tile = gl_VertexID / 6;
    int columns = textureSize(u_Occupancy, 0).x;
    ivec2 at = ivec2(tile % columns, tile / columns);
    vec2 size = vec2(textureSize(u_Texture, 0));
    v_TexCoord = min(vec2((at + CORNERS[gl_VertexID % 6]) * TILE), size) / size;
    gl_Position = texelFetch(u_Occupancy, at, 0).r > 0.0 ? vec4(v_TexCoord * 2.0 - 1.0, 0.0, 1.0) : vec4(2.0, 2.0, 2.0, 1.0);
}
