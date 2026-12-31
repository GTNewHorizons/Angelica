package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.transform.LastStageRewrite;
import com.gtnewhorizons.angelica.vulkan.debug.DebugNames;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineKey.Library;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTGraphicsPipelineLibrary;
import org.lwjgl.vulkan.EXTProvokingVertex;
import org.lwjgl.vulkan.KHRLineRasterization;
import org.lwjgl.vulkan.KHRPipelineLibrary;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkGraphicsPipelineLibraryCreateInfoEXT;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineLibraryCreateInfoKHR;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationLineStateCreateInfoKHR;
import org.lwjgl.vulkan.VkPipelineRasterizationProvokingVertexStateCreateInfoEXT;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRenderingCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportDepthClipControlCreateInfoEXT;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkSpecializationInfo;
import org.lwjgl.vulkan.VkSpecializationMapEntry;
import org.lwjgl.vulkan.VkVertexInputAttributeDescription;
import org.lwjgl.vulkan.VkVertexInputBindingDescription;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.List;

import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState.ALPHA_OP_SHIFT;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState.COLOR_OP_SHIFT;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState.DST_ALPHA_SHIFT;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState.DST_COLOR_SHIFT;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState.FACTOR_MASK;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState.OP_MASK;
import static com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState.SRC_ALPHA_SHIFT;

final class PipelineFactory {

    private static final ShaderType[] PRE_RASTERIZATION = {ShaderType.VERTEX, ShaderType.GEOMETRY};

    private final VkDevice device;
    private volatile long cache;
    private final VkCaps caps;

    PipelineFactory(VkDevice device, long cache, VkCaps caps) {
        this.device = device;
        this.cache = cache;
        this.caps = caps;
    }

    void use(long next) {
        cache = next;
    }

