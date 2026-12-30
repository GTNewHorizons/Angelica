package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.device.FeatureChain.Part;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VkPhysicalDeviceDepthClipControlFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceFaultFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceGraphicsPipelineLibraryFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceImage2DViewOf3DFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceIndexTypeUint8FeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceLineRasterizationFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceMaintenance5FeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceMultiDrawFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceNonSeamlessCubeMapFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDevicePortabilitySubsetFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDevicePresentIdFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDevicePresentWaitFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDevicePrimitiveTopologyListRestartFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceProvokingVertexFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceShaderAtomicFloatFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceSwapchainMaintenance1FeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan11Features;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan12Features;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;

import java.util.List;

@Accessors(fluent = true)
public enum DeviceFeature {

    VERTEX_PIPELINE_STORES_AND_ATOMICS(Tier.REQUIRED, "vertexPipelineStoresAndAtomics", Part.CORE, VkPhysicalDeviceFeatures.VERTEXPIPELINESTORESANDATOMICS),
    FRAGMENT_STORES_AND_ATOMICS(Tier.REQUIRED, "fragmentStoresAndAtomics", Part.CORE, VkPhysicalDeviceFeatures.FRAGMENTSTORESANDATOMICS),
    DRAW_INDIRECT_FIRST_INSTANCE(Tier.REQUIRED, "drawIndirectFirstInstance", Part.CORE, VkPhysicalDeviceFeatures.DRAWINDIRECTFIRSTINSTANCE),
    DEPTH_CLAMP(Tier.REQUIRED, "depthClamp", Part.CORE, VkPhysicalDeviceFeatures.DEPTHCLAMP),
    DEPTH_BIAS_CLAMP(Tier.REQUIRED, "depthBiasClamp", Part.CORE, VkPhysicalDeviceFeatures.DEPTHBIASCLAMP),
    INDEPENDENT_BLEND(Tier.REQUIRED, "independentBlend", Part.CORE, VkPhysicalDeviceFeatures.INDEPENDENTBLEND),
    IMAGE_CUBE_ARRAY(Tier.REQUIRED, "imageCubeArray", Part.CORE, VkPhysicalDeviceFeatures.IMAGECUBEARRAY),
    SAMPLER_ANISOTROPY(Tier.REQUIRED, "samplerAnisotropy", Part.CORE, VkPhysicalDeviceFeatures.SAMPLERANISOTROPY),
    DUAL_SRC_BLEND(Tier.REQUIRED, "dualSrcBlend", Part.CORE, VkPhysicalDeviceFeatures.DUALSRCBLEND),
    SHADER_STORAGE_IMAGE_EXTENDED_FORMATS(Tier.REQUIRED, "shaderStorageImageExtendedFormats", Part.CORE, VkPhysicalDeviceFeatures.SHADERSTORAGEIMAGEEXTENDEDFORMATS),
    SHADER_IMAGE_GATHER_EXTENDED(Tier.REQUIRED, "shaderImageGatherExtended", Part.CORE, VkPhysicalDeviceFeatures.SHADERIMAGEGATHEREXTENDED),
    SHADER_DRAW_PARAMETERS(Tier.REQUIRED, "shaderDrawParameters", Part.VULKAN_11, VkPhysicalDeviceVulkan11Features.SHADERDRAWPARAMETERS),
    HOST_QUERY_RESET(Tier.REQUIRED, "hostQueryReset", Part.VULKAN_12, VkPhysicalDeviceVulkan12Features.HOSTQUERYRESET),
    TIMELINE_SEMAPHORE(Tier.REQUIRED, "timelineSemaphore", Part.VULKAN_12, VkPhysicalDeviceVulkan12Features.TIMELINESEMAPHORE),
    DYNAMIC_RENDERING(Tier.REQUIRED, "dynamicRendering", Part.VULKAN_13, VkPhysicalDeviceVulkan13Features.DYNAMICRENDERING),
    SYNCHRONIZATION_2(Tier.REQUIRED, "synchronization2", Part.VULKAN_13, VkPhysicalDeviceVulkan13Features.SYNCHRONIZATION2),
    MAINTENANCE_4(Tier.REQUIRED, "maintenance4", Part.VULKAN_13, VkPhysicalDeviceVulkan13Features.MAINTENANCE4),

