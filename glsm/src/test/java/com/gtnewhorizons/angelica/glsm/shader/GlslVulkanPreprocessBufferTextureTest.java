package com.gtnewhorizons.angelica.glsm.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlslVulkanPreprocessBufferTextureTest {

    static Stream<Arguments> rewrites() {
        return Stream.of(
            Arguments.of("unused non-uint buffer textures are left to the sampler stripper", """
                #version 330 core
                uniform samplerBuffer a;
                uniform isamplerBuffer b, c;
                out vec4 color;
                void main() { color = vec4(1.0); }
                """, """
                #version 330 core
                uniform samplerBuffer a;
                uniform isamplerBuffer b, c;
                out vec4 color;
                void main() { color = vec4(1.0); }
                """),
            Arguments.of("each declarator of one declaration gets its own block and slot", """
                #version 330 core
                uniform usamplerBuffer a, b;
                out vec4 color;
                void main() { color = vec4(texelFetch(a, 0).r + texelFetch(b, int(texelFetch(a, 0).r)).r); }
                """, """
                #version 330 core
                layout(std430, binding = 32) readonly buffer _AngelicaTbo_0_a { uint _angelica_tbo_a[]; };
                uniform uint _angelica_tbocomp_a;
                uvec4 _angelica_tbofetch_a(int _angelica_i) { uint _angelica_c = max(_angelica_tbocomp_a, 1u); uint _angelica_b = uint(_angelica_i) * _angelica_c; return uvec4(_angelica_tbo_a[_angelica_b], _angelica_c > 1u ? _angelica_tbo_a[_angelica_b + 1u] : 0u, _angelica_c > 2u ? _angelica_tbo_a[_angelica_b + 2u] : 0u, _angelica_c > 3u ? _angelica_tbo_a[_angelica_b + 3u] : 1u); }
                layout(std430, binding = 33) readonly buffer _AngelicaTbo_1_b { uint _angelica_tbo_b[]; };
                uniform uint _angelica_tbocomp_b;
                uvec4 _angelica_tbofetch_b(int _angelica_i) { uint _angelica_c = max(_angelica_tbocomp_b, 1u); uint _angelica_b = uint(_angelica_i) * _angelica_c; return uvec4(_angelica_tbo_b[_angelica_b], _angelica_c > 1u ? _angelica_tbo_b[_angelica_b + 1u] : 0u, _angelica_c > 2u ? _angelica_tbo_b[_angelica_b + 2u] : 0u, _angelica_c > 3u ? _angelica_tbo_b[_angelica_b + 3u] : 1u); }
                out vec4 color;
                void main() { color = vec4(_angelica_tbofetch_a(0).r + _angelica_tbofetch_b(int(_angelica_tbofetch_a(0).r)).r); }
                """));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rewrites")
    void bufferTexturesBecomeStorageBuffersOnSdlGpu(String name, String source, String expected) {
        assertEquals(expected, GlslVulkanPreprocess.run(source, GL20.GL_FRAGMENT_SHADER, name, true).rewrittenSource());
    }

    @Test
    void bufferTexturesStayTexelBuffersOffSdlGpu() {
        final String source = """
            #version 330 core
            uniform usamplerBuffer a, b;
            out vec4 color;
            void main() { color = vec4(texelFetch(a, 0).r + texelFetch(b, 1).r); }
            """;
        assertEquals(source, GlslVulkanPreprocess.run(source, GL20.GL_FRAGMENT_SHADER, "off-sdl-gpu", false).rewrittenSource());
    }

    @Test
    void textureSizeIsRejected() {
        final String source = """
            #version 330 core
            uniform usamplerBuffer d;
            out vec4 color;
            void main() { color = vec4(float(textureSize(d))); }
            """;
        final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> GlslVulkanPreprocess.run(source, GL20.GL_FRAGMENT_SHADER, "size", true));
        assertTrue(e.getMessage().contains("'d' is used 1 time(s) outside texelFetch"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = { "samplerBuffer", "isamplerBuffer" })
    void nonUintBufferTexturesAreRejected(String type) {
        final String source = "#version 330 core\nuniform " + type + " records;\nout vec4 color;\nvoid main() { color = vec4(texelFetch(records, 0)); }\n";
        final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> GlslVulkanPreprocess.run(source, GL20.GL_FRAGMENT_SHADER, "reject-" + type, true));
        assertTrue(e.getMessage().contains(type + " records") && e.getMessage().contains("usamplerBuffer"), e.getMessage());
    }

    @Test
    void rewriteBufferTextureReadsIndexesTheCallersArray() {
        final String source = """
            #version 330 core
            void main() { uint w = texelFetch(u_VertexData, gl_VertexID).r; }
            """;
        final String expected = """
            #version 330 core
            void main() { uint w = uvec4(_vg_vbuf.data[gl_VertexID], 0u, 0u, 1u).r; }
            """;
        assertEquals(expected, GlslVulkanPreprocess.rewriteBufferTextureReads(source, "u_VertexData", "_vg_vbuf.data"));
    }
}
