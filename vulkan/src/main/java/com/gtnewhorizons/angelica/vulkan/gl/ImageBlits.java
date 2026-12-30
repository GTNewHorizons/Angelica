package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.gl.FallbackTextures.Sampled;
import com.gtnewhorizons.angelica.vulkan.gl.InternalPasses.Output;
import com.gtnewhorizons.angelica.vulkan.gl.InternalPasses.PassProgram;
import com.gtnewhorizons.angelica.vulkan.gl.InternalPasses.Source;
import com.gtnewhorizons.angelica.vulkan.pipeline.ClearPlan;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect.Path;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.NumericType;
import com.gtnewhorizons.angelica.vulkan.resource.ImageRegion;
import com.gtnewhorizons.angelica.vulkan.resource.ImageUploader;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkExtent3D;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageCopy;
import org.lwjgl.vulkan.VkOffset3D;

final class ImageBlits implements RecorderLayer {

    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = GL11.GL_DEPTH_BUFFER_BIT;
    private static final int STENCIL = GL11.GL_STENCIL_BUFFER_BIT;

    static final ImageUse IN_PLACE = ImageUse.of(VK10.VK_IMAGE_LAYOUT_GENERAL, VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK13.VK_ACCESS_2_TRANSFER_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT);
    private static final int SLOT_BITS = 8;
    private static final int STENCIL_BITS = 8;
    private static final int UNIFORM_BYTES = 80;
    private static final int SOURCE_CORNER_AT = 0;
    private static final int SOURCE_STEP_AT = 8;
    private static final int TARGET_CORNER_AT = 16;
    private static final int LAST_TEXEL_AT = 24;
    private static final int SOURCE_Z_AT = 32;
    private static final int LAST_SLICE_AT = 36;
    private static final int LINEAR_AT = 40;
    private static final int CHANNELS_AT = 48;
    private static final int RANGE_AT = 64;
    private static final int CLAMPS_AT = 72;
    private static final int STENCIL_BIT_AT = 76;

    private final VulkanSession session;
    private final RecorderState r;
    private final Recorder recorder;
    private final Surface[] kept = new Surface[2 << SLOT_BITS];
    private final ScratchImage aside;
    private final ScratchImage canvas;
    private final ImageRegion read = new ImageRegion();
    private final ImageRegion written = new ImageRegion();

    private int framebufferReadWidth;
    private int framebufferReadHeight;
    private boolean linear;
    private float z;

    ImageBlits(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        recorder = r.recorder;
        aside = new ScratchImage(session, "blit source");
        canvas = new ScratchImage(session, "blit target");
        recorder.addLayer(this);
    }

    Surface surface(ImageVersion image, int level, int layer, int vkFormat) {
        final int slot = slot(image.serial, level, layer, vkFormat);
        final Surface newer = kept[slot];
        if (newer != null && newer.is(image, level, layer, vkFormat)) return newer;
        final Surface older = kept[slot + 1];
        kept[slot + 1] = newer;
        return kept[slot] = older != null && older.is(image, level, layer, vkFormat) ? older : new Surface(image, level, layer, vkFormat);
    }

    static int slot(long serial, int level, int layer, int vkFormat) {
        final long key = ((serial * 31L + level) * 31L + layer) * 31L + vkFormat;
        return (int) (key * 0x9E3779B97F4A7C15L >>> Long.SIZE - SLOT_BITS) << 1;
    }

    Surface surface(Attachment a) {
        final ImageVersion image = Framebuffers.image(a);
        return surface(image, a.range().baseLevel(), a.range().baseLayer() + a.slice(), a.format());
    }

    boolean blit(Surface from, Surface to, BlitRect rect, int buffers, int filter, boolean srgb, int readWidth, int readHeight) {
        if (rect.empty()) return true;
        session.recorders.awaitWriters(recorder, from.image);
        session.recorders.awaitWriters(recorder, to.image);
        framebufferReadWidth = readWidth;
        framebufferReadHeight = readHeight;
        linear = filter == GL11.GL_LINEAR;
        final Path path = path(from, to, rect, buffers, srgb);
        if (buffers != (DEPTH | STENCIL) || path == Path.COPY || path == Path.BLIT) return blit(from, to, rect, buffers, path, srgb);
        return blit(from, to, rect, DEPTH, path(from, to, rect, DEPTH, srgb), srgb) && blit(from, to, rect, STENCIL, path(from, to, rect, STENCIL, srgb), srgb);
    }