    TESSELLATION_AND_GEOMETRY_POINT_SIZE(Tier.OPTIONAL, "shaderTessellationAndGeometryPointSize", Part.CORE, VkPhysicalDeviceFeatures.SHADERTESSELLATIONANDGEOMETRYPOINTSIZE),
    GEOMETRY_SHADER(Tier.OPTIONAL, "geometryShader", Part.CORE, VkPhysicalDeviceFeatures.GEOMETRYSHADER, TESSELLATION_AND_GEOMETRY_POINT_SIZE),
    TESSELLATION_SHADER(Tier.OPTIONAL, "tessellationShader", Part.CORE, VkPhysicalDeviceFeatures.TESSELLATIONSHADER),
    LOGIC_OP(Tier.OPTIONAL, "logicOp", Part.CORE, VkPhysicalDeviceFeatures.LOGICOP),
    FILL_MODE_NON_SOLID(Tier.OPTIONAL, "fillModeNonSolid", Part.CORE, VkPhysicalDeviceFeatures.FILLMODENONSOLID),
    SHADER_CLIP_DISTANCE(Tier.OPTIONAL, "shaderClipDistance", Part.CORE, VkPhysicalDeviceFeatures.SHADERCLIPDISTANCE),
    MULTI_DRAW_INDIRECT(Tier.OPTIONAL, "multiDrawIndirect", Part.CORE, VkPhysicalDeviceFeatures.MULTIDRAWINDIRECT),
    FULL_DRAW_INDEX_UINT32(Tier.OPTIONAL, "fullDrawIndexUint32", Part.CORE, VkPhysicalDeviceFeatures.FULLDRAWINDEXUINT32),
    UNIFORM_BUFFER_ARRAY_DYNAMIC_INDEXING(Tier.OPTIONAL, "shaderUniformBufferArrayDynamicIndexing", Part.CORE, VkPhysicalDeviceFeatures.SHADERUNIFORMBUFFERARRAYDYNAMICINDEXING),
    SAMPLED_IMAGE_ARRAY_DYNAMIC_INDEXING(Tier.OPTIONAL, "shaderSampledImageArrayDynamicIndexing", Part.CORE, VkPhysicalDeviceFeatures.SHADERSAMPLEDIMAGEARRAYDYNAMICINDEXING),
    STORAGE_BUFFER_ARRAY_DYNAMIC_INDEXING(Tier.OPTIONAL, "shaderStorageBufferArrayDynamicIndexing", Part.CORE, VkPhysicalDeviceFeatures.SHADERSTORAGEBUFFERARRAYDYNAMICINDEXING),
    STORAGE_IMAGE_ARRAY_DYNAMIC_INDEXING(Tier.OPTIONAL, "shaderStorageImageArrayDynamicIndexing", Part.CORE, VkPhysicalDeviceFeatures.SHADERSTORAGEIMAGEARRAYDYNAMICINDEXING),
    UNIFORM_TEXEL_BUFFER_ARRAY_DYNAMIC_INDEXING(Tier.OPTIONAL, "shaderUniformTexelBufferArrayDynamicIndexing", Part.VULKAN_12, VkPhysicalDeviceVulkan12Features.SHADERUNIFORMTEXELBUFFERARRAYDYNAMICINDEXING),
    STORAGE_TEXEL_BUFFER_ARRAY_DYNAMIC_INDEXING(Tier.OPTIONAL, "shaderStorageTexelBufferArrayDynamicIndexing", Part.VULKAN_12, VkPhysicalDeviceVulkan12Features.SHADERSTORAGETEXELBUFFERARRAYDYNAMICINDEXING),
    SHADER_CULL_DISTANCE(Tier.OPTIONAL, "shaderCullDistance", Part.CORE, VkPhysicalDeviceFeatures.SHADERCULLDISTANCE),
    WIDE_LINES(Tier.OPTIONAL, "wideLines", Part.CORE, VkPhysicalDeviceFeatures.WIDELINES),
    LARGE_POINTS(Tier.OPTIONAL, "largePoints", Part.CORE, VkPhysicalDeviceFeatures.LARGEPOINTS),
    SAMPLE_RATE_SHADING(Tier.OPTIONAL, "sampleRateShading", Part.CORE, VkPhysicalDeviceFeatures.SAMPLERATESHADING),
    SHADER_FLOAT64(Tier.OPTIONAL, "shaderFloat64", Part.CORE, VkPhysicalDeviceFeatures.SHADERFLOAT64),
    SHADER_INT64(Tier.OPTIONAL, "shaderInt64", Part.CORE, VkPhysicalDeviceFeatures.SHADERINT64),
    OCCLUSION_QUERY_PRECISE(Tier.OPTIONAL, "occlusionQueryPrecise", Part.CORE, VkPhysicalDeviceFeatures.OCCLUSIONQUERYPRECISE),
    SHADER_STORAGE_IMAGE_READ_WITHOUT_FORMAT(Tier.OPTIONAL, "shaderStorageImageReadWithoutFormat", Part.CORE, VkPhysicalDeviceFeatures.SHADERSTORAGEIMAGEREADWITHOUTFORMAT),
    SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT(Tier.OPTIONAL, "shaderStorageImageWriteWithoutFormat", Part.CORE, VkPhysicalDeviceFeatures.SHADERSTORAGEIMAGEWRITEWITHOUTFORMAT),
    SAMPLER_MIRROR_CLAMP_TO_EDGE(Tier.OPTIONAL, "samplerMirrorClampToEdge", Part.VULKAN_12, VkPhysicalDeviceVulkan12Features.SAMPLERMIRRORCLAMPTOEDGE),
    NON_SEAMLESS_CUBE_MAP(Tier.OPTIONAL, "nonSeamlessCubeMap", Part.NON_SEAMLESS_CUBE_MAP, VkPhysicalDeviceNonSeamlessCubeMapFeaturesEXT.NONSEAMLESSCUBEMAP),
    DEPTH_CLIP_CONTROL(Tier.OPTIONAL, "depthClipControl", Part.DEPTH_CLIP_CONTROL, VkPhysicalDeviceDepthClipControlFeaturesEXT.DEPTHCLIPCONTROL),
    PROVOKING_VERTEX_LAST(Tier.OPTIONAL, "provokingVertexLast", Part.PROVOKING_VERTEX, VkPhysicalDeviceProvokingVertexFeaturesEXT.PROVOKINGVERTEXLAST),
    INDEX_TYPE_UINT8(Tier.OPTIONAL, "indexTypeUint8", Part.INDEX_TYPE_UINT8, VkPhysicalDeviceIndexTypeUint8FeaturesKHR.INDEXTYPEUINT8),
    BRESENHAM_LINES(Tier.OPTIONAL, "bresenhamLines", Part.LINE_RASTERIZATION, VkPhysicalDeviceLineRasterizationFeaturesKHR.BRESENHAMLINES),
    SMOOTH_LINES(Tier.OPTIONAL, "smoothLines", Part.LINE_RASTERIZATION, VkPhysicalDeviceLineRasterizationFeaturesKHR.SMOOTHLINES),
    PRIMITIVE_TOPOLOGY_LIST_RESTART(Tier.OPTIONAL, "primitiveTopologyListRestart", Part.PRIMITIVE_TOPOLOGY_LIST_RESTART, VkPhysicalDevicePrimitiveTopologyListRestartFeaturesEXT.PRIMITIVETOPOLOGYLISTRESTART),
    SHADER_IMAGE_FLOAT32_ATOMICS(Tier.OPTIONAL, "shaderImageFloat32Atomics", Part.SHADER_ATOMIC_FLOAT, VkPhysicalDeviceShaderAtomicFloatFeaturesEXT.SHADERIMAGEFLOAT32ATOMICS),
    MULTI_DRAW(Tier.OPTIONAL, "multiDraw", Part.MULTI_DRAW, VkPhysicalDeviceMultiDrawFeaturesEXT.MULTIDRAW),
    MAINTENANCE_5(Tier.OPTIONAL, "maintenance5", Part.MAINTENANCE_5, VkPhysicalDeviceMaintenance5FeaturesKHR.MAINTENANCE5),
    IMAGE_2D_VIEW_OF_3D(Tier.OPTIONAL, "image2DViewOf3D", Part.IMAGE_2D_VIEW_OF_3D, VkPhysicalDeviceImage2DViewOf3DFeaturesEXT.IMAGE2DVIEWOF3D),
    DEVICE_FAULT(Tier.OPTIONAL, "deviceFault", Part.DEVICE_FAULT, VkPhysicalDeviceFaultFeaturesEXT.DEVICEFAULT),
    GRAPHICS_PIPELINE_LIBRARY(Tier.OPTIONAL, "graphicsPipelineLibrary", Part.GRAPHICS_PIPELINE_LIBRARY, VkPhysicalDeviceGraphicsPipelineLibraryFeaturesEXT.GRAPHICSPIPELINELIBRARY),
    PRESENT_ID(Tier.OPTIONAL, "presentId", Part.PRESENT_ID, VkPhysicalDevicePresentIdFeaturesKHR.PRESENTID),
    PRESENT_WAIT(Tier.OPTIONAL, "presentWait", Part.PRESENT_WAIT, VkPhysicalDevicePresentWaitFeaturesKHR.PRESENTWAIT, PRESENT_ID),
    SWAPCHAIN_MAINTENANCE_1(Tier.OPTIONAL, "swapchainMaintenance1", Part.SWAPCHAIN_MAINTENANCE_1, VkPhysicalDeviceSwapchainMaintenance1FeaturesEXT.SWAPCHAINMAINTENANCE1),

