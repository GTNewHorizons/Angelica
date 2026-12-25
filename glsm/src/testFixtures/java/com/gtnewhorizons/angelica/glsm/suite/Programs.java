package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

public final class Programs {

    private static final int[] STAGES = {
        GL20.GL_VERTEX_SHADER, GL40.GL_TESS_CONTROL_SHADER, GL40.GL_TESS_EVALUATION_SHADER, GL32.GL_GEOMETRY_SHADER, GL20.GL_FRAGMENT_SHADER};

    private static final String COLOR_FS = "uniform vec4 u_color;\nout vec4 color;\nvoid main() { color = u_color; }\n";

    private final IntArrayList programs = new IntArrayList();

    void delete() {
        if (programs.isEmpty()) return;
        GLSMPrograms.glUseProgram(0);
        for (int i = 0; i < programs.size(); i++) GLSMPrograms.glDeleteProgram(programs.getInt(i));
        programs.clear();
    }

    public int own(int program) {
        programs.add(program);
        return program;
    }

    public int link(String vertex, String fragment) {
        return link(vertex, null, null, null, fragment);
    }

    public int link(String vertex, String geometry, String fragment) {
        return link(vertex, null, null, geometry, fragment);
    }

    public int link(String vertex, String tessControl, String tessEvaluation, String geometry, String fragment) {
        final String[] sources = {vertex, tessControl, tessEvaluation, geometry, fragment};
        final IntArrayList shaders = new IntArrayList();
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] != null) shaders.add(GlTestSupport.compile(STAGES[i], versioned(tessControl == null && tessEvaluation == null ? 330 : 400, sources[i])));
        }
        return own(GlTestSupport.link(shaders.toIntArray()));
    }

    public int compute(String source) {
        return own(GlTestSupport.link(GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, versioned(430, source))));
    }

    private static String versioned(int version, String source) {
        return source.startsWith("#version") ? source : "#version " + version + " core\n" + source;
    }

    public int color(int rgba) {
        final int program = link(Draw.POSITION_VS, COLOR_FS);
        GLSMPrograms.glUseProgram(program);
        uniform(program, "u_color", rgba);
        return program;
    }

    public static void uniform(int program, String name, int rgba) {
        GLSMPrograms.glUniform4f(location(program, name), (rgba & 0xFF) / 255f, (rgba >>> 8 & 0xFF) / 255f, (rgba >>> 16 & 0xFF) / 255f, (rgba >>> 24) / 255f);
    }

    public static int location(int program, String name) {
        return GLSMPrograms.glGetUniformLocation(program, name);
    }

    public static void dispatch(int program, int x, int y, int z) {
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glDispatchCompute(x, y, z);
    }
}
