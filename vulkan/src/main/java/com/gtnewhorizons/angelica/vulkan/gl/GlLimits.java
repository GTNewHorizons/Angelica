package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.vulkan.device.ApiVersion;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.Limits;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanBindingPolicy;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.vulkan.VK12;

import java.util.List;

final class GlLimits {

    static final double UNKNOWN = Double.NaN;

    static final List<String> EXTENSIONS = VulkanCapabilityNames.EXTENSIONS;
    private static final String EXTENSION_STRING = String.join(" ", EXTENSIONS);

    private static final int VENDOR_NVIDIA = 0x10DE;
    private static final int VENDOR_AMD = 0x1002;
    private static final int VENDOR_INTEL = 0x8086;

    private static final int GRAPHICS_STAGES = 5;
    private static final int MAX_STAGE_TEXTURE_UNITS = 32;
    private static final int MAX_IMAGE_UNITS = 32;
    private static final int MAX_UNIFORM_COMPONENTS = 16384;
    private static final int COMPONENTS_PER_VECTOR = 4;

    private final VkCaps caps;
    private final Limits limits;
    private final int samplersPerStage;
    private final int textureUnitsPerStage;
    private final String vendor;
    private final String renderer;
    private final String version;

    GlLimits(VkCaps caps) {
        this.caps = caps;
        limits = caps.limits();
        final TransformOptions options = VulkanBindingPolicy.transformOptions(caps);
        samplersPerStage = options.samplerSlots();
        textureUnitsPerStage = Math.min(MAX_STAGE_TEXTURE_UNITS, options.samplerSlots() + options.textureSlots());
        final DeviceCandidate device = caps.device();
        final String api = ApiVersion.format(device.apiVersion());
        vendor = vendor(device);
        renderer = (device.driverId() == VK12.VK_DRIVER_ID_INTEL_OPEN_SOURCE_MESA ? "Mesa " : "") + device.name() + " (Vulkan " + api + "/" + device.driverName() + " " + device.driverInfo() + ")";
        version = "4.6 (Core Profile) [Vulkan " + api + "]";
    }

    private static String vendor(DeviceCandidate device) {
        return switch (device.vendorId()) {
            case VENDOR_NVIDIA -> device.driverId() == VK12.VK_DRIVER_ID_NVIDIA_PROPRIETARY ? "NVIDIA Corporation" : device.driverName();
            case VENDOR_AMD -> device.driverId() == VK12.VK_DRIVER_ID_AMD_PROPRIETARY ? "ATI Technologies Inc." : "AMD";
            case VENDOR_INTEL -> "Intel";
            default -> device.driverName();
        };
    }

    @Nullable String string(int name) {
        return switch (name) {
            case GL11.GL_VENDOR -> vendor;
            case GL11.GL_RENDERER -> renderer;
            case GL11.GL_VERSION -> version;
            case GL20.GL_SHADING_LANGUAGE_VERSION -> "4.60";
            case GL11.GL_EXTENSIONS -> EXTENSION_STRING;
            default -> null;
        };
    }

    int components(int pname) {
        return switch (pname) {
            case GL11.GL_MAX_VIEWPORT_DIMS, GL12.GL_ALIASED_LINE_WIDTH_RANGE, GL12.GL_SMOOTH_LINE_WIDTH_RANGE, GL12.GL_ALIASED_POINT_SIZE_RANGE, GL12.GL_SMOOTH_POINT_SIZE_RANGE -> 2;
            default -> 1;
        };
    }