    private boolean blit(Surface from, Surface to, BlitRect rect, int buffers, Path path, boolean srgb) {
        if (path != Path.COPY && from.sharesRange(to)) {
            final Surface copy = setAside(from, rect);
            return copy != null && blit(copy, to, rect, buffers, path(copy, to, rect, buffers, srgb), srgb);
        }
        return switch (path) {
            case NOTHING -> true;
            case COPY -> copy(from, to, (int) rect.srcX0, (int) rect.srcY0, rect.dstX0, rect.dstY0, rect.dstX1 - rect.dstX0, rect.dstY1 - rect.dstY0, aspects(buffers));
            case BLIT -> blitImage(from, to, rect, aspects(buffers));
            default -> draw(from, to, rect, buffers, from.slice() + 0.5f);
        };
    }

    static boolean draws(Surface from, Surface to, BlitRect rect, int buffers) {
        return switch (path(from, to, rect, buffers, false, false, from.width, from.height)) {
            case NOTHING, COPY, BLIT -> false;
            default -> true;
        };
    }

    private Path path(Surface from, Surface to, BlitRect rect, int buffers, boolean srgb) {
        return path(from, to, rect, buffers, linear, srgb, framebufferReadWidth, framebufferReadHeight);
    }

    static Path path(Surface from, Surface to, BlitRect rect, int buffers, boolean linear, boolean srgb, int readWidth, int readHeight) {
        final int buffer = Integer.lowestOneBit(buffers);
        final Path path = rect.path(from.image.format(), to.image.format(), buffer, linear ? GL11.GL_LINEAR : GL11.GL_NEAREST, srgb, from.sharesTexels(to));
        return switch (path) {
            case COPY, BLIT -> isCommand(path, from, to, buffers, linear && (readWidth < from.width || readHeight < from.height)) ? path : Path.DRAW;
            case INVALID_OPERATION -> Path.DRAW;
            default -> path;
        };
    }

    private static boolean isCommand(Path path, Surface from, Surface to, int buffers, boolean stopsInside) {
        if (buffers == COLOR && (!storesColorAsIs(to.image.format()) || readsPadding(from.image.format(), to.image.format()))) return false;
        // On both Metal drivers, copying only depth or only stencil overwrites the other one too
        if (path == Path.COPY) return from.isLine() == to.isLine() && aspects(buffers) == from.image.format().storageAspects() && aspects(buffers) == to.image.format().storageAspects();
        return !stopsInside && !misreadsSlices(from.image, from.level, to.level) && (from.isVolume() == to.isVolume() || from.baseLayer() == 0 && to.baseLayer() == 0);
    }

    // MoltenVK reads the wrong slices of a 3D texture when source and target level differ
    static boolean misreadsSlices(ImageVersion from, int level, int toLevel) {
        return from.glTarget() == GL12.GL_TEXTURE_3D && level != toLevel;
    }

    private static boolean storesColorAsIs(FormatInfo format) {
        for (int i = 0; i < format.channels(); i++) {
            final int source = SamplerMapping.borderSource(format, VK10.VK_IMAGE_ASPECT_COLOR_BIT, i);
            if (source >= 0 && source != i) return false;
        }
        return true;
    }

    private static boolean readsPadding(FormatInfo from, FormatInfo to) {
        for (int i = 0; i < to.channels(); i++) {
            if (SamplerMapping.borderSource(to, VK10.VK_IMAGE_ASPECT_COLOR_BIT, i) == i && Swizzle.component(from.viewSwizzle(), i) != Swizzle.component(Swizzle.IDENTITY, i)) return true;
        }
        return false;
    }

    private static int aspects(int buffers) {
        if (buffers == COLOR) return VK10.VK_IMAGE_ASPECT_COLOR_BIT;
        return ((buffers & DEPTH) != 0 ? VK10.VK_IMAGE_ASPECT_DEPTH_BIT : 0) | ((buffers & STENCIL) != 0 ? VK10.VK_IMAGE_ASPECT_STENCIL_BIT : 0);
    }

