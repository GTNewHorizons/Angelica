package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.Hashing;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.uniform.Std140Writer;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Map;

public final class UniformStaging {
    private static final int STAGES = ShaderType.values().length;

    public final ByteBuffer[] uniformBuf = new ByteBuffer[STAGES];
    public final FloatBuffer[] uniformFb = new FloatBuffer[STAGES];
    public final boolean[] uniformDirty = new boolean[STAGES];
    public float[][] uniformDataBySlot;
    public long[] uniformValueHashBySlot;
    public int bufferTextureComponentsGen = -1;

    public void allocate(ShaderManager.ProgramObject prog) {
        for (StageProgram stage : prog.stages) {
            if (stage.uboSize <= 0) continue;
            final int i = stage.type.ordinal();
            uniformBuf[i] = MemoryUtil.memCalloc(stage.uboSize);
            uniformFb[i] = uniformBuf[i].asFloatBuffer();
        }
        uniformDataBySlot = new float[prog.uniformSlotCount][];
        uniformValueHashBySlot = new long[prog.uniformSlotCount];
        for (Map.Entry<String, int[]> e : prog.uniformDefaults.entrySet()) applyDefault(prog, prog.nameToLocation.getInt(e.getKey()), e.getValue());
    }

    private void applyDefault(ShaderManager.ProgramObject prog, int slot, int[] words) {
        if (slot < 0 || slot >= prog.uniformSlotCount || prog.anyBlockMemberInfo(slot) != null) return;
        final UniformMemberInfo info = prog.memberInfo(slot);
        if (info == null || words.length != info.vectorSize() * info.columns() * info.arrayLen()) return;
        final float[] data = new float[words.length];
        for (int i = 0; i < data.length; i++) data[i] = Float.intBitsToFloat(words[i]);
        uniformDataBySlot[slot] = data;
        uniformValueHashBySlot[slot] = valueHash(data);
        for (StageProgram stage : prog.uniformStages) {
            final FloatBuffer fb = uniformFb[stage.type.ordinal()];
            if (stage.infoBySlot[slot] != null && fb != null) Std140Writer.write(fb, stage.infoBySlot[slot], data, info.arrayLen());
        }
    }

    public static long valueHash(float[] data) {
        return switch (data.length) {
            case 1 -> Float.floatToRawIntBits(data[0]) & 0xFFFFFFFFL;
            case 2 -> Hashing.packHiLo(Float.floatToRawIntBits(data[1]), Float.floatToRawIntBits(data[0]));
            default -> Hashing.hashFloats(data);
        };
    }

    public void free() {
        for (int i = 0; i < STAGES; i++) {
            if (uniformBuf[i] == null) continue;
            MemoryUtil.memFree(uniformBuf[i]);
            uniformBuf[i] = null;
            uniformFb[i] = null;
        }
    }
}
