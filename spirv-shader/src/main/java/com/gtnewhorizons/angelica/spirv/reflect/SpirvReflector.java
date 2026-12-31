package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.lwjgl.system.MemoryStack.stackPush;

public final class SpirvReflector {

    private static final Logger LOG = LogManager.getLogger("Angelica-SPIRV");

    private static final String[] NO_NAMES = new String[0];
    private static final long NO_RESOURCES = 0L;

    private SpirvReflector() {}

    @FunctionalInterface
    public interface SpvcBody<T> { T run(long compiler, long resources, MemoryStack stack); }

    public static <T> T withSpvc(ByteBuffer spirv, T onError, SpvcBody<T> body) {
        try (var stack = stackPush()) {
            final PointerBuffer pContext = stack.pointers(0);
            if (Spvc.spvc_context_create(pContext) != Spvc.SPVC_SUCCESS) {
                LOG.error("SPIRV-Cross: spvc_context_create failed");
                return onError;
            }
            final long ctx = pContext.get(0);
            try {
                final IntBuffer spirvWords = spirv.asIntBuffer();
                final PointerBuffer pParsedIR = stack.pointers(0);
                if (Spvc.spvc_context_parse_spirv(ctx, spirvWords, spirvWords.remaining(), pParsedIR) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: parse_spirv failed");
                    return onError;
                }
                final PointerBuffer pCompiler = stack.pointers(0);
                if (Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_GLSL, pParsedIR.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pCompiler) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_compiler failed");
                    return onError;
                }
                final long compiler = pCompiler.get(0);
                final PointerBuffer pResources = stack.pointers(0);
                if (Spvc.spvc_compiler_create_shader_resources(compiler, pResources) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_shader_resources failed");
                    return onError;
                }
                return body.run(compiler, pResources.get(0), stack);
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        }
    }

    @FunctionalInterface
    public interface ResourceConsumer { void accept(int index, SpvcReflectedResource res); }

