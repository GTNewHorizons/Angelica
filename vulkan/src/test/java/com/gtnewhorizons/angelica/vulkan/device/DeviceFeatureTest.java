package com.gtnewhorizons.angelica.vulkan.device;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.system.MemoryStack;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceFeatureTest {

    private static final Set<DeviceExt> ALL_EXTENSIONS = EnumSet.allOf(DeviceExt.class);

    @ParameterizedTest
    @EnumSource(DeviceFeature.class)
    void enableSetsExactlyWhatTheCheckReads(DeviceFeature feature) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final FeatureChain chain = new FeatureChain(stack, ALL_EXTENSIONS);
            assertEquals(EnumSet.noneOf(DeviceFeature.class), chain.supported());
            feature.enable(chain);
            assertEquals(EnumSet.of(feature), chain.supported());
        }
    }

    @Test
    void aBareChainHasThePortabilityFeatures() {
        final Set<DeviceFeature> expected = EnumSet.noneOf(DeviceFeature.class);
        for (DeviceFeature f : DeviceFeature.values()) {
            if (f.extension() == DeviceExt.PORTABILITY_SUBSET) expected.add(f);
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            assertEquals(expected, new FeatureChain(stack, EnumSet.noneOf(DeviceExt.class)).supported());
        }
    }

    @Test
    void whatAFeatureRequiresIsDeclaredBeforeIt() {
        for (DeviceFeature f : DeviceFeature.values()) {
            assertTrue(f.requires().stream().allMatch(r -> r != null && r.ordinal() < f.ordinal()), f.name());
        }
    }
}
