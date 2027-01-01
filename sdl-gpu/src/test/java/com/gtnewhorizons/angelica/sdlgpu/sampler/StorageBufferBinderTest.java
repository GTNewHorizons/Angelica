package com.gtnewhorizons.angelica.sdlgpu.sampler;

import java.lang.reflect.InvocationTargetException;
import java.util.List;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StorageBufferBinderTest {

    @Test
    void bindStage_emptySlotsIsNoOp() {
        final ShaderManager.ProgramObject prog = new ShaderManager.ProgramObject();
        prog.linked = true;
        prog.sdl(ShaderType.FRAGMENT).bindingMap = ShaderManager.GraphicsBindingMap.EMPTY;

        final ContextState st = new ContextState();
        st.boundProgram = 1;

        final StorageBufferBinder binder = new StorageBufferBinder(null, null);
        assertDoesNotThrow(() -> invokeBindStage(binder, st, prog, ShaderType.FRAGMENT));
        assertEquals(0, st.lastFragStorageBufProgram);
    }

    @Test
    void bindStage_rejectsOverCapDeclaration() {
        final int[] tooMany = new int[ContextState.MAX_STORAGE_BUFFERS_PER_STAGE + 1];
        final ShaderManager.ProgramObject prog = new ShaderManager.ProgramObject();
        prog.linked = true;
        prog.sdl(ShaderType.FRAGMENT).bindingMap = new ShaderManager.GraphicsBindingMap(new int[0], new int[0], tooMany, -1, 0);

        final ContextState st = new ContextState();
        st.boundProgram = 1;

        final StorageBufferBinder binder = new StorageBufferBinder(null, null);
        assertThrows(InvocationTargetException.class, () -> invokeBindStage(binder, st, prog, ShaderType.FRAGMENT));
    }

    @Test
    void bufferTextureSlotResolvesThroughSamplerUnitToTheAttachedBuffer() {
        assertEquals(ContextState.MAX_INDEXED_BUFFERS, GlslVulkanPreprocess.TBO_SLOT_BASE, "buffer-texture slots must start right after the indexed SSBO bindings");
        final int texture = 41;
        final int buffer = 77;
        final int unit = 15;
        final ResourceManager resources = SdlTestRig.resourceManager();
        resources.setTextureBufferStore(texture, buffer, GL30.GL_R32UI);

        final ShaderManager.ProgramObject prog = new ShaderManager.ProgramObject();
        prog.vertex.applyBufferTextures(List.of("u_Other", "u_VertexData"));
        prog.collectBufferTextureNames();
        prog.setBufferTextureUnit("u_VertexData", unit);
        final ContextState st = new ContextState();
        st.boundBufferTextures[unit] = texture;
        st.boundSsboByIndex[3] = 5;

        assertEquals(buffer, StorageBufferBinder.glBufferForSlot(resources, st, prog.vertex.bufferTextureUnits, GlslVulkanPreprocess.TBO_SLOT_BASE + 1), "slot k=1 reads the buffer attached to the texture on u_VertexData's unit");
        assertEquals(0, StorageBufferBinder.glBufferForSlot(resources, st, prog.vertex.bufferTextureUnits, GlslVulkanPreprocess.TBO_SLOT_BASE), "u_Other defaults to unit 0, which has no buffer texture");
        assertEquals(0, StorageBufferBinder.glBufferForSlot(resources, st, prog.fragment.bufferTextureUnits, GlslVulkanPreprocess.TBO_SLOT_BASE + 1), "the fragment stage declares no buffer textures");
        assertEquals(5, StorageBufferBinder.glBufferForSlot(resources, st, prog.vertex.bufferTextureUnits, 3), "indexed SSBO slots are unchanged");
    }

    private static void invokeBindStage(StorageBufferBinder binder, ContextState st, ShaderManager.ProgramObject prog, ShaderType stage) throws Exception {
        final var m = StorageBufferBinder.class.getDeclaredMethod("bindStage", long.class, ContextState.class, ShaderManager.ProgramObject.class, ShaderType.class);
        m.setAccessible(true);
        m.invoke(binder, 0xDEADBEEFL, st, prog, stage);
    }
}
