package com.gtnewhorizons.angelica.vulkan.descriptor;

import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.BindingSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetSpec;
import org.lwjgl.vulkan.VK10;

import java.util.List;

final class FakeDescriptors {

    private FakeDescriptors() {}

    static BindingSpec binding(int binding, int type, int count) {
        return new BindingSpec(binding, type, count, VK10.VK_SHADER_STAGE_FRAGMENT_BIT);
    }

    static SetSpec samplers(int count) {
        return new SetSpec(List.of(binding(0, VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, count)));
    }

    static SetSpec dynamicBlocks(int count) {
        return new SetSpec(List.of(binding(0, VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, count)));
    }
}
