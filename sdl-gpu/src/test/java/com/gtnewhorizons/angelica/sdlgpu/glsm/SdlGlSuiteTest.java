package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.suite.BlitSuite;
import com.gtnewhorizons.angelica.glsm.suite.BufferSuite;
import com.gtnewhorizons.angelica.glsm.suite.ClearSuite;
import com.gtnewhorizons.angelica.glsm.suite.ComputeSuite;
import com.gtnewhorizons.angelica.glsm.suite.DrawSuite;
import com.gtnewhorizons.angelica.glsm.suite.ExtendedAttribSuite;
import com.gtnewhorizons.angelica.glsm.suite.FfpSuite;
import com.gtnewhorizons.angelica.glsm.suite.FramebufferSuite;
import com.gtnewhorizons.angelica.glsm.suite.LogicOpSuite;
import com.gtnewhorizons.angelica.glsm.suite.PrimitiveRestartSuite;
import com.gtnewhorizons.angelica.glsm.suite.ProgramSuite;
import com.gtnewhorizons.angelica.glsm.suite.QuerySuite;
import com.gtnewhorizons.angelica.glsm.suite.ReadbackSuite;
import com.gtnewhorizons.angelica.glsm.suite.SamplerSuite;
import com.gtnewhorizons.angelica.glsm.suite.StateSuite;
import com.gtnewhorizons.angelica.glsm.suite.TessellationSuite;
import com.gtnewhorizons.angelica.glsm.suite.TextureCopySuite;
import com.gtnewhorizons.angelica.glsm.suite.TextureSuite;
import com.gtnewhorizons.angelica.glsm.suite.VertexInputSuite;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class SdlGlSuiteTest {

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
    @Nested @ExtendWith(GlsmSdlTransferThread.class) class TextureCopyWithTransferThread extends TextureCopySuite {}
    @Nested @ExtendWith(GlsmSdlTransferThread.class) class TextureWithTransferThread extends TextureSuite {}
    @Nested class VertexInput extends VertexInputSuite {}
}
