package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;

import java.util.Arrays;
import java.util.function.DoubleFunction;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.WHITE_FS;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.hex;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class TessellationSuite extends DrawRows {

    private static final String PATCH_VS = "layout(location = 0) in vec2 a_pos;\nuniform float u_z;\nvoid main() { gl_Position = vec4(a_pos, u_z, 1.0); }\n";

    private static String control(String level) {
        return """
            layout(vertices = 3) out;
            uniform float u_level;
            patch out vec4 p_color;
            void main() {
                gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
                p_color = gl_PatchVerticesIn == 4 ? vec4(0.0, 1.0, 0.0, 1.0) : vec4(1.0, 0.0, 0.0, 1.0);
                gl_TessLevelOuter = float[4](%1$s, %1$s, %1$s, %1$s);
                gl_TessLevelInner = float[2](%1$s, %1$s);
            }
            """.formatted(level);
    }

    private static String evaluation(String order) {
        return """
            layout(triangles, equal_spacing, %s) in;
            flat out vec4 v_color;
            void main() {
                v_color = vec4(gl_TessCoord, 1.0);
                gl_Position = gl_TessCoord.x * gl_in[0].gl_Position + gl_TessCoord.y * gl_in[1].gl_Position + gl_TessCoord.z * gl_in[2].gl_Position;
            }
            """.formatted(order);
    }

    private void patches() {
        require(Need.TESSELLATION);
        target = draw.target();
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        draw.array(2, -0.75f, -0.75f, 0.75f, -0.75f, -0.75f, 0.75f);
    }

    private int[] patch(int program, int count) {
        Tex.clear(BLACK);
        GLSMPrograms.glUseProgram(program);
        GLSMDraws.glDrawArrays(GL40.GL_PATCHES, 0, count);
        return target.read();
    }

    private int tessellated(String control, String evaluation, String fragment) {
        return programs.link(PATCH_VS, control, evaluation, null, fragment);
    }

    private static long colors(int[] texels) {
        return Arrays.stream(texels).filter(texel -> texel != BLACK).distinct().count();
    }

    @Test
    void aPatchOfLevelOneCoversWhatItsTriangleCovers() {
        patches();
        final int[] patched = patch(tessellated(control("1.0"), evaluation("ccw"), WHITE_FS), 3);
        programs.color(WHITE);
        Tex.clear(BLACK);
        GLSMDraws.glDrawArrays(T, 0, 3);
        assertEquals(hex(WHITE), hex(patched[8 * TARGET_SIZE + 8]));
        assertArrayEquals(target.read(), patched);
    }

    private static Arguments level(String name, DoubleFunction<String> control, boolean outerSplits, boolean innerSplits) {
        return Arguments.of(name, control, outerSplits, innerSplits);
    }

    static Stream<Arguments> levels() {
        return Stream.of(
            level("constant", value -> control(Double.toString(value)), true, true),
            level("uniform", value -> control("u_level"), true, true),
            level("default", value -> null, true, true),
            level("default, only the outer ones", value -> null, true, false),
            level("default, only the inner ones", value -> null, false, true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("levels")
    void aHigherLevelSplitsThePatch(String name, DoubleFunction<String> control, boolean outerSplits, boolean innerSplits) {
        patches();
        final String corners = evaluation("ccw").replace("flat out", "out").replace("vec4(gl_TessCoord, 1.0)", "any(greaterThan(gl_TessCoord, vec3(0.9))) ? vec4(1.0) : vec4(1.0, 0.0, 0.0, 1.0)");
        for (int split = 0; split < 2; split++) {
            final float value = split == 0 ? 1f : 4f;
            final float outer = outerSplits ? value : 1f;
            final float inner = innerSplits ? value : 1f;
            final int program = tessellated(control.apply(value), corners, FLAT_FS.replace("flat in", "in"));
            GLSMPrograms.glUseProgram(program);
            GLSMPrograms.glUniform1f(Programs.location(program, "u_level"), value);
            GLSMDraws.glPatchParameterfv(GL40.GL_PATCH_DEFAULT_OUTER_LEVEL, new float[] {outer, outer, outer, outer});
            GLSMDraws.glPatchParameterfv(GL40.GL_PATCH_DEFAULT_INNER_LEVEL, new float[] {inner, inner, 0, 0});
            final long colors = colors(patch(program, 3));
            assertTrue(split == 0 ? colors == 1 : colors > 3, "level " + value + ": " + colors);
        }
        GLSMDraws.glPatchParameterfv(GL40.GL_PATCH_DEFAULT_OUTER_LEVEL, new float[] {1, 1, 1, 1});
        GLSMDraws.glPatchParameterfv(GL40.GL_PATCH_DEFAULT_INNER_LEVEL, new float[] {1, 1, 0, 0});
    }

    @Test
    void theStagesReadTheirOwnBlocksAndTheDepthIsMappedOnce() {
        patches();
        final int[] constant = patch(tessellated(control("4.0"), evaluation("ccw"), FLAT_FS), 3);
        final int program = programs.link(PATCH_VS.replace("uniform float u_z;", "layout(std140) uniform Moved { float b_z; };\nuniform float u_z;").replace("u_z, 1", "b_z + u_z, 1"),
            control("(b_level + u_level)").replace("uniform", "layout(std140) uniform Split { float b_level; };\nuniform"), evaluation("ccw"), null, FLAT_FS);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1f(Programs.location(program, "u_z"), 0.25f);
        GLSMPrograms.glUniform1f(Programs.location(program, "u_level"), 3f);
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Moved"), 1);
        GLSMPrograms.glUniformBlockBinding(program, GLSMPrograms.glGetUniformBlockIndex(program, "Split"), 2);
        buf.boundAt(GL31.GL_UNIFORM_BUFFER, 1, Buf.bits(0.25f, 0, 0, 0));
        buf.boundAt(GL31.GL_UNIFORM_BUFFER, 2, Buf.bits(1, 0, 0, 0));
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        assertArrayEquals(constant, patch(program, 3), "level 1 + 3");
        assertEquals(0.75f, Tex.readDepth(8, 8, 1, 1)[0], 1.0e-3f, "z = 0.25 + 0.25");
    }

    @Test
    void theOrderOfTheEvaluationShaderDecidesTheFace() {
        patches();
        GLSMEnable.glEnable(GL11.GL_CULL_FACE);
        final int cw = tessellated(control("1.0"), evaluation("cw"), WHITE_FS);
        assertTexel(WHITE, patch(tessellated(control("1.0"), evaluation("ccw"), WHITE_FS), 3), 8, 8, "ccw is a front face");
        assertTexel(BLACK, patch(cw, 3), 8, 8, "cw is a back face");
        GLSMRasterizer.glCullFace(GL11.GL_FRONT);
        assertTexel(WHITE, patch(cw, 3), 8, 8, "and is drawn");
    }

    @Test
    void thePatchSizeChangesBetweenTwoDraws() {
        patches();
        draw.array(2, -1, -1, 0, -1, -1, 0, 0.5f, 0.5f, 1, 1, 0, 1, 1, 0, 0.5f, 0.5f, -1, 1, -1, 0, 0, 1);
        final int program = tessellated(control("1.0"), evaluation("ccw").replace("flat out", "patch in vec4 p_color;\nflat out").replace("vec4(gl_TessCoord, 1.0)", "p_color"), FLAT_FS);
        Tex.clear(BLACK);
        GLSMPrograms.glUseProgram(program);
        GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 4);
        GLSMDraws.glDrawArrays(GL40.GL_PATCHES, 0, 8);
        GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 3);
        GLSMDraws.glDrawArrays(GL40.GL_PATCHES, 8, 3);
        final int[] texels = target.read();
        assertTexel(GREEN, texels, 1, 1, "first patch of four");
        assertTexel(GREEN, texels, TARGET_SIZE - 2, TARGET_SIZE - 2, "the second patch starts at vertex 4");
        assertTexel(RED, texels, 1, TARGET_SIZE - 2, "then a patch of three");
    }

    @Test
    void aQuadDomainCoversTheSquare() {
        patches();
        Tex.assertAll(WHITE, patch(tessellated(control("2.0"), "layout(quads) in;\nvoid main() { gl_Position = vec4(gl_TessCoord.xy * 2.0 - 1.0, 0.0, 1.0); }\n", WHITE_FS), 3), "quads");
    }
}
