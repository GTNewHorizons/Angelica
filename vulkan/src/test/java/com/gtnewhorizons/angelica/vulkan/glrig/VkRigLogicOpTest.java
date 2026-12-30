package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.vulkan.VK10;

import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@VkGlRig
@Tag("vk-gl-rig-fallback")
class VkRigLogicOpTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int DST = rgba(0x3C, 0xA5, 0xF0, 0x5A);
    private static final int A = rgba(0x33, 0x99, 0xE6, 0x80);

    private Draw.Target target;

    @BeforeEach
    void setUp() {
        target = draw.target();
        Tex.clear(DST);
        GLSMBlend.glLogicOp(GL11.GL_XOR);
    }

    private static boolean isEmulated() {
        return !GlRig.device().caps().has(DeviceFeature.LOGIC_OP);
    }

    private void fill() {
        GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
        draw.fill();
        GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
    }

    private static void assertPixels(int expected, String what) {
        Tex.assertAll(expected, Tex.readRgba(0, 0, TARGET_SIZE, TARGET_SIZE), what);
    }

    @Test
    void aTargetThatTheDrawSamplesIsCombinedToo() {
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, "uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = texelFetch(tex, ivec2(gl_FragCoord.xy), 0).gbar; }\n"));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.color());
        fill();
        assertPixels(DST ^ Integer.rotateRight(DST, 8), "sampled");
    }

    @Test
    void aTargetThatCannotBeEmulatedIsDrawnWithoutItAndReported() {
        assumeTrue(isEmulated(), "the device's own logic op ignores float targets");
        tex.fbo(FBO);
        Tex.attach(FBO, C0, tex.texture(GL31.GL_RGBA8_SNORM, TARGET_SIZE, TARGET_SIZE, GL11.GL_RGBA, GL11.GL_BYTE, new int[TARGET_SIZE * TARGET_SIZE]));
        Tex.assertComplete();
        programs.color(A);
        Approximations.forget(Approximation.LOGIC_OP);
        fill();
        assertTrue(Approximations.reported(Approximation.LOGIC_OP));
        Tex.assertNear(1, (_, _) -> A, Tex.readRgba(3, 3, 1, 1), 1, "signed");
    }

    static Stream<Arguments> refusals() {
        return Stream.of(arguments(1, GL11.GL_NO_ERROR, GL30.GL_R8, 0xFF), arguments(1000, GL11.GL_OUT_OF_MEMORY, GL30.GL_RG8, 0xFFFF));
    }

    @ParameterizedTest(name = "refused: {0}")
    @MethodSource("refusals")
    void theDrawIsLeftOutWhenNoMemoryIsFreedForTheCopy(int refusals, int error, int format, int kept) {
        assumeTrue(isEmulated(), "the device has its own logic op");
        tex.fbo(FBO, C0, tex.target(format, TARGET_SIZE * 2, TARGET_SIZE * 2));
        Tex.clear(DST);
        programs.color(A);
        try (Faults none = Faults.noImages(refusals)) {
            GlState.assertError(error, this::fill, "no memory");
            assertTrue(none.asked() > 1);
        }
        if (error != GL11.GL_NO_ERROR) {
            assertPixels(DST & kept | 0xFF000000, "left out");
            fill();
        }
        assertPixels((DST ^ A) & kept | 0xFF000000, "drawn");
    }

    @Test
    void withoutMemoryForTheShaderTheDrawIsLeftOutAndTheNextOneTriesAgain() {
        assumeTrue(isEmulated(), "the device has its own logic op");
        programs.color(A);
        final Object modules = Reflect.get(Reflect.get(Reflect.get(GlRig.session(), "programs"), "linker"), "modules");
        final Object device = Reflect.get(modules, "device");
        final FakeDriver fake = new FakeDriver();
        fake.fail("CreateShaderModule", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        Reflect.set(modules, "device", fake.device());
        try {
            for (int i = 0; i < 2; i++) {
                GlState.assertError(GL11.GL_OUT_OF_MEMORY, this::fill, "no memory");
            }
        } finally {
            Reflect.set(modules, "device", device);
        }
        assertEquals(2, fake.take().size());
        assertPixels(DST, "left out");
        fill();
        assertPixels(DST ^ A, "the next draw");
    }
}
