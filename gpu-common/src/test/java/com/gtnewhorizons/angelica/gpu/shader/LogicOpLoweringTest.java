package com.gtnewhorizons.angelica.gpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransformChain;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.IntBinaryOperator;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.MemoryUtil.memFree;

class LogicOpLoweringTest {

    private static final int OR_REVERSE = 13;
    private static final int XOR = 6;

    private static long key(int op, int... locClassPairs) {
        long k = op;
        for (int i = 0; i < locClassPairs.length; i += 2) k = LogicOpKey.withClass(k, locClassPairs[i], locClassPairs[i + 1]);
        return k;
    }

    private static String lower(String source, long key) {
        final String pre = SpirvCompiler.preprocess(ShaderTransformChain.run(source, GL20.GL_FRAGMENT_SHADER), Shaderc.shaderc_fragment_shader, "logicop.frag", SpirvCompiler.Options.vulkanForced460Core());
        assertNotNull(pre);
        return LogicOpLowering.lower(pre, key, 7);
    }

    private static List<String> compileAndReflectSamplers(String src) {
        final ByteBuffer spirv = compileOrFail(src, Shaderc.shaderc_fragment_shader);
        try {
            return SpirvReflector.reflectStage(spirv, ShaderType.FRAGMENT, 0).samplerNames();
        } finally {
            memFree(spirv);
        }
    }

    @Test
    void singleOutWithEarlyReturn() {
        final String out = lower("""
            #version 330 core
            uniform sampler2D tex;
            in vec2 uv;
            out vec4 color;
            void main() {
                color = texture(tex, uv);
                if (color.a < 0.1) return;
                color.rgb *= 0.5;
            }
            """, key(OR_REVERSE, 0, LogicOpKey.CLASS_RGBA8));
        assertTrue(out.contains("void angelica_logicOpMain()"), out);
        assertTrue(out.contains("#define ANGELICA_LOGIC_OP 13u"), out);
        assertTrue(out.contains("uniform sampler2D angelica_LogicOpDst0;"), out);
        assertTrue(out.contains("color = angelica_logicOp(color, angelica_LogicOpDst0, vec4(255.0, 255.0, 255.0, 255.0));"), out);
        assertEquals(List.of("tex", "angelica_LogicOpDst0"), compileAndReflectSamplers(out));
    }

    @Test
    void explicitLocationMrtSkipsPassthroughLocation() {
        final String out = lower("""
            #version 330 core
            layout(location = 2) out vec4 c;
            layout(location = 0) out vec4 a;
            layout(location = 1) out vec4 b;
            void main() { a = vec4(1.0); b = vec4(0.5); c = vec4(0.25); }
            """, key(XOR, 0, LogicOpKey.CLASS_RGBA8, 2, LogicOpKey.CLASS_R16));
        assertTrue(out.contains("a = angelica_logicOp(a, angelica_LogicOpDst0, vec4(255.0, 255.0, 255.0, 255.0));"), out);
        assertTrue(out.contains("c = angelica_logicOp(c, angelica_LogicOpDst2, vec4(65535.0, 0.0, 0.0, 0.0));"), out);
        assertFalse(out.contains("angelica_LogicOpDst1"), out);
        assertFalse(out.contains("b = angelica_logicOp"), out);
        assertEquals(List.of("angelica_LogicOpDst0", "angelica_LogicOpDst2"), compileAndReflectSamplers(out));
    }

    @Test
    void arrayOutExpandsToConsecutiveLocations() {
        final String out = lower("""
            #version 330 core
            #define N 3
            layout(location = 1) out vec4 fragData[N];
            void main() { fragData[0] = vec4(1.0); fragData[1] = vec4(0.0); fragData[2] = vec4(0.5); }
            """, key(OR_REVERSE, 1, LogicOpKey.CLASS_RGBA8, 3, LogicOpKey.CLASS_RGBA8));
        assertTrue(out.contains("fragData[0] = angelica_logicOp(fragData[0], angelica_LogicOpDst1,"), out);
        assertTrue(out.contains("fragData[2] = angelica_logicOp(fragData[2], angelica_LogicOpDst3,"), out);
        assertFalse(out.contains("fragData[1] = angelica_logicOp"), out);
        assertEquals(List.of("angelica_LogicOpDst1", "angelica_LogicOpDst3"), compileAndReflectSamplers(out));
    }

