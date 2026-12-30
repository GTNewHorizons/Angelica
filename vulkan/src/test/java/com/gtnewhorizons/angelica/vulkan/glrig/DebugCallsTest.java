package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.vulkan.debug.DebugNames;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL43;
import org.lwjgl.vulkan.VK10;

import java.util.List;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static org.junit.jupiter.api.Assertions.assertEquals;

@VkGlRig
class DebugCallsTest extends GlSuite {

    private static final int APPLICATION = GL43.GL_DEBUG_SOURCE_APPLICATION;
    private static final int BUFFER = GL43.GL_BUFFER;

    @Test
    void aToolSeesTheLabelOnTheVulkanObject() {
        final int buffer = buf.empty(64);
        final int texture = tex.target(GL11.GL_RGBA8, 4, 4);
        final FakeDriver tool = new FakeDriver();
        DebugNames.enable(tool.device());
        try {
            GLSMDraws.glObjectLabel(BUFFER, buffer, "vertices");
            GLSMDraws.glObjectLabel(GL11.GL_TEXTURE, texture, "atlas");
            for (int kind : new int[] {BUFFER, GL11.GL_TEXTURE, GL43.GL_PROGRAM, GL43.GL_SHADER}) {
                GLSMDraws.glObjectLabel(kind, 1_000_000, "no object");
            }
            GlState.takeError();
        } finally {
            DebugNames.enable(GlRig.device().handle());
        }
        assertEquals(List.of(
            "SetDebugUtilsObjectNameEXT " + VK10.VK_OBJECT_TYPE_BUFFER + " " + GlRigAccess.version(GlRig.session(), buffer).handle() + " vertices",
            "SetDebugUtilsObjectNameEXT " + VK10.VK_OBJECT_TYPE_IMAGE + " " + GlRigAccess.image(GlRig.session(), texture).handle() + " atlas"), tool.take());
    }

    @Test
    void groupsSpanCommandBuffersAndRenderPasses() {
        final Draw.Target target = draw.target();
        GLSMDraws.glPushDebugGroup(APPLICATION, 0, "outer");
        Tex.clear(BLUE);
        Draw.fixedQuad(-1, -1, 1, 1, 0, RED);
        GLSMDraws.glPushDebugGroup(APPLICATION, 0, "inside a render pass");
        GLSMDraws.glFlush();
        Draw.fixedQuad(-1, -1, 1, 1, 0, GREEN);
        GLSMDraws.glPopDebugGroup();
        GLSMDraws.glPopDebugGroup();
        Tex.assertAll(GREEN, target.read(), "drawn in the group");
    }

    private static int depth() {
        return GLSMQueries.glGetInteger(GL43.GL_DEBUG_GROUP_STACK_DEPTH);
    }

    @Test
    void aBalancedPushAndPopWithoutAContextRaiseNoErrorAndLeaveTheDepth() throws Exception {
        GLSMDraws.glPushDebugGroup(APPLICATION, 0, "outer");
        Worker.run("no context", () -> {
            GLSMDraws.glPushDebugGroup(APPLICATION, 0, "worker");
            GLSMDraws.glPopDebugGroup();
        });
        assertEquals(2, depth());
        GLSMDraws.glPopDebugGroup();
        assertEquals(1, depth());
    }
}
