package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.gpu.lwjgl.GpuLWJGLService;
import org.lwjgl.system.MemoryUtil;
import org.taumc.celeritas.lwjgl.DebugExtension;
import org.taumc.celeritas.lwjgl.DebugMessageHandler;

import java.nio.IntBuffer;

public final class VulkanLWJGLService extends GpuLWJGLService {

    public static VulkanLWJGLService create() {
        if (VulkanSession.engaged() == null) throw new IllegalStateException("Vulkan is not engaged, the LWJGL service must not be " + VulkanLWJGLService.class.getName());
        return new VulkanLWJGLService();
    }

    private VulkanLWJGLService() {}

    public static void bind() {
        bindService(VulkanLWJGLService.class);
    }

    public static void unbind() {
        unbindService(VulkanLWJGLService.class);
    }

    @Override
    public long nglMapBuffer(int target, int access) {
        return GLSMBuffers.nglMapBuffer(target, access);
    }

    @Override
    public int glGetSynci(long sync, int pname, IntBuffer length) {
        return GLSMBuffers.glGetSynci(sync, pname, length);
    }

    @Override
    public void glDeleteQueries(int query) {
        GLSMQueries.glDeleteQueries(query);
    }

    @Override
    public void glBeginQuery(int target, int id) {
        GLSMQueries.glBeginQuery(target, id);
    }

    @Override
    public void glEndQuery(int target) {
        GLSMQueries.glEndQuery(target);
    }

    @Override
    public long glGetQueryObjectui64(int id, int pname) {
        return GLSMQueries.glGetQueryObjectui64(id, pname);
    }

    @Override
    public int setupDebugCallback(DebugMessageHandler handler) {
        GLSMDraws.registerDebugMessageListener((source, type, id, severity, length, message, _) -> handler.handle(source, type, id, severity, MemoryUtil.memUTF8(message, length), DebugExtension.KHR_DEBUG), 0L);
        return 1;
    }

    @Override
    public void disableDebugCallback() {
        GLSMDraws.registerDebugMessageListener(null, 0L);
    }
}
