package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.shader.ShaderModules;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.LongBuffer;

final class SurfaceCopy {

    private static final String SHADER = "angelica:vulkan/present_surface.csh";
    private static final int GROUP = 8;
    private static final int PUSH_CONSTANT_BYTES = 3 * Integer.BYTES;

    private final VkDevice device;
    private final long[] sets;
    private long setLayout;
    private long pipelineLayout;
    private long pipeline;
    private long pool;

    SurfaceCopy(VkDevice device, int slots) {
        this.device = device;
        this.sets = new long[slots];
        boolean made = false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.mallocLong(1);
            final VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(2, stack);
            bindings.get(0).binding(0).descriptorType(VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE).descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            bindings.get(1).binding(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            Vk.check(VK10.vkCreateDescriptorSetLayout(device, VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(bindings), null, out), "vkCreateDescriptorSetLayout(surface)");
            setLayout = out.get(0);
            final VkPushConstantRange.Buffer constants = VkPushConstantRange.calloc(1, stack).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT).size(PUSH_CONSTANT_BYTES);
            Vk.check(VK10.vkCreatePipelineLayout(device, VkPipelineLayoutCreateInfo.calloc(stack).sType$Default().pSetLayouts(stack.longs(setLayout)).pPushConstantRanges(constants), null, out), "vkCreatePipelineLayout(surface)");
            pipelineLayout = out.get(0);
            createPipeline(stack, out);
            final VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(2, stack);
            sizes.get(0).type(VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE).descriptorCount(slots);
            sizes.get(1).type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(slots);
            Vk.check(VK10.vkCreateDescriptorPool(device, VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(slots).pPoolSizes(sizes), null, out), "vkCreateDescriptorPool(surface)");
            pool = out.get(0);
            final LongBuffer layouts = stack.mallocLong(slots);
            for (int i = 0; i < slots; i++) {
                layouts.put(i, setLayout);
            }
            Vk.check(VK10.vkAllocateDescriptorSets(device, VkDescriptorSetAllocateInfo.calloc(stack).sType$Default().descriptorPool(pool).pSetLayouts(layouts), sets), "vkAllocateDescriptorSets(surface)");
            made = true;
        } finally {
            if (!made) destroy();
        }
    }

    private void createPipeline(MemoryStack stack, LongBuffer out) {
        final SpirvCompiler.Result compiled = SpirvCompiler.compile(ShaderLoader.getShaderSource(SHADER), Shaderc.shaderc_glsl_compute_shader, SHADER, SpirvCompiler.Options.vulkanForced460Core());
        if (compiled.spirv() == null) throw new IllegalStateException(SHADER + ": " + compiled.error());
        final ShaderModules modules = new ShaderModules(device);
        final long module;
        try {
            module = modules.create(compiled.spirv(), SHADER);
        } finally {
            MemoryUtil.memFree(compiled.spirv());
        }
        try {
            final VkComputePipelineCreateInfo.Buffer info = VkComputePipelineCreateInfo.calloc(1, stack).sType$Default().layout(pipelineLayout);
            info.stage().sType$Default().stage(VK10.VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
            Vk.check(VK10.vkCreateComputePipelines(device, VK10.VK_NULL_HANDLE, info, null, out), "vkCreateComputePipelines(surface)");
            pipeline = out.get(0);
        } finally {
            modules.destroy(module);
        }
    }

    void record(VkCommandBuffer cmd, int slot, long view, long buffer, int width, int height, int rowPixels) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(2, stack);
            writes.get(0).sType$Default().dstSet(sets[slot]).dstBinding(0).descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE)
                .pImageInfo(VkDescriptorImageInfo.calloc(1, stack).imageView(view).imageLayout(ImageUse.SAMPLED.layout()));
            writes.get(1).sType$Default().dstSet(sets[slot]).dstBinding(1).descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).pBufferInfo(VkDescriptorBufferInfo.calloc(1, stack).buffer(buffer).range(VK10.VK_WHOLE_SIZE));
            VK10.vkUpdateDescriptorSets(device, writes, null);

            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, stack.longs(sets[slot]), null);
            VK10.vkCmdPushConstants(cmd, pipelineLayout, VK10.VK_SHADER_STAGE_COMPUTE_BIT, 0, stack.ints(width, height, rowPixels));
            VK10.vkCmdDispatch(cmd, (width + GROUP - 1) / GROUP, (height + GROUP - 1) / GROUP, 1);
            final VkMemoryBarrier.Buffer written = VkMemoryBarrier.calloc(1, stack).sType$Default().srcAccessMask(VK10.VK_ACCESS_SHADER_WRITE_BIT).dstAccessMask(VK10.VK_ACCESS_HOST_READ_BIT);
            VK10.vkCmdPipelineBarrier(cmd, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK10.VK_PIPELINE_STAGE_HOST_BIT, 0, written, null, null);
        }
    }

    void destroy() {
        if (pool != 0L) VK10.vkDestroyDescriptorPool(device, pool, null);
        if (pipeline != 0L) VK10.vkDestroyPipeline(device, pipeline, null);
        if (pipelineLayout != 0L) VK10.vkDestroyPipelineLayout(device, pipelineLayout, null);
        if (setLayout != 0L) VK10.vkDestroyDescriptorSetLayout(device, setLayout, null);
        pool = pipeline = pipelineLayout = setLayout = 0L;
    }
}
