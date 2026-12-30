package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.Commands;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageFailure;
import com.gtnewhorizons.angelica.vulkan.resource.ImageRegion;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageUploader;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.vulkan.VK10;

final class TextureUploads implements RecorderLayer {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final long PIECE_BYTES = StreamingRing.MAX_BYTES / 4;

    private final VulkanSession session;
    private final RecorderState r;
    private final Recorder recorder;
    final PixelStore pixelStore = new PixelStore();
    final ProxyTexture proxy;
    private final TexelWriter writer = new TexelWriter();
    private final ImageRegion region = new ImageRegion();
    private final ImageRegion written = new ImageRegion();
    private final StreamingRing.Slice slice = new StreamingRing.Slice();
    private final BlitRect whole = new BlitRect();

    private int internalFormat;
    private boolean swapBytes;
    private int alignment;
    final ClientLayout client = new ClientLayout();
    private final ScratchBlock bufferPixels = new ScratchBlock();

    TextureUploads(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        recorder = r.recorder;
        final TextureChecks checks = session.textures.checks;
        proxy = new ProxyTexture(checks.maxSize(), checks.max3D(), checks.maxCube(), checks.maxLayers());
        recorder.addLayer(this);
    }

    ImageResult create(String name, int glTarget, FormatInfo format, int width, int height, int depth, int levels) {
        return session.images.create(name, glTarget, format, width, height, depth, levels);
    }

    void retire(ImageVersion image) {
        session.recorders.retire(image, image);
        recorder.retired(bytes(image));
    }

    private static long bytes(ImageVersion image) {
        long texels = 0L;
        for (int level = 0; level < image.levels(); level++) {
            texels += (long) image.levelWidth(level) * image.levelHeight(level) * image.levelDepth(level);
        }
        return texels * image.layers() * image.format().texelBytes();
    }

    boolean define(TextureObject t, int face, int level, int width, int height, int depth, int internalFormat, FormatInfo format) {
        int error = t.define(this, face, level, width, height, depth, internalFormat, format);
        if (error == GL11.GL_OUT_OF_MEMORY) {
            session.recorders.finish();
            error = t.define(this, face, level, width, height, depth, internalFormat, format);
        }
        if (GlErrors.record(error)) return false;
        gather(t);
        return true;
    }

    boolean storage(TextureObject t, int levels, int width, int height, int internalFormat, FormatInfo format) {
        int error = t.storage(this, levels, width, height, internalFormat, format);
        if (error == GL11.GL_OUT_OF_MEMORY) {
            session.recorders.finish();
            error = t.storage(this, levels, width, height, internalFormat, format);
        }
        return !GlErrors.record(error);
    }

    private void submitForOthers() {
        if (!recorder.isAlone()) session.recorders.flush(recorder, "texture moved");
    }

    void settle(TextureObject t) {
        final int error = t.settle(this);
        GlErrors.record(error);
        gather(t);
    }

    int defineMipmaps(TextureObject t) {
        final int base = t.baseLevel;
        final Level first = t.level(0, base);
        if (first == null || first.isEmpty()) return -1;
        final int full = base + TextureObject.fullChain(t.target, first.width(), first.height(), first.depth()) - 1;
        final int last = Math.min(Math.min(full, t.maxLevel), TextureObject.MAX_LEVELS - 1);
        if (t.immutableLevels != 0) return Math.min(last, t.immutableLevels - 1);
        for (int level = base + 1; level <= last; level++) {
            final int below = level - base;
            for (int face = 0; face < t.faces(); face++) {
                if (!define(t, face, level, TextureInfo.mipLevelSize(first.width(), below), TextureObject.mipHeight(t.target, first.height(), below),
                    TextureObject.mipDepth(t.target, first.depth(), below), first.internalFormat(), first.format())) return level - 1;
            }
        }
        return last;
    }

    void gather(TextureObject t) {
        if (!t.takeNeedsGather()) return;
        final ImageVersion to = t.chainImage();
        if (to == null) return;
        final Level[] copied = new Level[t.slots()];
        ImageVersion awaited = null;
        for (int slot = 0; slot < copied.length; slot++) {
            final Level l = t.levelOutsideChain(slot);
            if (l == null) continue;
            if (l.image() != awaited) {
                awaited = l.image();
                session.recorders.awaitWriters(recorder, awaited);
            }
            if (copy(l.image(), l.imageLevel(), l.baseLayer(), to, slot % TextureObject.MAX_LEVELS, slot / TextureObject.MAX_LEVELS, layersPerLevel(t, to))) copied[slot] = l;
        }
        submitForOthers();
        for (int slot = 0; slot < copied.length; slot++) {
            if (copied[slot] != null) t.moved(this, slot, copied[slot], to);
        }
    }

