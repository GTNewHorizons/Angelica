package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;

final class ClientLayout {

    static long bytes(@Nullable ByteBuffer data) {
        return data == null ? 0L : data.remaining();
    }

    private int type;
    int pixelBytes;
    long rowStride;
    long imageStride;
    long first;
    long end;

    void set(PixelStoreState store, int format, int type, int rowPixels, int width, int rows, int images, boolean volume, long cutRows, long cutPixels) {
        this.type = type;
        pixelBytes = GLTypes.pixelBytes(format, type);
        rowStride = PixelCodec.alignedRowStride(store.rowLength() > 0 ? store.rowLength() : rowPixels, pixelBytes, store.alignment());
        imageStride = rowStride * (store.imageHeight() > 0 ? store.imageHeight() : rows);
        first = (volume ? store.skipImages() * imageStride : 0L) + (store.skipRows() + cutRows) * rowStride + (store.skipPixels() + cutPixels) * pixelBytes;
        end = first + (images - 1L) * imageStride + (rows - 1L) * rowStride + (long) width * pixelBytes;
    }

    boolean fits(BufferObject buffer, long offset, boolean empty) {
        final int packed = GLTypes.packedTexelBytes(type);
        final int unit = packed != 0 ? packed : GLTypes.sizeBytes(type);
        final long size = buffer.size();
        return offset >= 0L && offset % unit == 0L && size != 0L && (empty ? 0L : end) <= size - offset && (!buffer.isMapped() || (buffer.mapAccess() & GL44.GL_MAP_PERSISTENT_BIT) != 0);
    }
}
