package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.pipeline.transform.parameter.CeleritasTerrainParameters;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.lwjgl.opengl.GL20;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.ShaderPrinter;
import org.taumc.glsl.Transformer;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public final class TransformTestSupport {

    public static final InputAvailability TEX_LM = InputAvailability.of(true, true);

    private static final String TERRAIN_VOX_VERTEX = String.join("\n",
        "#version 460 core",
        "in vec4 mc_Entity;",
        "in vec3 at_midBlock;",
        "writeonly uniform uimage3D voxel_img;",
        "out vec4 color;",
        "void main() {",
        "    color = gl_Color;",
        "    gl_Position = ftransform();",
        "    imageStore(voxel_img, ivec3(at_midBlock), uvec4(uint(mc_Entity.x), 0u, 0u, 0u));",
        "}",
        "");

    private static final String TERRAIN_VOX_FRAGMENT = "#version 460 core\nin vec4 color;\nout vec4 fragColor;\nvoid main() { fragColor = color; }";

    private static final String TERRAIN_VERTEX = """
        #version 120
        attribute vec4 mc_Entity;
        attribute vec4 mc_midTexCoord;
        attribute vec4 at_tangent;
        attribute %s at_midBlock;
        varying vec4 color;
        varying vec2 texcoord;
        varying vec2 lmcoord;
        varying vec4 data;
        void main() {
            color = gl_Color;
            texcoord = gl_MultiTexCoord0.xy;
            lmcoord = gl_MultiTexCoord1.xy / 240.0;
            float sample = mc_Entity.z;
            data = vec4(gl_Normal, mc_Entity.x) + vec4(mc_midTexCoord.xy, at_tangent.w, dot(at_midBlock, at_midBlock)) + vec4(at_tangent.xyz, mc_Entity.y + sample);
            gl_Position = ftransform() + gl_ModelViewProjectionMatrix * gl_Vertex;
        }
        """;

    public static final String TERRAIN_FRAGMENT = """
        #version 120
        varying vec4 color;
        varying vec2 texcoord;
        varying vec2 lmcoord;
        varying vec4 data;
        void main() {
            gl_FragData[0] = color * vec4(texcoord, lmcoord) * data;
        }
        """;

    private TransformTestSupport() {}

    public static String terrainVertex(String midBlockType) {
        return String.format(TERRAIN_VERTEX, midBlockType);
    }

    public static void assertBufferTexturesLowered(String vertexSource, String name) {
        assertTrue(vertexSource.contains(GlslVulkanPreprocess.BUFFER_TEXTURE_TYPE), () -> name + " reads no buffer texture\n\n" + vertexSource);
        final GlslVulkanPreprocess.Result lowered = assertDoesNotThrow(() -> GlslVulkanPreprocess.run(vertexSource, GL20.GL_VERTEX_SHADER, name, true));
        assertNotNull(lowered, () -> name + " did not parse\n\n" + vertexSource);
        assertFalse(lowered.rewrittenSource().contains(GlslVulkanPreprocess.BUFFER_TEXTURE_TYPE), lowered::rewrittenSource);
    }

    public static RwImageStoreExtractor.Result extractTerrainVoxelizer(ChunkVertexType vertexType, VertexFetchMode mode) {
        final int savedGlsl = pinGlslVersion(460);
        try {
            final Map<PatchShaderType, String> out = ShaderTransformer.transform(TERRAIN_VOX_VERTEX, null, null, null, TERRAIN_VOX_FRAGMENT, new CeleritasTerrainParameters(Patch.CELERITAS_TERRAIN, vertexType, mode, false));
            return RwImageStoreExtractor.tryExtract(out.get(PatchShaderType.VERTEX), PatchShaderType.VERTEX, "CELERITAS_TERRAIN");
        } finally {
            restoreGlslVersion(savedGlsl);
        }
    }

    /** Returns the previous value for {@link #restoreGlslVersion}. */
    public static int pinGlslVersion(int version) {
        final int previous = Reflect.getStatic(RenderSystem.class, "maxGlslVersion");
        Reflect.setStatic(RenderSystem.class, "maxGlslVersion", version);
        ShaderTransformer.init();
        return previous;
    }

    public static void restoreGlslVersion(int previous) {
        Reflect.setStatic(RenderSystem.class, "maxGlslVersion", previous);
        clearCaches();
        ShaderTransformer.init();
    }

    public static void clearCaches() {
        TransformPatcher.clearCache();
        ShaderTransformer.clearCache();
    }

    public static Transformer parse(String src) {
        return new Transformer(ShaderParser.parseShader(src).full());
    }

    public static String format(Transformer t) {
        final StringBuilder sb = new StringBuilder();
        t.mutateTree(tree -> sb.append(ShaderPrinter.getFormattedShader(tree)));
        return sb.toString();
    }

    public static int occurrences(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) != -1) { n++; i += needle.length(); }
        return n;
    }

    /** Whitespace runs to one space, trimmed. */
    public static String norm(String s) {
        return s.replaceAll("\\s+", " ").trim();
    }

    /** All whitespace removed. */
    public static String squash(String s) {
        return s.replaceAll("\\s+", "");
    }
}
