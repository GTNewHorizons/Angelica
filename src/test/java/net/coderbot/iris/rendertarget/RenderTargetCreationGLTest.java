package net.coderbot.iris.rendertarget;

import com.google.common.collect.ImmutableSet;
import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.texture.DepthBufferFormat;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.pipeline.ClearPass;
import net.coderbot.iris.pipeline.ClearPassCreator;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives.RenderTargetSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.profiler.Profiler;
import org.joml.Vector2i;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@GLCoreTest
class RenderTargetCreationGLTest {
    private static final String SAMPLING_FS = """
        #version 330 core
        uniform sampler2D colortex9;
        uniform sampler2D gaux1;
        uniform sampler2D colortex6;
        out vec4 color;
        void main() { color = texture(colortex9, vec2(0.5)) + texture(gaux1, vec2(0.5)); }
        """;

    @Test
    void onlyUsedTargetsExistAndAreCleared() {
        final Map<Integer, RenderTargetSettings> settings = new HashMap<>();
        for (int i = 0; i < 12; i++) settings.put(i, new RenderTargetSettings());
        Reflect.set(settings.get(9), "clear", false);
        final PackRenderTargetDirectives targetDirectives = mock(PackRenderTargetDirectives.class);
        when(targetDirectives.getRenderTargetSettings()).thenReturn(settings);
        final PackDirectives packDirectives = mock(PackDirectives.class);
        when(packDirectives.getTextureScaleOverride(anyInt(), anyInt(), anyInt())).thenAnswer(call -> new Vector2i(call.<Integer>getArgument(1), call.<Integer>getArgument(2)));

        final DepthTexture depth = new DepthTexture(8, 4, DepthBufferFormat.DEPTH24);
        final RenderTargets targets = new RenderTargets(8, 4, depth.getTextureId(), 0, DepthBufferFormat.DEPTH24, settings, packDirectives);
        final int program = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, SAMPLING_FS);
        try {
            targets.createGbufferFramebuffer(ImmutableSet.of(), new int[] {2, 7});
            IrisSamplers.addRenderTargetSamplers(ProgramSamplers.builder(program, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS), ImmutableSet::of, targets, false, null);
            assertEquals(Set.of(0, 2, 4, 7, 9), created(targets));
            assertEquals(Set.of(0, 2, 4, 7, 9), cleared(targets, ClearPassCreator.createClearPasses(targets, true, targetDirectives)));
            assertEquals(Set.of(0, 2, 4, 7), cleared(targets, ClearPassCreator.createClearPasses(targets, false, targetDirectives)));

            depth.resize(4, 2, DepthBufferFormat.DEPTH24);
            assertTrue(targets.resizeIfNeeded(1, depth.getTextureId(), 4, 2, DepthBufferFormat.DEPTH24, packDirectives));
            assertEquals(Set.of(0, 2, 4, 7, 9), created(targets));
            targets.onFullClear();

            final GlFramebuffer bound = targets.createGbufferFramebuffer(ImmutableSet.of(), new int[] {2, 4, 7});
            bound.bind();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth.getTextureId());
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            targets.createIfUnsure(1);
            assertEquals(depth.getTextureId(), GLSMTextures.getBoundTextureForServerState());
            assertEquals(bound.getId(), GLSMFramebuffer.getDrawFramebuffer());
            for (int i = 0; i < 3; i++) assertEquals(GL30.GL_COLOR_ATTACHMENT0 + i, GL11.glGetInteger(GL20.GL_DRAW_BUFFER0 + i), "draw buffer " + i);
            assertTrue(GLSMRasterizer.getScissorTest().isEnabled());
            assertWhite(targets.get(1).getMainTexture(), 4 * 2);
            assertWhite(targets.get(1).getAltTexture(), 4 * 2);
            assertEquals(Set.of(0, 1, 2, 4, 7), cleared(targets, ClearPassCreator.createClearPasses(targets, false, targetDirectives)));
        } finally {
            GLSMRasterizer.disableScissorTest();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMPrograms.glDeleteProgram(program);
            targets.destroy();
            depth.destroy();
        }
    }

    @Test
    void effectsGetTheDepthBeforeTranslucentsInFullPrecision() {
        final Minecraft previous = Minecraft.getMinecraft(), minecraft = Reflect.allocate(Minecraft.class);
        Reflect.set(minecraft, "mcProfiler", new Profiler());
        Reflect.setStatic(Minecraft.class, "theMinecraft", minecraft);
        final PackDirectives packDirectives = mock(PackDirectives.class, call -> new Vector2i(8, 4));
        final int depth = new DepthTexture(8, 4, DepthBufferFormat.DEPTH).getTextureId(), color = GLSMTextures.glGenTextures();
        RenderSystem.texImage2D(depth, GL11.GL_TEXTURE_2D, 0, GL11.GL_DEPTH_COMPONENT, 8, 4, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, null);
        RenderSystem.texImage2D(color, GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 8, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null);
        final RenderTargets targets = new RenderTargets(8, 4, depth, 0, DepthBufferFormat.DEPTH, Map.of(0, new RenderTargetSettings()), packDirectives);
        final FloatBuffer read = BufferUtils.createFloatBuffer(1);
        try {
            for (int frame = 0; frame < 4; frame++) {
                if (frame == 2) targets.resizeIfNeeded(0, depth, 4, 4, DepthBufferFormat.DEPTH, packDirectives);
                final float value = 0.300005f + frame * 0.1f;
                targets.createFramebufferWritingToMain(new int[] {0}).bind();
                GLSMDepthStencilAlpha.glClearDepth(value);
                GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
                targets.copyPreTranslucentDepth();
                targets.prepareEffectFramebuffer(color).bind();
                GL11.glReadPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, read);
                assertEquals(value, read.get(0), 1.0e-6f, "frame " + frame);
            }
        } finally {
            Reflect.setStatic(Minecraft.class, "theMinecraft", previous);
            targets.destroy();
            GLSMTextures.glDeleteTextures(depth);
            GLSMTextures.glDeleteTextures(color);
        }
    }

    private static Set<Integer> created(RenderTargets targets) {
        final Set<Integer> created = new TreeSet<>();
        for (int i = 0; i < targets.getRenderTargetCount(); i++) {
            if (targets.get(i) != null) created.add(i);
        }
        assertEquals(created.size(), targets.getCreatedTargetCount());
        return created;
    }

    private static Set<Integer> cleared(RenderTargets targets, List<ClearPass> passes) {
        final Set<Integer> textures = new TreeSet<>();
        final int attachments = GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS);
        for (ClearPass pass : passes) {
            final GlFramebuffer framebuffer = pass.getFramebuffer();
            for (int i = 0; i < attachments; i++) textures.add(framebuffer.getColorAttachment(i));
        }
        final Set<Integer> cleared = new TreeSet<>();
        for (int i : created(targets)) {
            final boolean main = textures.contains(targets.get(i).getMainTexture());
            assertEquals(main, textures.contains(targets.get(i).getAltTexture()), "both sides of " + i);
            if (main) cleared.add(i);
        }
        return cleared;
    }

    private static void assertWhite(int texture, int texels) {
        final IntBuffer pixels = BufferUtils.createIntBuffer(texels);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        for (int i = 0; i < texels; i++) assertEquals(0xFFFFFFFF, pixels.get(i), "texel " + i);
    }
}
