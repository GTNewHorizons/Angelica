package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.texture.TextureType;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.pipeline.transform.TransformTestSupport;
import net.coderbot.iris.samplers.IrisSamplers;
import org.embeddedt.embeddium.impl.render.chunk.DefaultChunkRenderer;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class AttributeTransformerLinkGLTest {

    private static final String COMPAT_VERTEX = """
        #version 120
        varying vec4 color;
        varying vec3 normal;
        void main() {
            color = gl_Color;
            normal = normalize(gl_NormalMatrix * gl_Normal);
            gl_Position = ftransform();
        }
        """;

    private static final String COMPAT_FRAGMENT = """
        #version 120
        varying vec4 color;
        varying vec3 normal;
        void main() {
            gl_FragData[0] = color * vec4(normal * 0.5 + 0.5, 1.0);
        }
        """;

    private static final String CORE_PROFILE_VERTEX = """
        #version 150
        in vec3 vaPosition;
        in vec3 vaNormal;
        in vec4 vaColor;
        in ivec2 vaUV2;
        uniform mat4 modelViewMatrix;
        uniform mat4 projectionMatrix;
        out vec4 color;
        void main() {
            vec4 start = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
            vec4 end = projectionMatrix * modelViewMatrix * vec4(vaPosition + vaNormal, 1.0);
            color = vaColor * vec4(vec2(vaUV2) / 240.0, 1.0, 1.0);
            gl_Position = mix(start, end, float(gl_VertexID % 2));
        }
        """;

    private static final String CORE_PROFILE_FRAGMENT = """
        #version 150
        in vec4 color;
        void main() {
            gl_FragData[0] = color;
        }
        """;

    private static String manySamplersFragment(int count) {
        final StringBuilder fragment = new StringBuilder("#version 120\nvarying vec2 texcoord;\n");
        for (int i = 0; i < count; i++) fragment.append("uniform sampler2D s").append(i).append(";\n");
        fragment.append("void main() {\n    vec4 sum = vec4(0.0);\n");
        for (int i = 0; i < count; i++) fragment.append("    sum += texture2D(s").append(i).append(", texcoord);\n");
        return fragment.append("    gl_FragData[0] = sum;\n}\n").toString();
    }

    private static final String MANY_SAMPLERS_VERTEX = """
        #version 120
        varying vec2 texcoord;
        void main() {
            texcoord = gl_MultiTexCoord0.xy + vec2(gl_Normal.x);
            gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;
        }
        """;

    private static final String DH_VERTEX = """
        #version 120
        varying vec4 color;
        void main() {
            gl_Position = ftransform();
            color = gl_Color;
        }
        """;

    private static final String DH_TEXTURE_FRAGMENT = """
        #version 120
        varying vec4 color;
        void main() {
            gl_FragData[0] = dh_hasTexture() ? dh_sampleTexture() * color : color;
        }
        """;

    private static int previousMaxGlslVersion;

    @BeforeAll
    static void pinGlslVersion() {
        previousMaxGlslVersion = TransformTestSupport.pinGlslVersion(330);
    }

    @AfterAll
    static void restoreGlslVersion() {
        TransformTestSupport.restoreGlslVersion(previousMaxGlslVersion);
    }

    @BeforeEach
    void clearCaches() {
        TransformTestSupport.clearCaches();
    }

    private static int link(String name, Map<PatchShaderType, String> result) {
        assertNotNull(result);
        final GlShader vertex = new GlShader(ShaderType.VERTEX, name + "Vertex", result.get(PatchShaderType.VERTEX));
        final GlShader fragment = new GlShader(ShaderType.FRAGMENT, name + "Fragment", result.get(PatchShaderType.FRAGMENT));
        try {
            return ProgramCreator.create(name, vertex, fragment);
        } finally {
            vertex.destroy();
            fragment.destroy();
        }
    }

    @Test
    void wideLineVariantLinksWithLineUniformsLive() {
        final Map<PatchShaderType, String> result = TransformPatcher.patchAttributesWideLines(COMPAT_VERTEX, null, null, null, COMPAT_FRAGMENT, InputAvailability.NONE, false);
        final int program = link("wideLines", result);
        try {
            assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "iris_LineWidth"), () -> result.get(PatchShaderType.VERTEX));
            assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "iris_ScreenSize"), () -> result.get(PatchShaderType.VERTEX));
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void declaredCoreProfileInputsReadTheBoundAttributes() {
        final Map<PatchShaderType, String> result = TransformPatcher.patchAttributes(CORE_PROFILE_VERTEX, null, null, null, CORE_PROFILE_FRAGMENT, InputAvailability.BOTH);
        final int program = link("coreProfileInputs", result);
        try {
            for (String input : new String[] {"vaPosition", "vaNormal", "vaColor", "vaUV2"}) {
                assertEquals(-1, GLSMPrograms.glGetAttribLocation(program, input), () -> input + " left unmapped:\n" + result.get(PatchShaderType.VERTEX));
            }
            assertEquals(0, GLSMPrograms.glGetAttribLocation(program, "iris_Vertex"));
            assertEquals(1, GLSMPrograms.glGetAttribLocation(program, "iris_Color"));
            assertEquals(4, GLSMPrograms.glGetAttribLocation(program, "iris_Normal"));
            assertEquals(-1, GLSMPrograms.glGetUniformLocation(program, "modelViewMatrix"));
            assertEquals(-1, GLSMPrograms.glGetUniformLocation(program, "projectionMatrix"));
            assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "iris_ModelViewMatrix"));
            assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "iris_ProjectionMatrix"));
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void dhTerrainTextureHooksLink() {
        final Map<PatchShaderType, String> result = TransformPatcher.patchDHTerrain("dh_terrain_test", DH_VERTEX, null, null, null, DH_TEXTURE_FRAGMENT, Object2ObjectMaps.emptyMap());
        final int program = link("dhTerrainTextures", result);
        try {
            assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "dhBlockAtlas"), () -> result.get(PatchShaderType.FRAGMENT));
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void dhGenericTextureStubsLink() {
        final Map<PatchShaderType, String> result = TransformPatcher.patchDHGeneric("dh_generic_test", DH_VERTEX, null, null, null, DH_TEXTURE_FRAGMENT, Object2ObjectMaps.emptyMap());
        GLSMPrograms.glDeleteProgram(link("dhGenericTextures", result));
    }

    static Stream<Arguments> terrainFetchModes() {
        return Stream.of(
            Arguments.of(new IrisExtendedChunkVertexType(), VertexFetchMode.ATTRIBUTES),
            Arguments.of(new IrisQuadRelativeChunkVertexType(), VertexFetchMode.PULLED),
            Arguments.of(new IrisQuadRelativeChunkVertexType(), VertexFetchMode.PULLED_STORAGE));
    }

    static Stream<Arguments> voxelizerFetchModes() {
        return Stream.of(
            Arguments.of(new IrisExtendedChunkVertexType(), VertexFetchMode.ATTRIBUTES),
            Arguments.of(new IrisQuadRelativeChunkVertexType(), VertexFetchMode.PULLED));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("terrainFetchModes")
    void celeritasTerrainLinks(ChunkVertexType vertexType, VertexFetchMode mode) {
        assumeTrue(mode != VertexFetchMode.PULLED_STORAGE || GLStateManager.capabilities.OpenGL43, "storage pulling needs GL 4.3");
        final Map<PatchShaderType, String> result = TransformPatcher.patchCeleritasTerrain(TransformTestSupport.terrainVertex("vec4").replace("color = gl_Color;", "color = gl_Color * mc_chunkFade;"), null, TransformTestSupport.TERRAIN_FRAGMENT, vertexType, mode, true);
        final int program = link("celeritasTerrain" + mode, result);
        try {
            assertEquals(mode == VertexFetchMode.PULLED, GLSMPrograms.glGetUniformLocation(program, "u_VertexData") != -1, () -> result.get(PatchShaderType.VERTEX));
            assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "iris_ChunkFade"), () -> result.get(PatchShaderType.VERTEX));
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("voxelizerFetchModes")
    void voxelizerComputeCompiles(ChunkVertexType vertexType, VertexFetchMode mode) {
        assumeTrue(RenderSystem.supportsCompute(), "compute shaders unsupported");
        final RwImageStoreExtractor.Result extracted = TransformTestSupport.extractTerrainVoxelizer(vertexType, mode);
        assertNotNull(extracted);
        GLSMPrograms.glDeleteShader(GlTestSupport.compile(ShaderType.COMPUTE.id, extracted.computeSource()));
    }

    @Test
    void pulledTerrainSamplersKeepTheVertexDataUnit() {
        final int freeUnits = SamplerLimits.get().getMaxTextureUnits() - IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS.size() - 1;
        final Map<PatchShaderType, String> result = TransformPatcher.patchCeleritasTerrain(MANY_SAMPLERS_VERTEX, null, manySamplersFragment(freeUnits + 1), new IrisQuadRelativeChunkVertexType(), VertexFetchMode.PULLED, false);
        final int program = link("pulledTerrainSamplers", result);
        try {
            final ProgramSamplers.Builder builder = IrisSamplers.terrainSamplerBuilder(program);
            for (int i = 0; i < freeUnits; i++) {
                assertTrue(builder.addDynamicSampler(TextureType.TEXTURE_2D, () -> 0, () -> null, "s" + i), "s" + i + " must be active");
            }
            assertThrows(ProgramSamplers.OutOfTextureUnitsException.class, () -> builder.addDynamicSampler(TextureType.TEXTURE_2D, () -> 0, () -> null, "s" + freeUnits));
            final ProgramSamplers samplers = builder.build();
            GLSMPrograms.glUseProgram(program);
            samplers.update();
            assertEquals(DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT, samplerUnit(program, VertexFetchGenerator.VERTEX_DATA_SAMPLER));
            for (int i = 0; i < freeUnits; i++) {
                assertNotEquals(DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT, samplerUnit(program, "s" + i), "s" + i);
            }
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"uniform sampler2D texture;\nuniform sampler2D gcolor;", "uniform sampler2D texture, gcolor;", "uniform sampler2D gcolor, texture;"})
    void textureAndGcolorDeclaredTogetherBecomeOneGtexture(String declarations) {
        final String vertex = """
            #version 120
            varying vec2 uv;
            void main() {
                uv = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;
        final String fragment = """
            #version 120
            %s
            varying vec2 uv;
            void main() {
                gl_FragData[0] = texture2D(texture, uv) + texture2D(gcolor, uv);
            }
            """.formatted(declarations);
        final Map<PatchShaderType, String> result = TransformPatcher.patchAttributes(vertex, null, null, null, fragment, InputAvailability.BOTH);
        final int program = link("textureAndGcolor", result);
        try {
            assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "gtexture"), () -> result.get(PatchShaderType.FRAGMENT));
            assertEquals(1, TransformTestSupport.occurrences(TransformTestSupport.squash(result.get(PatchShaderType.FRAGMENT)), "uniformsampler2Dgtexture"), () -> result.get(PatchShaderType.FRAGMENT));
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void invariantVaryingMissingFromTheVertexStageGetsAnInvariantOut() {
        final String vertex = """
            #version 120
            void main() {
                gl_Position = ftransform();
            }
            """;
        final String fragment = """
            #version 120
            invariant varying vec2 uv;
            void main() {
                gl_FragData[0] = vec4(uv, 0.0, 1.0);
            }
            """;
        final Map<PatchShaderType, String> result = TransformPatcher.patchAttributes(vertex, null, null, null, fragment, InputAvailability.BOTH);
        final int program = link("invariantIn", result);
        try {
            final String squashed = TransformTestSupport.squash(result.get(PatchShaderType.VERTEX));
            assertTrue(squashed.contains("invariantoutvec2uv;"), squashed);
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void extraTexCoordsAndTheThirdTextureMatrixLink() {
        final String vertex = """
            #version 120
            varying vec4 color;
            void main() {
                color = gl_MultiTexCoord5 + gl_TextureMatrix[2] * gl_MultiTexCoord2;
                gl_Position = ftransform();
            }
            """;
        final String fragment = """
            #version 120
            varying vec4 color;
            void main() {
                gl_FragData[0] = color;
            }
            """;
        final Map<String, Map<PatchShaderType, String>> programs = Map.of(
            "gbuffersTexCoords", TransformPatcher.patchAttributes(vertex, null, null, null, fragment, InputAvailability.BOTH),
            "terrainTexCoords", TransformPatcher.patchCeleritasTerrain(TransformTestSupport.terrainVertex("vec4").replace("color = gl_Color;", "color = gl_Color * (gl_MultiTexCoord5 + gl_TextureMatrix[2] * gl_MultiTexCoord2);"), null, TransformTestSupport.TERRAIN_FRAGMENT, new IrisExtendedChunkVertexType(), VertexFetchMode.ATTRIBUTES, false));
        for (Map.Entry<String, Map<PatchShaderType, String>> entry : programs.entrySet()) {
            final int program = link(entry.getKey(), entry.getValue());
            try {
                assertNotEquals(-1, GLSMPrograms.glGetUniformLocation(program, "iris_LightmapTextureMatrix"), () -> entry.getValue().get(PatchShaderType.VERTEX));
            } finally {
                GLSMPrograms.glDeleteProgram(program);
            }
        }
    }

    @Test
    void unsetStructGlobalGetsZeroAndLinks() {
        final String vertex = """
            #version 120
            varying vec2 uv;
            void main() {
                uv = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;
        final String fragment = """
            #version 120
            struct Sky { vec3 sunglow; vec3 light[2]; };
            struct Surface { Sky sky; bool water; float depth; };
            Surface surface;
            varying vec2 uv;
            void main() {
                surface.depth = uv.x;
                surface.water = uv.y > 0.5;
                surface.sky.light[0] = vec3(uv, 0.0);
                gl_FragData[0] = vec4(surface.sky.sunglow + surface.sky.light[0] + surface.sky.light[1], surface.water ? 1.0 : surface.depth);
            }
            """;
        final Map<PatchShaderType, String> result = TransformPatcher.patchComposite(vertex, null, fragment);
        final int program = link("unsetStructGlobal", result);
        try {
            final String squashed = TransformTestSupport.squash(result.get(PatchShaderType.FRAGMENT));
            assertTrue(squashed.contains("surface=Surface(Sky("), squashed);
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static int samplerUnit(int program, String name) {
        final int location = GLSMPrograms.glGetUniformLocation(program, name);
        assertNotEquals(-1, location, name);
        final IntBuffer value = ByteBuffer.allocateDirect(16 * Integer.BYTES).order(ByteOrder.nativeOrder()).asIntBuffer();
        GLSMPrograms.glGetUniform(program, location, value);
        return value.get(0);
    }
}
