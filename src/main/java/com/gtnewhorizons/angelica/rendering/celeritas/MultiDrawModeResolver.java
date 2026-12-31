package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import me.jellysquid.mods.sodium.client.gui.options.named.MultiDrawMode;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;

import java.util.regex.Pattern;

public final class MultiDrawModeResolver {

    private static final Pattern MESA_VERSION = Pattern.compile("\\bMesa \\d");

    private static MultiDrawMode autoMode;

    private MultiDrawModeResolver() {}

    public static boolean indirectSupported() {
        final ContextCapabilities caps = GLStateManager.capabilities;
        return caps != null && (caps.OpenGL43 || caps.GL_ARB_multi_draw_indirect);
    }

    public static MultiDrawMode resolve() {
        return resolve(ClientProxy.options().advanced.multiDrawMode);
    }

    public static MultiDrawMode resolve(MultiDrawMode configured) {
        if (configured != MultiDrawMode.INDIRECT && BackendManager.RENDER_BACKEND.isIndirectRequired()) {
            return MultiDrawMode.INDIRECT;
        }
        if (configured == MultiDrawMode.AUTO) {
            return resolveAuto();
        }
        if (configured == MultiDrawMode.INDIRECT && !indirectSupported()) {
            return MultiDrawMode.DIRECT;
        }
        return configured;
    }

    private static MultiDrawMode resolveAuto() {
        if (autoMode == null) {
            if (GLStateManager.capabilities == null) {
                throw new IllegalStateException("Multi-draw mode AUTO resolved before the GL context was initialized");
            }
            autoMode = autoMode(indirectSupported(), BackendManager.RENDER_BACKEND.prefersIndirectDraws(), GLStateManager.vendorIsAMD(), GLSMQueries.glGetString(GL11.GL_VERSION));
        }
        return autoMode;
    }

    static MultiDrawMode autoMode(boolean indirectSupported, boolean backendPrefersIndirect, boolean amd, String glVersion) {
        if (indirectSupported && (backendPrefersIndirect || amd && glVersion != null && MESA_VERSION.matcher(glVersion).find())) {
            return MultiDrawMode.INDIRECT;
        }
        return MultiDrawMode.DIRECT;
    }
}
