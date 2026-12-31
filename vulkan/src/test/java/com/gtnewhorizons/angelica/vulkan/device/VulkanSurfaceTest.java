package com.gtnewhorizons.angelica.vulkan.device;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.vulkan.EXTSwapchainColorspace;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkSurfaceFormatKHR;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VulkanSurfaceTest {

    private static final int BGRA = VK10.VK_FORMAT_B8G8R8A8_UNORM;
    private static final int RGBA = VK10.VK_FORMAT_R8G8B8A8_UNORM;
    private static final int SRGB = KHRSurface.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR;

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "BGRA is preferred, true, " + RGBA + ", " + SRGB + ", " + BGRA + ", " + BGRA,
        "not outside of sRGB nonlinear, true, " + BGRA + ", " + EXTSwapchainColorspace.VK_COLOR_SPACE_EXTENDED_SRGB_LINEAR_EXT + ", " + RGBA + ", " + RGBA,
        "not where BGRA is no blit destination, false, " + BGRA + ", " + SRGB + ", " + RGBA + ", " + RGBA,
        "no usable one, false, " + VK10.VK_FORMAT_B8G8R8A8_SRGB + ", " + SRGB + ", " + BGRA + ", " + VK10.VK_FORMAT_UNDEFINED})
    void theFirstUsableFormatIsPicked(String name, boolean bgraBlits, int first, int colorSpace, int second, int expected) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.calloc(2, stack);
            for (int i = 0; i < 2; i++) {
                final long address = formats.get(i).address();
                MemoryUtil.memPutInt(address + VkSurfaceFormatKHR.FORMAT, i == 0 ? first : second);
                MemoryUtil.memPutInt(address + VkSurfaceFormatKHR.COLORSPACE, i == 0 ? colorSpace : SRGB);
            }
            assertEquals(expected, VulkanSurface.pickFormat(formats, format -> bgraBlits || format != BGRA));
        }
    }
}
