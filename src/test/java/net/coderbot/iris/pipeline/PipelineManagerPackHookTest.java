package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@GLCoreTest
class PipelineManagerPackHookTest {

    private final List<String> events = new ArrayList<>();
    private final RenderBackend original = BackendManager.RENDER_BACKEND;
    private final IrisShaderProvider savedProvider = IrisShaderProviderHolder.getProvider();
    private Object savedPackName, savedPack, savedMinecraft;
    private WorldRenderingPipeline next = mock(DeferredWorldRenderingPipeline.class);
    private final PipelineManager manager = new PipelineManager(dimension -> {
        events.add("create " + dimension);
        return next;
    });

    @BeforeEach
    void listen() {
        savedPackName = Reflect.getStatic(Iris.class, "currentPackName");
        savedPack = Reflect.getStatic(Iris.class, "currentPack");
        savedMinecraft = Reflect.getStatic(Minecraft.class, "theMinecraft");
        Reflect.setStatic(Minecraft.class, "theMinecraft", Reflect.allocate(Minecraft.class));
        Reflect.setStatic(Iris.class, "currentPackName", "pack");
        IrisShaderProviderHolder.setProvider(null);
        final RenderBackend backend = mock(RenderBackend.class, delegatesTo(original));
        doAnswer(call -> events.add("[" + call.getArgument(0) + "]")).when(backend).onShaderPackReloaded(anyString());
        Reflect.setStaticFinal(BackendManager.class, "RENDER_BACKEND", RenderBackend.class, backend);
    }

    @AfterEach
    void restore() {
        Reflect.setStaticFinal(BackendManager.class, "RENDER_BACKEND", RenderBackend.class, original);
        Reflect.setStatic(Iris.class, "currentPackName", savedPackName);
        Reflect.setStatic(Iris.class, "currentPack", savedPack);
        Reflect.setStatic(Iris.class, "fallback", false);
        Reflect.setStatic(Minecraft.class, "theMinecraft", savedMinecraft);
        ShaderLoadFailure.clear();
        IrisShaderProviderHolder.setProvider(savedProvider);
    }

    @Test
    void theBackendHearsOfEveryChangeOfThePacksPrograms() {
        manager.preparePipeline("Overworld");
        manager.preparePipeline("Overworld");
        assertEquals(List.of("create Overworld", "[pack]"), events);
        events.clear();
        manager.preparePipeline("Nether");
        assertEquals(List.of("[]", "create Nether", "[pack]"), events);
        events.clear();
        next = new FixedFunctionWorldRenderingPipeline();
        manager.destroyPipeline();
        manager.preparePipeline("Nether");
        assertEquals(List.of("[]", "create Nether", "[]"), events, "the pack is off or its terrain programs failed");
    }

    @Test
    void aPackIsAnnouncedBeforeItsFirstDrawAndTakenBackWhenItFails() {
        final ShaderPack pack = mock(ShaderPack.class);
        when(pack.getProgramSet(anyString())).thenReturn(mock(ProgramSet.class));
        Reflect.setStatic(Iris.class, "currentPack", pack);
        final PipelineManager real = Iris.getPipelineManager();
        final Object before = real.getPipelineNullable();
        try {
            real.preparePipeline("Overworld");
            assertEquals(List.of("[pack]", "[]"), events);
        } finally {
            real.destroyPipeline();
            Reflect.set(real, "pipeline", before);
        }
    }
}
