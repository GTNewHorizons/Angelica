package com.gtnewhorizons.angelica.gpu;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class CapabilityNames {

    private static final List<String> VERSIONS = List.of(
        "OpenGL11", "OpenGL12", "OpenGL13", "OpenGL14", "OpenGL15",
        "OpenGL20", "OpenGL21",
        "OpenGL30", "OpenGL31", "OpenGL32", "OpenGL33",
        "OpenGL40", "OpenGL41", "OpenGL42", "OpenGL43", "OpenGL44", "OpenGL45", "OpenGL46");

    private static final List<String> EXTENSIONS = List.of(
        "GL_ARB_framebuffer_object", "GL_ARB_vertex_array_object", "GL_ARB_vertex_buffer_object", "GL_ARB_vertex_shader", "GL_ARB_fragment_shader",
        "GL_ARB_shader_objects", "GL_ARB_shading_language_100", "GL_ARB_texture_non_power_of_two", "GL_ARB_multitexture", "GL_ARB_sampler_objects",
        "GL_ARB_uniform_buffer_object", "GL_ARB_map_buffer_range", "GL_ARB_copy_buffer", "GL_ARB_copy_image", "GL_ARB_explicit_attrib_location",
        "GL_ARB_texture_swizzle", "GL_ARB_depth_clamp", "GL_ARB_seamless_cube_map", "GL_ARB_sync", "GL_ARB_draw_elements_base_vertex",
        "GL_ARB_instanced_arrays", "GL_ARB_draw_instanced", "GL_ARB_provoking_vertex", "GL_ARB_shader_storage_buffer_object",
        "GL_ARB_shader_image_load_store", "GL_ARB_buffer_storage", "GL_EXT_framebuffer_object", "GL_EXT_framebuffer_sRGB",
        "GL_EXT_texture_filter_anisotropic", "GL_EXT_blend_func_separate", "GL_EXT_texture_sRGB", "GL_EXT_shader_image_load_store", "GL_KHR_debug");

    private CapabilityNames() {}

    public static List<String> extensions(String... own) {
        final List<String> names = new ArrayList<>(EXTENSIONS);
        Collections.addAll(names, own);
        return List.copyOf(names);
    }

    public static Set<String> withVersions(Collection<String> extensions) {
        final Set<String> names = new LinkedHashSet<>(VERSIONS);
        names.addAll(extensions);
        return Collections.unmodifiableSet(names);
    }
}
