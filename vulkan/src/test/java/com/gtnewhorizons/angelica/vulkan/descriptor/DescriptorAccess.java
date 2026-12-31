package com.gtnewhorizons.angelica.vulkan.descriptor;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;

public final class DescriptorAccess {

    private DescriptorAccess() {}

    public static void forgetSets(DescriptorAllocator allocator) {
        Reflect.<SetCache>get(allocator, "sets").clear();
        Reflect.set(allocator, "generation", allocator.generation() + 1L);
    }
}
