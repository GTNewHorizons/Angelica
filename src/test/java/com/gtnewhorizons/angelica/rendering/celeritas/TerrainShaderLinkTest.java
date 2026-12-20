package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import net.coderbot.iris.pipeline.transform.TransformTestSupport;
import org.embeddedt.embeddium.impl.gl.attribute.GlVertexAttribute;
import org.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import org.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import org.embeddedt.embeddium.impl.gl.shader.ShaderType;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderBindingPoints;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexLayout;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
class TerrainShaderLinkTest {

    private static final String VSH = "sodium:blocks/block_layer_opaque.vsh";
    private static final String FSH = "angelica:blocks/block_layer_opaque.fsh";

    private static final int MIPPED_LEVELS = 4;

    enum Filter {
        PLAIN(false, false, false),
        TEXEL_SNAP(true, false, false),
        RGSS(true, true, false),
        ANISOTROPIC(true, false, true),
        RGSS_ANISOTROPIC(true, true, true);

        final boolean texelSnap, rgss, anisotropic;

        Filter(boolean texelSnap, boolean rgss, boolean anisotropic) {
            this.texelSnap = texelSnap;
            this.rgss = rgss;
            this.anisotropic = anisotropic;
        }
    }

    private static final Map<String, ChunkVertexType> VERTEX_TYPES = new LinkedHashMap<>();
    static {
        VERTEX_TYPES.put("VANILLA_LIKE", ChunkMeshFormats.VANILLA_LIKE);
        VERTEX_TYPES.put("COMPACT", ChunkMeshFormats.COMPACT);
        VERTEX_TYPES.put("QUAD_RELATIVE", ChunkMeshFormats.QUAD_RELATIVE);
    }

    static Stream<Arguments> variants() {
        final List<Arguments> out = new ArrayList<>();
        for (ChunkFogMode fog : ChunkFogMode.values()) {
            for (String vertex : VERTEX_TYPES.keySet()) {
                for (Filter filter : Filter.values()) {
                    for (boolean noMips : new boolean[] {false, true}) {
                        out.add(Arguments.of(fog, vertex, filter, noMips));
                    }
                }
            }
        }
        return out.stream();
    }

    static ShaderConstants constants(ChunkFogMode fog, ChunkVertexType vertexType, VertexFetchMode mode, Filter filter, boolean noMips) {
        final ShaderConstants.Builder b = ShaderConstants.builder();
        b.addAll(fog.getDefines());
        b.add("USE_FRAGMENT_DISCARD");
        b.add("USE_CHUNK_FADE_IN");
        if (mode.isPulled()) {
            b.add("USE_VERTEX_PULLING");
        }
        VertexFetchGenerator.requiredExtensions(mode).forEach(b::requireExtension);
        b.addAll(AngelicaRenderPassConfiguration.samplerDefines(filter.rgss, filter.texelSnap, filter.anisotropic, noMips ? 0 : MIPPED_LEVELS));
        vertexType.getDefines().forEach(b::add);
        b.addAll(QuadPrimitiveType.TRIANGULATED.getDefines());
        return b.build();
    }

    private static String source(ShaderType type, String name, ShaderConstants constants, Map<String, String> generatedSources) {
        return ShaderParser.parseShader(ShaderLoader.getShaderSource(name), ShaderLoader.sourceProvider(generatedSources), constants.with(type.stageDefine));
    }

    private static int compile(ShaderType type, String name, ShaderConstants constants, Map<String, String> generatedSources) {
        return GlTestSupport.compile(type.id, source(type, name, constants, generatedSources));
    }

    private static Map<String, String> generatedSources(ChunkVertexType vertexType, VertexFetchMode mode) {
        return VertexFetchGenerator.sources(vertexType, QuadPrimitiveType.TRIANGULATED.getVerticesPerPrimitive(), mode, false);
    }

    static int link(ChunkVertexType vertexType, VertexFetchMode mode, ShaderConstants constants) {
        final Map<String, String> generatedSources = generatedSources(vertexType, mode);
        final int vsh = compile(ShaderType.VERTEX, VSH, constants, generatedSources);
        int fsh = 0;
        try {
            fsh = compile(ShaderType.FRAGMENT, FSH, constants, generatedSources);
            final int program = GLSMPrograms.glCreateProgram();
            GLSMPrograms.glAttachShader(program, vsh);
            GLSMPrograms.glAttachShader(program, fsh);
            if (mode == VertexFetchMode.ATTRIBUTES) {
                int i = 0;
                for (GlVertexAttribute attr : ChunkVertexLayout.requireAttributes(vertexType.getLayout()).getAttributes()) {
                    GLSMPrograms.glBindAttribLocation(program, i++, attr.getName());
                }
            }
            GLSMPrograms.glBindFragDataLocation(program, ChunkShaderBindingPoints.FRAG_COLOR, "fragColor");
            GLSMPrograms.glLinkProgram(program);
            final int status = GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS);
            final String log = GLSMPrograms.glGetProgramInfoLog(program, 8192);
            if (status != GL11.GL_TRUE) GLSMPrograms.glDeleteProgram(program);
            assertEquals(GL11.GL_TRUE, status, () -> "terrain program failed to link with " + constants.getDefineStrings() + ":\n" + log);
            return program;
        } finally {
            if (fsh != 0) GLSMPrograms.glDeleteShader(fsh);
            GLSMPrograms.glDeleteShader(vsh);
        }
    }

    @ParameterizedTest(name = "fog={0} vertex={1} filter={2} noMips={3}")
    @MethodSource("variants")
    void links(ChunkFogMode fog, String vertex, Filter filter, boolean noMips) {
        final ChunkVertexType vertexType = VERTEX_TYPES.get(vertex);
        final VertexFetchMode mode = vertexType.getLayout().supportsAttributeFetch() ? VertexFetchMode.ATTRIBUTES : VertexFetchMode.PULLED;
        final ShaderConstants constants = constants(fog, vertexType, mode, filter, noMips);
        GLSMPrograms.glDeleteProgram(link(vertexType, mode, constants));
        if (mode == VertexFetchMode.PULLED) {
            TransformTestSupport.assertBufferTexturesLowered(source(ShaderType.VERTEX, VSH, constants, generatedSources(vertexType, mode)), vertex);
        }
    }
}
