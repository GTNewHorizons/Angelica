package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanCapabilityNames;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;

import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@VkGlRig
@Tag("vk-gl-rig-fallback")
class BackendAnswersTest extends GlSuite {

    private static final int UNKNOWN = 0xDEAD;

    private static void assertHolds(String when, Drawable held, Drawable... others) throws Exception {
        for (Drawable other : others) {
            assertFalse(GLStateManager.isCurrent(other), when);
        }
        if (held == null) {
            assertThrows(IllegalStateException.class, GL::getCapabilities, when);
            return;
        }
        assertTrue(GLStateManager.isCurrent(held), when);
        assertEquals(new TreeSet<>(VulkanCapabilityNames.ALL), GlRigAccess.flags(GL.getCapabilities()), when);
    }

    @Test
    void theFlagsFollowTheContextOfAThread() throws Exception {
        assertNotNull(GL.getFunctionProvider());
        final Drawable display = Display.getDrawable();
        final Drawable own = ContextRig.shared("own");
        final Drawable other = ContextRig.shared("other");
        assertHolds("the main thread", display);
        Worker.run("other", () -> Worker.current(other, () -> assertHolds("another worker", other)));
        Worker.run("own", () -> {
            assertHolds("before", null, own);
            GLStateManager.makeCurrent(own);
            assertHolds("current", own, other, display);
            GLStateManager.releaseContext(other);
            assertHolds("after the release of a context it does not hold", own, other);
            GLStateManager.releaseContext(own);
            assertHolds("released", null, own);
        });
        assertHolds("the main thread afterwards", display);
    }

    private static Arguments unknown(String name, int error, Runnable call) {
        return arguments(name, error, call);
    }

    static Stream<Arguments> unknownNames() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int value = GL11.GL_INVALID_VALUE;
        return Stream.of(
            unknown("glGetInteger", enumeration, () -> GLSMQueries.glGetInteger(UNKNOWN)),
            unknown("glGetInteger of an index", enumeration, () -> GLSMQueries.glGetInteger(UNKNOWN, 0)),
            unknown("an index below 0", value, () -> GlRig.backend().getIntegerIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_COUNT, -1)),
            unknown("glGetString", enumeration, () -> assertNull(GlRig.backend().getString(UNKNOWN))),
            unknown("glGetStringi below 0", value, () -> GlRig.backend().getStringi(GL11.GL_EXTENSIONS, -1)),
            unknown("glClientWaitSync", value, () -> assertEquals(GL32.GL_WAIT_FAILED, GLSMBuffers.glClientWaitSync(UNKNOWN, 0, 0L))),
            unknown("glDeleteSync", value, () -> GLSMBuffers.glDeleteSync(UNKNOWN)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unknownNames")
    void aNameThatGlDoesNotHaveIsAnError(String name, int error, Runnable call) {
        GlState.assertError(error, call, name);
    }
}
