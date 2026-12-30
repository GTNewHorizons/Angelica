package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.TexelFormats;
import com.gtnewhorizons.angelica.vulkan.resource.TexelFormats.Texel;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL31;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.vulkan.VK10;

final class TexelBuffers {

    static final class Selection {
        @Nullable TextureObject texture;
        int stamp;
        int parameterStamp;
        @Nullable BufferObject buffer;
        int format;
        int texelBytes;
        long offset;
        long maxBytes;
        int zeroFormat;

        void release() {
            texture = null;
            buffer = null;
        }
    }

    private final VulkanSession session;
    private final TexelFormats formats;
    private final long offsetAlignment;
    private final long maxElements;

    TexelBuffers(VulkanSession session) {
        this.session = session;
        formats = session.texelFormats;
        offsetAlignment = session.caps.limits().minTexelBufferOffsetAlignment();
        maxElements = session.caps.limits().maxTexelBufferElements();
    }

    void texBuffer(int target, int internalFormat, int buffer) {
        set(target, internalFormat, buffer, 0L, TextureObject.WHOLE_BUFFER, false);
    }

    void texBufferRange(int target, int internalformat, int buffer, long offset, long size) {
        set(target, internalformat, buffer, offset, size, true);
    }

    private void set(int target, int internalFormat, int name, long offset, long size, boolean range) {
        session.contextOperation();
        if (target != GL31.GL_TEXTURE_BUFFER) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        BufferObject buffer = null;
        if (name != 0) {
            buffer = session.buffers.get(name);
            if (buffer == null) {
                GlErrors.record(GL11.GL_INVALID_OPERATION);
                return;
            }
            if (range && (offset < 0L || size <= 0L || offset > buffer.size() - size || offset % offsetAlignment != 0L)) {
                GlErrors.record(GL11.GL_INVALID_VALUE);
                return;
            }
        }
        if (formats.buffer(internalFormat) == null) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        final TextureObject t = session.textures.bound(GLStateManager.ctx(), GL31.GL_TEXTURE_BUFFER);
        long viewedSize = 0L;
        if (buffer != null) {
            session.buffers.attach(buffer);
            viewedSize = range ? size : TextureObject.WHOLE_BUFFER;
        }
        final BufferObject old = t.texelBuffer(buffer, internalFormat, buffer != null && range ? offset : 0L, viewedSize);
        if (old != null) session.buffers.detach(old);
    }

    void select(Selection out, @Nullable TextureObject t, @Nullable ImageUnitBinding unit, Binding layout) {
        final boolean image = layout.kind() == Kind.BUFFER_IMAGE;
        out.texture = t;
        out.buffer = null;
        out.offset = 0L;
        out.maxBytes = 0L;
        out.zeroFormat = formatForZeros(layout, image);
        out.format = out.zeroFormat;
        out.texelBytes = 1;
        if (t == null) return;
        final BufferObject buffer;
        final Texel stored;
        final long offset;
        final long size;
        synchronized (t) {
            out.stamp = t.levelStamp;
            out.parameterStamp = t.parameterStamp;
            buffer = t.texelBuffer();
            stored = formats.image(t.texelFormat);
            offset = t.texelOffset;
            size = t.texelSize;
        }
        if (buffer == null || stored == null || !layout.active() || layout.image() == null) return;
        if (image && unit == null) return;
        final Texel viewed = image ? formats.image(unit.getFormat()) : stored;
        if (viewed == null || viewed.bytes() != stored.bytes() || viewed.sampledType() != layout.image().sampledType()) return;
        if (!(image ? viewed.storage() : viewed.sampled())) {
            Approximation.TEXEL_FORMAT.report();
            return;
        }
        final long elements = maxElements * viewed.bytes();
        final long limit = size == TextureObject.WHOLE_BUFFER ? elements : Math.min(size, elements);
        if (limit < viewed.bytes()) return;
        out.buffer = buffer;
        out.format = viewed.vkFormat();
        out.texelBytes = viewed.bytes();
        out.offset = offset;
        out.maxBytes = limit;
    }

    private int formatForZeros(Binding layout, boolean image) {
        if (!layout.active() || layout.image() == null) return VK10.VK_FORMAT_R32_UINT;
        final int type = layout.image().sampledType();
        if (image && layout.image().format() != Spv.SpvImageFormatUnknown) {
            final Texel declared = formats.image(SpvImageFormatMap.glInternalFormat(layout.image().format()));
            if (declared != null && declared.storage() && declared.sampledType() == type) return declared.vkFormat();
        }
        return switch (type) {
            case Spvc.SPVC_BASETYPE_INT32 -> VK10.VK_FORMAT_R32G32B32A32_SINT;
            case Spvc.SPVC_BASETYPE_UINT32 -> VK10.VK_FORMAT_R32G32B32A32_UINT;
            default -> VK10.VK_FORMAT_R8G8B8A8_UNORM;
        };
    }
}
