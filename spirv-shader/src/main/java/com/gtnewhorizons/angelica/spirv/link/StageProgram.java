package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

public final class StageProgram {
    public final ShaderType type;
    public ByteBuffer spirv;
    public StageReflection reflection = StageReflection.EMPTY;
    public ResourceCounts resources = ResourceCounts.EMPTY;
    public List<String> samplerNames = List.of();
    public List<String> imageNames = List.of();
    public boolean[] imageIsMovedSampler = LinkedProgram.NO_FLAGS;
    public boolean[] movedSamplerRead = LinkedProgram.NO_FLAGS;
    public List<String> bufferTextureNames = List.of();
    public int[] bufferTextureUnits = LinkedProgram.EMPTY_UNITS;
    public final Int2ObjectOpenHashMap<UniformMemberInfo> memberInfo = new Int2ObjectOpenHashMap<>();
    public UniformMemberInfo[] infoBySlot = LinkedProgram.EMPTY_INFO;
    public int uboSize;

    StageProgram(ShaderType type) {
        this.type = type;
    }

    public void applyBufferTextures(List<String> names) {
        bufferTextureNames = names;
        bufferTextureUnits = new int[names.size()];
    }

    public void reset() {
        if (spirv != null) throw new IllegalStateException(type + " SPIR-V must be released before its stage is reset");
        reflection = StageReflection.EMPTY;
        resources = ResourceCounts.EMPTY;
        samplerNames = List.of();
        imageNames = List.of();
        imageIsMovedSampler = LinkedProgram.NO_FLAGS;
        movedSamplerRead = LinkedProgram.NO_FLAGS;
        bufferTextureNames = List.of();
        bufferTextureUnits = LinkedProgram.EMPTY_UNITS;
        memberInfo.clear();
        Arrays.fill(infoBySlot, null);
        uboSize = 0;
    }
}
