package com.gtnewhorizons.angelica.spirv.link;

import org.lwjgl.system.MemoryStack;

public interface BindingPolicy<M> {

    BindingAssignment<M> assign(long compiler, long resources, MemoryStack stack, int glShaderType);

    M emptyMap();
}
