package com.gtnewhorizons.angelica.sdlgpu.util;

import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.sdl.SDLLog;

public final class SdlDebugMessages {

    private static final Logger LOG = LogManager.getLogger("SDLGPU");

    private static boolean warnedNoValidationLayer;

    private SdlDebugMessages() {}

    public static void setListener(GLDebugMessageListener newListener, long userParam, boolean validationLayerActive) {
        DebugMessageRelay.setListener(newListener, userParam);
        if (newListener != null && !validationLayerActive && !warnedNoValidationLayer) {
            warnedNoValidationLayer = true;
            LOG.warn("A GL debug message callback was registered, but the SDL validation layer is off so no driver messages exist to deliver. Run with -Dorg.lwjgl.util.Debug=true (or -Dangelica.sdlgpu.debug=true) to enable it. Labels and debug groups are unaffected.");
        }
    }

    public static void onSdlMessage(int priority, long message) {
        final int severity = mapSeverity(priority);
        final int type = severity == KHRDebug.GL_DEBUG_SEVERITY_HIGH ? KHRDebug.GL_DEBUG_TYPE_ERROR : KHRDebug.GL_DEBUG_TYPE_OTHER;
        DebugMessageRelay.deliver(severity, type, message);
    }

    private static int mapSeverity(int priority) {
        return switch (priority) {
            case SDLLog.SDL_LOG_PRIORITY_ERROR, SDLLog.SDL_LOG_PRIORITY_CRITICAL -> KHRDebug.GL_DEBUG_SEVERITY_HIGH;
            case SDLLog.SDL_LOG_PRIORITY_WARN -> KHRDebug.GL_DEBUG_SEVERITY_MEDIUM;
            case SDLLog.SDL_LOG_PRIORITY_INFO -> KHRDebug.GL_DEBUG_SEVERITY_LOW;
            default -> KHRDebug.GL_DEBUG_SEVERITY_NOTIFICATION;
        };
    }
}
