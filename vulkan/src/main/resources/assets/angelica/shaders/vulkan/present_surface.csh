#version 460 core
#extension GL_EXT_samplerless_texture_functions : require

layout(local_size_x = 8, local_size_y = 8) in;

layout(set = 0, binding = 0) uniform texture2D frame;
layout(set = 0, binding = 1, std430) writeonly buffer Surface { uint pixels[]; };
layout(push_constant) uniform Size { ivec2 size; int rowPixels; };

void main() {
    ivec2 at = ivec2(gl_GlobalInvocationID.xy);
    if (any(greaterThanEqual(at, size))) return;
    ivec2 full = textureSize(frame, 0);
    ivec2 from = at * full / size;
    vec3 color = texelFetch(frame, ivec2(from.x, full.y - 1 - from.y), 0).rgb;
    pixels[at.y * rowPixels + at.x] = packUnorm4x8(vec4(color.bgr, 1.0));
}
