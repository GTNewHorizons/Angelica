package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_COUNT;

public final class ProgramLinker {

    private static final ShaderType[] PIPELINE_ORDER = {
        ShaderType.VERTEX, ShaderType.TESSELATION_CONTROL, ShaderType.TESSELATION_EVAL, ShaderType.GEOMETRY, ShaderType.FRAGMENT
    };
    private static final int PRE_RASTER_STAGE_COUNT = PIPELINE_ORDER.length - 1;

    private ProgramLinker() {}

    public static void linkVaryings(LinkedProgram prog) {
        StageProgram producer = null;
        for (ShaderType type : PIPELINE_ORDER) {
            final StageProgram consumer = prog.stages[type.ordinal()];
            if (consumer.spirv == null) continue;
            if (producer != null) SpirvPatcher.applyVaryingMatch(consumer.spirv, producer.reflection, consumer.reflection);
            producer = consumer;
        }
    }

    public static StageProgram lastPreRasterStage(LinkedProgram prog) {
        for (int i = PRE_RASTER_STAGE_COUNT - 1; i >= 0; i--) {
            final StageProgram stage = prog.stages[PIPELINE_ORDER[i].ordinal()];
            if (stage.spirv != null) return stage;
        }
        throw new IllegalStateException("Program has no vertex, tessellation or geometry stage");
    }

    public static void applyStageImages(LinkedProgram prog, StageReflection stage, ShaderType type) {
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
        final StageProgram target = prog.stages[type.ordinal()];
        target.imageNames = names;
        target.imageIsMovedSampler = moved;
        target.movedSamplerRead = read;
    }

    public static void registerMovedSamplerLocations(LinkedProgram prog, List<String> imageNames, boolean[] read) {
        for (int i = 0; i < read.length; i++) {
            if (read[i]) ensureLocation(prog, imageNames.get(i));
        }
    }

    public static @Nullable String mergeUniformDefaultsOrConflict(Map<String, int[]> merged, Map<String, int[]> stage) {
        for (Map.Entry<String, int[]> e : stage.entrySet()) {
            if (e.getValue().length == 0) continue;
            final int[] other = merged.putIfAbsent(e.getKey(), e.getValue());
            if (other != null && !Arrays.equals(other, e.getValue())) return e.getKey();
        }
        return null;
    }

    public static void applyUboMembers(LinkedProgram prog, StageReflection refl, ShaderType type) {
        final StageProgram target = prog.stages[type.ordinal()];
        if (refl.uboSize() > 0) target.uboSize = refl.uboSize();
        for (UboMember m : refl.uboMembers()) {
            final int loc = ensureLocation(prog, m.name(), m.arrayLen());
            final UniformMemberInfo info = new UniformMemberInfo(
                m.offset(), m.size(), m.arrayStride(),
                m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()
            );
            prog.locationToMemberInfo.put(loc, info);
            target.memberInfo.put(loc, info);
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
                    m.offset(), m.size(), m.arrayStride(),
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
        for (StageProgram stage : prog.stages) stage.memberInfo.remove(base);
        for (int b = 0; b < BLOCK_COUNT; b++) prog.blockMemberInfo[b].remove(base);
    }

    public static void applyAttribLocationsAndInputMask(LinkedProgram prog, StageReflection vs) {
        prog.resolvedAttribLocations.clear();
        prog.activeAttribNames = null;
        if (vs.inputs().isEmpty() || prog.vertex.spirv == null) return;
        prog.vertexInputMask = SpirvPatcher.patchAttribLocations(prog.vertex.spirv, vs, prog.attribLocationBindings,
            prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.resolvedAttribLocations);
    }

    public static void registerSamplerLocations(LinkedProgram prog) {
        final Set<String> read = new HashSet<>();
        for (StageProgram stage : prog.stages) {
            final StageReflection refl = stage.reflection;
            for (String name : refl.samplerNames()) {
                if (!refl.unusedSamplerNames().contains(name)) read.add(name);
            }
        }
        for (String name : prog.allSamplerNames) {
            if (read.contains(name)) ensureLocation(prog, name);
        }
    }

    public static void linkCompute(LinkedProgram prog, StageReflection refl, Set<String> boolUniforms, Map<String, int[]> uniformDefaults) {
        prog.compute.reflection = refl;
        prog.compute.samplerNames = refl.samplerNames();
        prog.allSamplerNames.clear();
        prog.allSamplerNames.addAll(refl.samplerNames());
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        applyStageImages(prog, refl, ShaderType.COMPUTE);
        prog.imageTextureUnits.clear();
        prog.compute.applyBufferTextures(refl.bufferTextureNames());
        prog.collectBufferTextureNames();
        prog.boolUniforms.clear();
        prog.boolUniforms.addAll(boolUniforms);
        prog.uniformDefaults = uniformDefaults;

        applyUboMembers(prog, refl, ShaderType.COMPUTE);
        registerExtraNames(prog, refl);
        registerSamplerLocations(prog);
        for (final String name : prog.allImageNames) ensureLocation(prog, name);
        for (final String name : prog.allBufferTextureNames) ensureLocation(prog, name);
        prog.buildUniformSlotArrays();
    }
}
