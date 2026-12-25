package net.coderbot.iris.shadows;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.dsa.DSACore;
import com.gtnewhorizons.angelica.glsm.dsa.DSAUnsupported;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ShaderProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;

@GLCoreTest
class ShadowTerrainSnapshotGLTest {
    private static final int SIZE = 16;

    /** Mesa before 27 moves a texture on its first mipmap generation; framebuffers it was attached to follow only when bound again. */
    @ParameterizedTest(name = "direct state access: {0}")
    @ValueSource(booleans = {true, false})
    void snapshotSurvivesMipmapGeneration(boolean directStateAccess) {
        assumeTrue(!directStateAccess || GLStateManager.capabilities.GL_ARB_direct_state_access, "no direct state access");
        final Object previous = Reflect.getStatic(RenderSystem.class, "dsaState");
        Reflect.setStatic(RenderSystem.class, "dsaState", directStateAccess ? new DSACore() : new DSAUnsupported());
        final ShadowRenderTargets targets = new ShadowRenderTargets(mock(WorldRenderingPipeline.class), SIZE, new PackShadowDirectives(ShaderProperties.empty()));
        try {
            final GlFramebuffer framebuffer = targets.createFramebufferWritingToMain(new int[] {0, 1});
            final int[] textures = {targets.get(0).getMainTexture(), targets.get(1).getMainTexture(), targets.getDepthTexture().getTextureId()};
            fill(framebuffer, 0.0F);
            targets.captureTerrainSnapshot();
            for (int texture : textures) RenderSystem.generateMipmaps(texture, GL11.GL_TEXTURE_2D);
            fill(framebuffer, 1.0F);
            targets.restoreTerrainSnapshot();
            assertArrayEquals(new float[] {0.0F, 0.0F, 0.0F}, read(textures), "restored after the maps moved");

            fill(framebuffer, 1.0F);
            targets.captureTerrainSnapshot();
            fill(framebuffer, 0.0F);
            targets.restoreTerrainSnapshot();
            assertArrayEquals(new float[] {1.0F, 1.0F, 1.0F}, read(textures), "captured after the maps moved");
        } finally {
            targets.destroy();
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            Reflect.setStatic(RenderSystem.class, "dsaState", previous);
        }
    }

    private static void fill(GlFramebuffer framebuffer, float value) {
        framebuffer.bind();
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glClearDepth(value);
        GLSMBlend.glClearColor(value, value, value, value);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
    }

    private static float[] read(int[] textures) {
        final float[] texels = new float[textures.length];
        final ByteBuffer pixels = BufferUtils.createByteBuffer(SIZE * SIZE * Float.BYTES);
        for (int i = 0; i < textures.length; i++) {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, textures[i]);
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, i == 2 ? GL11.GL_DEPTH_COMPONENT : GL11.GL_RED, GL11.GL_FLOAT, pixels);
            texels[i] = pixels.getFloat(0);
        }
        return texels;
    }
}