    private @Nullable Surface setAside(Surface from, BlitRect rect) {
        final int x0 = Math.max(0, (int) Math.floor(Math.min(rect.srcX0, rect.srcX1)) - 1);
        final int y0 = Math.max(0, (int) Math.floor(Math.min(rect.srcY0, rect.srcY1)) - 1);
        final int x1 = Math.min(from.width, (int) Math.ceil(Math.max(rect.srcX0, rect.srcX1)) + 1);
        final int y1 = Math.min(from.height, (int) Math.ceil(Math.max(rect.srcY0, rect.srcY1)) + 1);
        final Surface copy = surface(aside.get(from), 0, 0, from.vkFormat);
        return copy(from, copy, x0, y0, x0, y0, x1 - x0, y1 - y0, from.image.format().storageAspects()) ? copy : null;
    }

    private @Nullable VkCommandBuffer begin(Surface from, Surface to, boolean replaced) {
        if (!recorder.uses().read(from.image) || !recorder.uses().write(to.image)) return null;
        recorder.worked(1);
        final CommandRecorder commands = recorder.commands();
        if (from.sharesRange(to)) {
            commands.require(from.image.image(), from.range(), IN_PLACE);
        } else {
            commands.require(from.image.image(), from.range(), ImageUse.TRANSFER_SRC);
            if (replaced) commands.discard(to.image.image(), to.range(), ImageUse.TRANSFER_DST);
            else commands.require(to.image.image(), to.range(), ImageUse.TRANSFER_DST);
        }
        return commands.outsideRendering();
    }

    static boolean replaces(Surface to, int width, int height, int aspects) {
        return width == to.width && height == to.height && aspects == to.image.format().storageAspects() && !to.isVolume();
    }

    void copy(ImageVersion from, ImageVersion to) {
        copy(surface(from, 0, 0, from.format().vkFormat()), surface(to, 0, 0, to.format().vkFormat()), 0, 0, 0, 0, from.width(), from.height(), VK10.VK_IMAGE_ASPECT_COLOR_BIT);
    }

    private boolean copy(Surface from, Surface to, int srcX, int srcY, int dstX, int dstY, int width, int height, int aspects) {
        final VkCommandBuffer cmd = begin(from, to, replaces(to, width, height, aspects));
        if (cmd == null) return false;
        copy(cmd, from.image, from.sharesRange(to) ? IN_PLACE : ImageUse.TRANSFER_SRC, read.set(from.level, from.baseLayer(), 1, srcX, srcY, from.slice(), width, height, 1, aspects),
            to.image, from.sharesRange(to) ? IN_PLACE : ImageUse.TRANSFER_DST, written.set(to.level, to.baseLayer(), 1, dstX, dstY, to.slice(), width, height, 1, aspects));
        return true;
    }

