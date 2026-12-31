package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;

import static com.gtnewhorizons.angelica.glsm.suite.Programs.location;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class GlProgramTest extends GlSuite {

    private static float value(int program, int location) {
        final FloatBuffer out = BufferUtils.createFloatBuffer(1);
        GLSMPrograms.glGetUniform(program, location, out);
        return out.get(0);
    }

    private int floatProgram() {
        return GlTestSupport.program("#version 330 core\n" + Draw.COVER_VS, "#version 330 core\nuniform float k;\nout vec4 color;\nvoid main() { color = vec4(k); }\n");
    }

    @Test
    void uniformsGoToTheProgramThatTheBackendUses() {
        final int current = programs.own(floatProgram());
        final int direct = programs.own(floatProgram());
        final int location = location(direct, "k");
        GLSMPrograms.glUseProgram(current);
        GlRig.backend().useProgram(direct);
        GLSMPrograms.glUniform1f(location, 3f);
        assertEquals(3f, value(direct, location));
        assertEquals(0f, value(current, location(current, "k")));
        GlRig.backend().useProgram(0);
        GlState.assertError(GL11.GL_INVALID_OPERATION, () -> GLSMPrograms.glUniform1f(location, 1f), "no program");
    }

    @Test
    void aDeletedProgramLivesUntilTheLastContextLeavesIt() throws InterruptedException {
        final int program = floatProgram();
        final Drawable other = ContextRig.shared("other");
        GLSMPrograms.glUseProgram(program);
        Worker.run("uses it", () -> Worker.current(other, () -> GLSMPrograms.glUseProgram(program)));
        GLSMPrograms.glDeleteProgram(program);
        GLSMPrograms.glUseProgram(0);
        GlRig.backend().useProgram(0);
        assertTrue(GLSMPrograms.glIsProgram(program), "the other context has it");
        GlRig.nextFrame();
        GLSMPrograms.glDeleteProgram(GLSMPrograms.glCreateProgram());
        assertFalse(GLSMPrograms.glIsProgram(program), "the other context is retired");
    }

    @Test
    void aContextThatComesBackHasItsProgramUnlessThatWasDeleted() throws InterruptedException {
        final int program = floatProgram();
        final int location = location(program, "k");
        final Drawable other = ContextRig.shared("other");
        Worker.run("uses it", () -> Worker.current(other, () -> GLSMPrograms.glUseProgram(program)));
        for (int expected : new int[] {GL11.GL_NO_ERROR, GL11.GL_INVALID_OPERATION}) {
            GlRig.nextFrame();
            if (expected != GL11.GL_NO_ERROR) GLSMPrograms.glDeleteProgram(program);
            Worker.run("comes back", () -> Worker.current(other, () -> GlState.assertError(expected, () -> GLSMPrograms.glUniform1f(location, 2f), "a uniform of the program it had")));
        }
    }
}
