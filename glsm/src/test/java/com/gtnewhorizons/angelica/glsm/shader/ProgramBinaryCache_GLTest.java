package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class ProgramBinaryCache_GLTest {

    @Test
    void aFullCompileWritesEachProgramOnce() {
        assumeTrue(RenderSystem.supportsProgramBinary());
        final int program = GlTestSupport.link(GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, GlTestSupport.TRIVIAL_FS));
        ProgramBinaryCache.usePack("pack");
        ProgramBinaryCache.beginFullCompile();
        try {
            ProgramBinaryCache.save(ProgramBinaryCache.key().stage(GL20.GL_FRAGMENT_SHADER, "same"), program);
            ProgramBinaryCache.save(ProgramBinaryCache.key().stage(GL20.GL_FRAGMENT_SHADER, "same"), program);
            ProgramBinaryCache.save(ProgramBinaryCache.key().stage(GL20.GL_FRAGMENT_SHADER, "other"), program);
            final List<?> writes = Reflect.getStatic(ProgramBinaryCache.class, "fullCompileWrites");
            assertEquals(2, writes.size());
        } finally {
            ProgramBinaryCache.finishFullCompile(null);
            ProgramBinaryCache.usePack(null);
            GLSMPrograms.glDeleteProgram(program);
        }
    }
}
