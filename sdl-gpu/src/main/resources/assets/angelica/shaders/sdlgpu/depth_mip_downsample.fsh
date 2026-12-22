#version 460 core
uniform sampler2D sourceDepth;
uniform ivec4 u_SourceSize;
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy) * 2;
    ivec2 last = u_SourceSize.xy - 1;
    int lod = u_SourceSize.z;
    float sum = texelFetch(sourceDepth, min(p, last), lod).r
        + texelFetch(sourceDepth, min(p + ivec2(1, 0), last), lod).r
        + texelFetch(sourceDepth, min(p + ivec2(0, 1), last), lod).r
        + texelFetch(sourceDepth, min(p + ivec2(1, 1), last), lod).r;
    gl_FragDepth = sum * 0.25;
}
