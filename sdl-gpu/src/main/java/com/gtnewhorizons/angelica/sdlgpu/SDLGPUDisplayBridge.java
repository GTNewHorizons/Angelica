package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.gpu.display.DisplayBridge;
import com.gtnewhorizons.angelica.sdlgpu.device.SDLDrawable;
import org.lwjglx.opengl.SharedDrawable;

public final class SDLGPUDisplayBridge {
    private SDLGPUDisplayBridge() {}

    private static volatile boolean drawableInstalled;

    public static void ensureDrawableInstalled() {
        if (drawableInstalled) return;
        if (!SDLGPUGate.isActive()) return;
        if (DisplayBridge.displayDrawable() == null) {
            DisplayBridge.installDisplayDrawable(new SDLDrawable());
        }
        drawableInstalled = true;
    }

    public static void present() {
        if (SDLGPUGate.isActive()) {
            BackendManager.RENDER_BACKEND.handleSwapBuffers();
        }
    }

    public static void releaseRenderThread() {
        if (SDLGPUGate.isActive()) {
            BackendManager.RENDER_BACKEND.onRenderThreadReleased(Thread.currentThread());
        }
    }

    public static boolean isSdlDrawable(SharedDrawable sd) {
        return sd != null && DisplayBridge.wrappedDrawable(sd) instanceof SDLDrawable;
    }

    public static boolean isSdlSharedDrawable(Object drawable) {
        return drawable instanceof SharedDrawable && isSdlDrawable((SharedDrawable) drawable);
    }
}
