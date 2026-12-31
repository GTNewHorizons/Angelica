package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class ImageUploadGpuTest {

    private static final int SIZE = 64;
    private static final int TEXELS = SIZE * SIZE;

    @RegisterExtension final VkRig rig = new VkRig();

    private Recorders recorders;
    private ImageVersion image;

    @BeforeEach
    void open() {
        recorders = rig.recorders();
        final FormatInfo format = FormatTable.of(rig.physicalDevice()).resolve(GL11.GL_RGBA8);
        final ImageAllocator images = new ImageAllocator(rig.device(), recorders::forget);
        image = assertInstanceOf(ImageVersion.class, images.create("rig", GL11.GL_TEXTURE_2D, format, SIZE, SIZE, 1, 1));
    }

    @AfterEach
    void close() {
        rig.shutdownRecorders();
        image.destroy();
    }

    private void upload(long offset, long buffer, VkRig.Buf source) {
        final ImageRegion region = new ImageRegion().set(0, 0, 1, 0, 0, 0, SIZE, SIZE, 1, VK10.VK_IMAGE_ASPECT_COLOR_BIT);
        region.offset = offset;
        assertTrue(new ImageUploader(rig.recorder()).upload(image, region, buffer, source));
    }

    private VkRig.Buf read() {
        final Recorder r = rig.recorder();
        final VkRig.Buf to = rig.buffer(TEXELS * 4L);
        assertTrue(r.uses().read(image));
        assertTrue(r.uses().write(to));
        r.commands().require(image.image(), ImageUse.TRANSFER_SRC);
        final VkCommandBuffer cmd = r.commands().outsideRendering();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.get(0).imageSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
            region.get(0).imageExtent().set(SIZE, SIZE, 1);
            VK10.vkCmdCopyImageToBuffer(cmd, image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.handle(), region);
        }
        BarrierBatch.afterCopies(cmd);
        return to;
    }

    @Test
    void thePixelBufferOfAnUploadCanBeWrittenRightAfter() {
        final StreamingRing.Slice before = VkRig.slice(rig.recorder(), VkRig.ramp(1, TEXELS * 4L));
        upload(before.offset(), before.buffer().handle(), null);
        final VkRig.Buf pixels = rig.buffer(TEXELS * 4L);
        rig.upload(rig.recorder(), pixels, 100);
        recorders.flush(rig.recorder(), "pixels");
        read();
        upload(0L, pixels.handle(), pixels);
        VK10.vkCmdFillBuffer(rig.recorder().commands().outsideRendering(), pixels.handle(), 0L, TEXELS * 4L, 0);
        assertArrayEquals(VkRig.ramp(100, TEXELS * 4), rig.words(read()));
    }
}
