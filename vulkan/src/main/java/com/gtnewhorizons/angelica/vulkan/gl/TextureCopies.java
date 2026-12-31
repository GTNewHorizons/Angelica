package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.pipeline.ClearPlan;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageRegion;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerState;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkClearDepthStencilValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageSubresourceRange;

import java.nio.ByteBuffer;

final class TextureCopies {

    private static final int RGB_CHANNELS = 3;
    private static final int RGBA_CHANNELS = 4;
    private static final double SRGB_LINEAR_LIMIT = 0.04045;
    private static final double SRGB_LINEAR_SLOPE = 12.92;
    private static final double SRGB_OFFSET = 0.055;
    private static final double SRGB_GAMMA = 2.4;

    private static final class Side {
        private TextureObject texture;
        private int level;
        private int internalFormat;
        private int width;
        private int height;
        private int depth;

        private ImageVersion image;
        private int imageLevel;
        private int layer;
        private int z;
        private final ImageRegion region = new ImageRegion();

        private ImageRegion region(int x, int y, int width, int height, int depth) {
            final boolean volume = is3D(image);
            return region.set(imageLevel, layer, volume ? 1 : depth, x, y, z, width, height, volume ? depth : 1, image.format().glAspects());
        }
    }

    private final VulkanSession session;
    private final RecorderState r;
    private final Recorder recorder;
    private final Side from = new Side();
    private final Side to = new Side();
    private final SamplerState filters = new SamplerState();
    private final int[] given = new int[RGBA_CHANNELS];
    private final int[] stored = new int[RGBA_CHANNELS];

    TextureCopies(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        recorder = r.recorder;
    }

