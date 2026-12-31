package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTDebugUtils;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDebugUtilsMessengerCallbackDataEXT;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebugMessengerTest {

    private static final int ERROR = EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT;
    private static final int WARNING = EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT;
    private static final int VALIDATION = EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT;

    @Test
    void theRestartThatMetalCannotSwitchOffIsExpected() {
        assertTrue(DebugMessenger.isExpected("VK_ERROR_FEATURE_NOT_PRESENT: Metal does not support disabling primitive restart."));
        assertFalse(DebugMessenger.isExpected("VK_ERROR_FEATURE_NOT_PRESENT: vkCreateGraphicsPipelines(): Depth clamping is not supported."));
    }

    private static void report(int severity, int id, String text) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkDebugUtilsMessengerCallbackDataEXT data = VkDebugUtilsMessengerCallbackDataEXT.calloc(stack).sType$Default().pMessageIdName(stack.UTF8("test")).messageIdNumber(id).pMessage(stack.UTF8(text));
            assertEquals(VK10.VK_FALSE, DebugMessenger.onMessage(severity, VALIDATION, data.address(), 0L));
        }
    }

    @Test
    void onlyAnUnexpectedErrorCounts() {
        final List<Integer> delivered = new ArrayList<>();
        final GLDebugMessageListener listener = (_, type, id, severity, _, _, _) -> delivered.addAll(List.of(id, type, severity));
        final long before = DebugMessenger.errors();
        DebugMessageRelay.setListener(listener, 0L);
        try {
            report(ERROR, 1, "VK_ERROR_FEATURE_NOT_PRESENT: Metal does not support disabling primitive restart.");
            report(ERROR, 2, "an error of the test");
            report(WARNING, 3, "a warning of the test");
        } finally {
            DebugMessageRelay.release(listener);
        }
        assertEquals(List.of(2, KHRDebug.GL_DEBUG_TYPE_ERROR, KHRDebug.GL_DEBUG_SEVERITY_HIGH, 3, KHRDebug.GL_DEBUG_TYPE_OTHER, KHRDebug.GL_DEBUG_SEVERITY_MEDIUM), delivered);
        assertEquals(1L, DebugMessenger.errors() - before);
    }
}
