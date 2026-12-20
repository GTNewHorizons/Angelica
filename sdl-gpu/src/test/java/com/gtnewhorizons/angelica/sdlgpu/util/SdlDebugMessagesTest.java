package com.gtnewhorizons.angelica.sdlgpu.util;

import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelayFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.sdl.SDLLog;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SdlDebugMessagesTest {

    @AfterEach
    void reset() {
        SdlDebugMessages.setListener(null, 0L, true);
        DebugMessageRelayFixtures.drainAll();
    }

    private record Received(int source, int type, int severity, String message) {}

    private static List<Received> captureFrom(int priority, String message, boolean validationLayerActive) {
        final List<Received> got = new ArrayList<>();
        SdlDebugMessages.setListener((source, type, id, severity, length, msg, userParam) ->
            got.add(new Received(source, type, severity, MemoryUtil.memUTF8(MemoryUtil.memByteBuffer(msg, length)))),
            0L, validationLayerActive);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            SdlDebugMessages.onSdlMessage(priority, MemoryUtil.memAddress(stack.UTF8(message)));
        }
        return got;
    }

    @Test
    void errorMessageReachesTheListenerAsAHighSeverityApiError() {
        final List<Received> got = captureFrom(SDLLog.SDL_LOG_PRIORITY_ERROR, "validation exploded", true);

        assertEquals(1, got.size());
        assertEquals(KHRDebug.GL_DEBUG_SOURCE_API, got.get(0).source());
        assertEquals(KHRDebug.GL_DEBUG_TYPE_ERROR, got.get(0).type());
        assertEquals(KHRDebug.GL_DEBUG_SEVERITY_HIGH, got.get(0).severity());
        assertEquals("validation exploded", got.get(0).message());
    }

    @Test
    void warningIsMediumAndNotAnError() {
        final List<Received> got = captureFrom(SDLLog.SDL_LOG_PRIORITY_WARN, "heads up", true);

        assertEquals(KHRDebug.GL_DEBUG_SEVERITY_MEDIUM, got.get(0).severity());
        assertNotEquals(KHRDebug.GL_DEBUG_TYPE_ERROR, got.get(0).type());
    }

    @Test
    void registrationIsAcceptedWithTheValidationLayerOff() {
        final List<Received> got = captureFrom(SDLLog.SDL_LOG_PRIORITY_ERROR, "still delivered if SDL logs", false);

        assertEquals(1, got.size(), "SDL only emits when the layer is on; if a message does arrive, deliver it");
    }
}