    public static void forEachResource(long resources, int type, MemoryStack stack, ResourceConsumer body) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, type, pList, pCount) != Spvc.SPVC_SUCCESS) return;
        final int count = (int) pCount.get(0);
        if (count == 0) return;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        for (int j = 0; j < count; j++) body.accept(j, list.get(j));
    }

    public static int countResources(long resources, int resourceType, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) {
            return 0;
        }
        return (int) pCount.get(0);
    }

    public static int[] countStorageImagesSplit(long resources, long compiler, MemoryStack stack) {
        int ro = countResources(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack);
        int rw = 0;
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, pList, pCount) != Spvc.SPVC_SUCCESS) {
            return new int[] { ro, rw };
        }
        final int count = (int) pCount.get(0);
        if (count == 0) return new int[] { ro, rw };
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        for (int i = 0; i < count; i++) {
            if (Spvc.spvc_compiler_has_decoration(compiler, list.get(i).id(), Spv.SpvDecorationNonWritable)) ro++;
            else rw++;
        }
        return new int[] { ro, rw };
    }

    public static int[] countStorageBuffersSplit(long resources, long compiler, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, pList, pCount) != Spvc.SPVC_SUCCESS) {
            return new int[] { 0, 0 };
        }
        final int count = (int) pCount.get(0);
        if (count == 0) return new int[] { 0, 0 };
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        int ro = 0, rw = 0;
        for (int i = 0; i < count; i++) {
            if (isStorageBufferReadOnly(compiler, list.get(i).id(), stack)) ro++;
            else rw++;
        }
        return new int[] { ro, rw };
    }

    public static boolean isStorageBufferReadOnly(long compiler, int varId, MemoryStack stack) {
        return Boolean.TRUE.equals(hasBlockDecoration(compiler, varId, Spv.SpvDecorationNonWritable, stack));
    }

    public static @Nullable Boolean hasBlockDecoration(long compiler, int varId, int decoration, MemoryStack stack) {
        final PointerBuffer pDecorations = stack.pointers(0);
        final PointerBuffer pNumDecorations = stack.pointers(0);
        if (Spvc.spvc_compiler_get_buffer_block_decorations(compiler, varId, pDecorations, pNumDecorations) != Spvc.SPVC_SUCCESS) {
            return null;
        }
        final long n = pNumDecorations.get(0);
        if (n <= 0) return false;
        final long ptr = pDecorations.get(0);
        final IntBuffer decs = MemoryUtil.memIntBuffer(ptr, (int) n);
        for (int i = 0; i < n; i++) {
            if (decs.get(i) == decoration) return true;
        }
        return false;
    }

    public static StageReflection reflectStage(ByteBuffer spirv, ShaderType stage, int defaultUboBinding) {
        if (spirv == null) return StageReflection.EMPTY;
        final InterfaceLocations locations = InterfaceLocations.scan(spirv, stage);
        return withSpvc(spirv, StageReflection.EMPTY,
            (compiler, resources, stack) -> reflectStageImpl(compiler, resources, stack, stage, locations, defaultUboBinding));
    }

    private static StageReflection reflectStageImpl(long compiler, long resources, MemoryStack stack, ShaderType stage, InterfaceLocations locations, int defaultUboBinding) {
        final int numUBOs = countResources(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack);
        final int[] roRwBuf = countStorageBuffersSplit(resources, compiler, stack);
        final int[] roRwImg = countStorageImagesSplit(resources, compiler, stack);
        final int numStorageBuffers = roRwBuf[0] + roRwBuf[1];
        final int numStorageTextures = roRwImg[0] + roRwImg[1];

        final IntArrayList samplerBindings = new IntArrayList();
        final List<String> samplerNamesRaw = new ArrayList<>();
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,  samplerNamesRaw, samplerBindings, stack);
        final int sCount = samplerBindings.size();
        final int[] perm = new int[sCount];
        for (int i = 0; i < sCount; i++) perm[i] = i;
        IntArrays.quickSort(perm, (a, b) -> Integer.compare(samplerBindings.getInt(a), samplerBindings.getInt(b)));
        final List<String> samplerNames = new ArrayList<>(sCount);
        for (int p : perm) samplerNames.add(samplerNamesRaw.get(p));

        final List<String> extraNames = new ArrayList<>();
        collectResourceNames(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, extraNames, stack);

        final IntArrayList storageImageBindings = new IntArrayList();
        final List<String> storageImageNamesRaw = new ArrayList<>();
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, storageImageNamesRaw, storageImageBindings, stack);
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, storageImageNamesRaw, storageImageBindings, stack);
        final int siCount = storageImageBindings.size();
        final int[] siPerm = new int[siCount];
        for (int i = 0; i < siCount; i++) siPerm[i] = i;
        IntArrays.quickSort(siPerm, (a, b) -> Integer.compare(storageImageBindings.getInt(a), storageImageBindings.getInt(b)));
        final List<String> storageImageNames = new ArrayList<>(siCount);
        for (int p : siPerm) storageImageNames.add(storageImageNamesRaw.get(p));

        int uboSize = 0;
        final List<UboMember> uboMembers = new ArrayList<>();
        final IntBuffer pOffset = stack.ints(0);
        final IntBuffer pStride = stack.ints(0);
        final PointerBuffer pSize = stack.pointers(0);
        final PointerBuffer pUboList = stack.pointers(0);
        final PointerBuffer pUboCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, pUboList, pUboCount) == Spvc.SPVC_SUCCESS) {
            final int uboCount = (int) pUboCount.get(0);
            if (uboCount > 0) {
                final SpvcReflectedResource.Buffer ubos = SpvcReflectedResource.create(pUboList.get(0), uboCount);
                for (int i = 0; i < uboCount; i++) {
                    final SpvcReflectedResource ubo = ubos.get(i);
                    final int uboBinding = Spvc.spvc_compiler_get_decoration(compiler, ubo.id(), Spv.SpvDecorationBinding);
                    if (uboBinding != defaultUboBinding) continue;
                    final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ubo.base_type_id());
                    if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                        uboSize = (int) pSize.get(0);
                    }
                    addStructMembers(compiler, ubo.base_type_id(), "", 0, uboMembers, stack);
                }
            }
        }

        final BlockReflection[] blocks = BlockReflection.emptyBlocks();
        String[] bufferTextureNames = NO_NAMES;
        final PointerBuffer pSsboList = stack.pointers(0);
        final PointerBuffer pSsboCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, pSsboList, pSsboCount) == Spvc.SPVC_SUCCESS) {
            final int ssboCount = (int) pSsboCount.get(0);
            if (ssboCount > 0) {
                final SpvcReflectedResource.Buffer ssbos = SpvcReflectedResource.create(pSsboList.get(0), ssboCount);
                for (int i = 0; i < ssboCount; i++) {
                    final SpvcReflectedResource ssbo = ssbos.get(i);
                    final String blockName = Spvc.spvc_compiler_get_name(compiler, ssbo.base_type_id());
                    if (blockName.startsWith(GlslVulkanPreprocess.BUFFER_TEXTURE_BLOCK_PREFIX)) {
                        final String slotAndName = blockName.substring(GlslVulkanPreprocess.BUFFER_TEXTURE_BLOCK_PREFIX.length());
                        final int separator = slotAndName.indexOf('_');
                        bufferTextureNames = putAt(bufferTextureNames, Integer.parseInt(slotAndName.substring(0, separator)), slotAndName.substring(separator + 1));
                        continue;
                    }
                    final int b = PerFrameBlockInjector.blockIndexForName(blockName);
                    if (b < 0) continue;
                    int blockSize = 0;
                    final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ssbo.base_type_id());
                    if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                        blockSize = (int) pSize.get(0);
                    }
                    final int blockBinding = Spvc.spvc_compiler_get_decoration(compiler, ssbo.id(), Spv.SpvDecorationBinding);
                    final boolean readOnly = isStorageBufferReadOnly(compiler, ssbo.id(), stack);
                    final List<UboMember> blockMembers = new ArrayList<>();
                    collectBlockMembers(compiler, ssbo, baseTypeHandle, pOffset, pStride, pSize, blockMembers);
                    blocks[b] = new BlockReflection(blockSize, blockBinding, blockMembers, readOnly);
                }
            }
        }

        final IntBuffer pBinaryOffset = stack.ints(0);
        final List<StageVariable> inputs = new ArrayList<>();
        final List<StageVariable> outputs = new ArrayList<>();
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack,
            (i, r) -> addStageVariable(compiler, r, pBinaryOffset, true, locations, inputs));
        final boolean fragment = stage == ShaderType.FRAGMENT;
        final int[] maxOutputLocation = { -1 };
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, stack, (i, r) -> {
            if (fragment) {
                final int location = Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationLocation);
                maxOutputLocation[0] = Math.max(maxOutputLocation[0], location + locations.variableCount(r.id()) - 1);
            }
            addStageVariable(compiler, r, pBinaryOffset, false, locations, outputs);
        });

        return new StageReflection(
            new ResourceCounts(samplerNames.size(), numUBOs, numStorageBuffers, numStorageTextures),
            samplerNames,
            unusedSamplerNames(compiler, resources, stack),
            extraNames,
            storageImageNames,
            uboSize,
            uboMembers,
            inputs,
            outputs,
            maxOutputLocation[0],
            roRwBuf[0], roRwBuf[1],
            roRwImg[0], roRwImg[1],
            blocks,
            List.of(bufferTextureNames),
            locations.hasFlatInputs());
    }

    private static void addStageVariable(long compiler, SpvcReflectedResource r, IntBuffer pBinaryOffset, boolean input, InterfaceLocations locations, List<StageVariable> out) {
        final String name = r.nameString();
        if (name == null || name.isEmpty()) return;
        final int id = r.id();
        final int location = Spvc.spvc_compiler_get_decoration(compiler, id, Spv.SpvDecorationLocation);
        final boolean hasOffset = Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, id, Spv.SpvDecorationLocation, pBinaryOffset);
        if (input && !hasOffset) return;
        final long typeHandle = Spvc.spvc_compiler_get_type_handle(compiler, r.type_id());
        out.add(new StageVariable(name, location, locations.variableCount(id), hasOffset ? pBinaryOffset.get(0) : StageVariable.NO_BINARY_OFFSET,
            Spvc.spvc_compiler_has_decoration(compiler, id, Spv.SpvDecorationPatch),
            Spvc.spvc_type_get_vector_size(typeHandle), Spvc.spvc_type_get_basetype(typeHandle)));
    }

    private static String[] putAt(String[] names, int k, String name) {
        String[] out = names;
        if (k >= names.length) {
            out = new String[k + 1];
            Arrays.fill(out, "");
            System.arraycopy(names, 0, out, 0, names.length);
        }
        out[k] = name;
        return out;
    }

    private static void collectBlockMembers(long compiler, SpvcReflectedResource block, long baseTypeHandle, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize, List<UboMember> out) {
        final int memberCount = Spvc.spvc_type_get_num_member_types(Spvc.spvc_compiler_get_type_handle(compiler, block.type_id()));
        for (int m = 0; m < memberCount; m++) {
            final UboMember member = reflectMember(compiler, block.base_type_id(), baseTypeHandle, m, pOffset, pStride, pSize);
            if (member != null) out.add(member);
        }
    }

    private static UboMember reflectMember(long compiler, int baseTypeId, long baseTypeHandle, int m, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize) {
        final String memberName = Spvc.spvc_compiler_get_member_name(compiler, baseTypeId, m);
        if (memberName == null || memberName.isEmpty()) return null;
        int memberOffset = 0;
        if (Spvc.spvc_compiler_type_struct_member_offset(compiler, baseTypeHandle, m, pOffset) == Spvc.SPVC_SUCCESS) {
            memberOffset = pOffset.get(0);
        }
        int memberSize = 0;
        if (Spvc.spvc_compiler_get_declared_struct_member_size(compiler, baseTypeHandle, m, pSize) == Spvc.SPVC_SUCCESS) {
            memberSize = (int) pSize.get(0);
        }
        final long memberTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(baseTypeHandle, m));
        int memberArrayStride = 0;
        if (Spvc.spvc_type_get_num_array_dimensions(memberTypeHandle) > 0
            && Spvc.spvc_compiler_type_struct_member_array_stride(compiler, baseTypeHandle, m, pStride) == Spvc.SPVC_SUCCESS) {
            memberArrayStride = pStride.get(0);
        }
        return new UboMember(memberName, memberOffset, memberSize, memberArrayStride,
            Spvc.spvc_type_get_vector_size(memberTypeHandle),
            Spvc.spvc_type_get_columns(memberTypeHandle),
            Spvc.spvc_type_get_basetype(memberTypeHandle),
            (memberArrayStride > 0) ? Math.max(1, memberSize / memberArrayStride) : 1);
    }

    private static void addMember(long compiler, long parentHandle, int m, UboMember member, List<UboMember> out, MemoryStack stack) {
        final long type = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(parentHandle, m));
        final int dimensions = Spvc.spvc_type_get_num_array_dimensions(type);
        final boolean struct = member.baseType() == Spvc.SPVC_BASETYPE_STRUCT;
        if (!struct && dimensions < 2) {
            out.add(member);
            return;
        }
        final int innermost = struct ? 0 : 1;
        int elements = 1;
        for (int d = innermost; d < dimensions; d++) elements *= Spvc.spvc_type_get_array_dimension(type, d);
        final int size = dimensions == 0 ? member.size() : member.arrayStride() / (elements / Spvc.spvc_type_get_array_dimension(type, dimensions - 1));
        for (int e = 0; e < elements; e++) {
            final StringBuilder name = new StringBuilder(member.name());
            int inner = elements;
            int rest = e;
            for (int d = dimensions - 1; d >= innermost; d--) {
                inner /= Spvc.spvc_type_get_array_dimension(type, d);
                name.append('[').append(rest / inner).append(']');
                rest %= inner;
            }
            final int offset = member.offset() + e * size;
            if (struct) {
                addStructMembers(compiler, Spvc.spvc_type_get_base_type_id(type), name.append('.').toString(), offset, out, stack);
            } else {
                final int length = Spvc.spvc_type_get_array_dimension(type, 0);
                out.add(new UboMember(name.toString(), offset, size, size / length, member.vectorSize(), member.columns(), member.baseType(), length));
            }
        }
    }

    private static void addStructMembers(long compiler, int structId, String prefix, int offset, List<UboMember> out, MemoryStack stack) {
        final long struct = Spvc.spvc_compiler_get_type_handle(compiler, structId);
        try (MemoryStack frame = stack.push()) {
            final IntBuffer pOffset = frame.mallocInt(1);
            final IntBuffer pStride = frame.mallocInt(1);
            final PointerBuffer pSize = frame.mallocPointer(1);
            for (int i = 0; i < Spvc.spvc_type_get_num_member_types(struct); i++) {
                final UboMember member = reflectMember(compiler, structId, struct, i, pOffset, pStride, pSize);
                if (member == null) continue;
                addMember(compiler, struct, i, new UboMember(prefix + member.name(), offset + member.offset(), member.size(), member.arrayStride(), member.vectorSize(),
                    member.columns(), member.baseType(), member.arrayLen()), out, frame);
            }
        }
    }

    private static void collectSamplerEntries(long resources, long compiler, int resourceType, List<String> namesOut, IntArrayList bindingsOut, MemoryStack stack) {
        forEachResource(resources, resourceType, stack, (i, r) -> {
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            final int binding = Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationBinding);
            namesOut.add(name != null ? name : ("sampler_" + i));
            bindingsOut.add(binding);
        });
    }

    public static long activeResources(long compiler, MemoryStack stack) {
        final PointerBuffer pActive = stack.mallocPointer(1);
        final PointerBuffer pResources = stack.mallocPointer(1);
        if (Spvc.spvc_compiler_get_active_interface_variables(compiler, pActive) != Spvc.SPVC_SUCCESS
            || Spvc.spvc_compiler_create_shader_resources_for_active_variables(compiler, pResources, pActive.get(0)) != Spvc.SPVC_SUCCESS) {
            return NO_RESOURCES;
        }
        return pResources.get(0);
    }

    public static Set<String> activeInputNames(ByteBuffer spirv) {
        return withSpvc(spirv, Set.of(), (compiler, resources, stack) -> {
            final long active = activeResources(compiler, stack);
            if (active == NO_RESOURCES) return Set.of();
            final Set<String> names = new HashSet<>();
            forEachResource(active, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (i, r) -> names.add(r.nameString()));
            return names;
        });
    }

    private static List<String> unusedSamplerNames(long compiler, long resources, MemoryStack stack) {
        final long activeResources = activeResources(compiler, stack);
        if (activeResources == NO_RESOURCES) return List.of();
        final IntOpenHashSet active = new IntOpenHashSet();
        forEachResource(activeResources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> active.add(r.id()));
        forEachResource(activeResources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> active.add(r.id()));
        final List<String> unused = new ArrayList<>();
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && !name.isEmpty()) unused.add(name);
        });
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && SamplerOverflow.isMoved(name)) unused.add(name);
        });
        return unused;
    }

    private static void collectResourceNames(long resources, long compiler, int resourceType, List<String> out, MemoryStack stack) {
        forEachResource(resources, resourceType, stack, (i, r) -> {
            final String name = r.nameString();
            if (name != null && !name.isEmpty()) out.add(name);
        });
    }
}
