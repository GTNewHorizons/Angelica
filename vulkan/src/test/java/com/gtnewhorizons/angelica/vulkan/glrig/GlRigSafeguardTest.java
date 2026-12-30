package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCreateInfo;

import java.nio.LongBuffer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@VkGlRig
class GlRigSafeguardTest {

    private static final String VICTIM = "Victim.test";
    private static final String VALIDATION = "VUID-VkBufferCreateInfo-size";

    private static void invalidVulkanCall() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer buffer = stack.mallocLong(1);
            final VkBufferCreateInfo empty = VkBufferCreateInfo.calloc(stack).sType$Default().size(0).usage(VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
            if (VK10.vkCreateBuffer(GlRig.device().handle(), empty, null, buffer) == VK10.VK_SUCCESS) {
                VK10.vkDestroyBuffer(GlRig.device().handle(), buffer.get(0), null);
            }
        }
    }

    private static Arguments row(String name, String blamed, Runnable provoke) {
        return arguments(name, blamed, provoke);
    }

    static Stream<Arguments> faults() {
        return Stream.of(
            row("a validation error", VALIDATION, GlRigSafeguardTest::invalidVulkanCall),
            row("a validation error without the debug listener", VALIDATION, () -> {
                DebugMessageRelay.setListener(null, 0L);
                invalidVulkanCall();
            }),
            row("a GL error", "GL error 0x500", () -> GLSMQueries.glGetInteger(0xDEAD)),
            row("a worker that is not joined", "worker 'forgotten' was not joined: ", () -> Worker.start("forgotten", () -> {
                throw new IllegalStateException("provoked");
            })));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("faults")
    void aTestFailsForWhatItLeaves(String name, String blamed, Runnable provoke) {
        if (blamed.equals(VALIDATION)) VkRig.requireValidation();
        GlRigFrameExtension.begin();
        try {
            provoke.run();
            final String message = assertThrows(AssertionError.class, () -> GlRigFrameExtension.verify(VICTIM)).getMessage();
            assertTrue(message.startsWith(VICTIM) && message.contains(blamed), message);
            GlRigFrameExtension.begin();
            GlRigFrameExtension.verify("Next.test");
        } finally {
            VkRig.listen();
        }
    }
}
