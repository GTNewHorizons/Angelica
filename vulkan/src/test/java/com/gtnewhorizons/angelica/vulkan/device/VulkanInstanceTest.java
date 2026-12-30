package com.gtnewhorizons.angelica.vulkan.device;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.vulkan.EXTDebugUtils;
import org.lwjgl.vulkan.EXTLayerSettings;
import org.lwjgl.vulkan.EXTSurfaceMaintenance1;
import org.lwjgl.vulkan.KHRGetSurfaceCapabilities2;
import org.lwjgl.vulkan.KHRPortabilityEnumeration;
import org.lwjgl.vulkan.KHRSurface;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VulkanInstanceTest {

    private static final String SURFACE = KHRSurface.VK_KHR_SURFACE_EXTENSION_NAME;
    private static final String CAPABILITIES_2 = KHRGetSurfaceCapabilities2.VK_KHR_GET_SURFACE_CAPABILITIES_2_EXTENSION_NAME;
    private static final String MAINTENANCE_1 = EXTSurfaceMaintenance1.VK_EXT_SURFACE_MAINTENANCE_1_EXTENSION_NAME;
    private static final String DEBUG_UTILS = EXTDebugUtils.VK_EXT_DEBUG_UTILS_EXTENSION_NAME;
    private static final String LAYER_SETTINGS = EXTLayerSettings.VK_EXT_LAYER_SETTINGS_EXTENSION_NAME;
    private static final String PORTABILITY = KHRPortabilityEnumeration.VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME;

    static Stream<Arguments> extensions() {
        return Stream.of(
            Arguments.of(Set.of(PORTABILITY), List.of(), Set.of(PORTABILITY), KHRPortabilityEnumeration.VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR),
            Arguments.of(Set.of(SURFACE, CAPABILITIES_2, MAINTENANCE_1, DEBUG_UTILS, LAYER_SETTINGS), List.of(), Set.of(DEBUG_UTILS, LAYER_SETTINGS), 0),
            Arguments.of(Set.of(SURFACE, CAPABILITIES_2, MAINTENANCE_1), List.of(SURFACE), Set.of(SURFACE, CAPABILITIES_2, MAINTENANCE_1), 0),
            Arguments.of(Set.of(SURFACE, MAINTENANCE_1), List.of(SURFACE), Set.of(SURFACE), 0));
    }

    @ParameterizedTest(name = "of {0}, for a window {1}")
    @MethodSource("extensions")
    void theseExtensionsAreEnabled(Set<String> available, List<String> window, Set<String> names, int flags) {
        assertEquals(new VulkanInstance.Extensions(names, flags), VulkanInstance.chooseExtensions(available, window));
    }

    @Test
    void missingWindowExtensionIsReported() {
        assertEquals("the Vulkan loader lacks " + SURFACE + ", which the window needs", assertThrows(VulkanUnavailableException.class, () -> VulkanInstance.chooseExtensions(Set.of(), List.of(SURFACE))).getMessage());
    }
}
