package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.testutil.DefiningClassLoader;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GLSM_NoContextQueries_UnitTest {

    private static final String NO_CONTEXT = "no valid GL/render context";

    @Test
    void gettersAnswerBeforeAnyContextExisted() throws InterruptedException {
        TestThreads.run("glsm-never-had-context", () -> {
            final Class<?> queries = DefiningClassLoader.reload("com.gtnewhorizons.angelica.glsm.GLSMQueries", "com.gtnewhorizons.angelica.glsm.");
            assertEquals(NO_CONTEXT, queries.getMethod("glGetString", int.class).invoke(null, GL11.GL_RENDERER));
            assertEquals(NO_CONTEXT, queries.getMethod("glGetStringi", int.class, int.class).invoke(null, GL11.GL_EXTENSIONS, 0));
            assertEquals(GL11.GL_NO_ERROR, queries.getMethod("glGetError").invoke(null));
        });
    }
}
