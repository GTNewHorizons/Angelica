package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AdvertisedNamesTest {

    private static final List<String> VERSIONS = List.of(
        "OpenGL11", "OpenGL12", "OpenGL13", "OpenGL14", "OpenGL15", "OpenGL20", "OpenGL21", "OpenGL30", "OpenGL31", "OpenGL32", "OpenGL33",
        "OpenGL40", "OpenGL41", "OpenGL42", "OpenGL43", "OpenGL44", "OpenGL45", "OpenGL46");

    private static final List<String> EXTENSIONS = List.of(
        "GL_ARB_blend_func_extended", "GL_ARB_buffer_storage", "GL_ARB_clear_buffer_object", "GL_ARB_clear_texture", "GL_ARB_compute_shader", "GL_ARB_copy_buffer",
        "GL_ARB_copy_image", "GL_ARB_depth_clamp", "GL_ARB_draw_elements_base_vertex", "GL_ARB_draw_instanced", "GL_ARB_explicit_attrib_location", "GL_ARB_fragment_shader",
        "GL_ARB_framebuffer_object", "GL_ARB_instanced_arrays", "GL_ARB_map_buffer_range", "GL_ARB_multitexture", "GL_ARB_provoking_vertex", "GL_ARB_sampler_objects",
        "GL_ARB_seamless_cube_map", "GL_ARB_shader_image_load_store", "GL_ARB_shader_objects", "GL_ARB_shader_storage_buffer_object", "GL_ARB_shading_language_100", "GL_ARB_sync",
        "GL_ARB_texture_non_power_of_two", "GL_ARB_texture_storage", "GL_ARB_texture_swizzle", "GL_ARB_uniform_buffer_object", "GL_ARB_vertex_array_object",
        "GL_ARB_vertex_buffer_object", "GL_ARB_vertex_shader", "GL_EXT_blend_equation_separate", "GL_EXT_blend_func_separate", "GL_EXT_framebuffer_blit",
        "GL_EXT_framebuffer_multisample", "GL_EXT_framebuffer_object", "GL_EXT_framebuffer_sRGB", "GL_EXT_gpu_shader4", "GL_EXT_shader_image_load_store",
        "GL_EXT_texture_compression_s3tc", "GL_EXT_texture_filter_anisotropic", "GL_EXT_texture_sRGB", "GL_KHR_debug");

    @Test
    void theExtensionStringNamesEachOnce() {
        final List<String> advertised = List.of(Reflect.<String[]>getStatic(SDLGPURenderBackend.class, "ADVERTISED_EXTENSIONS"));
        assertEquals(EXTENSIONS, advertised.stream().sorted().toList());
    }

    @Test
    void theFlagsAreTheVersionsAndTheExtensions() {
        final TreeSet<String> expected = new TreeSet<>(VERSIONS);
        expected.addAll(EXTENSIONS);
        assertEquals(expected, new TreeSet<>(SDLGPURenderBackend.advertisedCapabilities()));
    }
}
