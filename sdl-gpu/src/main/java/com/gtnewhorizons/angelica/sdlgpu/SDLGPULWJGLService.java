package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.gpu.lwjgl.GpuLWJGLService;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import org.taumc.celeritas.lwjgl.DebugMessageHandler;
import org.taumc.celeritas.lwjgl.GLExtension;

import java.nio.IntBuffer;
import java.util.Arrays;

public final class SDLGPULWJGLService extends GpuLWJGLService {

    private static volatile boolean constructed;

    public static SDLGPULWJGLService create() {
        if (!SDLGPUGate.isEngaged()) {
            throw new IllegalStateException("SDL GPU is not engaged; " + SystemProperties.KEY_CELERITAS_LWJGL_SERVICE + " must not name " + SDLGPULWJGLService.class.getName());
        }
        constructed = true;
        return new SDLGPULWJGLService();
    }

    public static boolean isConstructed() { return constructed; }

    static void bind() {
        System.setProperty(SystemProperties.KEY_CELERITAS_LWJGL_SERVICE, SDLGPULWJGLService.class.getName());
    }

    static void unbind() {
        final String key = SystemProperties.KEY_CELERITAS_LWJGL_SERVICE;
        if (SDLGPULWJGLService.class.getName().equals(System.getProperty(key))) {
            System.clearProperty(key);
        }
    }

    @Override public boolean isExtensionSupported(GLExtension extension) {
        return switch (extension) {
            case ARB_buffer_storage,
                 ARB_map_buffer_range,
                 ARB_copy_buffer,
                 ARB_multi_draw_indirect,
                 ARB_draw_elements_base_vertex,
                 ARB_sync,
                 ARB_uniform_buffer_object,
                 ARB_vertex_array_object,
                 ARB_shader_storage_buffer_object,
                 ARB_texture_buffer_object,
                 EXT_texture_buffer_object,
                 KHR_debug
                 -> true;
            case ARB_timer_query,
                 ARB_debug_output,
                 AMD_debug_output,
                 ARB_compatibility,
                 ARB_direct_state_access,
                 ARB_texture_storage,
                 ARB_base_instance,
                 EXT_gpu_shader4
                 -> false;
        };
    }

    @Override public int getPointerSize() { return 8; } // 64-bit

    @Override public long nglMapBuffer(int target, int access) { return 0; }
    @Override public void glBindFragDataLocation(int program, int colorNumber, CharSequence name) {}
    @Override public int glGetUniformBlockIndex(int program, CharSequence name) { return -1; /* TODO */ }
    @Override public void glUniformBlockBinding(int program, int blockIndex, int blockBinding) { /* TODO */ }
    @Override public int glGetSynci(long sync, int pname, IntBuffer length) {
        if (length != null && length.remaining() > 0) length.put(0, 1);
        return ((SDLGPURenderBackend) BackendManager.RENDER_BACKEND).getSyncStatus(sync);
    }

    private long[] queryElapsed = new long[64];
    private int activeQueryId = -1;
    private long activeQueryStart;

    private void ensureQueryCapacity(int id) {
        if (id >= queryElapsed.length) {
            queryElapsed = Arrays.copyOf(queryElapsed, Math.max(id + 1, queryElapsed.length * 2));
        }
    }

    @Override public void glDeleteQueries(int query) { }
    @Override public void glBeginQuery(int target, int id) {
        ensureQueryCapacity(id);
        activeQueryId = id;
        activeQueryStart = System.nanoTime();
    }
    @Override public void glEndQuery(int target) {
        if (activeQueryId < 0) return;
        queryElapsed[activeQueryId] = System.nanoTime() - activeQueryStart;
        activeQueryId = -1;
    }
    @Override public long glGetQueryObjectui64(int id, int pname) {
        if (id >= 0 && id < queryElapsed.length) return queryElapsed[id];
        return 0;
    }

    @Override public int setupDebugCallback(DebugMessageHandler handler) { return 0; }
    @Override public void disableDebugCallback() { }
    @Override public void glTexBuffer(int target, int internalFormat, int buffer) { GLSMTextures.glTexBuffer(target, internalFormat, buffer); }
    @Override public void glTexBufferARB(int target, int internalFormat, int buffer) { GLSMTextures.glTexBuffer(target, internalFormat, buffer); }
    @Override public void glTexBufferEXT(int target, int internalFormat, int buffer) { GLSMTextures.glTexBuffer(target, internalFormat, buffer); }

    @Override public void memPutByte(long address, byte value) { MemoryAccess.putByte(address, value); }
    @Override public void memPutShort(long address, short value) { MemoryAccess.putShort(address, value); }
    @Override public void memPutInt(long address, int value) { MemoryAccess.putInt(address, value); }
    @Override public void memPutFloat(long address, float value) { MemoryAccess.putFloat(address, value); }
    @Override public void memPutLong(long address, long value) { MemoryAccess.putLong(address, value); }
    @Override public void memPutAddress(long address, long value) { MemoryAccess.putAddress(address, value); }

    @Override public byte memGetByte(long address) { return MemoryAccess.getByte(address); }
    @Override public short memGetShort(long address) { return MemoryAccess.getShort(address); }
    @Override public int memGetInt(long address) { return MemoryAccess.getInt(address); }
    @Override public float memGetFloat(long address) { return MemoryAccess.getFloat(address); }
    @Override public long memGetLong(long address) { return MemoryAccess.getLong(address); }
    @Override public long memGetAddress(long address) { return MemoryAccess.getAddress(address); }
}
