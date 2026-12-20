package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;

public record TransformOptions(
    boolean samplerlessReadonlyImages,
    boolean clipZRemap,
    boolean clipDistanceBlock,
    boolean stripUnusedSamplers,
    int samplerSlots,
    int textureSlots,
    boolean hoistDerivatives,
    SpirvCompiler.Options compileOptions
) {}
