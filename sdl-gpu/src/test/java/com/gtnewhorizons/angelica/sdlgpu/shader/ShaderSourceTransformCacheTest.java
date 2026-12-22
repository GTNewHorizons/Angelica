package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderSourceTransformCacheTest {

    private static final String FRAG = """
        #version 460 core
        uniform sampler2D u_Unused;
        uniform sampler2D u_Used;
        layout(location = 0) out vec4 fragColor;
        void main() {
            fragColor = texture(u_Used, vec2(0.5));
        }
        """;

    private static final String VERT = """
        #version 460 core
        layout(location = 0) in vec3 a_Position;
        in vec2 a_TexCoord;
        out vec2 v_TexCoord;
        void main() {
            v_TexCoord = a_TexCoord;
            gl_Position = vec4(a_Position, 1.0);
        }
        """;

    private static final String PFB_FRAG = """
        #version 460 core
        uniform float frameTimeCounter;
        layout(location = 0) out vec4 fragColor;
        void main() {
            fragColor = vec4(frameTimeCounter);
        }
        """;

    private static final String CONDITIONAL_MAIN_VERT = """
        #version 330 core
        #define OC_CORE
        #ifdef OC_CORE
        layout(location = 0) in vec3 a_Position;
        uniform mat4 u_MVP;
        void main() {
            gl_Position = u_MVP * vec4(a_Position, 1.0);
        }
        #else
        uniform mat4 u_ModelMatrix;
        void main() {
            gl_Position = gl_ModelViewProjectionMatrix * u_ModelMatrix * gl_Vertex;
        }
        #endif
        """;

    private static final String CLIP_Z = "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;";

    @BeforeEach
    void reset() {
        ShaderManager.clearPrewarmCache();
        GlslVulkanPreprocess.clearCache();
    }

    @AfterEach
    void clearBlocks() {
        ShaderManager.clearPrewarmCache();
        GlslVulkanPreprocess.clearCache();
        GLSMHooks.perFrameUniformBlock = null;
        GLSMHooks.perPassUniformBlock = null;
    }

    @Test
    void repeatedSourceReusesTheTransform() {
        final String expected = ShaderManager.applyPrewarmTransformsFull(FRAG, GL20.GL_FRAGMENT_SHADER, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock).source();
        GlslVulkanPreprocess.clearCache();

        final ShaderManager sm = new ShaderManager(new Device());
        final int a = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        final int b = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(a, FRAG);
        sm.shaderSource(b, FRAG);

        assertEquals(expected, sm.getShader(a).source);
        assertSame(sm.getShader(a).source, sm.getShader(b).source);
    }

    @Test
    void clearingTheSourceCachesDropsTheTransform() {
        final ShaderManager sm = new ShaderManager(new Device());
        final int before = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        final int after = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(before, FRAG);
        sm.clearSourceCaches();
        sm.shaderSource(after, FRAG);

        assertNotSame(sm.getShader(before).source, sm.getShader(after).source);
    }

    @Test
    void vertexSourceMatchesTheSingleParseAndCarriesClipZ() {
        final String expected = ShaderManager.applyPrewarmTransformsFull(VERT, GL20.GL_VERTEX_SHADER, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock).source();
        GlslVulkanPreprocess.clearCache();

        final ShaderManager sm = new ShaderManager(new Device());
        final int v = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(v, VERT);

        assertEquals(expected, sm.getShader(v).source);
        assertTrue(sm.getShader(v).source.contains(CLIP_Z));
    }

    @Test
    void mainInsideConditionalBlocksIsPreprocessedAndCarriesClipZOnce() {
        final ShaderManager sm = new ShaderManager(new Device());
        final int v = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(v, CONDITIONAL_MAIN_VERT);

        final String out = sm.getShader(v).source;
        assertEquals(out.indexOf(CLIP_Z), out.lastIndexOf(CLIP_Z), out);
        assertTrue(out.contains(CLIP_Z), out);
        assertFalse(out.contains("gl_ModelViewProjectionMatrix"), out);
    }

    @Test
    void blockChangeMissesTheCache() {
        GLSMHooks.perFrameUniformBlock = new PerFrameUniformBlock(List.of(new Member("frameTimeCounter", UniformType.FLOAT)));

        final ShaderManager sm = new ShaderManager(new Device());
        final int withBlock = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(withBlock, PFB_FRAG);
        assertTrue(sm.getShader(withBlock).source.contains("AngelicaPerFrame"));

        GLSMHooks.perFrameUniformBlock = null;
        GlslVulkanPreprocess.clearCache();
        final String expected = ShaderManager.applyPrewarmTransformsFull(PFB_FRAG, GL20.GL_FRAGMENT_SHADER, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock).source();
        GlslVulkanPreprocess.clearCache();

        final int withoutBlock = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(withoutBlock, PFB_FRAG);

        assertEquals(expected, sm.getShader(withoutBlock).source);
        assertFalse(sm.getShader(withoutBlock).source.contains("AngelicaPerFrame"));
    }
}
