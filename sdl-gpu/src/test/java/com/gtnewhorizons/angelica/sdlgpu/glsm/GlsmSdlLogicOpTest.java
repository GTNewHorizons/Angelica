package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlLogicOpTest extends GlSuite {

    private static final String FRAGMENT = """
        layout(location = 0) out vec4 color0;
        layout(location = 1) out vec4 color1;
        layout(location = 2) out uvec4 color2;
        void main() {
            color0 = vec4(51.0, 153.0, 230.0, 128.0) / 255.0;
            color1 = vec4(0.2, 0.4, 0.8, 1.0);
            color2 = uvec4(7u, 11u, 13u, 17u);
        }
        """;

    @Test
    void signedAndIntegerAttachmentsAreDrawnWithoutTheOp() {
        final int bytes = tex.target(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE);
        final int signed = tex.target(GL31.GL_RGBA8_SNORM, TARGET_SIZE, TARGET_SIZE);
        final int integers = tex.texture(GL30.GL_RGBA8UI, TARGET_SIZE, TARGET_SIZE, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE);
        tex.fbo(GL30.GL_FRAMEBUFFER);
        Tex.attachAll(bytes, signed, integers);
        Tex.clear(Tex.rgba(0x3C, 0xA5, 0xF0, 0x5A));
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, FRAGMENT));
        GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
        GLSMBlend.glLogicOp(GL11.GL_XOR);
        draw.fill();
        Tex.assertAll(Tex.rgba(0x0F, 0x3C, 0x16, 0xDA), Tex.rgbaOf(bytes, 0, TARGET_SIZE, TARGET_SIZE), "RGBA8");
        GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT1);
        assertArrayEquals(new float[] {0.2f, 0.4f, 0.8f, 1f}, Tex.readFloats(9, 9, 1, 1), 1e-2f, "RGBA8_SNORM");
        GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT2);
        assertArrayEquals(new byte[] {7, 11, 13, 17}, Tex.read(9, 9, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, 4), "RGBA8UI");
    }
}
