package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.gpu.CapabilityNames;

import java.util.List;
import java.util.Set;

public final class VulkanCapabilityNames {

    static final List<String> EXTENSIONS = CapabilityNames.extensions("GL_ARB_multi_draw_indirect", "GL_ARB_timer_query", "GL_ARB_texture_buffer_object", "GL_EXT_texture_buffer_object");

    public static final Set<String> ALL = CapabilityNames.withVersions(EXTENSIONS);

    private VulkanCapabilityNames() {}
}
