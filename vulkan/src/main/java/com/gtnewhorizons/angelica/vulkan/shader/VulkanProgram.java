package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.jetbrains.annotations.Nullable;

public final class VulkanProgram extends LinkedProgram {

    public String label = "";
    public final Object2IntOpenHashMap<String> fragDataBindings = newLocMap();
    public @Nullable ProgramExecutable executable;

    final Object linkLock = new Object();
    boolean released;

    public VulkanProgram() {
        super(ProgramExecutable.MAX_VERTEX_ATTRIBS);
    }
}