    static void copy(VkCommandBuffer cmd, ImageVersion from, ImageUse fromUse, ImageRegion read, ImageVersion to, ImageUse toUse, ImageRegion written) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long region = stack.nmalloc(VkImageCopy.ALIGNOF, VkImageCopy.SIZEOF);
            ImageUploader.layers(region + VkImageCopy.SRCSUBRESOURCE, read.aspects, read.level, read.baseLayer, read.layerCount);
            ImageUploader.offset(region + VkImageCopy.SRCOFFSET, read.x, read.y, read.z);
            ImageUploader.layers(region + VkImageCopy.DSTSUBRESOURCE, written.aspects, written.level, written.baseLayer, written.layerCount);
            ImageUploader.offset(region + VkImageCopy.DSTOFFSET, written.x, written.y, written.z);
            VkExtent3D.nwidth(region + VkImageCopy.EXTENT, read.width);
            VkExtent3D.nheight(region + VkImageCopy.EXTENT, read.height);
            VkExtent3D.ndepth(region + VkImageCopy.EXTENT, Math.max(read.depth, written.depth));
            VK10.nvkCmdCopyImage(cmd, from.handle(), fromUse.layout(), to.handle(), toUse.layout(), 1, region);
        }
    }

    private boolean blitImage(Surface from, Surface to, BlitRect rect, int aspects) {
        final VkCommandBuffer cmd = begin(from, to, replaces(to, rect.dstX1 - rect.dstX0, rect.dstY1 - rect.dstY0, aspects));
        if (cmd == null) return false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long region = stack.nmalloc(VkImageBlit.ALIGNOF, VkImageBlit.SIZEOF);
            ImageUploader.layers(region + VkImageBlit.SRCSUBRESOURCE, aspects, from.level, from.baseLayer(), 1);
            ImageUploader.offset(region + VkImageBlit.SRCOFFSETS, (int) rect.srcX0, (int) rect.srcY0, from.slice());
            ImageUploader.offset(region + VkImageBlit.SRCOFFSETS + VkOffset3D.SIZEOF, (int) rect.srcX1, (int) rect.srcY1, from.slice() + 1);
            ImageUploader.layers(region + VkImageBlit.DSTSUBRESOURCE, aspects, to.level, to.baseLayer(), 1);
            ImageUploader.offset(region + VkImageBlit.DSTOFFSETS, rect.dstX0, rect.dstY0, to.slice());
            ImageUploader.offset(region + VkImageBlit.DSTOFFSETS + VkOffset3D.SIZEOF, rect.dstX1, rect.dstY1, to.slice() + 1);
            VK10.nvkCmdBlitImage(cmd, from.image.handle(), ImageUse.TRANSFER_SRC.layout(), to.image.handle(), ImageUse.TRANSFER_DST.layout(), 1, region, linear ? VK10.VK_FILTER_LINEAR : VK10.VK_FILTER_NEAREST);
        }
        return true;
    }

    private boolean copyStencil(Surface from, Surface to, BlitRect rect) {
        final int width = rect.dstX1 - rect.dstX0;
        final int height = rect.dstY1 - rect.dstY0;
        read.set(from.level, from.baseLayer(), 1, (int) rect.srcX0, (int) rect.srcY0, 0, width, height, 1, VK10.VK_IMAGE_ASPECT_STENCIL_BIT);
        written.set(to.level, to.baseLayer(), 1, rect.dstX0, rect.dstY0, 0, width, height, 1, VK10.VK_IMAGE_ASPECT_STENCIL_BIT);
        return r.images.copyThroughBuffer(from.image, read, to.image, written);
    }

    boolean drawLevel(Surface from, Surface to, BlitRect rect, float z) {
        framebufferReadWidth = from.width;
        framebufferReadHeight = from.height;
        linear = true;
        return draw(from, to, rect, from.image.format().isColor() ? COLOR : DEPTH, z);
    }

    private boolean draw(Surface from, Surface to, BlitRect rect, int buffer, float z) {
        this.z = z;
        if (to.isAttachable()) return drawInto(from, to, rect, buffer);
        final Surface drawn = surface(canvas.get(to), 0, 0, to.vkFormat);
        if (!drawn.isAttachable()) throw new UnsupportedOperationException("The device cannot draw into " + to.image + " of " + to.image.format());
        return drawInto(from, drawn, rect, buffer) && copy(drawn, to, rect.dstX0, rect.dstY0, rect.dstX0, rect.dstY0, rect.dstX1 - rect.dstX0, rect.dstY1 - rect.dstY0, aspects(buffer));
    }

    private boolean drawInto(Surface from, Surface to, BlitRect rect, int buffer) {
        if (!recorder.uses().read(from.image) || !recorder.uses().write(to.image)) return false;
        return switch (buffer) {
            case DEPTH -> drawDepth(program(from, Output.DEPTH), from, to, rect);
            case STENCIL -> rect.isPlainCopy() ? copyStencil(from, to, rect) : drawStencil(program(from, Output.STENCIL), from, to, rect);
            default -> drawColor(program(from, output(from.image.format().numeric())), from, to, rect);
        };
    }

    private PassProgram program(Surface from, Output output) {
        final Source source;
        if (from.isVolume()) source = Source.VOLUME;
        else if (from.isLine()) source = Source.LINE;
        else source = Source.PLANE;
        return session.passes.blit(source, output);
    }

    private static Output output(NumericType texels) {
        return switch (texels) {
            case SINT -> Output.INTS;
            case UINT -> Output.UINTS;
            default -> Output.FLOATS;
        };
    }

    private long anySampler() {
        return session.fallbacks.get(GL11.GL_TEXTURE_2D, Sampled.FLOAT).sampler();
    }

    private boolean drawColor(PassProgram program, Surface from, Surface to, BlitRect rect) {
        final PassDraw pass = begin(program, 1, from, to, rect, VK10.VK_IMAGE_ASPECT_COLOR_BIT);
        channels(pass.constants(), to.image.format());
        return pass.draw();
    }

    private boolean drawDepth(PassProgram program, Surface from, Surface to, BlitRect rect) {
        final PassDraw pass = begin(program, 0, from, to, rect, VK10.VK_IMAGE_ASPECT_DEPTH_BIT);
        pass.writesDepth();
        return pass.draw();
    }

    private PassDraw begin(PassProgram program, int slots, Surface from, Surface to, BlitRect rect, int aspect) {
        final Attachment source = from.sampled(aspect);
        final PassDraw pass = r.clears.pass;
        pass.begin(program, slots, to.targets());
        pass.scissor(rect.dstX0, rect.dstY0, rect.dstX1 - rect.dstX0, rect.dstY1 - rect.dstY0);
        pass.source(source, anySampler());
        uniforms(pass.constants(), from, rect);
        return pass;
    }

    private boolean drawStencil(PassProgram program, Surface from, Surface to, BlitRect rect) {
        if (!begin(program, 0, from, to, rect, VK10.VK_IMAGE_ASPECT_STENCIL_BIT).isDrawable()) return true;
        PassDraw pass = r.clears.pass;
        pass.begin(session.passes.clearFloat, 0, to.targets());
        pass.scissor(rect.dstX0, rect.dstY0, rect.dstX1 - rect.dstX0, rect.dstY1 - rect.dstY0);
        pass.stencil(0, ClearPlan.STENCIL_BITS);
        if (!pass.isDrawable()) return true;
        if (!pass.draw()) return false;
        for (int bit = 0; bit < STENCIL_BITS; bit++) {
            pass = begin(program, 0, from, to, rect, VK10.VK_IMAGE_ASPECT_STENCIL_BIT);
            MemoryUtil.memPutInt(pass.constants() + STENCIL_BIT_AT, 1 << bit);
            pass.stencil(ClearPlan.STENCIL_BITS, 1 << bit);
            if (!pass.draw()) return false;
        }
        return true;
    }

    private void uniforms(long at, Surface from, BlitRect rect) {
        MemoryUtil.memSet(at, 0, UNIFORM_BYTES);
        MemoryUtil.memPutFloat(at + SOURCE_CORNER_AT, (float) rect.srcX0);
        MemoryUtil.memPutFloat(at + SOURCE_CORNER_AT + Float.BYTES, (float) rect.srcY0);
        MemoryUtil.memPutFloat(at + SOURCE_STEP_AT, (float) ((rect.srcX1 - rect.srcX0) / (rect.dstX1 - rect.dstX0)));
        MemoryUtil.memPutFloat(at + SOURCE_STEP_AT + Float.BYTES, (float) ((rect.srcY1 - rect.srcY0) / (rect.dstY1 - rect.dstY0)));
        MemoryUtil.memPutInt(at + TARGET_CORNER_AT, rect.dstX0);
        MemoryUtil.memPutInt(at + TARGET_CORNER_AT + Integer.BYTES, rect.dstY0);
        MemoryUtil.memPutInt(at + LAST_TEXEL_AT, Math.min(framebufferReadWidth, from.width) - 1);
        MemoryUtil.memPutInt(at + LAST_TEXEL_AT + Integer.BYTES, Math.min(framebufferReadHeight, from.height) - 1);
        MemoryUtil.memPutFloat(at + SOURCE_Z_AT, z);
        MemoryUtil.memPutInt(at + LAST_SLICE_AT, from.image.levelDepth(from.level) - 1);
        MemoryUtil.memPutInt(at + LINEAR_AT, linear ? 1 : 0);
    }

    private static void channels(long at, FormatInfo to) {
        for (int i = 0; i < 4; i++) {
            MemoryUtil.memPutInt(at + CHANNELS_AT + (long) i * Integer.BYTES, to.heldChannel(i));
        }
        if (to.numeric() == to.glNumeric()) return;
        MemoryUtil.memPutFloat(at + RANGE_AT, to.glNumeric() == NumericType.SNORM ? -1.0f : 0.0f);
        MemoryUtil.memPutFloat(at + RANGE_AT + Float.BYTES, 1.0f);
        MemoryUtil.memPutInt(at + CLAMPS_AT, 1);
    }

    @Override
    public void rolled(RecordingEpochs epochs) {
        aside.rolled();
        canvas.rolled();
    }

    @Override
    public void destroy() {
        aside.destroy();
        canvas.destroy();
    }
}