    long create(PipelineState s) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkGraphicsPipelineCreateInfo.Buffer infos = createInfo(stack, s.vertexInput);
            final VkGraphicsPipelineCreateInfo info = infos.get(0).layout(s.stages.layout.handle());
            final long fragment = s.stages.module(ShaderType.FRAGMENT);
            final VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(PRE_RASTERIZATION.length + 1, stack);
            preRasterizationStages(stack, stages, s);
            if (fragment != 0L) stage(stack, stages.get(), ShaderType.FRAGMENT, fragment, null);
            info.pStages(stages.flip());
            vertexInput(stack, info, s);
            preRasterization(stack, info, s);
            fragmentOutput(stack, info, s);
            return create(infos, s.stages, "pipeline");
        }
    }

    long createLibrary(Library library, PipelineState s) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkGraphicsPipelineCreateInfo.Buffer infos = createInfo(stack, library == Library.VERTEX_INPUT ? s.vertexInput : null);
            final VkGraphicsPipelineCreateInfo info = infos.get(0).flags(KHRPipelineLibrary.VK_PIPELINE_CREATE_LIBRARY_BIT_KHR | EXTGraphicsPipelineLibrary.VK_PIPELINE_CREATE_RETAIN_LINK_TIME_OPTIMIZATION_INFO_BIT_EXT);
            switch (library) {
                case VERTEX_INPUT -> vertexInput(stack, info, s);
                case PRE_RASTERIZATION -> {
                    final VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(PRE_RASTERIZATION.length, stack);
                    preRasterizationStages(stack, stages, s);
                    info.layout(s.stages.layout.handle()).pStages(stages.flip());
                    preRasterization(stack, info, s);
                }
                case FRAGMENT_SHADER -> {
                    final VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(1, stack);
                    stage(stack, stages.get(0), ShaderType.FRAGMENT, s.stages.module(ShaderType.FRAGMENT), null);
                    info.layout(s.stages.layout.handle()).pStages(stages);
                }
                case FRAGMENT_OUTPUT -> fragmentOutput(stack, info, s);
            }
            info.pNext(VkGraphicsPipelineLibraryCreateInfoEXT.calloc(stack).sType$Default().flags(library.flag));
            return create(infos, s.stages, library.name());
        }
    }

    long link(long[] libraries, ProgramStages stages, boolean optimized) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkGraphicsPipelineCreateInfo.Buffer infos = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            infos.get(0).sType$Default()
                .pNext(VkPipelineLibraryCreateInfoKHR.calloc(stack).sType$Default().pLibraries(stack.longs(libraries)))
                .flags(optimized ? EXTGraphicsPipelineLibrary.VK_PIPELINE_CREATE_LINK_TIME_OPTIMIZATION_BIT_EXT : 0)
                .layout(stages.layout.handle());
            return create(infos, stages, optimized ? "optimized link" : "fast link");
        }
    }

    long createCompute(ProgramStages stages) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkComputePipelineCreateInfo.Buffer infos = VkComputePipelineCreateInfo.calloc(1, stack);
            final VkComputePipelineCreateInfo info = infos.get(0).sType$Default().layout(stages.layout.handle());
            stage(stack, info.stage(), ShaderType.COMPUTE, stages.module(ShaderType.COMPUTE), null);
            final LongBuffer handle = stack.mallocLong(1);
            return created("vkCreateComputePipelines", VK10.vkCreateComputePipelines(device, cache, infos, null, handle), handle, stages, "compute pipeline");
        }
    }

    void destroy(long pipeline) {
        VK10.vkDestroyPipeline(device, pipeline, null);
    }

    private long create(VkGraphicsPipelineCreateInfo.Buffer infos, ProgramStages stages, String part) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer handle = stack.mallocLong(1);
            return created("vkCreateGraphicsPipelines", VK10.vkCreateGraphicsPipelines(device, cache, infos, null, handle), handle, stages, part);
        }
    }

    private long created(String call, int result, LongBuffer handle, ProgramStages stages, String part) {
        Vk.check(result, call);
        final long pipeline = handle.get(0);
        if (DebugNames.enabled()) DebugNames.name(VK10.VK_OBJECT_TYPE_PIPELINE, pipeline, "stages " + stages.serial + " " + part);
        return pipeline;
    }

    private VkGraphicsPipelineCreateInfo.Buffer createInfo(MemoryStack stack, @Nullable VertexInputLayout layout) {
        final VkGraphicsPipelineCreateInfo.Buffer infos = VkGraphicsPipelineCreateInfo.calloc(1, stack);
        infos.get(0).sType$Default()
            .pDepthStencilState(VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default())
            .pMultisampleState(VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(VK10.VK_SAMPLE_COUNT_1_BIT))
            .pDynamicState(VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default().pDynamicStates(stack.ints(DynamicValues.states(layout))));
        return infos;
    }

    private void vertexInput(MemoryStack stack, VkGraphicsPipelineCreateInfo info, PipelineState s) {
        info.pVertexInputState(vertexInput(stack, s.vertexInput)).pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(s.topologyClass));
    }

    // MoltenVK can run out of buffer slots with a stride of 0
    private int ignoredStride(VertexInputLayout layout, int binding) {
        if (caps.device().driverId() != VK12.VK_DRIVER_ID_MOLTENVK) return 0;
        final int alignment = caps.limits().minVertexInputBindingStrideAlignment();
        return Math.ceilDiv(layout.extent(binding), alignment) * alignment;
    }

    private VkPipelineVertexInputStateCreateInfo vertexInput(MemoryStack stack, @Nullable VertexInputLayout layout) {
        final VkPipelineVertexInputStateCreateInfo input = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
        if (layout == null) return input;
        final List<VertexInputLayout.Binding> bindings = layout.bindings();
        final VkVertexInputBindingDescription.Buffer descriptions = VkVertexInputBindingDescription.calloc(bindings.size(), stack);
        for (int i = 0; i < bindings.size(); i++) {
            final VertexInputLayout.Binding binding = bindings.get(i);
            descriptions.get(i).binding(binding.binding()).stride(ignoredStride(layout, binding.binding())).inputRate(binding.inputRate());
        }
        final List<VertexInputLayout.Attribute> attributes = layout.attributes();
        final VkVertexInputAttributeDescription.Buffer inputs = VkVertexInputAttributeDescription.calloc(attributes.size(), stack);
        for (int i = 0; i < attributes.size(); i++) {
            final VertexInputLayout.Attribute attribute = attributes.get(i);
            inputs.get(i).location(attribute.location()).binding(attribute.binding()).format(attribute.vkFormat()).offset(attribute.offset());
        }
        return input.pVertexBindingDescriptions(descriptions).pVertexAttributeDescriptions(inputs);
    }

    private static void preRasterizationStages(MemoryStack stack, VkPipelineShaderStageCreateInfo.Buffer out, PipelineState s) {
        final ProgramStages stages = s.stages;
        for (ShaderType type : PRE_RASTERIZATION) {
            if (type == stages.traits.lastPreRaster() && (s.pointSize != 0f || s.disabledClipPlanes != 0)) {
                stage(stack, out.get(), type, stages.lastStageModule(s.pointSize != 0f, s.disabledClipPlanes != 0), lastStageConstants(stack, s));
            } else if (stages.module(type) != 0L) {
                stage(stack, out.get(), type, stages.module(type), null);
            }
        }
    }

    private static void stage(MemoryStack stack, VkPipelineShaderStageCreateInfo out, ShaderType type, long module, @Nullable VkSpecializationInfo constants) {
        out.sType$Default().stage(StageLayout.vkStage(type)).module(module).pName(stack.UTF8("main")).pSpecializationInfo(constants);
    }

    private static VkSpecializationInfo lastStageConstants(MemoryStack stack, PipelineState s) {
        final VkSpecializationMapEntry.Buffer entries = VkSpecializationMapEntry.calloc(2, stack);
        final ByteBuffer data = stack.malloc(Float.BYTES + Integer.BYTES);
        if (s.pointSize != 0f) constant(entries, data, LastStageRewrite.POINT_SIZE_CONSTANT_ID, s.pointSize);
        if (s.disabledClipPlanes != 0) constant(entries, data, LastStageRewrite.DISABLED_CLIP_PLANES_CONSTANT_ID, Float.intBitsToFloat(s.disabledClipPlanes));
        return VkSpecializationInfo.calloc(stack).pMapEntries(entries.flip()).pData(data.flip());
    }

    private static void constant(VkSpecializationMapEntry.Buffer entries, ByteBuffer data, int id, float value) {
        entries.get().constantID(id).offset(data.position()).size(Float.BYTES);
        data.putFloat(value);
    }

    private void preRasterization(MemoryStack stack, VkGraphicsPipelineCreateInfo info, PipelineState s) {
        final VkPipelineViewportStateCreateInfo viewport = VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default();
        if (s.negativeOneToOne) viewport.pNext(VkPipelineViewportDepthClipControlCreateInfoEXT.calloc(stack).sType$Default().negativeOneToOne(true));

        final VkPipelineRasterizationStateCreateInfo raster = VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default().depthClampEnable(s.depthClamp).polygonMode(s.polygonMode).lineWidth(1.0f);
        if (s.provokingLast) {
            raster.pNext(VkPipelineRasterizationProvokingVertexStateCreateInfoEXT.calloc(stack).sType$Default().provokingVertexMode(EXTProvokingVertex.VK_PROVOKING_VERTEX_MODE_LAST_VERTEX_EXT));
        }
        if (s.lineMode != KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_DEFAULT_KHR) {
            raster.pNext(VkPipelineRasterizationLineStateCreateInfoKHR.calloc(stack).sType$Default().lineRasterizationMode(s.lineMode));
        }
        info.pViewportState(viewport).pRasterizationState(raster);
    }

    private void fragmentOutput(MemoryStack stack, VkGraphicsPipelineCreateInfo info, PipelineState s) {
        final int colors = s.formats.colorCount();
        final VkPipelineColorBlendAttachmentState.Buffer attachments = VkPipelineColorBlendAttachmentState.calloc(colors, stack);
        final IntBuffer formats = stack.mallocInt(colors);
        for (int i = 0; i < colors; i++) {
            formats.put(i, s.formats.color(i));
            final int blend = s.blend[i];
            attachments.get(i).blendEnable(blend != 0).colorWriteMask(s.writeMask[i])
                .srcColorBlendFactor(blend & FACTOR_MASK).dstColorBlendFactor(blend >>> DST_COLOR_SHIFT & FACTOR_MASK).colorBlendOp(blend >>> COLOR_OP_SHIFT & OP_MASK)
                .srcAlphaBlendFactor(blend >>> SRC_ALPHA_SHIFT & FACTOR_MASK).dstAlphaBlendFactor(blend >>> DST_ALPHA_SHIFT & FACTOR_MASK).alphaBlendOp(blend >>> ALPHA_OP_SHIFT & OP_MASK);
        }
        info.pColorBlendState(VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default().logicOpEnable(s.logicOpEnable).logicOp(s.logicOp).pAttachments(attachments));
        info.pNext(VkPipelineRenderingCreateInfo.calloc(stack).sType$Default().colorAttachmentCount(colors).pColorAttachmentFormats(formats).depthAttachmentFormat(s.formats.depth).stencilAttachmentFormat(s.formats.stencil));
    }
}