    @Test
    void narrowOutputIsWidenedAndNarrowed() {
        final String out = lower("""
            #version 330 core
            out float v;
            void main() { v = 0.5; }
            """, key(XOR, 0, LogicOpKey.CLASS_R8));
        assertTrue(out.contains("v = angelica_logicOp(vec4(v, 0.0, 0.0, 0.0), angelica_LogicOpDst0, vec4(255.0, 0.0, 0.0, 0.0)).x;"), out);
        assertEquals(List.of("angelica_LogicOpDst0"), compileAndReflectSamplers(out));
    }

    @Test
    void compatTransformedOutputWithDefaultUniforms() {
        final String out = lower("""
            #version 330 core
            layout (location = 0) out vec4 angelica_FragData0;
            uniform float angelica_currentAlphaTest;
            uniform sampler2D tex;
            uniform vec4 tint;
            in vec2 uv;
            void main() {
                angelica_FragData0 = texture(tex, uv) * tint;
                if (angelica_FragData0.a <= angelica_currentAlphaTest) discard;
            }
            """, key(OR_REVERSE, 0, LogicOpKey.CLASS_RGBA8));
        assertTrue(out.contains("angelica_FragData0 = angelica_logicOp(angelica_FragData0, angelica_LogicOpDst0,"), out);
        assertEquals(List.of("tex", "angelica_LogicOpDst0"), compileAndReflectSamplers(out));
    }

    @Test
    void ambiguousOutsThrow() {
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> lower("""
            #version 330 core
            out vec4 a;
            out vec4 b;
            void main() { a = vec4(1.0); b = vec4(0.0); }
            """, key(XOR, 0, LogicOpKey.CLASS_RGBA8)));
        assertTrue(e.getMessage().contains("program 7"), e.getMessage());
    }

    @Test
    void aNamedConstantInTheSourceIsALocation() {
        final String out = lower("#version 330 core\nconst int AT = 1;\nlayout(location = AT + 1) out vec4 a;\nvoid main() { a = vec4(1.0); }\n", key(XOR, 2, LogicOpKey.CLASS_RGBA8));
        assertEquals(List.of("angelica_LogicOpDst2"), compileAndReflectSamplers(out));
    }

    @Test
    void mesaOpMatchesTruthTable() {
        final IntBinaryOperator[] gl = {
            (s, d) -> 0,
            (s, d) -> s & d,
            (s, d) -> s & ~d,
            (s, d) -> s,
            (s, d) -> ~s & d,
            (s, d) -> d,
            (s, d) -> s ^ d,
            (s, d) -> s | d,
            (s, d) -> ~(s | d),
            (s, d) -> ~(s ^ d),
            (s, d) -> ~d,
            (s, d) -> s | ~d,
            (s, d) -> ~s,
            (s, d) -> ~s | d,
            (s, d) -> ~(s & d),
            (s, d) -> ~0,
        };
        for (int i = 0; i < 16; i++) {
            int mode = 0;
            for (int s = 0; s < 2; s++) {
                for (int d = 0; d < 2; d++) {
                    mode |= (gl[i].applyAsInt(s, d) & 1) << (2 * s + d);
                }
            }
            assertEquals(mode, LogicOpKey.mesaOp(GL11.GL_CLEAR + i), "GL opcode 0x" + Integer.toHexString(GL11.GL_CLEAR + i));
        }
        assertEquals(LogicOpKey.OP_COPY, LogicOpKey.mesaOp(GL11.GL_COPY));
        assertEquals(1, LogicOpKey.mesaOp(GL11.GL_NOR));
        assertEquals(2, LogicOpKey.mesaOp(GL11.GL_AND_INVERTED));
        assertEquals(4, LogicOpKey.mesaOp(GL11.GL_AND_REVERSE));
        assertEquals(8, LogicOpKey.mesaOp(GL11.GL_AND));
    }

    @Test
    void keyPacking() {
        final long k = key(OR_REVERSE, 0, 1, 7, 11);
        assertEquals(OR_REVERSE, LogicOpKey.opOf(k));
        assertEquals(1, LogicOpKey.classAt(k, 0));
        assertEquals(0, LogicOpKey.classAt(k, 3));
        assertEquals(11, LogicOpKey.classAt(k, 7));
    }
}
