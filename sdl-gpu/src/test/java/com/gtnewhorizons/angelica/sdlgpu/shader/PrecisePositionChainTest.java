package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class PrecisePositionChainTest {

    private static final String HEADER = """
        #version 460 core
        layout(std140, binding = 0) uniform U { mat4 proj; vec4 a; vec4 b; vec4 c; };
        layout(location = 0) in vec3 pos;
        layout(location = 0) out vec3 other;
        precise gl_Position;
        """;

    private static final String PRIVATE_GLOBAL = HEADER + """
        vec3 _p;
        void initP() { _p = pos * a.xyz + b.xyz; }
        vec4 getP() { return vec4(_p + c.xyz, 1.0); }
        void main() {
            initP();
            other = pos * b.xyz - c.xyz;
            gl_Position = proj * getP();
        }
        """;

    private static final String PRIVATE_GLOBAL_INLINED = HEADER + """
        void main() {
            vec3 p = pos * a.xyz + b.xyz;
            other = pos * b.xyz - c.xyz;
            gl_Position = proj * vec4(p + c.xyz, 1.0);
        }
        """;

    private static final String VALUE_PARAMETERS = HEADER + """
        vec4 xform(vec3 v, vec3 s) { return vec4(v * s + a.xyz, 1.0); }
        vec4 place() {
            vec3 q = pos * b.xyz;
            return xform(q - c.xyz, a.xyz * 2.0);
        }
        void main() {
            other = pos * c.xyz - b.xyz;
            gl_Position = proj * place();
        }
        """;

    private static final String VALUE_PARAMETERS_INLINED = HEADER + """
        void main() {
            vec3 q = pos * b.xyz;
            vec3 v = q - c.xyz;
            vec3 s = a.xyz * 2.0;
            other = pos * c.xyz - b.xyz;
            gl_Position = proj * vec4(v * s + a.xyz, 1.0);
        }
        """;

    private static final String OUT_PARAMETER = HEADER + """
        void xform(vec3 v, out vec4 r) { r = vec4(v * a.xyz + b.xyz, 1.0); }
        void main() {
            vec4 r;
            xform(pos * c.xyz, r);
            other = pos * a.xyz - c.xyz;
            gl_Position = proj * r;
        }
        """;

    private static final String OUT_PARAMETER_INLINED = HEADER + """
        void main() {
            vec3 v = pos * c.xyz;
            vec4 r = vec4(v * a.xyz + b.xyz, 1.0);
            other = pos * a.xyz - c.xyz;
            gl_Position = proj * r;
        }
        """;

    private static final String MAIN_ONLY = HEADER + """
        void main() {
            vec3 p = pos * a.xyz + b.xyz;
            other = pos * b.xyz - c.xyz;
            gl_Position = proj * vec4(p, 1.0);
        }
        """;

    private static final String EXT_INST = HEADER + """
        vec3 snap(vec3 v) { return floor(v * a.xyz); }
        void main() {
            other = pos * b.xyz - c.xyz;
            gl_Position = proj * vec4(snap(pos) + b.xyz, 1.0);
        }
        """;

    private static final String EXT_INST_INLINED = HEADER + """
        void main() {
            precise vec3 t = pos * a.xyz;
            other = pos * b.xyz - c.xyz;
            gl_Position = proj * vec4(floor(t) + b.xyz, 1.0);
        }
        """;

    private static final String OTHER_BUILTINS = HEADER + """
        vec4 getP() { return vec4(pos * a.xyz + b.xyz, 1.0); }
        void main() {
            other = pos * b.xyz - c.xyz;
            gl_PointSize = pos.x * a.w + b.w;
            gl_ClipDistance[0] = pos.y * c.w - a.w;
            gl_Position = proj * getP();
        }
        """;

    private static final String OTHER_BUILTINS_INLINED = HEADER + """
        void main() {
            other = pos * b.xyz - c.xyz;
            gl_PointSize = pos.x * a.w + b.w;
            gl_ClipDistance[0] = pos.y * c.w - a.w;
            gl_Position = proj * vec4(pos * a.xyz + b.xyz, 1.0);
        }
        """;

    private static final String DYNAMIC_EXTRACT = HEADER + """
        float pick(vec3 s) { return (pos * s)[int(c.w)]; }
        void main() {
            other = pos * b.xyz - c.xyz;
            gl_Position = proj * vec4(pos.xy, pick(a.xyz) + b.x, 1.0);
        }
        """;

    private static final String DYNAMIC_EXTRACT_INLINED = HEADER + """
        void main() {
            precise vec3 t = pos * a.xyz;
            other = pos * b.xyz - c.xyz;
            gl_Position = proj * vec4(pos.xy, t[int(c.w)] + b.x, 1.0);
        }
        """;

    static Stream<Arguments> rows() {
        return Stream.of(
            Arguments.of("privateGlobalAcrossHelpers", PRIVATE_GLOBAL, PRIVATE_GLOBAL_INLINED, false),
            Arguments.of("valueParameters", VALUE_PARAMETERS, VALUE_PARAMETERS_INLINED, false),
            Arguments.of("outParameter", OUT_PARAMETER, OUT_PARAMETER_INLINED, false),
            Arguments.of("chainInMainIsIdentity", MAIN_ONLY, MAIN_ONLY, true),
            Arguments.of("glslStd450InHelper", EXT_INST, EXT_INST_INLINED, false),
            Arguments.of("otherPerVertexMembersDoNotSeed", OTHER_BUILTINS, OTHER_BUILTINS_INLINED, false),
            Arguments.of("dynamicIndexOfRvalueVector", DYNAMIC_EXTRACT, DYNAMIC_EXTRACT_INLINED, false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void marksWhatPreciseMarksOnceInlined(String name, String helperSource, String inlinedSource, boolean identity) {
        final ByteBuffer inlined = compile(name + "_inlined", inlinedSource);
        final ByteBuffer helper = compile(name, helperSource);
        final int expected = noContractionCount(inlined);
        final int before = noContractionCount(helper);
        final ByteBuffer out = PrecisePositionChain.apply(helper);
        try {
            assertTrue(expected > 0, "the reference must carry NoContraction");
            assertEquals(expected, noContractionCount(out), "NoContraction ids: inlined reference " + expected + ", helper before pass " + before);
            if (identity) assertSame(helper, out, "nothing new to mark must return the input buffer");
            else assertNotSame(helper, out, "new marks must come back in a new buffer");
        } finally {
            MemoryUtil.memFree(inlined);
            MemoryUtil.memFree(out);
        }
    }

    static Stream<Arguments> helperSources() {
        return rows().map(row -> Arguments.of(row.get()[0], row.get()[1]));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("helperSources")
    void secondApplicationAddsNothing(String name, String helperSource) {
        final ByteBuffer once = PrecisePositionChain.apply(compile(name, helperSource));
        final int count = noContractionCount(once);
        final ByteBuffer twice = PrecisePositionChain.apply(once);
        try {
            assertEquals(count, noContractionCount(twice), "a second application must add no NoContraction");
            assertSame(once, twice, "a second application must return its input");
        } finally {
            MemoryUtil.memFree(twice);
        }
    }

    private static ByteBuffer compile(String name, String source) {
        final SpirvCompiler.Result r = SpirvCompiler.compile(source, Shaderc.shaderc_vertex_shader, name + ".vert", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(r.spirv(), r.error());
        return r.spirv();
    }

    private static int noContractionCount(ByteBuffer spirv) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final PointerBuffer pCtx = stack.pointers(0);
            if (Spvc.spvc_context_create(pCtx) != Spvc.SPVC_SUCCESS) fail("spvc_context_create");
            final long ctx = pCtx.get(0);
            try {
                final IntBuffer words = spirv.asIntBuffer();
                final PointerBuffer pIR = stack.pointers(0);
                if (Spvc.spvc_context_parse_spirv(ctx, words, words.remaining(), pIR) != Spvc.SPVC_SUCCESS) fail("parse_spirv");
                final PointerBuffer pComp = stack.pointers(0);
                if (Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_NONE, pIR.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pComp) != Spvc.SPVC_SUCCESS) fail("create_compiler");
                final long comp = pComp.get(0);
                final int bound = Spvc.spvc_compiler_get_current_id_bound(comp);
                int count = 0;
                for (int id = 1; id < bound; id++) {
                    if (Spvc.spvc_compiler_has_decoration(comp, id, Spv.SpvDecorationNoContraction)) count++;
                }
                return count;
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        }
    }
}
