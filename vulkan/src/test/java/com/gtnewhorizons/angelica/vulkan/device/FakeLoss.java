package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;

public final class FakeLoss {

    private FakeLoss() {}

    public static void begin(VulkanDevice device) {
        final VulkanDevice withoutFault = Reflect.allocate(VulkanDevice.class);
        Reflect.set(withoutFault, "caps", TestCaps.without(DeviceFeature.DEVICE_FAULT));
        Reflect.set(withoutFault, "allocator", device.allocator());
        Reflect.setStatic(DeviceLossReporter.class, "device", withoutFault);
    }

    public static void end(VulkanDevice device) {
        Reflect.setStatic(DeviceLossReporter.class, "device", device);
        Reflect.setStatic(DeviceLossReporter.class, "reported", false);
    }
}
