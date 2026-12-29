package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.lwjgl.opengl.GLContext;

import static org.junit.jupiter.api.Assertions.assertTrue;

@GLCoreTest
class GlSuiteTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "CI", matches = ".+")
    void theContextOfCiSkipsNoRow() {
        assertTrue(GLContext.getCapabilities().OpenGL45, "the context has to be 4.5 or newer");
    }

    @Nested class Blit extends BlitSuite {}
    @Nested class Buffer extends BufferSuite {}
    @Nested class Clear extends ClearSuite {}
    @Nested class Compute extends ComputeSuite {}
    @Nested class Draws extends DrawSuite {}
    @Nested class ExtendedAttrib extends ExtendedAttribSuite {}
    @Nested class Ffp extends FfpSuite {}
    @Nested class Framebuffer extends FramebufferSuite {}
    @Nested class LogicOp extends LogicOpSuite {}
    @Nested class PrimitiveRestart extends PrimitiveRestartSuite {}
    @Nested class Program extends ProgramSuite {}
    @Nested class Query extends QuerySuite {}
    @Nested class Readback extends ReadbackSuite {}
    @Nested class Sampler extends SamplerSuite {}
    @Nested class State extends StateSuite {}
    @Nested class Tessellation extends TessellationSuite {}
    @Nested class Texture extends TextureSuite {}
    @Nested class TextureCopy extends TextureCopySuite {}
    @Nested class VertexInput extends VertexInputSuite {}
}
