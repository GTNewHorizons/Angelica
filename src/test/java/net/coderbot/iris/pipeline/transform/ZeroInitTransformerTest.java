package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import org.antlr.v4.runtime.RuleContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZeroInitTransformerTest {

    private static int savedMaxGlsl;

    @BeforeAll
    static void initShaderTransformer() {
        ShaderTransformer.clearCache();
        savedMaxGlsl = TransformTestSupport.pinGlslVersion(460);
    }

    @AfterAll
    static void restoreCapabilities() {
        TransformTestSupport.restoreGlslVersion(savedMaxGlsl);
    }

    private static String shader(String globals, String body) {
        return "#version 460 core\n" + globals + "\nout vec4 fragColor;\nvoid main() {\n" + body + "\n}\n";
    }

    private static Arguments unchanged(String label, String src) {
        return Arguments.of(label, src, src);
    }

    static Stream<Arguments> zeroValues() {
        final String sky = "struct Sky { vec3 sunglow; vec3 tint; }; struct Surface { Sky sky; bool water; float depth; }; ";
        final String material = "struct Material { vec3 albedo; float rough; };";
        final String lights = "const int COUNT = 2; struct Lights { float weight[COUNT]; int count; }; ";
        return Stream.of(
            Arguments.of("global of its own struct with a nested struct and a bool",
                shader(sky + "Surface surface;", "surface.depth = 1.0;"),
                shader(sky + "Surface surface = Surface(Sky(vec3(0), vec3(0)), bool(0), float(0));", "surface.depth = 1.0;")),
            Arguments.of("local of a named struct",
                shader(material, "Material m; m.rough = 1.0;"),
                shader(material, "Material m = Material(vec3(0), float(0)); m.rough = 1.0;")),
            Arguments.of("struct with an array member sized by a const int",
                shader(lights + "Lights lights;", "fragColor = vec4(lights.weight[0]);"),
                shader(lights + "Lights lights = Lights(float[2](float(0), float(0)), int(0));", "fragColor = vec4(lights.weight[0]);")),
            Arguments.of("global numbers, one already set",
                shader("float a, b = 2.0, c;", "fragColor = vec4(a + b + c);"),
                shader("float a = float(0), b = 2.0, c = float(0);", "fragColor = vec4(a + b + c);")),
            Arguments.of("bool and double",
                shader("", "bool flag; double d;"),
                shader("", "bool flag = bool(0); double d = double(0);")),
            unchanged("standalone arrays in both spellings",
                shader("float g[3];", "float a[3]; float[3] b; vec3 c[2];")),
            unchanged("uniform, in, const and precise",
                shader("uniform vec4 tint; in vec2 uv;", "const float k = 2.0; precise float p;")),
            unchanged("struct without a name",
                shader("struct { float a; } anonymous;", "fragColor = vec4(anonymous.a);")),
            unchanged("struct type not declared in the source",
                shader("_VertInputs inputs;", "fragColor = vec4(1.0);")),
            unchanged("struct declared inside a function",
                shader("", "struct Pair { float a; vec2 b; } pair; fragColor = vec4(pair.a);")),
            unchanged("variable named like its struct",
                shader("struct S { float a; };", "S S, t;")),
            unchanged("parameter named like its struct",
                shader("struct faceData { float a; }; void read(faceData faceData) { faceData other; }", "fragColor = vec4(1.0);")),
            unchanged("variable named like a nested member's struct",
                shader("struct I { float a; }; struct O { I i; };", "float I = 1.0; O o;")),
            unchanged("local struct hiding a global one",
                shader("struct S { float a; };", "struct S { vec2 b; }; S s;")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("zeroValues")
    void zeroValues(String label, String src, String expected) {
        final Transformer t = TransformTestSupport.parse(src);
        ZeroInitTransformer.transform(t);
        assertEquals(TransformTestSupport.format(TransformTestSupport.parse(expected)), TransformTestSupport.format(t));
    }

    @Test
    void patchedShadersLeaveNoUnsetLocals() {
        TransformPatcher.clearCache();
        final Map<PatchShaderType, String> patched = TransformPatcher.patchComposite(PACK_SHAPED_VSH, null, PACK_SHAPED_FSH);

        for (Map.Entry<PatchShaderType, String> fixture : Map.of(PatchShaderType.VERTEX, "mat3tbn=mat3(0)", PatchShaderType.FRAGMENT, "vec3lighting=vec3(0)").entrySet()) {
            final String source = patched.get(fixture.getKey());
            assertNotNull(source, fixture.getKey() + " produced no output");
            assertTrue(TransformTestSupport.squash(source).contains(fixture.getValue()), source);

            final List<String> unset = GlslAstHelpers.collectAll(ShaderParser.parseShader(source).full(), GLSLParser.Declaration_statementContext.class).stream()
                .map(statement -> statement.declaration().init_declarator_list()).filter(Objects::nonNull)
                .flatMap(list -> ShaderIndex.declarators(list).stream()).filter(d -> d.initializer() == null).map(RuleContext::getText).toList();
            assertEquals(List.of(), unset, source);
        }
    }

    private static final String PACK_SHAPED_VSH = String.join("\n",
        "#version 330 core",
        "in vec4 iris_Vertex;",
        "in vec4 iris_Color;",
        "in vec2 mc_midTexCoord;",
        "out vec4 v_Color;",
        "out vec3 v_Accum;",
        "void main() {",
        "    vec4 accum;",
        "    mat3 tbn;",
        "    float depth;",
        "    ivec2 cell;",
        "    accum += iris_Color;",
        "    tbn[0] += vec3(mc_midTexCoord, 0.0);",
        "    depth += iris_Vertex.z;",
        "    cell += ivec2(1);",
        "    v_Color = accum + vec4(float(cell.x));",
        "    v_Accum = tbn[0] * depth;",
        "    gl_Position = iris_Vertex;",
        "}",
        "");

    private static final String PACK_SHAPED_FSH = String.join("\n",
        "#version 330 core",
        "in vec4 v_Color;",
        "in vec3 v_Accum;",
        "uniform sampler2D tex;",
        "void main() {",
        "    vec3 lighting;",
        "    vec2 uv;",
        "    uint bits;",
        "    lighting += v_Accum;",
        "    uv += v_Color.xy;",
        "    bits += 1u;",
        "    gl_FragColor = vec4(lighting + texture(tex, uv).rgb, float(bits));",
        "}",
        "");
}
