package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PrewarmTreeHandoffEquivalenceTest {

    private static final String HEADER = "#version 460 core\n";

    @AfterEach
    void clearBlocks() {
        GLSMHooks.perFrameUniformBlock = null;
        GLSMHooks.perPassUniformBlock = null;
    }

    private static Arguments shader(String name, int glShaderType, PerFrameUniformBlock perFrame, String body) {
        return Arguments.of(name, glShaderType, perFrame, body);
    }

    static Stream<Arguments> shaders() {
        return Stream.of(
            shader("minimalFragment", GL20.GL_FRAGMENT_SHADER, null,
                "layout(location = 0) out vec4 fragColor;\n"
                    + "void main() { fragColor = vec4(1.0); }\n"),
            shader("unusedSamplerStripped", GL20.GL_FRAGMENT_SHADER, null,
                "uniform sampler2D u_Unused;\n"
                    + "uniform sampler2D u_Used;\n"
                    + "layout(location = 0) out vec4 fragColor;\n"
                    + "void main() { fragColor = texture(u_Used, vec2(0.5)); }\n"),
            shader("perFrameBlockInjection", GL20.GL_FRAGMENT_SHADER, new PerFrameUniformBlock(List.of(
                new Member("cameraPosition", UniformType.VEC3),
                new Member("frameTimeCounter", UniformType.FLOAT))),
                "uniform float frameTimeCounter;\n"
                    + "layout(location = 0) out vec4 fragColor;\n"
                    + "void main() { fragColor = vec4(frameTimeCounter); }\n"),
            shader("vertexClipZAndUnlocatedInputs", GL20.GL_VERTEX_SHADER, new PerFrameUniformBlock(List.of(
                new Member("cameraPosition", UniformType.VEC3))),
                "layout(location = 0) in vec3 a_Position;\n"
                    + "in vec2 a_TexCoord;\n"
                    + "uniform vec3 cameraPosition;\n"
                    + "out vec2 v_TexCoord;\n"
                    + "void main() {\n"
                    + "    v_TexCoord = a_TexCoord;\n"
                    + "    gl_Position = vec4(a_Position - cameraPosition, 1.0);\n"
                    + "}\n"),
            shader("boolUniformMetadata", GL20.GL_FRAGMENT_SHADER, null,
                "uniform bool u_Enabled;\n"
                    + "layout(location = 0) out vec4 fragColor;\n"
                    + "void main() { fragColor = vec4(u_Enabled ? 1.0 : 0.0); }\n"),
            shader("texelFetchPath", GL20.GL_FRAGMENT_SHADER, null,
                "uniform sampler2D u_Data;\n"
                    + "layout(location = 0) out vec4 fragColor;\n"
                    + "void main() { fragColor = texelFetch(u_Data, ivec2(0), 0); }\n"),
            shader("cppKeywordLocal", GL20.GL_FRAGMENT_SHADER, null,
                "layout(location = 0) in vec4 v_Color;\n"
                    + "layout(location = 0) out vec4 fragColor;\n"
                    + "vec4 trace(vec4 c) {\n"
                    + "    vec4 try = c * 0.5;\n"
                    + "    if (try.a > -0.5) return try;\n"
                    + "    return c;\n"
                    + "}\n"
                    + "void main() { fragColor = trace(v_Color); }\n"),
            shader("geometryStage", GL32.GL_GEOMETRY_SHADER, null,
                "layout(triangles) in;\n"
                    + "layout(triangle_strip, max_vertices = 3) out;\n"
                    + "void main() {\n"
                    + "    for (int i = 0; i < 3; i++) {\n"
                    + "        gl_Position = gl_in[i].gl_Position;\n"
                    + "        EmitVertex();\n"
                    + "    }\n"
                    + "    EndPrimitive();\n"
                    + "}\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("shaders")
    void treeHandoffMatchesReparse(String label, int glShaderType, PerFrameUniformBlock perFrame, String body) {
        GLSMHooks.perFrameUniformBlock = perFrame;

        final GLSLParser.Translation_unitContext tree = ShaderParser.parseShader(body).full();
        GlslTransformUtils.restoreReservedWordsInTree(tree);
        final String printedBody = GlslTransformUtils.getFormattedShaderRebased(tree, "");
        final String finalSource = HEADER + printedBody;

        GlslVulkanPreprocess.clearCache();
        final ShaderTransform.Transformed reparse = ShaderTransform.applyPrewarmTransformsFull(ShaderTransformChain.SDL_OPTIONS, finalSource, glShaderType, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock);
        GlslVulkanPreprocess.clearCache();
        final ShaderTransform.Transformed treeFed = ShaderTransform.applyPrewarmTransformsFull(ShaderTransformChain.SDL_OPTIONS, finalSource, tree, HEADER.length(), glShaderType, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock);

        assertArrayEquals(spirv(reparse.source(), glShaderType, label), spirv(treeFed.source(), glShaderType, label), "tree handoff compiled differently from re-parse for " + label);
        assertEquals(reparse.boolUniforms(), treeFed.boolUniforms(), "bool uniforms diverged for " + label);
    }

    private static byte[] spirv(String source, int glShaderType, String label) {
        final SpirvCompiler.Result result = SpirvCompiler.compile(source, ShaderTransform.shaderKindFor(glShaderType), label, SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), () -> label + " failed to compile: " + result.error() + "\n" + source);
        final ByteBuffer words = result.spirv().duplicate();
        final byte[] bytes = new byte[words.remaining()];
        words.get(bytes);
        return bytes;
    }
}
