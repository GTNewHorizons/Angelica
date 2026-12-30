package com.gtnewhorizons.angelica.vulkan.descriptor;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public final class DescriptorLayoutCache {

    public record BindingSpec(int binding, int type, int count, int stages) {}

    public record SetSpec(List<BindingSpec> bindings) {

        public static final SetSpec EMPTY = new SetSpec(List.of());

        public SetSpec {
            final List<BindingSpec> sorted = new ArrayList<>(bindings);
            sorted.sort(Comparator.comparingInt(BindingSpec::binding));
            bindings = List.copyOf(sorted);
        }
    }

    public record LayoutSpec(SetSpec set0, SetSpec set1, SetSpec set2) {

        public LayoutSpec(SetSpec set0, SetSpec set1) {
            this(set0, set1, SetSpec.EMPTY);
        }
    }

    @Accessors(fluent = true)
    public static final class SetLayout {
        @Getter private final SetSpec spec;
        @Getter private final long handle;
        @Getter private final long serial;
        private int refs;

        SetLayout(SetSpec spec, long handle, long serial) {
            this.spec = spec;
            this.handle = handle;
            this.serial = serial;
        }

        public boolean isEmpty() {
            return spec.bindings().isEmpty();
        }
    }

    @Accessors(fluent = true)
    public static final class PipelineLayout extends TrackedVersion implements Destroyable {
        private final DescriptorLayoutCache cache;
        @Getter private final LayoutSpec spec;
        @Getter private final long handle;
        @Getter private final SetLayout set0;
        @Getter private final SetLayout set1;
        @Getter private final SetLayout set2;
        private int refs;

        private PipelineLayout(DescriptorLayoutCache cache, LayoutSpec spec, long handle, SetLayout set0, SetLayout set1, SetLayout set2) {
            this.cache = cache;
            this.spec = spec;
            this.handle = handle;
            this.set0 = set0;
            this.set1 = set1;
            this.set2 = set2;
        }

        @Override
        public void destroy() {
            cache.destroy(this);
        }
    }

    public interface Retirer {
        void retire(TrackedVersion version, Destroyable destroyable);
    }

    private static final AtomicLong SERIALS = new AtomicLong();

    private final VkDevice device;
    private final Object2ObjectOpenHashMap<SetSpec, SetLayout> sets = new Object2ObjectOpenHashMap<>();
    private final Object2ObjectOpenHashMap<LayoutSpec, PipelineLayout> layouts = new Object2ObjectOpenHashMap<>();
    private final ReferenceOpenHashSet<PipelineLayout> undestroyed = new ReferenceOpenHashSet<>();

    public DescriptorLayoutCache(VkDevice device) {
        this.device = device;
    }

    public synchronized PipelineLayout acquire(LayoutSpec spec) {
        PipelineLayout layout = layouts.get(spec);
        if (layout == null) {
            layout = create(spec);
            layouts.put(spec, layout);
            undestroyed.add(layout);
        }
        layout.refs++;
        return layout;
    }

    public void release(PipelineLayout layout, Retirer retirer) {
        synchronized (this) {
            if (layout.refs == 0) throw new IllegalStateException("pipeline layout released more often than acquired");
            if (--layout.refs > 0) return;
            layouts.remove(layout.spec);
        }
        retirer.retire(layout, layout);
    }

    private PipelineLayout create(LayoutSpec spec) {
        SetLayout set0 = null;
        SetLayout set1 = null;
        SetLayout set2 = null;
        boolean created = false;
        try {
            set0 = acquireSet(spec.set0());
            set1 = acquireSet(spec.set1());
            set2 = acquireSet(spec.set2());
            final long handle = createPipelineLayout(set0, set1, set2);
            created = true;
            return new PipelineLayout(this, spec, handle, set0, set1, set2);
        } finally {
            if (!created) releaseSets(set0, set1, set2);
        }
    }

    private SetLayout acquireSet(SetSpec spec) {
        SetLayout set = sets.get(spec);
        if (set == null) {
            set = new SetLayout(spec, createSetLayout(spec), SERIALS.incrementAndGet());
            sets.put(spec, set);
        }
        set.refs++;
        return set;
    }

    private void releaseSets(@Nullable SetLayout set0, @Nullable SetLayout set1, @Nullable SetLayout set2) {
        releaseSet(set0);
        releaseSet(set1);
        releaseSet(set2);
    }

    private void releaseSet(@Nullable SetLayout set) {
        if (set == null || --set.refs > 0) return;
        sets.remove(set.spec);
        VK10.vkDestroyDescriptorSetLayout(device, set.handle, null);
    }

    private synchronized void destroy(PipelineLayout layout) {
        if (!undestroyed.remove(layout)) return;
        VK10.vkDestroyPipelineLayout(device, layout.handle, null);
        releaseSets(layout.set0, layout.set1, layout.set2);
    }

    public synchronized void destroyAll() {
        for (PipelineLayout layout : undestroyed) {
            VK10.vkDestroyPipelineLayout(device, layout.handle, null);
        }
        for (SetLayout set : sets.values()) {
            VK10.vkDestroyDescriptorSetLayout(device, set.handle, null);
        }
        undestroyed.clear();
        layouts.clear();
        sets.clear();
    }

    private long createSetLayout(SetSpec spec) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final List<BindingSpec> bindings = spec.bindings();
            final VkDescriptorSetLayoutBinding.Buffer infos = bindings.isEmpty() ? null : VkDescriptorSetLayoutBinding.calloc(bindings.size(), stack);
            for (int i = 0; i < bindings.size(); i++) {
                final BindingSpec b = bindings.get(i);
                infos.get(i).binding(b.binding()).descriptorType(b.type()).descriptorCount(b.count()).stageFlags(b.stages());
            }
            final VkDescriptorSetLayoutCreateInfo info = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(infos);
            final LongBuffer p = stack.mallocLong(1);
            Vk.check(VK10.vkCreateDescriptorSetLayout(device, info, null, p), "vkCreateDescriptorSetLayout");
            return p.get(0);
        }
    }

    private long createPipelineLayout(SetLayout set0, SetLayout set1, SetLayout set2) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkPipelineLayoutCreateInfo info = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default().pSetLayouts(stack.longs(set0.handle, set1.handle, set2.handle));
            final LongBuffer p = stack.mallocLong(1);
            Vk.check(VK10.vkCreatePipelineLayout(device, info, null, p), "vkCreatePipelineLayout");
            return p.get(0);
        }
    }
}
