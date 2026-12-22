package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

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
