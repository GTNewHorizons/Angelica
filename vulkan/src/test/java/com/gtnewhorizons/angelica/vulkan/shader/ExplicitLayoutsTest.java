package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExplicitLayoutsTest {

    static Stream<Arguments> bindings() {
        return Stream.of(
            Arguments.of("samplersImagesAndBlocks", """
                #version 430 core
                layout(binding = 2) uniform sampler2D texC;
                layout(binding=5, rgba8) uniform writeonly image2D img;
                layout(std140, binding = 3) uniform Matrices { mat4 mvp; };
                layout(std430, binding = 7) buffer Data { float values[]; } data;
                layout(std140, binding = 9) uniform Lights { vec4 v; } lights[4];
                layout(binding = 1) uniform highp sampler2D arr[4];
                layout(binding = 8) uniform sampler2D first, second;
                uniform sampler2D plain;
                layout(location = 0) out vec4 fragColor;
                """, Set.of("texC", "img", "Matrices", "Data", "Lights", "arr", "first", "second")),
            Arguments.of("writtenThroughMacros", """
                #version 430 core
                #define UNIT(n) layout(binding = n)
                #define PLAIN uniform sampler2D
                UNIT(2) PLAIN texC;
                #ifdef NOT_DEFINED
                layout(binding = 3) uniform sampler2D compiledOut;
                #endif
                """, Set.of("texC")),
            Arguments.of("defaultLayout", """
                #version 430 core
                layout(std140) uniform;
                layout(binding = 2) uniform sampler2D tex;
                """, Set.of("tex")),
            Arguments.of("onlyTheWordAppears", """
                #version 430 core
                uniform float binding;
                layout(std140) uniform Block { vec4 v; };
                """, Set.of()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bindings")
    void namesTheDeclarationsWithABindingQualifier(String name, String source, Set<String> expected) {
        assertEquals(expected, ExplicitLayouts.scan(source, ShaderType.VERTEX).bindings());
    }

    @Test
    void readsLocations() {
        final ExplicitLayouts layouts = ExplicitLayouts.scan("""
            #version 460 core
            #define SLOT 3
            const int BASE = (1 << 2) + SLOT * 2;
            layout(location = 0) in vec3 pos;
            in vec2 uv;
            layout(location = 1) patch out vec4 edge;
            out Data { layout(location = 4) vec4 a; } data;
            layout(location = BASE - 1) uniform float f, g[2];
            layout(location = BASE > 3 && SLOT != 3 ? 1 : BASE & 6) uniform float chosen;
            layout(location = gl_MaxDrawBuffers) uniform float unclear;
            """, ShaderType.VERTEX);
        assertEquals(Set.of("pos"), layouts.inputs());
        assertEquals(Set.of("edge", "Data"), layouts.outputs());
        assertEquals(Map.of("f", 9, "g", 9, "chosen", 2, "unclear", ExplicitLayouts.NOT_CONSTANT), layouts.uniformLocations());
    }
}
