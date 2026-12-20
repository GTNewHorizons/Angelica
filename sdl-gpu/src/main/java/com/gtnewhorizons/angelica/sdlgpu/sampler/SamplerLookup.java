package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.objects.Object2IntMap;

import java.util.List;

public final class SamplerLookup {
    private SamplerLookup() {}

    public static int[] resolvedUnits(ShaderManager.ProgramObject prog, boolean fragment) {
        refresh(prog);
        return fragment ? prog.fragmentSamplerUnits : prog.vertexSamplerUnits;
    }

    public static int[] movedSamplerUnits(ShaderManager.ProgramObject prog, boolean fragment) {
        refresh(prog);
        return fragment ? prog.fragmentMovedSamplerUnits : prog.vertexMovedSamplerUnits;
    }

    public static int imageSlotUnit(ShaderManager.ProgramObject prog, boolean fragment, int slot) {
        if ((fragment ? prog.fragmentImageIsMovedSampler : prog.vertexImageIsMovedSampler)[slot]) return movedSamplerUnits(prog, fragment)[slot];
        refresh(prog);
        return (fragment ? prog.fragmentImageUnits : prog.vertexImageUnits)[slot];
    }

    public static int imageSlotTexture(ContextState st, ShaderManager.ProgramObject prog, boolean fragment, int slot) {
        if ((fragment ? prog.fragmentImageIsMovedSampler : prog.vertexImageIsMovedSampler)[slot]) return st.boundTexture(movedSamplerUnits(prog, fragment)[slot]);
        refresh(prog);
        final int unit = (fragment ? prog.fragmentImageUnits : prog.vertexImageUnits)[slot];
        return unit >= 0 && unit < ContextState.MAX_IMAGE_UNITS ? st.boundStorageTextureByUnit[unit] : 0;
    }

    private static void refresh(ShaderManager.ProgramObject prog) {
        if (!prog.samplerUnitsDirty) return;
        prog.vertexSamplerUnits = resolveStage(prog.vertexSamplerNames, prog.samplerTextureUnits, prog.vertexResources.numSamplers());
        prog.fragmentSamplerUnits = resolveStage(prog.fragmentSamplerNames, prog.samplerTextureUnits, prog.fragmentResources.numSamplers());
        prog.vertexMovedSamplerUnits = resolveMoved(prog.vertexImageNames, prog.vertexMovedSamplerRead, prog.samplerTextureUnits);
        prog.fragmentMovedSamplerUnits = resolveMoved(prog.fragmentImageNames, prog.fragmentMovedSamplerRead, prog.samplerTextureUnits);
        prog.vertexImageUnits = resolveImages(prog.vertexImageNames, prog.vertexImageIsMovedSampler, prog.imageTextureUnits);
        prog.fragmentImageUnits = resolveImages(prog.fragmentImageNames, prog.fragmentImageIsMovedSampler, prog.imageTextureUnits);
        prog.samplerUnitsDirty = false;
        prog.samplerUnitsGeneration++;
    }

    private static int[] resolveStage(List<String> samplerNames, Object2IntMap<String> textureUnits, int samplerCount) {
        if (samplerCount <= 0) return ShaderManager.ProgramObject.EMPTY_UNITS;
        final int[] units = new int[samplerCount];
        for (int i = 0; i < samplerCount; i++) {
            units[i] = getSamplerTextureUnit(samplerNames, textureUnits, i);
        }
        return units;
    }

    private static int[] resolveMoved(List<String> imageNames, boolean[] read, Object2IntMap<String> textureUnits) {
        if (read.length == 0) return ShaderManager.ProgramObject.EMPTY_UNITS;
        final int[] units = new int[read.length];
        for (int i = 0; i < units.length; i++) {
            units[i] = read[i] ? getSamplerTextureUnit(imageNames, textureUnits, i) : -1;
        }
        return units;
    }

    private static int[] resolveImages(List<String> imageNames, boolean[] moved, Object2IntMap<String> imageUnits) {
        if (imageNames.isEmpty()) return ShaderManager.ProgramObject.EMPTY_UNITS;
        final int[] units = new int[imageNames.size()];
        for (int i = 0; i < units.length; i++) units[i] = moved[i] ? -1 : imageUnits.getInt(imageNames.get(i));
        return units;
    }

    public static int getSamplerTextureUnit(List<String> samplerNames, Object2IntMap<String> textureUnits, int bindingIndex) {
        if (bindingIndex >= samplerNames.size()) return 0;
        final String name = samplerNames.get(bindingIndex);
        final int unit = textureUnits.getInt(name);
        return unit != -1 ? unit : 0;
    }
}
