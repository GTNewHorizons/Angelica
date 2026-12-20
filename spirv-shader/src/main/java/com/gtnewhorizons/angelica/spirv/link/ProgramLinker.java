package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_COUNT;

public final class ProgramLinker {

    private ProgramLinker() {}

    public static void applyStageImages(LinkedProgram prog, StageReflection stage, boolean vertex) {
        final List<String> reflected = stage.storageImageNames();
        final List<String> names = new ArrayList<>(reflected.size());
        final boolean[] moved = new boolean[reflected.size()];
        final boolean[] read = new boolean[reflected.size()];
        for (int i = 0; i < reflected.size(); i++) {
            final String name = reflected.get(i);
            if (SamplerOverflow.isMoved(name)) {
                final String original = SamplerOverflow.originalName(name);
                names.add(original);
                moved[i] = true;
                read[i] = !stage.unusedSamplerNames().contains(name);
                prog.hasReadMovedSamplers |= read[i];
                prog.allSamplerNames.add(original);
            } else {
                names.add(name);
                prog.allImageNames.add(name);
            }
        }
        if (vertex) {
            prog.vertexImageNames = names;
            prog.vertexImageIsMovedSampler = moved;
            prog.vertexMovedSamplerRead = read;
        } else {
            prog.fragmentImageNames = names;
            prog.fragmentImageIsMovedSampler = moved;
            prog.fragmentMovedSamplerRead = read;
        }
    }

    public static void registerMovedSamplerLocations(LinkedProgram prog, List<String> imageNames, boolean[] read) {
        for (int i = 0; i < read.length; i++) {
            if (read[i]) ensureLocation(prog, imageNames.get(i));
        }
    }

    public static void applyUboMembers(LinkedProgram prog, StageReflection refl, boolean isVertex) {
        if (refl.uboSize() > 0) {
            if (isVertex) prog.vertexUboSize = refl.uboSize();
            else prog.fragmentUboSize = refl.uboSize();
        }
        for (UboMember m : refl.uboMembers()) {
            final int loc = ensureLocation(prog, m.name(), m.arrayLen());
            final UniformMemberInfo info = new UniformMemberInfo(
                m.offset(), m.size(), m.arrayStride(), isVertex,
                m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()
            );
            prog.locationToMemberInfo.put(loc, info);
            if (isVertex) prog.vertexMemberInfo.put(loc, info);
            else prog.fragmentMemberInfo.put(loc, info);
        }
    }

    public static void applyBlockMembers(LinkedProgram prog, StageReflection refl) {
        for (int b = 0; b < BLOCK_COUNT; b++) {
            final BlockReflection block = refl.blocks()[b];
            if (block.members().isEmpty()) continue;
            prog.blockSize[b] = Math.max(prog.blockSize[b], block.size());
            prog.blockBinding[b] = block.binding();
            for (UboMember m : block.members()) {
                final int loc = ensureLocation(prog, m.name(), m.arrayLen());
                if (prog.blockMemberInfo[b].containsKey(loc)) continue;
                prog.blockMemberInfo[b].put(loc, new UniformMemberInfo(
                    m.offset(), m.size(), m.arrayStride(), false,
                    m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()));
            }
        }
    }

    public static void registerExtraNames(LinkedProgram prog, StageReflection refl) {
        for (String name : refl.extraUniformNames()) ensureLocation(prog, name);
    }

    public static int ensureLocation(LinkedProgram prog, String name) {
        return ensureLocation(prog, name, 1);
    }

    public static int ensureLocation(LinkedProgram prog, String name, int arrayLen) {
        final int existing = prog.nameToLocation.getInt(name);
        if (existing != -1) {
            final int registered = Math.max(1, prog.arrayLenByLocation.get(existing));
            if (registered == arrayLen) return existing;
            retireLocations(prog, existing, registered);
        }
        final int loc = prog.nextUniformLocation;
        prog.nextUniformLocation += arrayLen;
        prog.nameToLocation.put(name, loc);
        prog.locationToName.put(loc, name);
        for (int i = 1; i < arrayLen; i++) prog.locationToName.put(loc + i, name + "[" + i + "]");
        if (arrayLen > 1) prog.arrayLenByLocation.put(loc, arrayLen);
        return loc;
    }

    private static void retireLocations(LinkedProgram prog, int base, int len) {
        prog.arrayLenByLocation.remove(base);
        for (int i = 0; i < len; i++) prog.locationToName.remove(base + i);
        prog.locationToMemberInfo.remove(base);
        prog.vertexMemberInfo.remove(base);
        prog.fragmentMemberInfo.remove(base);
        for (int b = 0; b < BLOCK_COUNT; b++) prog.blockMemberInfo[b].remove(base);
    }

    public static void applyAttribLocationsAndInputMask(LinkedProgram prog, StageReflection vs) {
        prog.resolvedAttribLocations.clear();
        prog.activeAttribNames = null;
        if (vs.vsInputs().isEmpty() || prog.vertexSpirv == null) return;
        prog.vertexInputMask = SpirvPatcher.patchAttribLocations(prog.vertexSpirv, vs, prog.attribLocationBindings,
            prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.resolvedAttribLocations);
    }

    public static void registerSamplerLocations(LinkedProgram prog, StageReflection... stages) {
        final Set<String> read = new HashSet<>();
        for (StageReflection stage : stages) {
            for (String name : stage.samplerNames()) {
                if (!stage.unusedSamplerNames().contains(name)) read.add(name);
            }
        }
        for (String name : prog.allSamplerNames) {
            if (read.contains(name)) ensureLocation(prog, name);
        }
    }

    public static void linkCompute(LinkedProgram prog, StageReflection refl, Set<String> boolUniforms) {
        prog.vertexSamplerNames = List.of();
        prog.fragmentSamplerNames = refl.samplerNames();
        prog.allSamplerNames.clear();
        prog.allSamplerNames.addAll(refl.samplerNames());
        prog.vertexImageNames = List.of();
        prog.vertexImageIsMovedSampler = LinkedProgram.NO_FLAGS;
        prog.vertexMovedSamplerRead = LinkedProgram.NO_FLAGS;
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        applyStageImages(prog, refl, false);
        prog.imageTextureUnits.clear();
        prog.applyBufferTextures(List.of(), refl.bufferTextureNames());
        prog.boolUniforms.clear();
        prog.boolUniforms.addAll(boolUniforms);

        applyUboMembers(prog, refl, false);
        registerExtraNames(prog, refl);
        registerSamplerLocations(prog, refl);
        for (final String name : prog.allImageNames) ensureLocation(prog, name);
        for (final String name : prog.allBufferTextureNames) ensureLocation(prog, name);
        prog.buildUniformSlotArrays();
    }
}
