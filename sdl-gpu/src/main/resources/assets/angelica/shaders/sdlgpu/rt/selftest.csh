#version 460
#extension GL_EXT_ray_query : require
#extension GL_ARB_gpu_shader_int64 : require

// SDL GPU compute layout: set 1 = read-write storage, set 2 = uniform buffers.
layout(local_size_x = 1, local_size_y = 1, local_size_z = 1) in;

layout(set = 2, binding = 0, std140) uniform Params {
    uvec2 tlasAddress;
    uvec2 pad;
} params;

layout(set = 1, binding = 0, std430) buffer Results {
    vec4 hit[4]; // x = t (-1 = miss), yz = barycentrics, w = primitive id
} results;

vec4 trace(uint64_t tlasAddr, vec3 origin, vec3 dir) {
    rayQueryEXT rq;
    rayQueryInitializeEXT(rq, accelerationStructureEXT(tlasAddr), gl_RayFlagsOpaqueEXT, 0xFF, origin, 0.001, dir, 100.0);
    while (rayQueryProceedEXT(rq)) {}
    if (rayQueryGetIntersectionTypeEXT(rq, true) != gl_RayQueryCommittedIntersectionTriangleEXT) {
        return vec4(-1.0, 0.0, 0.0, -1.0);
    }
    return vec4(rayQueryGetIntersectionTEXT(rq, true),
                rayQueryGetIntersectionBarycentricsEXT(rq, true),
                float(rayQueryGetIntersectionPrimitiveIndexEXT(rq, true)));
}

void main() {
    uint64_t addr = packUint2x32(params.tlasAddress);
    results.hit[0] = trace(addr, vec3(0.25, 0.25, -1.0), vec3(0.0, 0.0, 1.0));
    results.hit[1] = trace(addr, vec3(0.25, 0.25, -3.0), vec3(0.0, 0.0, 1.0));
    results.hit[2] = trace(addr, vec3(5.0, 5.0, -1.0), vec3(0.0, 0.0, 1.0));
    results.hit[3] = vec4(1234.0, 0.0, 0.0, 0.0);
}
