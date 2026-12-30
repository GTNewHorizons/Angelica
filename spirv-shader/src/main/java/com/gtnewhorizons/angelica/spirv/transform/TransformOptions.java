package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;

import java.util.Set;

public record TransformOptions(
    boolean samplerlessReadonlyImages,
    boolean clipZRemap,
    boolean clipDistanceBlock,
    boolean stripUnusedSamplers,
    int samplerSlots,
    int textureSlots,
    boolean hoistDerivatives,
    SpirvCompiler.Options compileOptions,
    ShaderType clipZStage,
    Set<ShaderType> injectedStages,
    Set<ShaderType> reflectedStages,
    Set<ShaderType> prewarmedStages,
    boolean numberVertexInputs,
    boolean instanceIdFromZero
) {}
