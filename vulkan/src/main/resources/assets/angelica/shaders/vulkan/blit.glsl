#define FLOATS 0
#define INTS 1
#define UINTS 2
#define DEPTH 3
#define STENCIL 4

#if OUTPUT == INTS
#define TEXEL ivec4
#if defined(LINE)
#define SOURCE isampler1D
#elif defined(VOLUME)
#define SOURCE isampler3D
#else
#define SOURCE isampler2D
#endif
#elif OUTPUT == UINTS || OUTPUT == STENCIL
#define TEXEL uvec4
#if defined(LINE)
#define SOURCE usampler1D
#elif defined(VOLUME)
#define SOURCE usampler3D
#else
#define SOURCE usampler2D
#endif
#else
#define TEXEL vec4
#if defined(LINE)
#define SOURCE sampler1D
#elif defined(VOLUME)
#define SOURCE sampler3D
#else
#define SOURCE sampler2D
#endif
#endif

uniform SOURCE angelica_source;

uniform vec2 angelica_sourceCorner;
uniform vec2 angelica_sourceStep;
uniform ivec2 angelica_targetCorner;
uniform ivec2 angelica_lastTexel;
uniform float angelica_sourceZ;
uniform int angelica_lastSlice;
uniform int angelica_linear;
uniform ivec4 angelica_channels;
uniform vec2 angelica_range;
uniform int angelica_clamps;
uniform int angelica_stencilBit;

#if OUTPUT == INTS
layout(location = 0) out ivec4 angelica_color0;
#elif OUTPUT == UINTS
layout(location = 0) out uvec4 angelica_color0;
#elif OUTPUT == FLOATS
layout(location = 0) out vec4 angelica_color0;
#endif

TEXEL texelAt(ivec3 at) {
    ivec3 inside = clamp(at, ivec3(0), ivec3(angelica_lastTexel, angelica_lastSlice));
#if defined(LINE)
    return texelFetch(angelica_source, inside.x, 0);
#elif defined(VOLUME)
    return texelFetch(angelica_source, inside, 0);
#else
    return texelFetch(angelica_source, inside.xy, 0);
#endif
}

#if OUTPUT == FLOATS || OUTPUT == DEPTH
vec4 filteredSlice(ivec3 low, vec2 weight) {
    vec4 bottom = mix(texelAt(low), texelAt(low + ivec3(1, 0, 0)), weight.x);
    vec4 top = mix(texelAt(low + ivec3(0, 1, 0)), texelAt(low + ivec3(1, 1, 0)), weight.x);
    return mix(bottom, top, weight.y);
}

vec4 filtered(vec3 at) {
    vec3 low = floor(at - 0.5);
    vec3 weight = at - 0.5 - low;
    vec4 near = filteredSlice(ivec3(low), weight.xy);
#if defined(VOLUME)
    return mix(near, filteredSlice(ivec3(low) + ivec3(0, 0, 1), weight.xy), weight.z);
#else
    return near;
#endif
}
#endif

TEXEL source(vec3 at) {
    ivec3 texel = ivec3(floor(at));
#if OUTPUT == FLOATS || OUTPUT == DEPTH
    if (angelica_linear != 0) return filtered(at);
#endif
    return texelAt(texel);
}

#if OUTPUT != DEPTH && OUTPUT != STENCIL
TEXEL held(TEXEL texel) {
    TEXEL result = TEXEL(0);
    for (int i = 0; i < 4; i++) {
        int channel = angelica_channels[i];
        if (channel < 4) result[i] = texel[channel];
        else if (channel == 5) result[i] = TEXEL(1).x;
    }
    return result;
}
#endif

void main() {
    vec2 pixel = gl_FragCoord.xy - vec2(angelica_targetCorner);
    TEXEL texel = source(vec3(angelica_sourceCorner + pixel * angelica_sourceStep, angelica_sourceZ));
#if OUTPUT == DEPTH
    gl_FragDepth = texel.x;
#elif OUTPUT == STENCIL
    if ((int(texel.x) & angelica_stencilBit) == 0) discard;
#else
    texel = held(texel);
#if OUTPUT == FLOATS
    if (angelica_clamps != 0) texel = clamp(texel, angelica_range.x, angelica_range.y);
#endif
    angelica_color0 = texel;
#endif
}
