package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import com.gtnewhorizons.angelica.vulkan.debug.RepeatLimit;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.EXTDebugUtils;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDebugUtilsMessengerCallbackDataEXT;
import org.lwjgl.vulkan.VkDebugUtilsMessengerCallbackEXT;
import org.lwjgl.vulkan.VkDebugUtilsMessengerCreateInfoEXT;
import org.lwjgl.vulkan.VkInstance;

import java.nio.LongBuffer;
import java.util.concurrent.atomic.LongAdder;

final class DebugMessenger {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    // MoltenVK warns about this for every pipeline with dynamic restart
    private static final String RESTART_STAYS_ON = "Metal does not support disabling primitive restart";

    private static final RepeatLimit REPEATS = new RepeatLimit();
    private static final LongAdder ERRORS = new LongAdder();

    private final VkDebugUtilsMessengerCallbackEXT callback = VkDebugUtilsMessengerCallbackEXT.create(DebugMessenger::onMessage);
    private VkInstance instance;
    private long handle;

    VkDebugUtilsMessengerCreateInfoEXT createInfo(MemoryStack stack) {
        int severities = EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT | EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT;
        if (SystemProperties.LWJGL_DEBUG) severities |= EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_INFO_BIT_EXT;
        return VkDebugUtilsMessengerCreateInfoEXT.calloc(stack)
            .sType$Default()
            .messageSeverity(severities)
            .messageType(EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT | EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT | EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT)
            .pfnUserCallback(callback);
    }

    void attach(VkInstance target) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer pMessenger = stack.mallocLong(1);
            VulkanUnavailableException.checkDriver(EXTDebugUtils.vkCreateDebugUtilsMessengerEXT(target, createInfo(stack), null, pMessenger), "vkCreateDebugUtilsMessengerEXT");
            instance = target;
            handle = pMessenger.get(0);
        }
    }

    void detach() {
        if (handle == VK10.VK_NULL_HANDLE) return;
        EXTDebugUtils.vkDestroyDebugUtilsMessengerEXT(instance, handle, null);
        handle = VK10.VK_NULL_HANDLE;
        instance = null;
    }

    void free() {
        callback.free();
    }

    static int glSeverity(int severity) {
        if ((severity & EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT) != 0) return KHRDebug.GL_DEBUG_SEVERITY_HIGH;
        if ((severity & EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT) != 0) return KHRDebug.GL_DEBUG_SEVERITY_MEDIUM;
        return KHRDebug.GL_DEBUG_SEVERITY_NOTIFICATION;
    }

    static int glType(int severity, int types) {
        if ((severity & EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT) != 0) return KHRDebug.GL_DEBUG_TYPE_ERROR;
        if ((types & EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT) != 0) return KHRDebug.GL_DEBUG_TYPE_PERFORMANCE;
        return KHRDebug.GL_DEBUG_TYPE_OTHER;
    }

    static boolean isExpected(String text) {
        return text.contains(RESTART_STAYS_ON);
    }

    static long errors() {
        return ERRORS.sum();
    }

    static int onMessage(int severity, int types, long pCallbackData, long pUserData) {
        final VkDebugUtilsMessengerCallbackDataEXT data = VkDebugUtilsMessengerCallbackDataEXT.create(pCallbackData);
        final String text = data.pMessageString();
        if (isExpected(text)) return VK10.VK_FALSE;
        final int glSeverity = glSeverity(severity);
        if (glSeverity == KHRDebug.GL_DEBUG_SEVERITY_HIGH) ERRORS.increment();
        DebugMessageRelay.deliver(KHRDebug.GL_DEBUG_SOURCE_API, glType(severity, types), data.messageIdNumber(), glSeverity, MemoryUtil.memAddress(data.pMessage()));
        final int seen = REPEATS.count(glSeverity == KHRDebug.GL_DEBUG_SEVERITY_HIGH, data.messageIdNumber(), text);
        if (seen == 0) return VK10.VK_FALSE;
        final Level level = switch (glSeverity) {
            case KHRDebug.GL_DEBUG_SEVERITY_HIGH -> Level.ERROR;
            case KHRDebug.GL_DEBUG_SEVERITY_MEDIUM -> Level.WARN;
            default -> Level.INFO;
        };
        LOG.log(level, "Vulkan validation [{}]: {}{}", data.pMessageIdNameString(), text, RepeatLimit.suffix(seen));
        return VK10.VK_FALSE;
    }
}
