package org.lwjgl.opengl;

import java.lang.reflect.Field;

public class ContextCapabilities {

    public boolean OpenGL30 = true;
    public boolean OpenGL31 = true;
    public boolean OpenGL32 = true;
    public boolean OpenGL33 = true;
    public boolean OpenGL40 = true;
    public boolean OpenGL42 = true;
    public boolean OpenGL43 = true;
    public boolean OpenGL44 = true;
    public boolean OpenGL45 = true;

    public boolean GL_ARB_buffer_storage = true;
    public boolean GL_ARB_clear_texture = true;
    public boolean GL_ARB_compute_shader = true;
    public boolean GL_ARB_direct_state_access = false;
    public boolean GL_ARB_draw_buffers_blend = false;
    public boolean GL_ARB_multi_draw_indirect = false;
    public boolean GL_ARB_sampler_objects = true;
    public boolean GL_ARB_shader_image_load_store = true;
    public boolean GL_ARB_shader_storage_buffer_object = true;
    public boolean GL_ARB_stencil_texturing = false;
    public boolean GL_ARB_tessellation_shader = false;
    public boolean GL_ARB_texture_storage = false;

    public boolean GL_EXT_direct_state_access = false;
    public boolean GL_EXT_gpu_shader4 = true;
    public boolean GL_EXT_shader_image_load_store = true;

    public boolean GL_NVX_gpu_memory_info = false;
    public boolean GL_ATI_meminfo = false;

    public ContextCapabilities() {
        if ("lwjgl3".equals(System.getProperty("glsm.stubs.capabilities"))) copyFromCurrentContext();
    }

    private void copyFromCurrentContext() {
        final GLCapabilities caps = GL.getCapabilities();
        for (Field field : ContextCapabilities.class.getFields()) {
            try {
                field.setBoolean(this, GLCapabilities.class.getField(field.getName()).getBoolean(caps));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("LWJGL3 GLCapabilities has no " + field.getName(), e);
            }
        }
    }
}
