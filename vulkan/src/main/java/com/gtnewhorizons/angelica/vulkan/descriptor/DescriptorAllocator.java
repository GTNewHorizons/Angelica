package com.gtnewhorizons.angelica.vulkan.descriptor;

import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetLayout;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDevice;

import java.nio.LongBuffer;
import java.util.function.Consumer;

@Accessors(fluent = true)
public final class DescriptorAllocator implements RecorderLayer {

    static final int SETS_PER_POOL = 256;
    private static final int MOST_KEPT_SETS = 2048;

    private final VkDevice device;
    private final Consumer<Destroyable> retire;
    private final int mostKept;
    private final SetCache sets = new SetCache();
    private LongArrayList pools = new LongArrayList();
    @Getter private long generation;

    public static DescriptorAllocator attach(VkDevice device, Recorder recorder, Consumer<Destroyable> retire) {
        final DescriptorAllocator allocator = new DescriptorAllocator(device, retire, MOST_KEPT_SETS);
        recorder.addLayer(allocator);
        return allocator;
    }

    DescriptorAllocator(VkDevice device, Consumer<Destroyable> retire, int mostKept) {
        this.device = device;
        this.retire = retire;
        this.mostKept = mostKept;
    }

    public long find(SetLayout layout, long[] words, int length) {
        return sets.get(layout.serial(), words, length);
    }

    public long allocate(SetLayout layout, long[] words, int length) {
        long set = pools.isEmpty() ? 0L : allocate(pools.getLong(pools.size() - 1), layout.handle());
        if (set == 0L) {
            final long pool = createPool();
            pools.add(pool);
            set = allocate(pool, layout.handle());
            if (set == 0L) throw new IllegalStateException("a new descriptor pool cannot hold a set of " + layout.spec());
        }
        sets.put(layout.serial(), words, length, set);
        return set;
    }

    @Override
    public void rolled(RecordingEpochs epochs) {
        if (epochs.isOpen()) throw new IllegalStateException("descriptor sets rolled with an open recording");
        if (sets.size() <= mostKept) return;
        final LongArrayList old = pools;
        retire.accept(() -> destroyPools(old));
        pools = new LongArrayList();
        sets.clear();
        generation++;
    }

    @Override
    public void destroy() {
        destroyPools(pools);
        pools.clear();
        sets.clear();
    }

    private void destroyPools(LongArrayList old) {
        for (int i = 0; i < old.size(); i++) {
            VK10.vkDestroyDescriptorPool(device, old.getLong(i), null);
        }
    }

    private long createPool() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(8, stack);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(SETS_PER_POOL * 4);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC).descriptorCount(SETS_PER_POOL * 4);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(SETS_PER_POOL);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(SETS_PER_POOL / 2);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(SETS_PER_POOL);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER).descriptorCount(SETS_PER_POOL);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER).descriptorCount(SETS_PER_POOL / 2);
            sizes.get().type(VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE).descriptorCount(SETS_PER_POOL);
            final VkDescriptorPoolCreateInfo info = VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(SETS_PER_POOL).pPoolSizes(sizes.flip());
            final LongBuffer p = stack.mallocLong(1);
            Vk.check(VK10.vkCreateDescriptorPool(device, info, null, p), "vkCreateDescriptorPool");
            return p.get(0);
        }
    }

    private long allocate(long pool, long setLayout) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer set = stack.mallocLong(1);
            final VkDescriptorSetAllocateInfo info = VkDescriptorSetAllocateInfo.calloc(stack).sType$Default().descriptorPool(pool).pSetLayouts(stack.longs(setLayout));
            final int result = VK10.vkAllocateDescriptorSets(device, info, set);
            if (result == VK11.VK_ERROR_OUT_OF_POOL_MEMORY || result == VK10.VK_ERROR_FRAGMENTED_POOL) return 0L;
            Vk.check(result, "vkAllocateDescriptorSets");
            return set.get(0);
        }
    }
}
