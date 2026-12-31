package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.gpu.display.BackendDrawable;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanSession;
import org.lwjglx.opengl.ContextGL;

final class VulkanDrawable extends BackendDrawable {

    private final VulkanSession session;

    VulkanDrawable(VulkanSession session) {
        this.session = session;
    }

    @Override
    public boolean isCurrent() {
        return BackendManager.RENDER_BACKEND.isCurrent();
    }

    @Override
    public ContextGL createSharedContext() {
        session.sharedContextCreated();
        return null;
    }
}
