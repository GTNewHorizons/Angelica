package net.coderbot.iris.postprocess;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.gtnewhorizons.angelica.glsm.FirstDraws;
import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.profiling.SlowDraws.EarlyDraw;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.framebuffer.ViewportData;
import net.coderbot.iris.gl.image.ImageBinding;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.profiler.Profiler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@GLCoreTest
class CompositeMipmapGLTest {
    private static final int RED = 0xFF0000FF;
    private static final int GREEN = 0xFF00FF00;

    private RenderTarget target;
    private Minecraft previous;
    private CompositeRenderer renderer;

    @BeforeEach
    void setUp() {
        target = RenderTarget.builder().setDimensions(4, 4).build();
        previous = Minecraft.getMinecraft();
        final Minecraft minecraft = mock(Minecraft.class);
        when(minecraft.getFramebuffer()).thenReturn(mock(Framebuffer.class));
        Reflect.set(minecraft, "mcProfiler", new Profiler());
        Reflect.setStatic(Minecraft.class, "theMinecraft", minecraft);
        final RenderTargets targets = Reflect.allocate(RenderTargets.class);
        Reflect.set(targets, "targets", new RenderTarget[] {target});
        renderer = Reflect.allocate(CompositeRenderer.class);
        Reflect.set(renderer, "renderTargets", targets);
        Reflect.set(renderer, "passes", ImmutableList.of());
        fill(target, RED);
    }

    @AfterEach
    void tearDown() {
        Reflect.setStatic(Minecraft.class, "theMinecraft", previous);
        target.destroy();
    }

    @Test
    void renderAllRegeneratesMipmapsOfTargetsWrittenOutsideComposite() {
        target.setupMipmapping(false);
        assertEquals(RED, readLevelOne(target));

        fill(target, GREEN);
        renderer.renderAll();
        target.setupMipmapping(false);
        assertEquals(GREEN, readLevelOne(target));
    }

    @ParameterizedTest
    @CsvSource({"1, false, true", "0, true, true", "0, false, false"})
    void passWritingOutsideItsDrawBuffersDirtiesEveryTarget(int images, boolean preRaster, boolean regenerates) throws ClassNotFoundException {
        final Program program = ProgramBuilder.begin("writer", "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }", null,
            "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(0.0); }", ImmutableSet.of()).build();
        if (images > 0) Reflect.set(program.getImages(), "imageBindings", ImmutableList.of(mock(ImageBinding.class)));
        final CustomUniforms uniforms = mock(CustomUniforms.class);
        doAnswer(call -> { fill(target, GREEN); return null; }).when(uniforms).push(program);
        Reflect.set(renderer, "customUniforms", uniforms);
        final Object pass = Reflect.allocate(Class.forName(CompositeRenderer.class.getName() + "$Pass"));
        Reflect.set(pass, "name", "writer");
        Reflect.set(pass, "program", program);
        Reflect.set(pass, "preRasterCompute", preRaster ? Reflect.allocate(ComputeProgram.class) : null);
        Reflect.set(pass, "computes", new ComputeProgram[0]);
        Reflect.set(pass, "drawBuffers", new int[0]);
        Reflect.set(pass, "framebuffer", mock(GlFramebuffer.class));
        Reflect.set(pass, "stageReadsFromAlt", ImmutableSet.of());
        Reflect.set(pass, "mipmappedBuffers", ImmutableSet.of(0));
        Reflect.set(pass, "viewportScale", ViewportData.defaultValue());
        Reflect.set(renderer, "passes", ImmutableList.of(pass));

        renderer.renderAll();
        target.setupMipmapping(false);
        assertEquals(regenerates ? GREEN : RED, readLevelOne(target));
        program.destroy();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void theEarlyDrawIsTheStateTheQuadIsDrawnIn(boolean blended) {
        final Program program = ProgramBuilder.begin("early", "#version 330 core\nlayout(location = 0) in vec3 position;\nvoid main() { gl_Position = vec4(position, 1.0); }", null,
            "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(0.0); }", ImmutableSet.of()).build();
        final GlFramebuffer framebuffer = new GlFramebuffer();
        framebuffer.addColorAttachment(0, target.getMainTexture());
        final BlendModeOverride override = blended ? new BlendModeOverride(new BlendState(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE)) : null;
        final List<EarlyDraw> draws = new ArrayList<>();
        Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", true);
        SlowFrameLog.install(() -> true, () -> 3, false, states -> {});
        SlowFrameLog.recordDraws(true);
        try {
            FullScreenQuadRenderer.addEarlyDraw(draws, program, Map.of(PatchShaderType.FRAGMENT, "buffer Data { int x; };"), framebuffer, override);
            assertEquals(List.of(), draws, "it would change data of the pack");
            FullScreenQuadRenderer.addEarlyDraw(draws, program, Map.of(), framebuffer, override);

            framebuffer.bind();
            GLSMBlend.disableBlend();
            FullScreenQuadRenderer.INSTANCE.begin();
            program.use();
            if (blended) override.apply();
            FullScreenQuadRenderer.INSTANCE.renderQuad();
            final FirstDraws drawn = Reflect.get(Reflect.getStatic(SlowFrameLog.class, "active"), "firstDraws");
            assertEquals(drawn.replayable(FirstDraws.THIS_FRAME), draws.stream().map(EarlyDraw::state).toList());
            draws.get(0).state().draw(program.getProgramId());
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", false);
            SlowFrameLog.recordDraws(false);
            Reflect.setStatic(SlowFrameLog.class, "active", null);
            if (blended) BlendModeOverride.restore();
            FullScreenQuadRenderer.end();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            framebuffer.destroy();
            program.destroy();
        }
    }

    private static void fill(RenderTarget target, int color) {
        final IntBuffer pixels = BufferUtils.createIntBuffer(16);
        while (pixels.hasRemaining()) pixels.put(color);
        pixels.flip();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.getMainTexture());
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 4, 4, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
    }

    private static int readLevelOne(RenderTarget target) {
        final IntBuffer pixels = BufferUtils.createIntBuffer(4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.getMainTexture());
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return pixels.get(0);
    }
}
