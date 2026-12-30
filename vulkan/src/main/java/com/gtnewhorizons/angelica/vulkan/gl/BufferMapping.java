package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BufferParams;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferRecorder;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.APIUtil;

import java.nio.ByteBuffer;

final class BufferMapping {

    static final long WHOLE = -1L;

    private final VulkanSession session;
    private final Buffers buffers;

    BufferMapping(VulkanSession session, Buffers buffers) {
        this.session = session;
        this.buffers = buffers;
    }

    static int accessBits(int access) {
        return switch (access) {
            case GL15.GL_READ_ONLY, GL15.GL_WRITE_ONLY, GL15.GL_READ_WRITE -> BufferParams.accessEnumToBits(access);
            default -> 0;
        };
    }

    @Nullable ByteBuffer map(int target, int access, long capacity, @Nullable ByteBuffer previous) {
        final BufferRecorder r = session.contextOperation().buffers;
        final int bits = accessBits(access);
        if (bits == 0) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return null;
        }
        final BufferObject b = buffers.bound(target);
        if (b == null) return null;
        final long size = b.size();
        return map(r, b, 0L, size, bits, capacity < 0L ? size : capacity, previous);
    }

    @Nullable ByteBuffer mapRange(int target, long offset, long length, int access) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = buffers.bound(target);
        return b == null ? null : map(r, b, offset, length, access, length, null);
    }

    private static @Nullable ByteBuffer map(BufferRecorder r, BufferObject b, long offset, long length, int access, long capacity, @Nullable ByteBuffer previous) {
        final long address = address(r, b, offset, length, access);
        if (address == 0L) return null;
        if (capacity > Integer.MAX_VALUE) {
            b.unmap(r);
            GLStateManager.recordError(GL11.GL_OUT_OF_MEMORY);
            return null;
        }
        return APIUtil.apiGetMappedBuffer(previous, address, (int) capacity);
    }

    long mapRangeAddress(int target, long offset, long length, int access) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = buffers.bound(target);
        return b == null ? 0L : address(r, b, offset, length, access);
    }

    private static long address(BufferRecorder r, BufferObject b, long offset, long length, int access) {
        final int error = b.mapRange(r, offset, length, access);
        if (error == GL11.GL_NO_ERROR) return b.mapPointer();
        GLStateManager.recordError(error);
        return 0L;
    }

    void flushRange(int target, long offset, long length) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = buffers.bound(target);
        if (b != null) GlErrors.record(b.flushMappedRange(r, offset, length));
    }

    boolean unmap(int target) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = buffers.bound(target);
        if (b == null) return false;
        final int error = b.unmap(r);
        return !GlErrors.record(error);
    }

    int parameter(int target, int pname) {
        final BufferObject b = buffers.bound(target);
        if (b == null) return 0;
        if (BufferParams.isUnknownPname(pname)) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return 0;
        }
        if (pname == GL44.GL_BUFFER_STORAGE_FLAGS) return b.storageFlags();
        return BufferParams.resolve(pname, b.size(), b.usage(), b.isImmutable() ? b.storageFlags() : BufferParams.MUTABLE_STORE, b.isMapped(), b.mapAccess(), b.mapOffset(), b.mapLength());
    }

    boolean isImmutable(int name) {
        final BufferObject b = buffers.get(name);
        return b != null && b.isImmutable();
    }
}
