package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.gpu.lwjgl.GpuLWJGLService;
import org.lwjgl.opengl.GL15;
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
        return extension != GLExtension.ARB_timer_query && super.isExtensionSupported(extension);
    }

    @Override public long nglMapBuffer(int target, int access) { return 0; }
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
        if (pname == GL15.GL_QUERY_RESULT_AVAILABLE) return 1;
        if (id >= 0 && id < queryElapsed.length) return queryElapsed[id];
        return 0;
    }

    @Override public int setupDebugCallback(DebugMessageHandler handler) { return 0; }
    @Override public void disableDebugCallback() { }
}
