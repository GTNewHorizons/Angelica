package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Attribute;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Resource;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Varying;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcBufferRange;
import org.lwjgl.util.spvc.SpvcReflectedBuiltinResource;
import org.lwjgl.util.spvc.SpvcReflectedResource;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class VulkanBindingPolicy implements BindingPolicy<StageLayout> {

    public static final int SET_TEXTURES = 0;
    public static final int SET_BUFFERS = 1;
    public static final int SET_LOGIC_OP_TARGETS = 2;
    public static final int DEFAULT_BLOCK_BINDING = 0;

    private static final int MAX_SAMPLER_SLOTS = 32;
    private static final String DEFAULT_BLOCK_NAME = "gl_DefaultUniformBlock";
    private static final String ATOMIC_COUNTER_BLOCK_PREFIX = "gl_AtomicCounterBlock_";

    private static final int[] INTERFACE_RESOURCES = {
        Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE,
        Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER,
        Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT
    };

    private static final IntBuffer NO_VALUES = IntBuffer.allocate(0);

    private final String source;

    public VulkanBindingPolicy() {
        this("");
    }

    private VulkanBindingPolicy(String source) {
        this.source = source;
    }

    public static TransformOptions transformOptions(VkCaps caps) {
        return transformOptions(caps, !caps.has(DeviceFeature.DEPTH_CLIP_CONTROL));
    }

    static TransformOptions transformOptions(VkCaps caps, boolean clipZRemap) {
        final int sampledImages = caps.limits().maxPerStageDescriptorSampledImages();
        final int samplerSlots = Math.min(MAX_SAMPLER_SLOTS, Math.min(caps.limits().maxPerStageDescriptorSamplers(), sampledImages));
        final Set<ShaderType> allStages = EnumSet.allOf(ShaderType.class);
        return new TransformOptions(false, clipZRemap, true, true, samplerSlots, sampledImages - samplerSlots, true, SpirvCompiler.Options.vulkanForced460Core(), ShaderType.VERTEX, allStages, allStages, allStages, false, true);
    }

    @Override
    public BindingPolicy<StageLayout> forStage(ByteBuffer spirv, String source) {
        SpirvPatcher.dropForbiddenLocations(spirv);
        return new VulkanBindingPolicy(source);
    }

    @Override
    public StageLayout emptyMap() {
        return StageLayout.EMPTY;
    }

    @Override
    public BindingAssignment<StageLayout> assign(long compiler, long resources, MemoryStack stack, int glShaderType) {
        final ShaderType stage = ShaderTransform.shaderTypeFor(glShaderType);
        final ExplicitLayouts declared = ExplicitLayouts.scan(source, stage);
        final Assignment out = new Assignment(compiler, stack, declared, activeVariables(compiler, stack));
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (_, r) -> out.addOpaque(r, Kind.SAMPLER, Kind.BUFFER_TEXTURE));
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (_, r) -> out.addOpaque(r, Kind.TEXTURE, Kind.BUFFER_TEXTURE));
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, stack, (_, r) -> out.addOpaque(r, Kind.STORAGE_IMAGE, Kind.BUFFER_IMAGE));
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (_, r) -> out.addStorageBuffer(r));
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (_, r) -> out.addUniformBlock(r));
        final List<Varying> inputs = new ArrayList<>();
        final List<Varying> outputs = new ArrayList<>();
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (_, r) -> inputs.add(out.varying(r, declared.inputs())));
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, stack, (_, r) -> outputs.add(out.varying(r, declared.outputs())));
        final List<Attribute> attributes = new ArrayList<>();
        if (stage == ShaderType.VERTEX) {
            SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (_, r) -> {
                if (out.active.contains(r.id())) attributes.add(out.attribute(r));
            });
        }

        final Capabilities capabilities = new Capabilities(compiler, stack);
        Spvc.spvc_compiler_update_active_builtins(compiler);
        int traits = 0;
        if (hasBuiltin(compiler, Spv.SpvBuiltInPointSize, Spv.SpvStorageClassOutput)) traits |= StageLayout.WRITES_POINT_SIZE;
        if (hasBuiltin(compiler, Spv.SpvBuiltInClipDistance, Spv.SpvStorageClassOutput)) traits |= StageLayout.clipDistancesTrait(clipDistances(compiler, resources, stack));
        if (hasBuiltin(compiler, Spv.SpvBuiltInViewportIndex, Spv.SpvStorageClassOutput)) traits |= StageLayout.WRITES_VIEWPORT_INDEX;
        if (hasBuiltin(compiler, Spv.SpvBuiltInBaseVertex, Spv.SpvStorageClassInput)) traits |= StageLayout.READS_BASE_VERTEX;
        if (hasBuiltin(compiler, Spv.SpvBuiltInPointCoord, Spv.SpvStorageClassInput)) traits |= StageLayout.READS_POINT_COORD;
        if (stage == ShaderType.FRAGMENT && capabilities.features.contains(DeviceFeature.GEOMETRY_SHADER) && !hasBuiltin(compiler, Spv.SpvBuiltInLayer, Spv.SpvStorageClassInput)
            && !hasBuiltin(compiler, Spv.SpvBuiltInViewportIndex, Spv.SpvStorageClassInput)) traits |= StageLayout.GEOMETRY_FOR_PRIMITIVE_ID;
        return new BindingAssignment<>(out.newSet, out.newBinding, new StageLayout(stage, List.copyOf(out.resources), List.copyOf(inputs), List.copyOf(outputs),
            Map.copyOf(declared.uniformLocations()), List.copyOf(attributes), Set.copyOf(out.readUniforms), Collections.unmodifiableSet(capabilities.features), capabilities.unknown, traits, executionModes(compiler, stack)));
    }

    private static boolean hasBuiltin(long compiler, int builtin, int storage) {
        return Spvc.spvc_compiler_has_active_builtin(compiler, builtin, storage);
    }

    private static int clipDistances(long compiler, long resources, MemoryStack stack) {
        try (MemoryStack frame = stack.push()) {
            final PointerBuffer list = frame.mallocPointer(1);
            final PointerBuffer count = frame.mallocPointer(1);
            check(Spvc.spvc_resources_get_builtin_resource_list_for_type(resources, Spvc.SPVC_BUILTIN_RESOURCE_TYPE_STAGE_OUTPUT, list, count), "spvc_resources_get_builtin_resource_list_for_type");
            for (SpvcReflectedBuiltinResource r : SpvcReflectedBuiltinResource.create(list.get(0), Math.toIntExact(count.get(0)))) {
                if (r.builtin() == Spv.SpvBuiltInClipDistance) return Spvc.spvc_type_get_array_dimension(Spvc.spvc_compiler_get_type_handle(compiler, r.value_type_id()), 0);
            }
            throw new IllegalStateException("A stage writes gl_ClipDistance and has no output of that kind");
        }
    }

    private static final class Assignment {
        private final long compiler;
        private final MemoryStack stack;
        private final ExplicitLayouts declared;
        private final IntOpenHashSet active;
        private final Int2IntOpenHashMap newSet = new Int2IntOpenHashMap();
        private final Int2IntOpenHashMap newBinding = new Int2IntOpenHashMap();
        private final List<Resource> resources = new ArrayList<>();
        private final Set<String> readUniforms = new HashSet<>();
        private int nextNamedBlock = DEFAULT_BLOCK_BINDING + 1;

        private Assignment(long compiler, MemoryStack stack, ExplicitLayouts declared, IntOpenHashSet active) {
            this.compiler = compiler;
            this.stack = stack;
            this.declared = declared;
            this.active = active;
        }

        private void addOpaque(SpvcReflectedResource r, Kind kind, Kind bufferKind) {
            final long type = type(r.type_id());
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            final int dimension = Spvc.spvc_type_get_image_dimension(type);
            final ImageType image = new ImageType(dimension, Spvc.spvc_type_get_image_arrayed(type), Spvc.spvc_type_get_image_is_depth(type),
                Spvc.spvc_type_get_image_multisampled(type), Spvc.spvc_type_get_basetype(type(Spvc.spvc_type_get_image_sampled_type(type))),
                Spvc.spvc_type_get_image_storage_format(type));
            final boolean writable = kind == Kind.STORAGE_IMAGE && !Spvc.spvc_compiler_has_decoration(compiler, r.id(), Spv.SpvDecorationNonWritable);
            add(r, dimension == Spv.SpvDimBuffer ? bufferKind : kind, name, 0, 0, image, declaredBinding(r, name), !Spvc.spvc_compiler_has_decoration(compiler, r.id(), Spv.SpvDecorationNonReadable), writable);
        }

        private void addStorageBuffer(SpvcReflectedResource r) {
            final String name = Spvc.spvc_compiler_get_name(compiler, r.base_type_id());
            if (name.startsWith(ATOMIC_COUNTER_BLOCK_PREFIX)) {
                add(r, Kind.ATOMIC_COUNTER, name, blockSize(r), 0, null, Integer.parseInt(name.substring(ATOMIC_COUNTER_BLOCK_PREFIX.length())), true, true);
                return;
            }
            add(r, Kind.STORAGE_BUFFER, name, blockSize(r), signature(r.base_type_id()), null, declaredBinding(r, name), !hasBlockDecoration(r.id(), Spv.SpvDecorationNonReadable), !hasBlockDecoration(r.id(), Spv.SpvDecorationNonWritable));
        }

        private void addUniformBlock(SpvcReflectedResource r) {
            final String name = Spvc.spvc_compiler_get_name(compiler, r.base_type_id());
            final boolean isDefault = DEFAULT_BLOCK_NAME.equals(name);
            if (isDefault) {
                add(r, Kind.DEFAULT_BLOCK, name, blockSize(r), 0, null, StageLayout.NO_BINDING, true, false);
                addReadUniforms(r);
            } else {
                add(r, Kind.UNIFORM_BLOCK, name, blockSize(r), signature(r.base_type_id()), null, declaredBinding(r, name), true, false);
            }
            newSet.put(r.id(), SET_BUFFERS);
            newBinding.put(r.id(), isDefault ? DEFAULT_BLOCK_BINDING : nextNamedBlock++);
        }

        private void addReadUniforms(SpvcReflectedResource block) {
            try (MemoryStack frame = stack.push()) {
                final PointerBuffer list = frame.mallocPointer(1);
                final PointerBuffer count = frame.mallocPointer(1);
                check(Spvc.spvc_compiler_get_active_buffer_ranges(compiler, block.id(), list, count), "spvc_compiler_get_active_buffer_ranges");
                if (count.get(0) == 0L) return;
                for (SpvcBufferRange range : SpvcBufferRange.create(list.get(0), Math.toIntExact(count.get(0)))) {
                    readUniforms.add(Spvc.spvc_compiler_get_member_name(compiler, block.base_type_id(), range.index()));
                }
            }
        }

        private void add(SpvcReflectedResource r, Kind kind, String name, int size, int signature, ImageType image, int declaredBinding, boolean readable, boolean writable) {
            final long type = type(r.type_id());
            final int dimensions = Spvc.spvc_type_get_num_array_dimensions(type);
            int count = 1;
            for (int d = 0; d < dimensions; d++) {
                count *= Math.max(1, Spvc.spvc_type_get_array_dimension(type, d));
            }
            resources.add(new Resource(r.id(), kind, name, dimensions, count, size, signature, image, declaredBinding, readable, writable, active.contains(r.id())));
        }

        private int declaredBinding(SpvcReflectedResource r, String name) {
            return declared.bindings().contains(name) ? Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationBinding) : StageLayout.NO_BINDING;
        }

        private Attribute attribute(SpvcReflectedResource r) {
            final long type = type(r.type_id());
            final boolean array = Spvc.spvc_type_get_num_array_dimensions(type) > 0;
            return new Attribute(r.nameString(), Spvc.spvc_type_get_basetype(type), Spvc.spvc_type_get_vector_size(type), Spvc.spvc_type_get_columns(type), array ? Spvc.spvc_type_get_array_dimension(type, 0) : 1, array);
        }

        private Varying varying(SpvcReflectedResource r, Set<String> located) {
            final String name = r.nameString();
            final boolean struct = Spvc.spvc_type_get_basetype(type(r.type_id())) == Spvc.SPVC_BASETYPE_STRUCT;
            return new Varying(name, Spvc.spvc_compiler_has_decoration(compiler, r.base_type_id(), Spv.SpvDecorationBlock),
                Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationComponent),
                Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationIndex), located.contains(name), active.contains(r.id()),
                struct ? memberHash(r.base_type_id(), false) : 0, struct ? memberLocations(r.base_type_id()) : 0L);
        }

        private long memberLocations(int structId) {
            final long struct = type(structId);
            long mask = 0L;
            for (int m = 0; m < Spvc.spvc_type_get_num_member_types(struct); m++) {
                if (!Spvc.spvc_compiler_has_member_decoration(compiler, structId, m, Spv.SpvDecorationLocation)) continue;
                final int first = Spvc.spvc_compiler_get_member_decoration(compiler, structId, m, Spv.SpvDecorationLocation);
                final int end = first + locations(type(Spvc.spvc_type_get_member_type(struct, m)));
                for (int l = first; l < end; l++) {
                    mask |= 1L << Math.min(l, Long.SIZE - 1);
                }
            }
            return mask;
        }

        private int locations(long type) {
            int count = 1;
            for (int d = 0; d < Spvc.spvc_type_get_num_array_dimensions(type); d++) {
                count *= Spvc.spvc_type_get_array_dimension(type, d);
            }
            if (Spvc.spvc_type_get_basetype(type) != Spvc.SPVC_BASETYPE_STRUCT) {
                return count * Spvc.spvc_type_get_columns(type) * (Spvc.spvc_type_get_bit_width(type) == Double.SIZE && Spvc.spvc_type_get_vector_size(type) > 2 ? 2 : 1);
            }
            int members = 0;
            for (int m = 0; m < Spvc.spvc_type_get_num_member_types(type); m++) {
                members += locations(type(Spvc.spvc_type_get_member_type(type, m)));
            }
            return count * members;
        }

        private long type(int id) {
            return Spvc.spvc_compiler_get_type_handle(compiler, id);
        }

        private int signature(int structId) {
            final int hash = memberHash(structId, true);
            return hash == 0 ? 1 : hash;
        }

        private int memberHash(int structId, boolean block) {
            final long struct = type(structId);
            int hash = 1;
            try (MemoryStack frame = stack.push()) {
                final IntBuffer offset = frame.mallocInt(1);
                for (int m = 0; m < Spvc.spvc_type_get_num_member_types(struct); m++) {
                    final long member = type(Spvc.spvc_type_get_member_type(struct, m));
                    if (block) check(Spvc.spvc_compiler_type_struct_member_offset(compiler, struct, m, offset), "spvc_compiler_type_struct_member_offset");
                    else offset.put(0, Spvc.spvc_compiler_get_member_decoration(compiler, structId, m, Spv.SpvDecorationLocation));
                    hash = 31 * hash + Spvc.spvc_compiler_get_member_name(compiler, structId, m).hashCode();
                    hash = 31 * hash + offset.get(0);
                    hash = 31 * hash + Spvc.spvc_type_get_basetype(member);
                    hash = 31 * hash + Spvc.spvc_type_get_vector_size(member);
                    hash = 31 * hash + Spvc.spvc_type_get_columns(member);
                    hash = 31 * hash + Boolean.hashCode(Spvc.spvc_compiler_has_member_decoration(compiler, structId, m, Spv.SpvDecorationRowMajor));
                    for (int d = 0; d < Spvc.spvc_type_get_num_array_dimensions(member); d++) {
                        hash = 31 * hash + Spvc.spvc_type_get_array_dimension(member, d);
                    }
                    if (Spvc.spvc_type_get_basetype(member) == Spvc.SPVC_BASETYPE_STRUCT) hash = 31 * hash + memberHash(Spvc.spvc_type_get_base_type_id(member), block);
                }
            }
            return hash;
        }

        private int blockSize(SpvcReflectedResource r) {
            try (MemoryStack frame = stack.push()) {
                final PointerBuffer size = frame.mallocPointer(1);
                check(Spvc.spvc_compiler_get_declared_struct_size(compiler, type(r.base_type_id()), size), "spvc_compiler_get_declared_struct_size");
                return Math.toIntExact(size.get(0));
            }
        }

        private boolean hasBlockDecoration(int id, int decoration) {
            try (MemoryStack frame = stack.push()) {
                final Boolean has = SpirvReflector.hasBlockDecoration(compiler, id, decoration, frame);
                if (has == null) throw new IllegalStateException("spvc_compiler_get_buffer_block_decorations failed");
                return has;
            }
        }
    }

    private static final class Capabilities {
        private final Set<DeviceFeature> features = EnumSet.noneOf(DeviceFeature.class);
        private final IntList unknown = new IntArrayList();

        private Capabilities(long compiler, MemoryStack stack) {
            try (MemoryStack frame = stack.push()) {
                final PointerBuffer list = frame.mallocPointer(1);
                final PointerBuffer count = frame.mallocPointer(1);
                check(Spvc.spvc_compiler_get_declared_capabilities(compiler, list, count), "spvc_compiler_get_declared_capabilities");
                final IntBuffer capabilities = values(list, count);
                for (int i = 0; i < capabilities.limit(); i++) {
                    add(capabilities.get(i));
                }
            }
        }

        private void add(int capability) {
            switch (capability) {
                case Spv.SpvCapabilityMatrix, Spv.SpvCapabilityShader, Spv.SpvCapabilityInputAttachment, Spv.SpvCapabilitySampled1D, Spv.SpvCapabilityImage1D,
                    Spv.SpvCapabilitySampledBuffer, Spv.SpvCapabilityImageBuffer, Spv.SpvCapabilityImageQuery, Spv.SpvCapabilityDerivativeControl,
                    Spv.SpvCapabilityImageGatherExtended, Spv.SpvCapabilityImageCubeArray, Spv.SpvCapabilitySampledCubeArray, Spv.SpvCapabilityStorageImageExtendedFormats,
                    Spv.SpvCapabilityDrawParameters, Spv.SpvCapabilityTessellation -> {}
                case Spv.SpvCapabilityGeometry -> features.add(DeviceFeature.GEOMETRY_SHADER);
                case Spv.SpvCapabilityGeometryPointSize -> features.add(DeviceFeature.TESSELLATION_AND_GEOMETRY_POINT_SIZE);
                case Spv.SpvCapabilityClipDistance -> features.add(DeviceFeature.SHADER_CLIP_DISTANCE);
                case Spv.SpvCapabilityCullDistance -> features.add(DeviceFeature.SHADER_CULL_DISTANCE);
                case Spv.SpvCapabilityInterpolationFunction -> features.add(DeviceFeature.SHADER_SAMPLE_RATE_INTERPOLATION_FUNCTIONS);
                case Spv.SpvCapabilitySampleRateShading -> features.add(DeviceFeature.SAMPLE_RATE_SHADING);
                case Spv.SpvCapabilityUniformBufferArrayDynamicIndexing -> features.add(DeviceFeature.UNIFORM_BUFFER_ARRAY_DYNAMIC_INDEXING);
                case Spv.SpvCapabilitySampledImageArrayDynamicIndexing -> features.add(DeviceFeature.SAMPLED_IMAGE_ARRAY_DYNAMIC_INDEXING);
                case Spv.SpvCapabilityStorageBufferArrayDynamicIndexing -> features.add(DeviceFeature.STORAGE_BUFFER_ARRAY_DYNAMIC_INDEXING);
                case Spv.SpvCapabilityStorageImageArrayDynamicIndexing -> features.add(DeviceFeature.STORAGE_IMAGE_ARRAY_DYNAMIC_INDEXING);
                case Spv.SpvCapabilityUniformTexelBufferArrayDynamicIndexing -> features.add(DeviceFeature.UNIFORM_TEXEL_BUFFER_ARRAY_DYNAMIC_INDEXING);
                case Spv.SpvCapabilityStorageTexelBufferArrayDynamicIndexing -> features.add(DeviceFeature.STORAGE_TEXEL_BUFFER_ARRAY_DYNAMIC_INDEXING);
                case Spv.SpvCapabilityStorageImageReadWithoutFormat -> features.add(DeviceFeature.SHADER_STORAGE_IMAGE_READ_WITHOUT_FORMAT);
                case Spv.SpvCapabilityStorageImageWriteWithoutFormat -> features.add(DeviceFeature.SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT);
                case Spv.SpvCapabilityFloat64 -> features.add(DeviceFeature.SHADER_FLOAT64);
                case Spv.SpvCapabilityInt64 -> features.add(DeviceFeature.SHADER_INT64);
                default -> unknown.add(capability);
            }
        }
    }

    private static IntOpenHashSet activeVariables(long compiler, MemoryStack stack) {
        final IntOpenHashSet active = new IntOpenHashSet();
        try (MemoryStack frame = stack.push()) {
            final long resources = SpirvReflector.activeResources(compiler, frame);
            if (resources == 0L) throw new IllegalStateException("SPIRV-Cross could not list the active interface variables");
            for (int type : INTERFACE_RESOURCES) {
                SpirvReflector.forEachResource(resources, type, frame, (_, r) -> active.add(r.id()));
            }
        }
        return active;
    }

    private static long executionModes(long compiler, MemoryStack stack) {
        try (MemoryStack frame = stack.push()) {
            final PointerBuffer list = frame.mallocPointer(1);
            final PointerBuffer count = frame.mallocPointer(1);
            check(Spvc.spvc_compiler_get_execution_modes(compiler, list, count), "spvc_compiler_get_execution_modes");
            long modes = 0L;
            final IntBuffer values = values(list, count);
            for (int i = 0; i < values.limit(); i++) {
                if (values.get(i) < Long.SIZE) modes |= 1L << values.get(i);
            }
            return modes;
        }
    }

    private static IntBuffer values(PointerBuffer list, PointerBuffer count) {
        return count.get(0) == 0L ? NO_VALUES : MemoryUtil.memIntBuffer(list.get(0), Math.toIntExact(count.get(0)));
    }

    private static void check(int result, String call) {
        if (result != Spvc.SPVC_SUCCESS) throw new IllegalStateException(call + " returned " + result);
    }
}
