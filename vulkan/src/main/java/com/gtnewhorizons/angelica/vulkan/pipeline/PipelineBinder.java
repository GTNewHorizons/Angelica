package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorAllocator;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetLayout;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingUses;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.util.Arrays;

@Accessors(fluent = true)
public final class PipelineBinder {

    public static final class Descriptors {
        private static final int WORDS = 4;

        private int count;
        private int[] bindings = new int[16];
        private int[] elements = new int[16];
        private int[] types = new int[16];
        private long[] words = new long[16 * WORDS];
        private int offsetCount;
        private int[] offsets = new int[8];

        private boolean refilled;
        private long[] lastWords = new long[16 * WORDS];
        private int lastLength;
        private long lastLayout;
        private long lastGeneration;
        private long set;

        private boolean bound;
        private int[] boundOffsets = new int[8];

        private Descriptors() {}

        public void begin() {
            count = 0;
            offsetCount = 0;
            refilled = true;
        }

        public void image(int binding, int element, int type, long serial, long view, long sampler, int layout) {
            add(binding, element, type, serial, view, sampler, layout);
        }

        public void texels(int binding, int element, int type, long serial, long bufferView) {
            add(binding, element, type, serial, bufferView, 0L, 0L);
        }

        public void buffer(int binding, int element, int type, long serial, long buffer, long offset, long range) {
            if (type != VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC) {
                add(binding, element, type, serial, buffer, offset, range);
                return;
            }
            add(binding, element, type, serial, buffer, 0L, range);
            if (offsetCount == offsets.length) offsets = Arrays.copyOf(offsets, offsetCount * 2);
            offsets[offsetCount++] = (int) offset;
        }

        private void add(int binding, int element, int type, long serial, long a, long b, long c) {
            final int n = count;
            if (n == bindings.length) {
                bindings = Arrays.copyOf(bindings, n * 2);
                elements = Arrays.copyOf(elements, n * 2);
                types = Arrays.copyOf(types, n * 2);
                words = Arrays.copyOf(words, n * 2 * WORDS);
            }
            bindings[n] = binding;
            elements[n] = element;
            types[n] = type;
            words[n * WORDS] = serial;
            words[n * WORDS + 1] = a;
            words[n * WORDS + 2] = b;
            words[n * WORDS + 3] = c;
            count = n + 1;
        }

        private boolean isUnchanged(SetLayout layout, long generation) {
            return lastLayout == layout.serial() && lastGeneration == generation && (!refilled || Arrays.equals(lastWords, 0, lastLength, words, 0, count * WORDS));
        }

        private void remember(SetLayout layout, long generation) {
            final int length = count * WORDS;
            if (lastWords.length < length) lastWords = new long[words.length];
            System.arraycopy(words, 0, lastWords, 0, length);
            lastLength = length;
            lastLayout = layout.serial();
            lastGeneration = generation;
        }

        private boolean offsetsBound() {
            return Arrays.equals(boundOffsets, 0, offsetCount, offsets, 0, offsetCount);
        }

        private void offsetsAreBound() {
            if (boundOffsets.length < offsetCount) boundOffsets = new int[offsets.length];
            System.arraycopy(offsets, 0, boundOffsets, 0, offsetCount);
        }

        private long writes(MemoryStack stack) {
            final long writes = stack.ncalloc(VkWriteDescriptorSet.ALIGNOF, count, VkWriteDescriptorSet.SIZEOF);
            for (int i = 0; i < count; i++) {
                final long write = writes + (long) i * VkWriteDescriptorSet.SIZEOF;
                VkWriteDescriptorSet.nsType(write, VK10.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET);
                VkWriteDescriptorSet.ndstBinding(write, bindings[i]);
                VkWriteDescriptorSet.ndstArrayElement(write, elements[i]);
                VkWriteDescriptorSet.ndescriptorCount(write, 1);
                VkWriteDescriptorSet.ndescriptorType(write, types[i]);
                resource(stack, write, types[i], words[i * WORDS + 1], words[i * WORDS + 2], words[i * WORDS + 3]);
            }
            return writes;
        }

        private static void resource(MemoryStack stack, long write, int type, long a, long b, long c) {
            switch (type) {
                case VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE -> {
                    final long image = stack.nmalloc(VkDescriptorImageInfo.ALIGNOF, VkDescriptorImageInfo.SIZEOF);
                    VkDescriptorImageInfo.nimageView(image, a);
                    VkDescriptorImageInfo.nsampler(image, b);
                    VkDescriptorImageInfo.nimageLayout(image, (int) c);
                    MemoryUtil.memPutAddress(write + VkWriteDescriptorSet.PIMAGEINFO, image);
                }
                case VK10.VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER, VK10.VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER -> {
                    final long view = stack.nmalloc(Long.BYTES, Long.BYTES);
                    MemoryUtil.memPutLong(view, a);
                    MemoryUtil.memPutAddress(write + VkWriteDescriptorSet.PTEXELBUFFERVIEW, view);
                }
                case VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, VK10.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER -> {
                    final long buffer = stack.nmalloc(VkDescriptorBufferInfo.ALIGNOF, VkDescriptorBufferInfo.SIZEOF);
                    VkDescriptorBufferInfo.nbuffer(buffer, a);
                    VkDescriptorBufferInfo.noffset(buffer, b);
                    VkDescriptorBufferInfo.nrange(buffer, c);
                    MemoryUtil.memPutAddress(write + VkWriteDescriptorSet.PBUFFERINFO, buffer);
                }
                default -> throw new UnsupportedOperationException("Descriptor type " + type);
            }
        }
    }

