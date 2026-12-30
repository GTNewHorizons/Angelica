package com.gtnewhorizons.angelica.spirv.link;

import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

public interface BindingPolicy<M> {

    BindingAssignment<M> assign(long compiler, long resources, MemoryStack stack, int glShaderType);

    default BindingPolicy<M> forStage(ByteBuffer spirv, String source) {
        return this;
    }

    M emptyMap();
}
