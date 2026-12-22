package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class SamplerLookupTest {
    @ParameterizedTest
    @EnumSource(value = ShaderType.class, names = {"VERTEX", "FRAGMENT"})
    void movedAndUnmovedSamplersShareDefaultsAndExplicitAssignments(ShaderType stage) {
        final ShaderManager.ProgramObject ordinary = program(stage,
            List.of("tex", "lightmap", "normals", "specular", "custom"), List.of(), new boolean[0]);
        final ShaderManager.ProgramObject overflow = program(stage, List.of("tex"),
            List.of("storageImage", "custom", "specular", "lightmap", "normals"), new boolean[]{false, true, true, true, true});

        assertArrayEquals(new int[]{0, 0, 0, 0, 0}, SamplerLookup.resolvedUnits(ordinary, stage));
        assertArrayEquals(new int[]{0}, SamplerLookup.resolvedUnits(overflow, stage));
        assertArrayEquals(new int[]{-1, 0, 0, 0, 0}, SamplerLookup.movedSamplerUnits(overflow, stage),
            "moving a sampler must preserve its default, while real storage images do not resolve sampler units");

        for (ShaderManager.ProgramObject prog : List.of(ordinary, overflow)) {
            prog.samplerTextureUnits.put("lightmap", 1);
            prog.samplerTextureUnits.put("normals", 2);
            prog.samplerTextureUnits.put("specular", 3);
            prog.samplerTextureUnits.put("custom", 9);
            prog.samplerUnitsDirty = true;
        }
        assertArrayEquals(new int[]{0, 1, 2, 3, 9}, SamplerLookup.resolvedUnits(ordinary, stage));
        assertArrayEquals(new int[]{-1, 9, 3, 1, 2}, SamplerLookup.movedSamplerUnits(overflow, stage));
    }

    private static ShaderManager.ProgramObject program(ShaderType type, List<String> samplers, List<String> images, boolean[] moved) {
        final ShaderManager.ProgramObject prog = new ShaderManager.ProgramObject();
        final StageProgram stage = prog.stages[type.ordinal()];
        stage.resources = new ResourceCounts(samplers.size(), 0, 0, images.size());
        stage.samplerNames = samplers;
        stage.imageNames = images;
        stage.imageIsMovedSampler = moved;
        stage.movedSamplerRead = moved;
        prog.samplerUnitsDirty = true;
        return prog;
    }
}
