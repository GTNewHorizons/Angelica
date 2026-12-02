#import <sodium:include/vertex_format/quad_relative.glsl>

uint _iris_extension() {
    return a_QuadData.y >> IRIS_EXTENSION_SHIFT;
}

uint _iris_extension_field(uint info, uint shift, uint bits) {
    return (info >> shift) & ((1u << bits) - 1u);
}

vec4 iris_ComputeMidBlock() {
    uint info = _iris_extension();
    ivec3 originBlock = _vert_quad_origin() >> 2;
    ivec3 offset = ivec3(
        _iris_extension_field(info, IRIS_BLOCK_OFFSET_SHIFT, IRIS_BLOCK_OFFSET_BITS),
        _iris_extension_field(info, IRIS_BLOCK_OFFSET_SHIFT + IRIS_BLOCK_OFFSET_BITS, IRIS_BLOCK_OFFSET_BITS),
        _iris_extension_field(info, IRIS_BLOCK_OFFSET_SHIFT + 2u * IRIS_BLOCK_OFFSET_BITS, IRIS_BLOCK_OFFSET_BITS)) - 1;
    vec3 block = vec3(originBlock - offset);
    return vec4((block + 0.5 - _vert_position) * 64.0, float(_iris_extension_field(info, IRIS_LIGHT_SHIFT, IRIS_LIGHT_BITS)));
}

ivec2 iris_ComputeEntity() {
    uint info = _iris_extension();
    int blockId = int(info << (32u - IRIS_BLOCK_ID_SHIFT - IRIS_BLOCK_ID_BITS)) >> (32u - IRIS_BLOCK_ID_BITS);
    return ivec2(blockId, _iris_extension_field(info, IRIS_RENDER_TYPE_SHIFT, IRIS_RENDER_TYPE_BITS));
}