    void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ, int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ, int width, int height, int depth) {
        try {
            while (true) {
                if (!prepare(from, srcName, srcTarget, srcLevel, srcZ, depth) || !prepare(to, dstName, dstTarget, dstLevel, dstZ, depth)) return;
                if (!check(srcX, srcY, srcZ, dstX, dstY, dstZ, width, height, depth)) return;
                if (width == 0 || height == 0 || depth == 0 || copy(srcX, srcY, srcZ, dstX, dstY, dstZ, width, height, depth)) break;
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private boolean prepare(Side side, int name, int target, int level, int z, int depth) {
        if (name == 0) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        side.level = level;
        switch (target) {
            case GL11.GL_TEXTURE_1D, GL30.GL_TEXTURE_1D_ARRAY, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL31.GL_TEXTURE_RECTANGLE, GL30.GL_TEXTURE_2D_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> {}
            default -> {
                return GlErrors.reject(GL11.GL_INVALID_ENUM);
            }
        }
        final TextureObject t = session.textures.get(name);
        if (t == null) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        if (!isComplete(t)) return GlErrors.reject(GL11.GL_INVALID_OPERATION);
        if (t.target != target) return GlErrors.reject(GL11.GL_INVALID_ENUM);
        if (level < 0 || level >= TextureObject.MAX_LEVELS) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        final boolean cube = target == GL13.GL_TEXTURE_CUBE_MAP;
        if (cube) {
            if (z < 0 || z >= t.faces()) return GlErrors.reject(GL11.GL_INVALID_VALUE);
            for (int face = z; face < Math.min(t.faces(), z + (long) depth); face++) {
                if (t.level(face, level) == null) return GlErrors.reject(GL11.GL_INVALID_VALUE);
            }
        }
        final Level l = t.level(cube ? z : 0, level);
        if (l == null) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        side.texture = t;
        side.internalFormat = l.internalFormat();
        side.width = l.width();
        side.height = TextureObject.extentHeight(target, l);
        side.depth = cube ? t.faces() : TextureObject.layers(target, l) * TextureObject.extentDepth(target, l);
        return true;
    }

    private boolean isComplete(TextureObject t) {
        filters.magFilter = GL11.GL_NEAREST;
        filters.minFilter = SamplerMapping.isMipmapped(t.sampler.minFilter) ? GL11.GL_NEAREST_MIPMAP_NEAREST : GL11.GL_NEAREST;
        return t.complete(filters);
    }

    private boolean check(int srcX, int srcY, int srcZ, int dstX, int dstY, int dstZ, int width, int height, int depth) {
        if (!inBounds(from, srcX, srcY, srcZ, width, height, depth) || !inBounds(to, dstX, dstY, dstZ, width, height, depth)) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        if (!compatible(from.internalFormat, to.internalFormat)) return GlErrors.reject(GL11.GL_INVALID_OPERATION);
        return true;
    }

    private static boolean inBounds(Side side, int x, int y, int z, int width, int height, int depth) {
        return width >= 0 && height >= 0 && depth >= 0 && x >= 0 && y >= 0 && z >= 0 && width <= side.width - x && height <= side.height - y && depth <= side.depth - z;
    }

    private static boolean selectSlice(Side side, int z) {
        side.z = 0;
        final TextureObject t = side.texture;
        final boolean cube = t.target == GL13.GL_TEXTURE_CUBE_MAP;
        final Level l = t.level(cube ? Math.max(z, 0) : 0, side.level);
        if (l == null || l.image() == null) return false;
        side.image = l.image();
        side.imageLevel = l.imageLevel();
        side.layer = l.baseLayer();
        if (t.target == GL12.GL_TEXTURE_3D) side.z = z;
        else if (!cube) side.layer += z;
        return true;
    }

    static boolean compatible(int from, int to) {
        return from == to || classBytes(from) != 0 && classBytes(from) == classBytes(to);
    }

    private static int classBytes(int internalFormat) {
        if (internalFormat == GL30.GL_RGB9_E5) return Integer.BYTES;
        final TexelLayout texels = TexelLayout.ofSized(internalFormat);
        return texels == null ? 0 : texels.texelBytes();
    }

    private boolean copy(int srcX, int srcY, int srcZ, int dstX, int dstY, int dstZ, int width, int height, int depth) {
        if (oneImage(from, srcZ, depth) && oneImage(to, dstZ, depth)) return copySlices(srcX, srcY, dstX, dstY, width, height, depth);
        final boolean backwards = dstZ > srcZ;
        for (int i = 0; i < depth; i++) {
            final int z = backwards ? depth - 1 - i : i;
            if (!selectSlice(from, srcZ + z) || !selectSlice(to, dstZ + z)) return true;
            if (!copySlices(srcX, srcY, dstX, dstY, width, height, 1)) return false;
        }
        return true;
    }

    private static boolean oneImage(Side side, int z, int depth) {
        if (!selectSlice(side, z + depth - 1)) return false;
        final ImageVersion image = side.image;
        final int level = side.imageLevel;
        final int last = side.layer + side.z;
        for (int i = depth - 2; i >= 0; i--) {
            if (!selectSlice(side, z + i) || side.image != image || side.imageLevel != level || side.layer + side.z != last - (depth - 1 - i)) return false;
        }
        return true;
    }

    private static boolean intersect(int a, int b, int length) {
        return a < b + length && b < a + length;
    }

    private boolean copySlices(int srcX, int srcY, int dstX, int dstY, int width, int height, int depth) {
        final ImageVersion a = from.image;
        final ImageVersion b = to.image;
        final boolean overlapping = a == b && from.imageLevel == to.imageLevel && intersect(from.layer + from.z, to.layer + to.z, depth) && intersect(srcX, dstX, width) && intersect(srcY, dstY, height);
        final boolean sameTexels = sameTexels(a.format(), from.internalFormat, b.format(), to.internalFormat);
        if (!overlapping && sameTexels && is1D(a) == is1D(b)) return copyImage(srcX, srcY, dstX, dstY, width, height, depth);
        if (sameTexels) return copyThroughBuffer(srcX, srcY, dstX, dstY, width, height, depth);
        if (from.internalFormat == to.internalFormat) return draw(srcX, srcY, dstX, dstY, width, height, depth);
        Approximation.IMAGE_COPY.report();
        return true;
    }

    static boolean sameTexels(FormatInfo source, int from, FormatInfo destination, int to) {
        final boolean sameFormat = source.vkFormat() == destination.vkFormat();
        if (sameFormat && from == to) return true;
        return (sameFormat || source.isColor() && destination.isColor() && source.texelBytes() == destination.texelBytes()) && holdsGlTexels(source, from) && holdsGlTexels(destination, to);
    }

    private static boolean is1D(ImageVersion image) {
        return image.glTarget() == GL11.GL_TEXTURE_1D || image.glTarget() == GL30.GL_TEXTURE_1D_ARRAY;
    }

    private static boolean is3D(ImageVersion image) {
        return image.glTarget() == GL12.GL_TEXTURE_3D;
    }

    private static boolean holdsGlTexels(FormatInfo info, int internalFormat) {
        final int bytes = classBytes(internalFormat);
        final int stored = info.texelBytes();
        return bytes != 0 && info.numeric() == info.glNumeric() && info.texels() != TexelLayout.BGRA8_UNORM && (stored == bytes || bytes % RGB_CHANNELS == 0 && stored == bytes / RGB_CHANNELS * RGBA_CHANNELS);
    }

    private boolean copyImage(int srcX, int srcY, int dstX, int dstY, int width, int height, int depth) {
        final ImageVersion a = from.image;
        final ImageVersion b = to.image;
        session.recorders.awaitWriters(recorder, a);
        session.recorders.awaitWriters(recorder, b);
        if (!recorder.uses().read(a) || !recorder.uses().write(b)) return false;
        final CommandRecorder commands = recorder.commands();
        final int fromLayers = is3D(a) ? 1 : depth;
        final int toLayers = is3D(b) ? 1 : depth;
        final boolean inPlace = a == b && from.imageLevel == to.imageLevel && intersect(from.layer, to.layer, fromLayers);
        if (inPlace) {
            final int first = Math.min(from.layer, to.layer);
            commands.require(a.image(), a.range(from.imageLevel, first, Math.max(from.layer, to.layer) + fromLayers - first), ImageBlits.IN_PLACE);
        } else {
            commands.require(a.image(), a.range(from.imageLevel, from.layer, fromLayers), ImageUse.TRANSFER_SRC);
            commands.require(b.image(), b.range(to.imageLevel, to.layer, toLayers), ImageUse.TRANSFER_DST);
        }
        final ImageRegion read = from.region(srcX, srcY, width, height, depth);
        final ImageRegion written = to.region(dstX, dstY, width, height, depth);
        read.aspects = a.format().storageAspects();
        written.aspects = b.format().storageAspects();
        ImageBlits.copy(commands.outsideRendering(), a, inPlace ? ImageBlits.IN_PLACE : ImageUse.TRANSFER_SRC, read, b, inPlace ? ImageBlits.IN_PLACE : ImageUse.TRANSFER_DST, written);
        recorder.worked(1);
        return true;
    }

    private boolean copyThroughBuffer(int srcX, int srcY, int dstX, int dstY, int width, int height, int depth) {
        session.recorders.awaitWriters(recorder, from.image);
        session.recorders.awaitWriters(recorder, to.image);
        recorder.serveRequests();
        return r.images.copyThroughBuffer(from.image, from.region(srcX, srcY, width, height, depth), to.image, to.region(dstX, dstY, width, height, depth));
    }

    private boolean draw(int srcX, int srcY, int dstX, int dstY, int width, int height, int depth) {
        for (int i = 0; i < depth; i++) {
            final Surface source = r.copyTex.asStored(from.image, from.imageLevel, from.layer + from.z + i);
            final Surface destination = r.copyTex.asStored(to.image, to.imageLevel, to.layer + to.z + i);
            if (!r.copyTex.copy(source, to.texture, destination, srcX, srcY, dstX, dstY, width, height)) return false;
        }
        return true;
    }

    void clearTexImage(int texture, int level, int format, int type, @Nullable ByteBuffer data) {
        final TextureObject t = texture == 0 ? null : session.textures.get(texture);
        if (t == null || t.target == GL31.GL_TEXTURE_BUFFER || level < 0 || level >= session.textures.checks.maxLevels(t.target)) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
            return;
        }
        for (int face = 0; face < t.faces(); face++) {
            if (t.level(face, level) == null) {
                GlErrors.record(GL11.GL_INVALID_OPERATION);
                return;
            }
        }
        final Level first = t.level(0, level);
        if (first == null || !checkClear(first, format, type)) return;
        final int pixelBytes = GLTypes.pixelBytes(format, type);
        if (data != null && data.remaining() < pixelBytes) return;
        try {
            for (int face = 0; face < t.faces(); face++) {
                while (true) {
                    final Level l = t.level(face, level);
                    if (l == null || l.image() == null || clear(t, l, format, type, data)) break;
                }
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private static boolean checkClear(Level l, int format, int type) {
        final int error = PixelCodec.checkFormatAndType(format, type);
        if (GlErrors.record(error)) return false;
        final int base = TextureChecks.baseFormat(l.internalFormat());
        final boolean color = PixelCodec.isColorFormat(format);
        final boolean agree = (!PixelCodec.isColorFormat(base) || color) && isDepth(base) == isDepth(format) && !(base == GL11.GL_STENCIL_INDEX && color);
        if (!agree || color && PixelCodec.isIntegerFormat(format) != l.format().isInteger()) return GlErrors.reject(GL11.GL_INVALID_OPERATION);
        return true;
    }

    private static boolean isDepth(int format) {
        return format == GL11.GL_DEPTH_COMPONENT || format == GL30.GL_DEPTH_STENCIL;
    }

    private boolean clear(TextureObject t, Level l, int format, int type, @Nullable ByteBuffer data) {
        final ImageVersion image = l.image();
        final FormatInfo info = l.format();
        session.recorders.awaitWriters(recorder, image);
        if (!recorder.uses().write(image)) return false;
        final int aspects = info.glAspects() & TextureReadback.aspects(format);
        final CommandRecorder commands = recorder.commands();
        final int layers = TextureObject.layers(t.target, l);
        if (aspects != image.format().storageAspects()) {
            commands.require(image.image(), image.range(l.imageLevel(), l.baseLayer(), layers), ImageUse.TRANSFER_DST);
        } else {
            commands.discard(image.image(), image.range(l.imageLevel(), l.baseLayer(), layers), ImageUse.TRANSFER_DST);
        }
        final VkCommandBuffer cmd = commands.outsideRendering();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).aspectMask(aspects).baseMipLevel(l.imageLevel()).levelCount(1).baseArrayLayer(l.baseLayer()).layerCount(layers);
            if (info.isColor()) {
                VK10.vkCmdClearColorImage(cmd, image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, clearColor(stack, info, format, type, data), range);
            } else {
                final VkClearDepthStencilValue value = VkClearDepthStencilValue.calloc(stack);
                if (data != null) {
                    final long pixel = MemoryUtil.memAddress(data);
                    value.set((float) Math.clamp(TexelWriter.depth(pixel, type), 0.0, 1.0), TexelWriter.stencil(pixel, type) & ClearPlan.STENCIL_BITS);
                }
                VK10.vkCmdClearDepthStencilImage(cmd, image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, value, range);
            }
        }
        recorder.worked(1);
        return true;
    }

    private VkClearColorValue clearColor(MemoryStack stack, FormatInfo info, int format, int type, @Nullable ByteBuffer data) {
        final VkClearColorValue value = VkClearColorValue.calloc(stack);
        if (data != null) PixelCodec.decodeToRgba32(format, type, MemoryUtil.memAddress(data), 1, value.address());
        for (int i = 0; i < given.length; i++) {
            given[i] = value.uint32(i);
        }
        info.storageColor(given, stored);
        for (int i = 0; i < stored.length; i++) {
            value.uint32(i, stored[i]);
        }
        if (!info.isSrgb()) return value;
        for (int i = 0; i < RGB_CHANNELS; i++) {
            value.float32(i, srgbToLinear(value.float32(i)));
        }
        return value;
    }

    private static float srgbToLinear(double encoded) {
        return (float) (encoded <= SRGB_LINEAR_LIMIT ? encoded / SRGB_LINEAR_SLOPE : Math.pow((encoded + SRGB_OFFSET) / (1.0 + SRGB_OFFSET), SRGB_GAMMA));
    }
}
