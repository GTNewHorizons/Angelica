#version 330 core

// One output pixel per 32x32 tile of the HUD cache: set if the tile holds any colour or depth.
// One linear read on the corner that a 2x2 pixel block shares covers all four pixels. The colour is their average, zero
// only if all four are zero (the filter has to keep a quarter of 1/255; checked on NVIDIA). The depth is compared per
// pixel before it is averaged (1.0 > depth), so one pixel below 1.0 already gives 0.25.
uniform sampler2D u_Texture;
uniform sampler2DShadow u_Depth;

out vec4 fragColor;

const int TILE = 32;

void main() {
    ivec2 size = textureSize(u_Texture, 0);
    ivec2 from = ivec2(gl_FragCoord.xy) * TILE;
    ivec2 to = min(from + TILE, size);
    vec2 texel = 1.0 / vec2(size);
    // With an odd size the last read lands on the texture edge and clamps to the last column or row.
    for (int y = from.y + 1; y <= to.y; y += 2) {
        for (int x = from.x + 1; x <= to.x; x += 2) {
            vec2 corner = vec2(x, y) * texel;
            if (textureLod(u_Texture, corner, 0.0) != vec4(0.0) || textureLod(u_Depth, vec3(corner, 1.0), 0.0) > 0.0) {
                fragColor = vec4(1.0);
                return;
            }
        }
    }
    fragColor = vec4(0.0);
}