    private static int layersPerLevel(TextureObject t, ImageVersion image) {
        return t.faces() == 1 ? image.layers() : 1;
    }

    boolean require(TextureObject t, int features) {
        while (!t.provides(features)) {
            final Level l = t.require(features);
            if (l == null) return true;
            final FormatInfo to = session.formats.resolve(l.format().glFormat(), requiredFeatures(t, l.format()));
            if (to == null) {
                t.cannotHave(features);
                return false;
            }
            if (to == l.format()) return false;
            if (l.image() == null) {
                t.setFormatOfEmptyLevels(l.format(), to);
                continue;
            }
            int error = reformat(t, l.image(), l.format(), to);
            if (error == GL11.GL_OUT_OF_MEMORY) {
                session.recorders.finish();
                error = reformat(t, l.image(), l.format(), to);
            }
            if (GlErrors.record(error)) return false;
        }
        return true;
    }

    private int requiredFeatures(TextureObject t, FormatInfo format) {
        final int features = t.requiredFeatures(format.isColor());
        return storedAs(format.glFormat()) != 0 ? features : features & ~(VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | FormatInfo.VIEWED_AS_OTHER_FORMAT);
    }

    private int reformat(TextureObject t, ImageVersion old, FormatInfo from, FormatInfo to) {
        final ImageResult result = create(t.label(), old.glTarget(), to, old.width(), TextureObject.glHeight(old), TextureObject.glDepth(old), old.levels());
        if (!(result instanceof ImageVersion next)) return result == ImageFailure.OUT_OF_MEMORY ? GL11.GL_OUT_OF_MEMORY : GL11.GL_INVALID_OPERATION;
        boolean taken = false;
        try {
            session.recorders.awaitWriters(recorder, old);
            for (int slot = 0; slot < t.slots(); slot++) {
                final Level held = t.slot(slot);
                if (held != null && held.image() == old) copy(old, held.imageLevel(), held.baseLayer(), next, held.imageLevel(), held.baseLayer(), layersPerLevel(t, old));
            }
            submitForOthers();
            t.replace(this, old, next, from, to);
            taken = true;
            return GL11.GL_NO_ERROR;
        } catch (VulkanException e) {
            if (!Vk.isOutOfMemory(e.result())) throw e;
            return GL11.GL_OUT_OF_MEMORY;
        } finally {
            if (!taken) retire(next);
        }
    }

    private boolean copy(ImageVersion from, int fromLevel, int fromLayer, ImageVersion to, int toLevel, int toLayer, int layers) {
        if (!VersionUses.isUsed(from)) return true;
        if (from.format().vkFormat() != to.format().vkFormat()) return convert(from, fromLevel, fromLayer, to, toLevel, toLayer, layers);
        final Commands commands = r.images.forWrite(to, from);
        if (commands == null) return false;
        commands.require(from.image(), from.range(fromLevel, fromLayer, layers), ImageUse.TRANSFER_SRC);
        commands.discard(to.image(), to.range(toLevel, toLayer, layers), ImageUse.TRANSFER_DST);
        commands.flushBarriers();
        final int aspects = from.format().storageAspects();
        final int width = from.levelWidth(fromLevel);
        final int height = from.levelHeight(fromLevel);
        final int depth = from.levelDepth(fromLevel);
        ImageBlits.copy(commands.cmd(), from, ImageUse.TRANSFER_SRC, region.set(fromLevel, fromLayer, layers, 0, 0, 0, width, height, depth, aspects),
            to, ImageUse.TRANSFER_DST, written.set(toLevel, toLayer, layers, 0, 0, 0, width, height, depth, aspects));
        recorder.worked(1);
        return true;
    }

    private boolean convert(ImageVersion from, int fromLevel, int fromLayer, ImageVersion to, int toLevel, int toLayer, int layers) {
        final int width = from.levelWidth(fromLevel);
        final int height = from.levelHeight(fromLevel);
        whole.set(0, 0, width, height, 0, 0, width, height, width, height, width, height, false, 0, 0, 0, 0);
        for (int i = 0, slices = Math.max(from.levelDepth(fromLevel), layers); i < slices; i++) {
            final Surface source = r.copyTex.asStored(from, fromLevel, fromLayer + i);
            final Surface target = r.copyTex.asStored(to, toLevel, toLayer + i);
            if (!r.blits.images.blit(source, target, whole, CopyTex.buffers(from.format()), GL11.GL_NEAREST, false, width, height)) return false;
        }
        return true;
    }

