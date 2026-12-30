package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Programs;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferImageCopy;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@VkGlRig
class TextureFormatChangeTest extends GlSuite {

    private static final int T2 = GL11.GL_TEXTURE_2D;
    private static final int ALPHA = GL11.GL_ALPHA;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;

    private int texture;

    @BeforeEach
    void create() {
        texture = tex.gen();
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
    }

    private void image(int level, int internalFormat, int width, int format, double... pixels) {
        GLSMTextures.glBindTexture(T2, texture);
        GLSMTextures.glTexImage2D(T2, level, internalFormat, width, 1, 0, format, UBYTE, Buf.elements(UBYTE, pixels));
    }

    private void write(int format, int width, double... pixels) {
        GLSMTextures.glBindTexture(T2, texture);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        GLSMTextures.glTexSubImage2D(T2, 0, 0, 0, width, 1, format, UBYTE, Buf.elements(UBYTE, pixels));
    }

    private void bindToImageUnit(int format) {
        GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_READ_WRITE, format);
    }

    private ImageVersion stored() {
        return GlRigAccess.image(GlRig.session(), texture);
    }

    static void makeAttachable(int texture, int layer) {
        final int framebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        if (layer < 0) Tex.attach(GL30.GL_FRAMEBUFFER, C0, texture);
        else GLSMFramebuffer.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, C0, texture, 0, layer);
        GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
    }

    private void makeAttachable() {
        makeAttachable(texture, -1);
    }

    private static byte[] texels(ImageVersion image, int level) {
        final int size = image.levelWidth(level) * image.levelHeight(level) * image.format().texelBytes();
        final Recorders recorders = GlRig.session().recorders;
        final Recorder recorder = GlRig.session().recorder().recorder;
        recorders.flush(recorder, "test readback");
        final Allocations.Buffer to = recorders.acquireReadback(size);
        final CommandRecorder commands = recorder.commands();
        assertTrue(recorder.uses().read(image));
        commands.require(image.image(), image.layerRange(level, 0), ImageUse.TRANSFER_SRC);
        commands.flushBarriers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
            copy.get(0).imageSubresource().set(VK10.VK_IMAGE_ASPECT_COLOR_BIT, level, 0, 1);
            copy.get(0).imageExtent().set(image.levelWidth(level), image.levelHeight(level), 1);
            VK10.vkCmdCopyImageToBuffer(commands.cmd(), image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.handle(), copy);
        }
        BarrierBatch.afterCopies(commands.cmd());
        recorders.waitFor(recorders.flush(recorder, "test readback"));
        final byte[] out = new byte[size];
        MemoryUtil.memByteBuffer(to.mapped(), size).get(out);
        recorders.releaseReadback(to);
        return out;
    }

    private void assertStored(int level, double... bytes) {
        assertArrayEquals(Buf.bytes(Buf.elements(UBYTE, bytes)), Arrays.copyOf(texels(stored(), level), bytes.length));
    }

    @Test
    void fewerChannelsMoveIntoFour() {
        image(0, GL11.GL_LUMINANCE_ALPHA, 2, GL11.GL_LUMINANCE_ALPHA, 1, 2, 3, 4);
        image(1, GL11.GL_LUMINANCE_ALPHA, 1, GL11.GL_LUMINANCE_ALPHA, 5, 6);
        assertEquals(2, stored().format().texelBytes());
        makeAttachable();
        assertStored(0, 1, 1, 1, 2, 3, 3, 3, 4);
        assertStored(1, 5, 5, 5, 6);
        write(GL11.GL_LUMINANCE_ALPHA, 2, 6, 7, 8, 9);
        assertStored(0, 6, 6, 6, 7, 8, 8, 8, 9);
    }

    @Test
    void alphaIsUploadedIntoFourChannels() {
        image(0, ALPHA, 2, ALPHA, 7, 8);
        makeAttachable();
        write(ALPHA, 2, 5, 6);
        assertStored(0, 255, 255, 255, 5, 255, 255, 255, 6);
        write(GL11.GL_RGBA, 2, 1, 2, 3, 4, 5, 6, 7, 8);
        assertStored(0, 255, 255, 255, 4, 255, 255, 255, 8);
    }

    private static void duringAnotherThreadsRecording(Runnable upload, Runnable change) throws InterruptedException {
        GLSMDraws.glFlush();
        final CountDownLatch recorded = new CountDownLatch(1);
        final AtomicBoolean done = new AtomicBoolean();
        final Worker worker = Worker.withContext("uploads", () -> {
            try {
                upload.run();
            } finally {
                recorded.countDown();
            }
            while (!done.get()) {
                Thread.sleep(1L);
                GlRig.session().operation();
            }
        });
        try {
            ContextRig.await(recorded, "the upload");
            change.run();
        } finally {
            done.set(true);
            worker.join();
        }
    }

    @Test
    void aGrowingImageTakesAlongWhatAnotherThreadHasRecorded() throws InterruptedException {
        image(0, GL11.GL_RGBA8, 2, GL11.GL_RGBA, 1, 2, 3, 4, 5, 6, 7, 8);
        duringAnotherThreadsRecording(() -> write(GL11.GL_RGBA, 2, 8, 7, 6, 5, 4, 3, 2, 1), () -> image(1, GL11.GL_RGBA8, 1, GL11.GL_RGBA, 9, 9, 9, 9));
        assertEquals(2, stored().levels());
        assertStored(0, 8, 7, 6, 5, 4, 3, 2, 1);
        assertStored(1, 9, 9, 9, 9);
    }

    @Test
    void sharedExponentsMoveIntoHalfFloats() {
        GLSMTextures.glBindTexture(T2, texture);
        Tex.image(T2, 0, GL30.GL_RGB9_E5, 1, 1, GL11.GL_RGB, GL30.GL_UNSIGNED_INT_5_9_9_9_REV, PixelCodec.floatToRgb9e5(1.0f, 0.5f, 0.0f));
        bindToImageUnit(GL30.GL_RGBA16F);
        assumeTrue(stored().format().vkFormat() == VK10.VK_FORMAT_R16G16B16A16_SFLOAT, "the device stores to the shared exponent format or to neither");
        assertStored(0, 0, 0x3C, 0, 0x38, 0, 0, 0, 0x3C);
    }

    @Test
    void anImageUnitDoesNotReplaceAnSrgbImage() {
        image(0, GL21.GL_SRGB8_ALPHA8, 1, GL11.GL_RGBA, 1, 2, 3, 4);
        final ImageVersion before = stored();
        bindToImageUnit(GL11.GL_RGBA8);
        assertSame(before, stored());
    }

    @Test
    void anSrgbTextureOnAnImageUnitIsStoredToOnceItIsLinear() {
        image(0, GL21.GL_SRGB8_ALPHA8, 1, GL11.GL_RGBA, 1, 2, 3, 4);
        bindToImageUnit(GL11.GL_RGBA8);
        image(0, GL11.GL_RGBA8, 1, GL11.GL_RGBA, 1, 2, 3, 4);
        Programs.dispatch(programs.compute("layout(local_size_x = 1) in;\nlayout(rgba8, binding = 0) writeonly uniform image2D image;\nvoid main() { imageStore(image, ivec2(0), vec4(1, 0, 0, 1)); }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_ALL_BARRIER_BITS);
        assertStored(0, 255, 0, 0, 255);
    }
}