    CONSTANT_ALPHA_COLOR_BLEND_FACTORS(Tier.PORTABILITY_REQUIRED, "constantAlphaColorBlendFactors", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.CONSTANTALPHACOLORBLENDFACTORS),
    IMAGE_VIEW_FORMAT_REINTERPRETATION(Tier.PORTABILITY_REQUIRED, "imageViewFormatReinterpretation", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.IMAGEVIEWFORMATREINTERPRETATION),
    IMAGE_VIEW_FORMAT_SWIZZLE(Tier.PORTABILITY_REQUIRED, "imageViewFormatSwizzle", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.IMAGEVIEWFORMATSWIZZLE),
    IMAGE_VIEW_2D_ON_3D_IMAGE(Tier.PORTABILITY, "imageView2DOn3DImage", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.IMAGEVIEW2DON3DIMAGE),
    MUTABLE_COMPARISON_SAMPLERS(Tier.PORTABILITY_REQUIRED, "mutableComparisonSamplers", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.MUTABLECOMPARISONSAMPLERS),
    POINT_POLYGONS(Tier.PORTABILITY, "pointPolygons", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.POINTPOLYGONS, FILL_MODE_NON_SOLID),
    SAMPLER_MIP_LOD_BIAS(Tier.PORTABILITY, "samplerMipLodBias", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.SAMPLERMIPLODBIAS),
    SEPARATE_STENCIL_MASK_REF(Tier.PORTABILITY_REQUIRED, "separateStencilMaskRef", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.SEPARATESTENCILMASKREF),
    SHADER_SAMPLE_RATE_INTERPOLATION_FUNCTIONS(Tier.PORTABILITY, "shaderSampleRateInterpolationFunctions", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.SHADERSAMPLERATEINTERPOLATIONFUNCTIONS, SAMPLE_RATE_SHADING),
    TRIANGLE_FANS(Tier.PORTABILITY, "triangleFans", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.TRIANGLEFANS),
    VERTEX_ATTRIBUTE_ACCESS_BEYOND_STRIDE(Tier.PORTABILITY_REQUIRED, "vertexAttributeAccessBeyondStride", Part.PORTABILITY_SUBSET, VkPhysicalDevicePortabilitySubsetFeaturesKHR.VERTEXATTRIBUTEACCESSBEYONDSTRIDE);

