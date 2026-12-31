package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.QueueFamily;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTIndexTypeUint8;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VkCapsTest {

    private static final int MANAGED_DEVICE = VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT | VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT;
    private static final int HOST_VISIBLE_DEVICE = MANAGED_DEVICE | VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;

    private static Set<DeviceExt> enabled(VkCaps caps) {
        final Set<DeviceExt> out = EnumSet.noneOf(DeviceExt.class);
        for (DeviceExt ext : DeviceExt.values()) {
            if (caps.enabled(ext)) out.add(ext);
        }
        return out;
    }

    private static Set<DeviceFeature> on(VkCaps caps) {
        final Set<DeviceFeature> out = EnumSet.noneOf(DeviceFeature.class);
        for (DeviceFeature feature : DeviceFeature.values()) {
            if (caps.has(feature)) out.add(feature);
        }
        return out;
    }

    @Test
    void aCompleteDeviceEnablesEverything() {
        final VkCaps caps = Candidates.complete().caps("");
        assertEquals(EnumSet.complementOf(EnumSet.of(DeviceExt.PORTABILITY_SUBSET)), enabled(caps));
        assertEquals(EnumSet.allOf(DeviceFeature.class), on(caps));
    }

    @Test
    void kosmicKrispDoesNotUseTheLastProvokingVertex() {
        final VkCaps caps = Candidates.complete().driver(VK12.VK_DRIVER_ID_MESA_KOSMICKRISP).caps("");
        assertEquals(EnumSet.complementOf(EnumSet.of(DeviceFeature.PROVOKING_VERTEX_LAST)), on(caps));
    }

    @Test
    void theLastProvokingVertexNeedsAModePerPipeline() {
        assertFalse(Candidates.complete().provokingModePerPipeline(false).caps("").has(DeviceFeature.PROVOKING_VERTEX_LAST));
    }

    @Test
    void moltenVkGoesWithoutFans() {
        final VkCaps caps = Candidates.complete().driver(VK12.VK_DRIVER_ID_MOLTENVK).caps("");
        assertEquals(EnumSet.complementOf(EnumSet.of(DeviceFeature.TRIANGLE_FANS)), on(caps));
    }

    @Test
    void allLeavesOnlyWhatIsRequired() {
        final VkCaps caps = Candidates.complete().memory(16L << 30, HOST_VISIBLE_DEVICE).caps("all");
        assertEquals(EnumSet.of(DeviceExt.SWAPCHAIN), enabled(caps));
        assertTrue(on(caps).stream().noneMatch(f -> f.tier() == DeviceFeature.Tier.OPTIONAL));
        assertTrue(on(caps).stream().anyMatch(DeviceFeature::mandatory));
        assertFalse(caps.rebar());
    }

    @ParameterizedTest
    @CsvSource({
        "'bresenhamLines,smoothLines', LINE_RASTERIZATION",
        "graphicsPipelineLibrary, PIPELINE_LIBRARY",
        "VK_KHR_present_wait, PRESENT_ID"})
    void aDisabledNameTurnsTheExtensionOff(String token, DeviceExt off) {
        assertFalse(Candidates.complete().caps(token).enabled(off));
    }

    @ParameterizedTest
    @EnumSource(DeviceFeature.class)
    void aFeatureGoesWithItsExtensionAndWithWhatItNeeds(DeviceFeature feature) {
        final DeviceExt ext = feature.extension();
        if (ext != null && ext != DeviceExt.PORTABILITY_SUBSET) assertFalse(Candidates.complete().caps(ext.vkName()).has(feature), ext.vkName());
        for (DeviceFeature needed : feature.requires()) {
            assertFalse(Candidates.complete().caps(needed.vkName()).has(feature), needed.vkName());
        }
    }

    @Test
    void anExtensionWithoutItsFeatureIsNotEnabled() {
        assertFalse(Candidates.usable(0, "gpu").with(DeviceExt.DEPTH_CLIP_CONTROL).caps("").enabled(DeviceExt.DEPTH_CLIP_CONTROL));
    }

    @Test
    void pipelineLibrariesNeedTheirExtensionFastLinkingAndIndependentInterpolation() {
        assertFalse(Candidates.complete().caps("VK_KHR_pipeline_library").has(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY));
        assertFalse(Candidates.complete().fastLinking(false).caps("").has(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY));
        assertFalse(Candidates.complete().independentInterpolation(false).caps("").has(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY));
    }

    @Test
    void anAliasIsEnabledUnderItsOwnName() {
        final DeviceExt ext = DeviceExt.INDEX_TYPE_UINT8;
        final String alias = EXTIndexTypeUint8.VK_EXT_INDEX_TYPE_UINT8_EXTENSION_NAME;
        assertEquals(ext.vkName(), DeviceExt.listedIn(Set.of(alias, ext.vkName())).get(ext));
        final String listed = DeviceExt.listedIn(Set.of(alias)).get(ext);
        final VkCaps caps = Candidates.usable(0, "gpu").with(ext, listed).with(DeviceFeature.INDEX_TYPE_UINT8).caps("");
        assertTrue(caps.has(DeviceFeature.INDEX_TYPE_UINT8));
        assertTrue(caps.enabledExtensionNames().contains(alias));
    }

    @Test
    void swapchainMaintenanceNeedsTheSurfaceExtension() {
        final VkCaps caps = VkCaps.build(Candidates.complete().build(), 0, DisabledPaths.parse("", _ -> {}), true, false);
        assertFalse(caps.enabled(DeviceExt.SWAPCHAIN_MAINTENANCE_1));
        assertTrue(caps.enabled(DeviceExt.SWAPCHAIN));
    }

    @Test
    void thePortabilitySubsetIsEnabledEvenWithAllDisabled() {
        final Candidates.Builder device = Candidates.complete().with(DeviceExt.PORTABILITY_SUBSET).without(DeviceFeature.TRIANGLE_FANS);
        assertTrue(device.caps("all").enabled(DeviceExt.PORTABILITY_SUBSET));
        assertFalse(device.caps("").has(DeviceFeature.TRIANGLE_FANS));
        assertTrue(device.caps("all").has(DeviceFeature.SEPARATE_STENCIL_MASK_REF));
    }

    @Test
    void aLimitIsNeutralWithoutItsFeature() {
        final VkCaps all = Candidates.complete().caps("");
        assertEquals(List.of(Integer.MAX_VALUE, 8, 64f, 2048f), List.of(all.maxDrawIndirectCount(), all.maxClipDistances(), all.lineWidthMax(), all.pointSizeMax()));
        final VkCaps none = Candidates.complete().caps("multiDrawIndirect, shaderClipDistance, wideLines, largePoints");
        assertEquals(List.of(1, 0, 1f, 1f), List.of(none.maxDrawIndirectCount(), none.maxClipDistances(), none.lineWidthMax(), none.pointSizeMax()));
    }

    @Test
    void timestampBitsComeFromTheGraphicsFamily() {
        final DeviceCandidate device = Candidates.complete().families(new QueueFamily(0, VK10.VK_QUEUE_TRANSFER_BIT, 36, false), new QueueFamily(1, Candidates.GRAPHICS_COMPUTE_TRANSFER, 64, true)).build();
        assertEquals(64, VkCaps.build(device, 1, DisabledPaths.parse("", _ -> {}), true, true).timestampValidBits());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "all"})
    void theFeatureChainEnablesWhatTheCapsReport(String disabled) {
        final VkCaps caps = Candidates.complete().with(DeviceExt.PORTABILITY_SUBSET).caps(disabled);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            assertEquals(on(caps), caps.enabledFeatures(stack).supported());
        }
    }

    @ParameterizedTest
    @CsvSource({"256, '', false", "7372, '', false", "7373, '', true", "24576, '', true", "24576, rebar, false"})
    void rebarNeedsNearlyAllDeviceMemoryVisible(long mebibytes, String disabled, boolean expected) {
        assertEquals(expected, Candidates.usable(0, "gpu").memory(mebibytes << 20, HOST_VISIBLE_DEVICE).caps(disabled).rebar());
    }

    @Test
    void rebarOnUnifiedMemoryButNotWithoutHostVisibleDeviceMemory() {
        assertTrue(Candidates.usable(0, "uma").onlyMemory(16L << 30, HOST_VISIBLE_DEVICE).caps("").rebar());
        assertFalse(Candidates.usable(0, "gpu").caps("").rebar());
        assertFalse(Candidates.usable(0, "MoltenVK on Intel").onlyMemory(8L << 30, MANAGED_DEVICE).caps("").rebar(), "without coherence");
    }
}