    void layout(PixelStoreState store, int dimensions, int width, int height, int depth, int format, int type) {
        swapBytes = store.swapBytes();
        alignment = store.alignment();
        client.set(store, format, type, width, width, height, depth, dimensions == 3, 0L, 0L);
    }

    void uploadClient(TextureObject t, int face, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long pixels, long bytes) {
        if (!begin(t, face, level, format, type)) return;
        if (client.end <= bytes) {
            uploadPieces(t, face, level, x, y, z, width, height, depth, format, type, pixels + client.first);
            return;
        }
        if (t.reportShortUpload()) {
            LOG.warn("{}: a {}x{}x{} upload of {} pixels at alignment {} needs {} bytes, the buffer has {}; the rows that are missing keep their old contents", t.label(), width, height, depth,
                GLDebug.getTextureFormatName(format), alignment, client.end, bytes);
        }
        for (int image = 0; image < depth; image++) {
            final long first = client.first + image * client.imageStride;
            final int rows = completeRows(bytes - first, width, height);
            if (rows > 0) uploadPieces(t, face, level, x, y, z + image, width, rows, 1, format, type, pixels + first);
        }
    }

    private int completeRows(long bytes, int width, int height) {
        final long beyondFirst = bytes - (long) width * writer.pixelBytes();
        return beyondFirst < 0L ? 0 : (int) Math.min(height, beyondFirst / client.rowStride + 1L);
    }

    private boolean begin(TextureObject t, int face, int level, int format, int type) {
        final Level l = t.level(face, level);
        if (l == null || l.image() == null) return false;
        internalFormat = l.internalFormat();
        writer.begin(l.format(), format, type, swapBytes);
        return true;
    }

    void uploadBuffer(TextureObject t, int face, int level, int x, int y, int z, int width, int height, int depth, int format, int type, BufferObject buffer, long offset) {
        if (!begin(t, face, level, format, type)) return;
        while (isCopyLayout(width, height, offset + client.first)) {
            if (copyFromBuffer(t, face, level, x, y, z, width, height, depth, format, type, buffer, offset + client.first)) return;
        }
        final long bytes = client.end - client.first;
        final long pixels = bufferPixels.reserve(bytes);
        final int error = buffer.getSubData(r.buffers, offset + client.first, pixels, bytes);
        if (error == GL11.GL_NO_ERROR) uploadPieces(t, face, level, x, y, z, width, height, depth, format, type, pixels);
        else GlErrors.record(error);
        bufferPixels.trim(PIECE_BYTES);
    }

    private boolean isCopyLayout(int width, int height, long offset) {
        return writer.copies() && offset % ImageUploader.offsetAlignment(writer.destination()) == 0L && client.rowStride % writer.pixelBytes() == 0L
            && client.rowStride >= (long) width * writer.pixelBytes() && client.imageStride >= client.rowStride * height;
    }

    private boolean copyFromBuffer(TextureObject t, int face, int level, int x, int y, int z, int width, int height, int depth, int format, int type, BufferObject buffer, long offset) {
        final BufferVersion source = buffer.read(recorder);
        final Level l = target(t, face, level, x, y, z, width, height, depth);
        if (source == null || l == null) return true;
        if (l.format() != writer.destination()) {
            writer.begin(l.format(), format, type, swapBytes);
            return false;
        }
        region.offset = offset;
        region.stencilOffset = offset;
        region.rowLength = Math.toIntExact(client.rowStride / writer.pixelBytes());
        region.imageHeight = t.target == GL30.GL_TEXTURE_1D_ARRAY ? 0 : Math.toIntExact(client.imageStride / client.rowStride);
        if (!r.images.upload(l.image(), region, source.handle(), source) || t.level(face, level) != l) return false;
        recorder.counters().upload(client.end - client.first);
        return true;
    }

