package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Commands;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.frame.UseState;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkExtent3D;
import org.lwjgl.vulkan.VkImageSubresourceLayers;
import org.lwjgl.vulkan.VkOffset3D;

public final class ImageUploader {

    private final Recorder recorder;
    private final UseState state = new UseState();
    private final StreamingRing.Slice slice = new StreamingRing.Slice();

    public ImageUploader(Recorder recorder) {
        this.recorder = recorder;
    }

    public static int offsetAlignment(FormatInfo format) {
        final int block = format.texelBytes();
        return !format.isColor() || block < 4 ? 4 : block;
    }

    public boolean upload(ImageVersion image, ImageRegion region, long buffer, @Nullable TrackedVersion source) {
        final int aspects = image.format().storageAspects();
        check(image, region, aspects);
        final boolean wholeSubresources = region.x == 0 && region.y == 0 && region.z == 0 && region.width == image.levelWidth(region.level)
            && region.height == image.levelHeight(region.level) && region.depth == image.levelDepth(region.level) && region.aspects == aspects;

        final Commands commands = forWrite(image, source);
        if (commands == null) return false;
        final SubresourceRange range = image.range(region.level, region.baseLayer, region.layerCount);
        if (wholeSubresources) commands.discard(image.image(), range, ImageUse.TRANSFER_DST);
        else commands.require(image.image(), range, ImageUse.TRANSFER_DST);
        commands.flushBarriers();
        final VkCommandBuffer cmd = commands.cmd();
        final boolean readsInFrame = source != null && commands == recorder.commands();
        if (readsInFrame) BarrierBatch.beforeCopies(cmd);
        copy(cmd, image, region, buffer, false);
        if (readsInFrame) BarrierBatch.afterCopies(cmd);
        recorder.worked(1);
        return true;
    }

    public @Nullable Commands forWrite(ImageVersion image, @Nullable TrackedVersion source) {
        VersionUses.read(image, state);
        boolean inFrame = state.usedByFrame;
        if (!inFrame && source != null) {
            VersionUses.read(source, state);
            inFrame = state.writtenByFrame;
        }
        if (!inFrame) return recorder.uploads().beginImageWrite(source, image);
        return recorder.uses().write(image) && (source == null || recorder.uses().read(source)) ? recorder.commands() : null;
    }

    private static void check(ImageVersion image, ImageRegion r, int aspects) {
        if (r.level < 0 || r.level >= image.levels() || r.baseLayer < 0 || r.layerCount < 1 || r.baseLayer + r.layerCount > image.layers()
            || r.x < 0 || r.y < 0 || r.z < 0 || r.width < 1 || r.height < 1 || r.depth < 1 || r.x + r.width > image.levelWidth(r.level)
            || r.y + r.height > image.levelHeight(r.level) || r.z + r.depth > image.levelDepth(r.level)
            || r.aspects == 0 || (r.aspects & ~aspects) != 0) {
            throw new IllegalArgumentException("upload outside " + image + ": level " + r.level + ", layers " + r.baseLayer + "+" + r.layerCount);
        }
        final FormatInfo format = image.format();
        final int alignment = offsetAlignment(format);
        if (r.rowLength != 0 && r.rowLength < r.width || r.imageHeight != 0 && r.imageHeight < r.height
            || (r.aspects & ~VK10.VK_IMAGE_ASPECT_STENCIL_BIT) != 0 && r.offset % alignment != 0
            || (r.aspects & VK10.VK_IMAGE_ASPECT_STENCIL_BIT) != 0 && r.stencilOffset % alignment != 0) {
            throw new IllegalArgumentException("upload layout Vulkan cannot copy into " + image + ": at " + r.x + "," + r.y + " size " + r.width + "x" + r.height
                + ", row length " + r.rowLength + ", image height " + r.imageHeight + ", offsets " + r.offset + " and " + r.stencilOffset);
        }
    }

