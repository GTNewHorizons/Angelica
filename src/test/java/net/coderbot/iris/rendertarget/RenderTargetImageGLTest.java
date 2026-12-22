package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelType;
import net.coderbot.iris.gl.program.ProgramImages;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class RenderTargetImageGLTest {
    private static final String STORE_SHADER = """
        #version 430 core
        layout(local_size_x = 1) in;
        layout(rgba8) uniform image2D img;
        void main() {
            imageStore(img, ivec2(1, 0), vec4(1.0));
        }
        """;

    @Test
    void defaultFormatColorBufferAcceptsComputeImageStores() {
        assumeTrue(RenderSystem.supportsCompute(), "compute shaders unsupported");
        final RenderTarget target = RenderTarget.builder()
            .setDimensions(4, 1)
            .setInternalFormat(InternalTextureFormat.RGBA)
            .setPixelFormat(PixelFormat.RGBA)
            .setPixelType(PixelType.UNSIGNED_BYTE)
            .build();
        final int program = GlTestSupport.link(GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, STORE_SHADER));
        try {
            GLSMPrograms.glUseProgram(program);
            final int before = readTexel(target.getMainTexture(), 0);
            final ProgramImages.Builder images = ProgramImages.builder(program);
            images.addTextureImage(target::getMainTexture, InternalTextureFormat.RGBA, "img");
            images.build().update();
            GLSMPrograms.glDispatchCompute(1, 1, 1);
            GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);

            assertEquals(0xFFFFFFFF, readTexel(target.getMainTexture(), 1));
            assertEquals(before, readTexel(target.getMainTexture(), 0));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            target.destroy();
        }
    }

    private static int readTexel(int texture, int x) {
        final IntBuffer pixels = BufferUtils.createIntBuffer(4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return pixels.get(x);
    }
}
