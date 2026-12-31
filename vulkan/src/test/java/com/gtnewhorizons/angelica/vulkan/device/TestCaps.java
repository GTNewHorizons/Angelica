package com.gtnewhorizons.angelica.vulkan.device;

public final class TestCaps {

    private TestCaps() {}

    public static VkCaps without(DeviceFeature... missing) {
        final Candidates.Builder device = Candidates.complete();
        for (DeviceFeature feature : missing) {
            device.without(feature);
        }
        return device.caps("");
    }

    public static VkCaps driver(int id) {
        return Candidates.complete().driver(id).caps("");
    }
}
