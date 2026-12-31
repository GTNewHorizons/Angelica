package com.gtnewhorizons.angelica.vulkan.device;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DisabledPathsTest {

    private final List<String> warnings = new ArrayList<>();

    private DisabledPaths parse(String property) {
        return DisabledPaths.parse(property, warnings::add);
    }

    @Test
    void namesAliasesAndKeywordsInAnyCase() {
        final DisabledPaths expected = new DisabledPaths(Set.of(DeviceExt.MAINTENANCE_5, DeviceExt.INDEX_TYPE_UINT8), Set.of(DeviceFeature.GEOMETRY_SHADER), true, true);
        assertEquals(expected, parse("vk_khr_maintenance5, VK_EXT_index_type_uint8,,geometryshader, ReBAR, ALL"));
        assertEquals(List.of(), warnings);
    }

    @ParameterizedTest
    @ValueSource(strings = {"VK_KHR_swapchain", "VK_KHR_synchronization2", "VK_KHR_portability_subset", "timelineSemaphore", "dynamicRendering", "separateStencilMaskRef", "bogus"})
    void requiredAndUnknownNamesWarnAndChangeNothing(String token) {
        assertEquals(parse(""), parse(token));
        assertEquals(1, warnings.size(), warnings.toString());
    }
}