    public static long stencilOffset(FormatInfo format, ImageRegion r) {
        final int others = r.aspects & ~VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
        return others == 0 ? 0L : r.texels() * format.copyBytes(others) + 3L & -4L;
    }

    public static long stagedBytes(FormatInfo format, ImageRegion r) {
        return stencilOffset(format, r) + ((r.aspects & VK10.VK_IMAGE_ASPECT_STENCIL_BIT) != 0 ? r.texels() : 0L);
    }

    public boolean copyThroughBuffer(ImageVersion a, ImageRegion from, ImageVersion b, ImageRegion to) {
        final long bytes = stagedBytes(a.format(), from);
        if (!recorder.uses().read(a) || !recorder.uses().write(b)) return false;
        recorder.staging().alloc(bytes, offsetAlignment(a.format()), slice);
        from.offset = to.offset = slice.offset();
        from.stencilOffset = to.stencilOffset = slice.offset() + stencilOffset(a.format(), from);
        final long buffer = slice.buffer().handle();
        final CommandRecorder commands = recorder.commands();
        commands.require(a.image(), a.range(from.level, from.baseLayer, from.layerCount), ImageUse.TRANSFER_SRC);
        if (a != b) commands.require(b.image(), b.range(to.level, to.baseLayer, to.layerCount), ImageUse.TRANSFER_DST);
        copy(commands.outsideRendering(), a, from, buffer, true);
        BarrierBatch.betweenCopies(commands.cmd());
        if (a == b) commands.require(b.image(), b.range(to.level, to.baseLayer, to.layerCount), ImageUse.TRANSFER_DST);
        copy(commands.outsideRendering(), b, to, buffer, false);
        recorder.worked(2);
        return true;
    }

    public static void copy(VkCommandBuffer cmd, ImageVersion image, ImageRegion r, long buffer, boolean toBuffer) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final int count = Integer.bitCount(r.aspects);
            final long regions = stack.ncalloc(VkBufferImageCopy.ALIGNOF, count, VkBufferImageCopy.SIZEOF);
            long region = regions;
            for (int left = r.aspects; left != 0; left &= left - 1, region += VkBufferImageCopy.SIZEOF) {
                final int aspect = Integer.lowestOneBit(left);
                VkBufferImageCopy.nbufferOffset(region, aspect == VK10.VK_IMAGE_ASPECT_STENCIL_BIT ? r.stencilOffset : r.offset);
                VkBufferImageCopy.nbufferRowLength(region, r.rowLength);
                VkBufferImageCopy.nbufferImageHeight(region, r.imageHeight);
                layers(region + VkBufferImageCopy.IMAGESUBRESOURCE, aspect, r.level, r.baseLayer, r.layerCount);
                offset(region + VkBufferImageCopy.IMAGEOFFSET, r.x, r.y, r.z);
                final long extent = region + VkBufferImageCopy.IMAGEEXTENT;
                VkExtent3D.nwidth(extent, r.width);
                VkExtent3D.nheight(extent, r.height);
                VkExtent3D.ndepth(extent, r.depth);
            }
            if (toBuffer) VK10.nvkCmdCopyImageToBuffer(cmd, image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, count, regions);
            else VK10.nvkCmdCopyBufferToImage(cmd, buffer, image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, count, regions);
        }
    }

    public static void layers(long at, int aspects, int level, int baseLayer, int layerCount) {
        VkImageSubresourceLayers.naspectMask(at, aspects);
        VkImageSubresourceLayers.nmipLevel(at, level);
        VkImageSubresourceLayers.nbaseArrayLayer(at, baseLayer);
        VkImageSubresourceLayers.nlayerCount(at, layerCount);
    }

    public static void offset(long at, int x, int y, int z) {
        VkOffset3D.nx(at, x);
        VkOffset3D.ny(at, y);
        VkOffset3D.nz(at, z);
    }
}