    public enum Tier {
        REQUIRED,
        OPTIONAL,
        PORTABILITY,
        PORTABILITY_REQUIRED
    }

    private static final DeviceFeature[] VALUES = values();

    @Getter private final Tier tier;
    @Getter private final String vkName;
    private final Part part;
    private final int offset;
    @Getter private final List<DeviceFeature> requires;

    DeviceFeature(Tier tier, String vkName, Part part, int offset, DeviceFeature... requires) {
        this.tier = tier;
        this.vkName = vkName;
        this.part = part;
        this.offset = offset;
        this.requires = List.of(requires);
    }

    public @Nullable DeviceExt extension() {
        return part.extension;
    }

    public boolean mandatory() {
        return tier == Tier.REQUIRED || tier == Tier.PORTABILITY_REQUIRED;
    }

    boolean isSupported(FeatureChain chain) {
        return switch (tier) {
            case REQUIRED, OPTIONAL -> (part.extension == null || chain.carries(part.extension)) && chain.has(part, offset);
            case PORTABILITY, PORTABILITY_REQUIRED -> !chain.carries(part.extension) || chain.has(part, offset);
        };
    }

    void enable(FeatureChain chain) {
        if (part.extension == DeviceExt.PORTABILITY_SUBSET && !chain.carries(part.extension)) return;
        chain.enable(part, offset);
    }

    static @Nullable DeviceFeature byToken(String token) {
        for (DeviceFeature feature : VALUES) {
            if (feature.vkName.equalsIgnoreCase(token)) return feature;
        }
        return null;
    }
}
