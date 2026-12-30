package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.COVER_VS;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

@VkGlRig
class VkRigFeedbackLayoutTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final Pattern STORED_AFTER_SAMPLED = Pattern.compile("vkCmdEndRendering(KHR)?\\(\\): WRITE_AFTER_READ hazard detected\\. vkCmdEndRendering(KHR)? writes to pRenderingInfo\\.pDepthAttachment "
        + "\\(VkImageView 0x\\p{XDigit}+\\[texture \\d+/view\\], storeOp VK_ATTACHMENT_STORE_OP_STORE\\), which was previously read by vkCmdDraw\\.");

    private static final Pattern READ_AFTER_DRAWN = Pattern.compile("vkCmdDraw\\(\\): READ_AFTER_WRITE hazard detected\\. Shader stage VK_SHADER_STAGE_FRAGMENT_BIT reads VkImageView 0x\\p{XDigit}+\\[texture \\d+/view\\], "
        + "which was previously written by another vkCmdDraw command\\.");

    @ParameterizedTest(name = "{0} draws in one scope")
    @CsvSource({"1", "2", "40"})
    void aColorTargetIsReadAtTheTexelThatIsWritten(int draws) {
        final int size = 1024;
        final int color = tex.target(GL11.GL_RGBA8, size, size);
        final int mask = tex.target(GL11.GL_RGBA8, size, size);
        tex.fbo(FBO);
        Tex.attachAll(color, mask);
        Tex.assertComplete();
        GLSMRasterizer.glViewport(0, 0, size, size);
        draw.cover(programs.link(COVER_VS, """
            layout(location = 0) out vec4 color;
            layout(location = 1) out vec4 mask;
            void main() { ivec2 p = ivec2(gl_FragCoord.xy); color = vec4(0.0, 0.0, 0.0, 1.0); mask = vec4(vec3((p.x * 7 + p.y * 13) & 255, (p.x ^ p.y) & 255, p.y & 255) / 255.0, 1.0); }
            """));
        final int program = programs.link(COVER_VS, """
            uniform sampler2D tex;
            layout(location = 0) out vec4 color;
            layout(location = 1) out vec4 mask;
            void main() { ivec2 p = ivec2(gl_FragCoord.xy); if ((p.x + p.y) % 3 == 0) discard; color = vec4(0.0, 1.0, 0.0, 1.0); mask = vec4(texelFetch(tex, p, 0).rgb, 1.0); }
            """);
        GLSMTextures.glBindTexture(T2D, mask);
        for (int i = 0; i < draws; i++) {
            draw.cover(program);
        }
        GLSMTextures.glBindTexture(T2D, 0);
        Tex.assertTexels(size, (x, y) -> rgba(x * 7 + y * 13 & 255, (x ^ y) & 255, y & 255, 255), Tex.rgbaOf(mask, 0, size, size), "read and written back");
        Tex.assertTexels(size, (x, y) -> (x + y) % 3 == 0 ? rgba(0, 0, 0, 255) : GREEN, Tex.rgbaOf(color, 0, size, size), "the other target");
        if (draws > 1) Failures.takeMessages(READ_AFTER_DRAWN);
    }

    @ParameterizedTest(name = "{0}, after a {1}, before a {2}")
    @CsvSource({"mask off, flush, read", "test off, flush, read", "mask off, draw, read", "test off, draw, read", "mask off, clear, read", "mask off, draw, draw", "mask off, draw, clear",
        "written, draw, read", "written, clear, read", "written, masked draw, read"})
    void theAttachedDepthIsSampled(String depthState, String before, String after) {
        final int half = TEXTURE_SIZE / 2;
        final int depth = tex.texture(GL30.GL_DEPTH_COMPONENT32F, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        tex.fbo(FBO, C0, tex.target(GL11.GL_RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        Tex.attach(FBO, GL30.GL_DEPTH_ATTACHMENT, depth);
        Tex.assertComplete();
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        final int program = programs.link(COVER_VS.replace("0.0, 1.0)", "-1.0, 1.0)"), "uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = vec4(texelFetch(tex, ivec2(gl_FragCoord.xy) + ivec2(4, 0), 0).r, 0.0, 0.0, 1.0); }\n");
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        if (before.equals("clear")) clearDepth(0.5);
        else Draw.fixedQuad(-1, -1, 1, 1, 0, BLUE);
        if (before.equals("flush")) GLSMDraws.glFlush();

        if (depthState.equals("test off")) GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
        GLSMTextures.glBindTexture(T2D, depth);
        Tex.scissor(0, 0, half, TEXTURE_SIZE);
        GLSMDepthStencilAlpha.glDepthMask(false);
        if (before.equals("masked draw")) draw.cover(program);
        GLSMDepthStencilAlpha.glDepthMask(!depthState.equals("mask off"));
        draw.cover(program);
        Tex.noScissor();
        if (after.equals("read")) {
            Tex.assertNear(half, (_, _) -> rgba(128, 0, 0, 255), Tex.readRgba(0, 0, half, TEXTURE_SIZE), 1, "the sampled depth");
            assertDepth(depthState.equals("written") ? 0f : 0.5f, 0.5f, "after the draw");
            if (depthState.equals("written")) Failures.takeMessages(STORED_AFTER_SAMPLED);
        }

        GLSMPrograms.glUseProgram(0);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMDepthStencilAlpha.glDepthMask(true);
        if (after.equals("clear")) clearDepth(0.25);
        else Draw.fixedQuad(-1, -1, 1, 1, -0.5f, GREEN);
        assertDepth(depthState.equals("written") ? 0f : 0.25f, 0.25f, "writes work again");
    }

    private static void clearDepth(double depth) {
        GLSMDepthStencilAlpha.glClearDepth(depth);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static void assertDepth(float left, float right, String what) {
        assertArrayEquals(new float[] {left, right}, Tex.readDepth(TEXTURE_SIZE / 2 - 1, 4, 2, 1), 1.0e-3f, what);
    }
}