    double get(int pname, int component) {
        return switch (pname) {
            case GL32.GL_CONTEXT_PROFILE_MASK -> GL32.GL_CONTEXT_CORE_PROFILE_BIT;
            case GL30.GL_MAJOR_VERSION -> 4;
            case GL30.GL_MINOR_VERSION -> 6;
            case GL30.GL_NUM_EXTENSIONS -> EXTENSIONS.size();
            case GL11.GL_DRAW_BUFFER -> GL11.GL_BACK;
            case GL11.GL_DOUBLEBUFFER -> GL11.GL_TRUE;
            case GL30.GL_CONTEXT_FLAGS, GL11.GL_STEREO, GL13.GL_NUM_COMPRESSED_TEXTURE_FORMATS, GL41.GL_NUM_PROGRAM_BINARY_FORMATS, GL41.GL_NUM_SHADER_BINARY_FORMATS -> 0;

            case GL20.GL_MAX_TEXTURE_IMAGE_UNITS, GL20.GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS, GL32.GL_MAX_GEOMETRY_TEXTURE_IMAGE_UNITS, GL43.GL_MAX_COMPUTE_TEXTURE_IMAGE_UNITS -> textureUnitsPerStage;
            case GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS -> Math.min(samplersPerStage * GRAPHICS_STAGES, Math.min(limits.maxDescriptorSetSamplers(), limits.maxDescriptorSetSampledImages()));

            case GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS, GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS -> GLStateManager.INDEXED_BUFFER_SLOTS;
            case GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT -> limits.minUniformBufferOffsetAlignment();
            case GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT -> limits.minStorageBufferOffsetAlignment();
            case GL43.GL_TEXTURE_BUFFER_OFFSET_ALIGNMENT -> limits.minTexelBufferOffsetAlignment();
            case GL30.GL_MAX_TRANSFORM_FEEDBACK_SEPARATE_ATTRIBS -> 4;
            case GL31.GL_MAX_UNIFORM_BLOCK_SIZE -> limits.maxUniformBufferRange();
            case GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE -> limits.maxStorageBufferRange();
            case GL31.GL_MAX_TEXTURE_BUFFER_SIZE -> limits.maxTexelBufferElements();
            case GL31.GL_MAX_VERTEX_UNIFORM_BLOCKS, GL31.GL_MAX_FRAGMENT_UNIFORM_BLOCKS, GL32.GL_MAX_GEOMETRY_UNIFORM_BLOCKS, GL43.GL_MAX_COMPUTE_UNIFORM_BLOCKS -> bindings(limits.maxPerStageDescriptorUniformBuffers() - 1);
            case GL31.GL_MAX_COMBINED_UNIFORM_BLOCKS -> bindings(limits.maxDescriptorSetUniformBuffers() - GRAPHICS_STAGES);
            case GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS, GL43.GL_MAX_FRAGMENT_SHADER_STORAGE_BLOCKS, GL43.GL_MAX_GEOMETRY_SHADER_STORAGE_BLOCKS, GL43.GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS -> bindings(limits.maxPerStageDescriptorStorageBuffers());
            case GL43.GL_MAX_COMBINED_SHADER_STORAGE_BLOCKS -> bindings(limits.maxDescriptorSetStorageBuffers());
            case GL42.GL_MAX_IMAGE_UNITS, GL42.GL_MAX_VERTEX_IMAGE_UNIFORMS, GL42.GL_MAX_FRAGMENT_IMAGE_UNIFORMS, GL42.GL_MAX_GEOMETRY_IMAGE_UNIFORMS,
                 GL43.GL_MAX_COMPUTE_IMAGE_UNIFORMS
                 -> Math.min(MAX_IMAGE_UNITS, limits.maxPerStageDescriptorStorageImages());
            case GL42.GL_MAX_COMBINED_IMAGE_UNIFORMS -> Math.min(MAX_IMAGE_UNITS, limits.maxDescriptorSetStorageImages());
            case GL20.GL_MAX_VERTEX_UNIFORM_COMPONENTS, GL20.GL_MAX_FRAGMENT_UNIFORM_COMPONENTS, GL32.GL_MAX_GEOMETRY_UNIFORM_COMPONENTS, GL43.GL_MAX_COMPUTE_UNIFORM_COMPONENTS -> uniformComponents();
            case GL41.GL_MAX_VERTEX_UNIFORM_VECTORS, GL41.GL_MAX_FRAGMENT_UNIFORM_VECTORS -> uniformComponents() / COMPONENTS_PER_VECTOR;
            case GL43.GL_MAX_UNIFORM_LOCATIONS -> ProgramExecutable.MAX_UNIFORM_LOCATIONS;

            case GL20.GL_MAX_VERTEX_ATTRIBS -> ProgramExecutable.MAX_VERTEX_ATTRIBS;
            case GL43.GL_MAX_VERTEX_ATTRIB_BINDINGS -> VAOManager.MAX_BINDINGS;
            case GL43.GL_MAX_VERTEX_ATTRIB_RELATIVE_OFFSET -> limits.maxVertexInputAttributeOffset();
            case GL44.GL_MAX_VERTEX_ATTRIB_STRIDE -> limits.maxVertexInputBindingStride();
            case GL32.GL_MAX_VERTEX_OUTPUT_COMPONENTS -> limits.maxVertexOutputComponents();
            case GL32.GL_MAX_FRAGMENT_INPUT_COMPONENTS -> limits.maxFragmentInputComponents();
            case GL30.GL_MAX_VARYING_COMPONENTS -> varyingComponents();
            case GL41.GL_MAX_VARYING_VECTORS -> varyingComponents() / COMPONENTS_PER_VECTOR;
            case GL30.GL_MAX_CLIP_DISTANCES -> Math.min(GLStateManager.MAX_CLIP_PLANES, caps.maxClipDistances());

            case GL20.GL_MAX_DRAW_BUFFERS, GL30.GL_MAX_COLOR_ATTACHMENTS -> GLStateManager.MAX_DRAW_BUFFERS;
            case GL33.GL_MAX_DUAL_SOURCE_DRAW_BUFFERS -> Math.min(GLStateManager.MAX_DRAW_BUFFERS, limits.maxFragmentDualSrcAttachments());
            case GL30.GL_MAX_SAMPLES, GL32.GL_MAX_COLOR_TEXTURE_SAMPLES, GL32.GL_MAX_DEPTH_TEXTURE_SAMPLES, GL32.GL_MAX_INTEGER_SAMPLES, GL32.GL_MAX_SAMPLE_MASK_WORDS, GL41.GL_MAX_VIEWPORTS, GL43.GL_MAX_FRAMEBUFFER_LAYERS -> 1;
            case GL11.GL_MAX_VIEWPORT_DIMS -> component == 0 ? limits.maxViewportWidth() : limits.maxViewportHeight();

            case GL11.GL_MAX_TEXTURE_SIZE -> Math.min(limits.maxImageDimension1D(), limits.maxImageDimension2D());
            case GL31.GL_MAX_RECTANGLE_TEXTURE_SIZE, GL30.GL_MAX_RENDERBUFFER_SIZE -> limits.maxImageDimension2D();
            case GL12.GL_MAX_3D_TEXTURE_SIZE -> limits.maxImageDimension3D();
            case GL13.GL_MAX_CUBE_MAP_TEXTURE_SIZE -> limits.maxImageDimensionCube();
            case GL30.GL_MAX_ARRAY_TEXTURE_LAYERS -> limits.maxImageArrayLayers();
            case GL14.GL_MAX_TEXTURE_LOD_BIAS -> limits.maxSamplerLodBias();
            case EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT -> limits.maxSamplerAnisotropy();

            case GL12.GL_ALIASED_LINE_WIDTH_RANGE, GL12.GL_SMOOTH_LINE_WIDTH_RANGE -> component == 0 ? caps.lineWidthMin() : caps.lineWidthMax();
            case GL12.GL_ALIASED_POINT_SIZE_RANGE, GL12.GL_SMOOTH_POINT_SIZE_RANGE -> component == 0 ? caps.pointSizeMin() : caps.pointSizeMax();

            case GL43.GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS -> limits.maxComputeWorkGroupInvocations();
            case GL43.GL_MAX_COMPUTE_SHARED_MEMORY_SIZE -> limits.maxComputeSharedMemorySize();
            case GL43.GL_MAX_COMBINED_SHADER_OUTPUT_RESOURCES -> limits.maxFragmentCombinedOutputResources();
            case GL12.GL_MAX_ELEMENTS_VERTICES, GL12.GL_MAX_ELEMENTS_INDICES -> 3000;
            case GL43.GL_MAX_ELEMENT_INDEX -> 0xFFFF_FFFFL;
            case GL11.GL_SUBPIXEL_BITS -> 4;
            case GL32.GL_MAX_SERVER_WAIT_TIMEOUT -> Long.MAX_VALUE;
            case GL43.GL_MAX_DEBUG_GROUP_STACK_DEPTH -> 64;
            case GL43.GL_MAX_LABEL_LENGTH -> 256;
            case GL43.GL_MAX_DEBUG_MESSAGE_LENGTH -> 1024;
            default -> UNKNOWN;
        };
    }

    int @Nullable [] indexed(int pname) {
        return switch (pname) {
            case GL43.GL_MAX_COMPUTE_WORK_GROUP_COUNT -> limits.maxComputeWorkGroupCount().toIntArray();
            case GL43.GL_MAX_COMPUTE_WORK_GROUP_SIZE -> limits.maxComputeWorkGroupSize().toIntArray();
            default -> null;
        };
    }

    private static int bindings(int descriptors) {
        return Math.min(GLStateManager.INDEXED_BUFFER_SLOTS, descriptors);
    }

    private int uniformComponents() {
        return Math.min(MAX_UNIFORM_COMPONENTS, limits.maxUniformBufferRange() / Float.BYTES);
    }

    private int varyingComponents() {
        return Math.min(limits.maxVertexOutputComponents(), limits.maxFragmentInputComponents());
    }
}
