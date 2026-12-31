package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTNonSeamlessCubeMap;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

import java.nio.LongBuffer;

public final class SamplerCache {

    private final VkDevice device;
    private final int maxSamplers;
    private final Object2LongOpenHashMap<SamplerMapping.Desc> samplers = new Object2LongOpenHashMap<>();

    public SamplerCache(VkDevice device, int maxSamplers) {
        this.device = device;
        this.maxSamplers = maxSamplers;
    }

    public synchronized long get(SamplerMapping.Desc desc) {
        final long known = samplers.getLong(desc);
        return known != VK10.VK_NULL_HANDLE ? known : create(desc);
    }

    private long create(SamplerMapping.Desc desc) {
        if (samplers.size() >= maxSamplers) {
            throw new IllegalStateException("This device allows " + maxSamplers + " different samplers (maxSamplerAllocationCount), and all are in use");
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack).sType$Default()
                .flags(desc.nonSeamless ? EXTNonSeamlessCubeMap.VK_SAMPLER_CREATE_NON_SEAMLESS_CUBE_MAP_BIT_EXT : 0)
                .magFilter(desc.magFilter)
                .minFilter(desc.minFilter)
                .mipmapMode(desc.mipmapMode)
                .addressModeU(desc.addressU)
                .addressModeV(desc.addressV)
                .addressModeW(desc.addressW)
                .mipLodBias(desc.mipLodBias)
                .anisotropyEnable(desc.maxAnisotropy > 1.0f)
                .maxAnisotropy(desc.maxAnisotropy)
                .compareEnable(desc.compareEnable)
                .compareOp(desc.compareOp)
                .minLod(desc.minLod)
                .maxLod(desc.maxLod)
                .borderColor(desc.borderColor);
            final LongBuffer pSampler = stack.mallocLong(1);
            Vk.check(VK10.vkCreateSampler(device, info, null, pSampler), "vkCreateSampler");
            final long sampler = pSampler.get(0);
            samplers.put(desc.copy(), sampler);
            return sampler;
        }
    }

    public synchronized void destroy() {
        for (long sampler : samplers.values()) {
            VK10.vkDestroySampler(device, sampler, null);
        }
        samplers.clear();
    }
}
