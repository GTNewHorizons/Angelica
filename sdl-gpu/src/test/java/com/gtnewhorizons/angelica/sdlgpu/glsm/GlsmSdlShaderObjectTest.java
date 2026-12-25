package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the SPIR-V compiler refuses and OpenGL drivers accept, or the other way round. */
@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlShaderObjectTest extends GlSuite {

    private static final String GREEN = "out vec4 color;\nvoid main() { color = vec4(0.0, 1.0, 0.0, 1.0); }\n";

    private Draw.Target target;

    @BeforeEach
    void setUp() {
        target = draw.target();
        Tex.clear(Tex.rgba(0, 0, 0, 255));
    }

    private static String vertex(int version, String declarations, String body) {
        return "#version " + version + " core\n" + declarations + "\n" + Draw.COVER_VS.replace("{ ", "{ " + body + " ");
    }

    private static String fragment(int version, String declarations, String added) {
        return "#version " + version + " core\n" + declarations + "\nout vec4 color;\nvoid main() { color = vec4(0.0, 1.0, 0.0, 1.0) + " + added + "; }\n";
    }

    private void assertGreen(String what) {
        Tex.assertAll(Tex.GREEN, target.read(), what);
    }

    static Stream<Arguments> unwrittenInputs() {
        return Stream.of(
            Arguments.of("variable", 330, "in vec4 lost;", "lost"),
            Arguments.of("beside a written one", 330, "in vec4 lost, kept;", "lost + kept - vec4(1.0, 0.0, 0.0, 0.0)"),
            Arguments.of("arrays and structs", 330, "const int N = 2; struct S { vec2 a[N]; ivec2 b; }; in vec4 lost[N]; flat in S s;", "lost[1] + vec4(s.a[1], vec2(s.b))"),
            Arguments.of("interpolated by a function", 400, "in vec4 lost;", "interpolateAtCentroid(lost)"),
            Arguments.of("beside a default", 330, "uniform vec4 tint = vec4(0.0, 0.5, 0.0, 0.0);\nin vec4 lost;", "tint - vec4(0.0, 0.5, 0.0, 0.0) + lost"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unwrittenInputs")
    void inputsNoStageWritesReadZeroBefore420(String name, int version, String declarations, String added) {
        final int program = programs.link(vertex(330, "out vec4 kept;", "kept = vec4(1.0, 0.0, 0.0, 0.0);"), fragment(version, declarations, added));
        draw.cover(program);
        assertGreen("drawn");
        Tex.clear(Tex.rgba(0, 0, 0, 255));
        GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
        GLSMBlend.glLogicOp(GL11.GL_OR);
        draw.cover(program);
        assertGreen("in the shader of a logic op");
    }

    @ParameterizedTest
    @ValueSource(strings = {"120", "420 compatibility"})
    void legacyVaryingsNobodyWritesReadZeroAtEveryVersion(String version) {
        GLSMPrograms.glUseProgram(programs.link("#version " + version + "\nvoid main() { gl_TexCoord[0] = vec4(0.0); gl_Position = ftransform(); }\n",
            "#version " + version + "\nvoid main() { gl_FragColor = vec4(0.0, 1.0, 0.0, 1.0) + gl_TexCoord[0] + gl_TexCoord[1]; }\n"));
        Draw.fixedQuad(-1, -1, 1, 1, 0, Tex.RED);
        assertGreen("drawn");
    }

    @Test
    void legacyColorAndFogNobodyWritesReadZeroAt420() {
        draw.cover(programs.link("#version 420 core\n" + Draw.COVER_VS, "#version 420 compatibility\nvoid main() { gl_FragColor = vec4(0.0, 1.0, 0.0, 1.0) + gl_Color + vec4(gl_FogFragCoord); }\n"));
        assertGreen("drawn");
    }

    @ParameterizedTest
    @CsvSource({"120, 330", "420 compatibility, 420"})
    void legacySourceKeepsItsVersionFrom330(String declared, String expected) {
        final int shader = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version " + declared + "\nvarying vec4 v;\nuniform sampler2D sampler;\nvoid main() { gl_FragColor = texture2D(sampler, v.xy); }\n");
        final String source = GLSMPrograms.glGetShaderSource(shader, 65536);
        GLSMPrograms.glDeleteShader(shader);
        assertTrue(source.startsWith("#version " + expected + " core\n"), source);
    }

    static Stream<Arguments> linkErrors() {
        final String unmatched = "fragment shader input 'lost' has no matching output in the previous stage";
        final String block = "input block 'Lost' is not an output of the previous stage";
        return Stream.of(
            Arguments.of("read from 4.20", vertex(420, "", ""), fragment(420, "in vec4 lost;", "lost"), unmatched),
            Arguments.of("the fragment shader's version is the higher one", vertex(330, "", ""), fragment(420, "in vec4 lost;", "lost"), unmatched),
            Arguments.of("the vertex shader's version is the higher one", vertex(420, "", ""), fragment(330, "in vec4 lost;", "lost"), unmatched),
            Arguments.of("another location", vertex(420, "layout(location = 1) out vec4 found;", "found = vec4(0.0);"), fragment(420, "layout(location = 2) in vec4 lost;", "lost"), unmatched),
            Arguments.of("a location only the input declares", vertex(420, "out vec4 found;", "found = vec4(0.0);"), fragment(420, "layout(location = 0) in vec4 lost;", "lost"), unmatched),
            Arguments.of("a block at 3.30", vertex(330, "", ""), fragment(330, "in Lost { vec4 a; } lost;", "lost.a"), block),
            Arguments.of("a block at another location", vertex(440, "layout(location = 0) out Found { vec4 a; } found;", "found.a = vec4(0.0);"), fragment(440, "layout(location = 1) in Lost { vec4 a; } lost;", "lost.a"), block),
            Arguments.of("a higher version in a comment", vertex(330, "", ""), "// ported from #version 430\n" + fragment(330, "in vec4 lost;", "lost"), ""),
            Arguments.of("not read", vertex(420, "", ""), fragment(420, "in vec4 lost; in Lost { vec4 a; } block;", "vec4(0.0)"), ""),
            Arguments.of("declared by the vertex shader without a write", vertex(420, "out vec4 lost;", ""), fragment(420, "in vec4 lost;", "lost"), ""));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("linkErrors")
    void readInputsNeedAnOutputFrom420(String name, String vertex, String fragment, String expected) {
        final int program = programs.own(GLSMPrograms.glCreateProgram());
        for (int i = 0; i < 2; i++) {
            final int shader = GlTestSupport.compile(i == 0 ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER, i == 0 ? vertex : fragment);
            GLSMPrograms.glAttachShader(program, shader);
            GLSMPrograms.glDeleteShader(shader);
        }
        GLSMPrograms.glLinkProgram(program);
        assertEquals(expected, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE ? "" : GLSMPrograms.glGetProgramInfoLog(program, 4096));
    }

    @Test
    void aFragmentOnlyProgramMayReadItsOwnInputs() {
        GLSMPrograms.glUseProgram(programs.own(GlTestSupport.link(GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, fragment(420, "in vec4 own; layout(location = 4) in vec4 placed;", "own + placed")))));
        Draw.fixedQuad(-1, -1, 1, 1, 0, Tex.RED);
        assertGreen("drawn");
    }

    @Test
    void depthIsRemappedWhenTheVertexShaderReturnsEarly() {
        GLSMDepthStencilAlpha.glClearDepth(0.25);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_GREATER);
        draw.cover(programs.link(Draw.COVER_VS.replace("; }", "; if (gl_VertexID < 3) return; gl_Position = vec4(0.0); }"), GREEN));
        assertGreen("depth 0.5 against 0.25");
    }
}
