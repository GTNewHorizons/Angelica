package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkImageCopy;

import java.util.function.IntUnaryOperator;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.texel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class PaddedAlphaTest extends GlSuite {

    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int ALPHA = GL11.GL_ALPHA;

    private static void blit() {
        GLSMFramebuffer.glBlitFramebuffer(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
    }

    private static void copyRaw(ImageVersion from, ImageVersion to) {
        final Recorder recorder = GlRig.session().operation().recorder;
        assertEquals(from.format().vkFormat(), to.format().vkFormat());
        assertTrue(recorder.uses().read(from) && recorder.uses().write(to));
        final CommandRecorder commands = recorder.commands();
        commands.require(from.image(), ImageUse.TRANSFER_SRC);
        commands.require(to.image(), ImageUse.TRANSFER_DST);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
            region.get(0).srcSubresource().set(VK10.VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.get(0).dstSubresource().set(VK10.VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.get(0).extent().set(TEXTURE_SIZE, TEXTURE_SIZE, 1);
            VK10.vkCmdCopyImage(commands.outsideRendering(), from.handle(), ImageUse.TRANSFER_SRC.layout(), to.handle(), ImageUse.TRANSFER_DST.layout(), region);
        }
    }

    private static void assertOpaque(int[] texels, String what) {
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> texel(x, y) | 0xFF000000, texels, what);
    }

    private static void assertOpaque(int texture, String what) {
        assertOpaque(Tex.rgbaOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE), what);
    }

    @Test
    void itReachesNoAlphaChannel() {
        final int pattern = tex.colors(RGBA8);
        final int rgb = tex.black(GL11.GL_RGB8, TEXTURE_SIZE, TEXTURE_SIZE);
        copyRaw(GlRigAccess.image(GlRig.session(), pattern), GlRigAccess.image(GlRig.session(), rgb));
        tex.reads(rgb);
        assertOpaque(Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "glReadPixels");
        assertOpaque(Buf.ints(buf.packed(TEXTURE_SIZE * TEXTURE_SIZE * 4, () -> GLSMFramebuffer.glReadPixels(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L))), "glReadPixels into a buffer");
        for (int internalFormat : new int[] {RGBA8, GL30.GL_RGBA16F, GL11.GL_RGB8}) {
            final int to = tex.black(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE);
            tex.draws(to);
            blit();
            assertOpaque(to, "blit into 0x" + Integer.toHexString(internalFormat));
        }
        final int copied = tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        GLSMTextures.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        assertOpaque(copied, "glCopyTexSubImage2D");
    }

    @ParameterizedTest(name = "mipmaps: {0}")
    @ValueSource(booleans = {false, true})
    void aTargetThatCannotMoveForLackOfMemoryIsAnError(boolean mipmaps) {
        tex.reads(tex.colors(RGBA8));
        final FormatTable formats = Reflect.get(GlRig.session(), "formats");
        final IntUnaryOperator features = Reflect.get(formats, "optimalFeatures");
        final int alpha;
        Reflect.set(GlRig.session(), "formats", new FormatTable(format -> features.applyAsInt(format) & ~VK10.VK_FORMAT_FEATURE_BLIT_DST_BIT));
        try {
            alpha = tex.texture(ALPHA, TEXTURE_SIZE, TEXTURE_SIZE, ALPHA, GL11.GL_UNSIGNED_BYTE);
            for (int level = 1; TEXTURE_SIZE >> level > 0; level++) {
                Tex.image(GL11.GL_TEXTURE_2D, level, ALPHA, TEXTURE_SIZE >> level, TEXTURE_SIZE >> level, ALPHA, GL11.GL_UNSIGNED_BYTE);
            }
        } finally {
            Reflect.set(GlRig.session(), "formats", formats);
        }
        final ImageVersion image = GlRigAccess.image(GlRig.session(), alpha);
        assertEquals(1, image.format().texelBytes());
        try (Faults none = Faults.noImages(Integer.MAX_VALUE)) {
            GlState.assertError(GL11.GL_OUT_OF_MEMORY, () -> {
                if (mipmaps) GLSMTextures.glGenerateMipmap(GL11.GL_TEXTURE_2D);
                else GLSMTextures.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
            }, "no memory");
            assertTrue(none.asked() > 0);
            assertSame(image, GlRigAccess.image(GlRig.session(), alpha));
        }
    }
}
