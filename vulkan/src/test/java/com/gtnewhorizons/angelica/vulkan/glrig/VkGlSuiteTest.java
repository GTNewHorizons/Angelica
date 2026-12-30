package com.gtnewhorizons.angelica.vulkan.glrig;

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
import com.gtnewhorizons.angelica.glsm.suite.TextureCopySuite;
import com.gtnewhorizons.angelica.glsm.suite.TextureSuite;
import com.gtnewhorizons.angelica.glsm.suite.VertexInputSuite;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;

@VkGlRig
class VkGlSuiteTest {

    @Nested class Blit extends BlitSuite {}
    @Nested class Buffer extends BufferSuite {}
    @Nested class Clear extends ClearSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class Compute extends ComputeSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class Draws extends DrawSuite {}
    @Nested class ExtendedAttrib extends ExtendedAttribSuite {}
    @Nested class Ffp extends FfpSuite {}
    @Nested class Framebuffer extends FramebufferSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class LogicOp extends LogicOpSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class PrimitiveRestart extends PrimitiveRestartSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class Program extends ProgramSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class Query extends QuerySuite {}
    @Nested class Readback extends ReadbackSuite {}
    @Nested class Sampler extends SamplerSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class State extends StateSuite {}
    @Nested @Tag("vk-gl-rig-fallback") class Texture extends TextureSuite {}
    @Nested class TextureCopy extends TextureCopySuite {}
    @Nested @Tag("vk-gl-rig-fallback") class VertexInput extends VertexInputSuite {}
}
