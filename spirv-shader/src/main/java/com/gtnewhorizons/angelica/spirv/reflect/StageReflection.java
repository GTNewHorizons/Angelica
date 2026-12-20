package com.gtnewhorizons.angelica.spirv.reflect;

import java.util.List;

public record StageReflection(
    ResourceCounts counts,
    List<String> samplerNames,      // SAMPLED_IMAGE, sorted by binding (post-remap)
    List<String> unusedSamplerNames, // declared samplers the entry point never reads
    List<String> extraUniformNames, // SEPARATE_SAMPLERS - registered in nameToLocation only
    List<String> storageImageNames, // SEPARATE_IMAGE + STORAGE_IMAGE (RO + RW), sorted by binding (post-remap)
    int uboSize,                    // binding-0 UBO total size in bytes; 0 if absent
    List<UboMember> uboMembers,     // members of the binding-0 UBO
    List<VsInput> vsInputs,         // VS only (FS leaves empty); binary offset for in-place patch
    List<VsOutput> vsOutputs,       // VS only (FS leaves empty); for varying matching
    List<FsInput> fsInputs,         // FS only (VS leaves empty); for varying matching
    int maxOutputLocation,          // FS only; highest fragment output location, -1 if none
    int numReadonlyStorageBuffers,
    int numReadwriteStorageBuffers,
    int numReadonlyStorageTextures,
    int numReadwriteStorageTextures,
    BlockReflection[] blocks,
    List<String> bufferTextureNames
) {
    public static final StageReflection EMPTY = new StageReflection(
        ResourceCounts.EMPTY, List.of(), List.of(), List.of(), List.of(), 0, List.of(), List.of(), List.of(), List.of(),
        -1, 0, 0, 0, 0, BlockReflection.emptyBlocks(), List.of());
}