    private final VkDevice device;
    private final PipelineCache cache;
    private final CommandRecorder commands;
    private final RecordingUses uses;
    private final DescriptorAllocator allocator;
    private final int bindPoint;

    private final PipelineKey scratch = new PipelineKey();
    private @Nullable Pipeline last;

    @Getter private final Descriptors set0 = new Descriptors();
    @Getter private final Descriptors set1 = new Descriptors();
    @Getter private final Descriptors set2 = new Descriptors();
    private long generation;
    private long boundPipeline;
    private @Nullable PipelineLayout boundLayout;

    public PipelineBinder(VkDevice device, PipelineCache cache, CommandRecorder commands, RecordingUses uses, DescriptorAllocator allocator, int bindPoint) {
        this.device = device;
        this.cache = cache;
        this.commands = commands;
        this.uses = uses;
        this.allocator = allocator;
        this.bindPoint = bindPoint;
    }

    public Pipeline graphics(PipelineState state) {
        scratch.encode(state);
        if (last == null || !scratch.equals(last.key)) last = cache.get(scratch, state);
        return last;
    }

    public Pipeline compute(ProgramStages stages) {
        if (last == null || last.key.stagesSerial() != stages.serial) last = cache.compute(stages, scratch);
        return last;
    }

    public boolean bind(Pipeline pipeline, PipelineLayout layout) {
        final VkCommandBuffer cmd = commands.cmd();
        if (pipeline.isEvicted()) {
            last = null;
            return false;
        }
        if (generation != commands.generation()) {
            generation = commands.generation();
            reset();
        }
        if (layout != boundLayout) {
            if (!uses.read(layout)) return false;
            keepCompatibleSets(layout);
            boundLayout = layout;
        }
        final long handle = pipeline.handle();
        if (handle != boundPipeline) {
            VK10.vkCmdBindPipeline(cmd, bindPoint, handle);
            boundPipeline = handle;
        }
        bindSet(cmd, 0, layout.set0(), set0);
        bindSet(cmd, 1, layout.set1(), set1);
        bindSet(cmd, 2, layout.set2(), set2);
        return true;
    }

    public void reset() {
        boundPipeline = VK10.VK_NULL_HANDLE;
        boundLayout = null;
        set0.bound = false;
        set1.bound = false;
        set2.bound = false;
    }

    private void keepCompatibleSets(PipelineLayout layout) {
        if (boundLayout == null) return;
        boolean compatible = layout.set0() == boundLayout.set0();
        set0.bound &= compatible;
        compatible &= layout.set1() == boundLayout.set1();
        set1.bound &= compatible;
        set2.bound &= compatible && layout.set2() == boundLayout.set2();
    }

    private void bindSet(VkCommandBuffer cmd, int index, SetLayout layout, Descriptors d) {
        if (layout.isEmpty()) return;
        final long sets = allocator.generation();
        if (!d.isUnchanged(layout, sets)) {
            d.set = allocated(layout, d);
            d.remember(layout, sets);
            d.bound = false;
        }
        d.refilled = false;
        if (!d.bound || !d.offsetsBound()) bindAllocated(cmd, index, d);
        d.bound = true;
    }

    private long allocated(SetLayout layout, Descriptors d) {
        final int length = d.count * Descriptors.WORDS;
        final long known = allocator.find(layout, d.words, length);
        if (known != 0L) return known;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long writes = d.writes(stack);
            final long set = allocator.allocate(layout, d.words, length);
            for (int i = 0; i < d.count; i++) {
                VkWriteDescriptorSet.ndstSet(writes + (long) i * VkWriteDescriptorSet.SIZEOF, set);
            }
            VK10.nvkUpdateDescriptorSets(device, d.count, writes, 0, MemoryUtil.NULL);
            return set;
        }
    }

    private void bindAllocated(VkCommandBuffer cmd, int index, Descriptors d) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long pSet = stack.nmalloc(Long.BYTES, Long.BYTES);
            MemoryUtil.memPutLong(pSet, d.set);
            final long pOffsets = stack.nmalloc(Integer.BYTES, d.offsetCount * Integer.BYTES);
            for (int i = 0; i < d.offsetCount; i++) {
                MemoryUtil.memPutInt(pOffsets + (long) i * Integer.BYTES, d.offsets[i]);
            }
            VK10.nvkCmdBindDescriptorSets(cmd, bindPoint, boundLayout.handle(), index, 1, pSet, d.offsetCount, pOffsets);
        }
        d.offsetsAreBound();
    }
}