    private void uploadPieces(TextureObject t, int face, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long source) {
        final long rowBytes = (long) width * (writer.colorOrDepthBytes() + (writer.writesStencil() ? 1 : 0));
        final int images = Math.clamp(PIECE_BYTES / (rowBytes * height), 1, depth);
        final int rows = Math.clamp(PIECE_BYTES / rowBytes, 1, height);
        for (int image = 0; image < depth; image += images) {
            for (int row = 0; row < height; row += rows) {
                final int pieceHeight = Math.min(rows, height - row);
                final int pieceDepth = Math.min(images, depth - image);
                final long piece = source + image * client.imageStride + row * client.rowStride;
                if (!uploadPiece(t, face, level, x, y + row, z + image, width, pieceHeight, pieceDepth, format, type, piece)) return;
                recorder.counters().upload(rowBytes * pieceHeight * pieceDepth);
            }
        }
    }

    private boolean uploadPiece(TextureObject t, int face, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long source) {
        recorder.serveRequests();
        if (!stagePiece(source, width, height, depth)) return false;
        while (true) {
            final Level l = target(t, face, level, x, y, z, width, height, depth);
            if (l == null) return false;
            if (l.format() != writer.destination()) {
                writer.begin(l.format(), format, type, swapBytes);
                if (!stagePiece(source, width, height, depth)) return false;
            } else if (r.images.upload(l.image(), region, slice.buffer().handle(), null) && t.level(face, level) == l) {
                return true;
            }
        }
    }

    private boolean stagePiece(long source, int width, int height, int depth) {
        final long texels = (long) width * height * depth;
        final long stencilAt = texels * writer.colorOrDepthBytes() + 3L & -4L;
        try {
            recorder.staging().alloc(stencilAt + (writer.writesStencil() ? texels : 0L), ImageUploader.offsetAlignment(writer.destination()), slice);
        } catch (VulkanException e) {
            if (!Vk.isOutOfMemory(e.result())) throw e;
            return GlErrors.reject(GL11.GL_OUT_OF_MEMORY);
        }
        for (int image = 0; image < depth; image++) {
            final long first = (long) image * width * height;
            writer.write(source + image * client.imageStride, client.rowStride, width, height, slice.address() + first * writer.colorOrDepthBytes(), slice.address() + stencilAt + first);
        }
        region.offset = slice.offset();
        region.stencilOffset = slice.offset() + stencilAt;
        region.rowLength = 0;
        region.imageHeight = 0;
        return true;
    }

    private @Nullable Level target(TextureObject t, int face, int level, int x, int y, int z, int width, int height, int depth) {
        final Level l = t.level(face, level);
        if (l == null || l.image() == null || l.internalFormat() != internalFormat || x + width > l.width() || y + height > l.height() || z + depth > l.depth()) return null;
        region.level = l.imageLevel();
        region.baseLayer = l.baseLayer();
        region.layerCount = 1;
        region.aspects = writer.aspects();
        region.x = x;
        region.y = y;
        region.z = 0;
        region.width = width;
        region.height = height;
        region.depth = 1;
        switch (t.target) {
            case GL30.GL_TEXTURE_1D_ARRAY -> {
                region.baseLayer = y;
                region.layerCount = height;
                region.y = 0;
                region.height = 1;
            }
            case GL30.GL_TEXTURE_2D_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> {
                region.baseLayer = z;
                region.layerCount = depth;
            }
            case GL12.GL_TEXTURE_3D -> {
                region.z = z;
                region.depth = depth;
            }
            default -> {}
        }
        return l;
    }

    int storedAs(int glFormat) {
        final FormatInfo info = session.formats.resolve(glFormat, VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT);
        return info == null ? 0 : info.vkFormat();
    }

    @Nullable FormatInfo format(@Nullable TextureObject t, int face, int level, int internalFormat, int type) {
        final Level below = t == null || level == 0 ? null : t.level(face, level - 1);
        if (below != null && !below.isEmpty() && below.internalFormat() == internalFormat) return below.format();
        final FormatInfo any = session.formats.resolveUpload(internalFormat, type);
        if (t == null || any == null) return any;
        final int required = requiredFeatures(t, any);
        FormatInfo result = session.formats.resolve(any.glFormat(), required);
        if ((required & VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT) != 0 && result != null && result.vkFormat() != storedAs(t.lastImageUnitFormat())) {
            result = session.formats.resolve(any.glFormat(), required | FormatInfo.VIEWED_AS_OTHER_FORMAT);
        }
        return result == null ? any : result;
    }

    @Override
    public void destroy() {
        writer.destroy();
        bufferPixels.destroy();
    }
}
