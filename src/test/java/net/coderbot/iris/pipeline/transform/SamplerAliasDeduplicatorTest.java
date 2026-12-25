package net.coderbot.iris.pipeline.transform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.taumc.glsl.Transformer;

import java.util.EnumMap;
import java.util.Map;
import java.util.stream.Stream;

import static net.coderbot.iris.pipeline.transform.TransformTestSupport.format;
import static net.coderbot.iris.pipeline.transform.TransformTestSupport.occurrences;
import static net.coderbot.iris.pipeline.transform.TransformTestSupport.parse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplerAliasDeduplicatorTest {

    private static String transformFragment(String src) {
        final Transformer t = parse(src);
        final Map<PatchShaderType, Transformer> trees = new EnumMap<>(PatchShaderType.class);
        trees.put(PatchShaderType.FRAGMENT, t);
        SamplerAliasDeduplicator.transformGrouped(trees, null);
        return format(t);
    }

    static Stream<Arguments> presentAbsentCases() {
        return Stream.of(
            Arguments.of("only alias declared",
                "#version 330 core\n" +
                "uniform sampler2D gtexture;\n" +
                "out vec4 fragColor;\n" +
                "void main() { fragColor = texture(gtexture, vec2(0.5)); }\n",
                "uniform sampler2D tex", "gtexture"),
            Arguments.of("no match",
                "#version 330 core\n" +
                "uniform sampler2D somethingElse;\n" +
                "out vec4 fragColor;\n" +
                "void main() { fragColor = texture(somethingElse, vec2(0.5)); }\n",
                "uniform sampler2D somethingElse", "uniform sampler2D tex")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("presentAbsentCases")
    void presentAndAbsent(String label, String src, String present, String absent) {
        String out = transformFragment(src);
        assertTrue(out.contains(present), out);
        assertFalse(out.contains(absent), out);
    }

    static Stream<Arguments> bothDeclaredCases() {
        return Stream.of(
            Arguments.of("tex group", "tex", "gtexture"),
            Arguments.of("depth group", "depthtex0", "gdepthtex")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bothDeclaredCases")
    void bothDeclared_aliasDropped_canonicalKept(String label, String canonical, String alias) {
        String src =
            "#version 330 core\n" +
            "uniform sampler2D " + canonical + ";\n" +
            "uniform sampler2D " + alias + ";\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "    fragColor = texture(" + alias + ", vec2(0.5)) + texture(" + canonical + ", vec2(0.5));\n" +
            "}\n";

        String out = transformFragment(src);
        assertTrue(out.contains("uniform sampler2D " + canonical), "canonical declaration must remain");
        assertFalse(out.contains("uniform sampler2D " + alias), "alias declaration must be removed: " + out);
        assertFalse(out.contains(alias), "all references to alias must be rewritten: " + out);
        assertEquals(2, occurrences(out, "texture(" + canonical), "both references should now read from " + canonical);
    }

    @Test
    void crossStage_consistentCanonical() {
        String vs =
            "#version 330 core\n" +
            "uniform sampler2D gtexture;\n" +
            "void main() { gl_Position = vec4(texture(gtexture, vec2(0.0)).xyz, 1.0); }\n";
        String fs =
            "#version 330 core\n" +
            "uniform sampler2D tex;\n" +
            "uniform sampler2D gtexture;\n" +
            "out vec4 fragColor;\n" +
            "void main() { fragColor = texture(gtexture, vec2(0.5)) + texture(tex, vec2(0.5)); }\n";

        Transformer vt = parse(vs);
        Transformer ft = parse(fs);
        Map<PatchShaderType, Transformer> trees = new EnumMap<>(PatchShaderType.class);
        trees.put(PatchShaderType.VERTEX, vt);
        trees.put(PatchShaderType.FRAGMENT, ft);
        SamplerAliasDeduplicator.transformGrouped(trees, null);

        String voutS = format(vt);
        String foutS = format(ft);

        assertTrue(voutS.contains("uniform sampler2D tex"), "vertex must declare tex: " + voutS);
        assertFalse(voutS.contains("gtexture"), "vertex must not reference alias: " + voutS);
        assertTrue(foutS.contains("uniform sampler2D tex"), "fragment must declare tex: " + foutS);
        assertFalse(foutS.contains("uniform sampler2D gtexture"), "fragment alias decl must be gone: " + foutS);
        assertFalse(foutS.contains("gtexture"), "fragment must not reference alias: " + foutS);

        String localOnly = shader("", "vec4 tex = vec4(uv, 0.0, 1.0); fragColor = tex;");
        Transformer vt2 = parse(vs);
        Transformer lt = parse(localOnly);
        SamplerAliasDeduplicator.transformGrouped(Map.of(PatchShaderType.VERTEX, vt2, PatchShaderType.FRAGMENT, lt), null);
        assertEquals(voutS, format(vt2), "a local in another stage must not block the fold");
        assertEquals(format(parse(localOnly)), format(lt));
    }

    private static String shader(String declarations, String body) {
        return "#version 330 core\nin vec2 uv;\nout vec4 fragColor;\n" + declarations + "\nvoid main() { " + body + " }\n";
    }

    private static Arguments unchanged(String label, String src) {
        return Arguments.of(label, src, src);
    }

    static Stream<Arguments> localNameCases() {
        return Stream.of(
            Arguments.of("sampler read after local tex",
                shader("uniform sampler2D gtexture;", "vec4 tex = texture(gtexture, uv); fragColor = tex + texture(gtexture, uv);"),
                shader("uniform sampler2D tex;", "vec4 iris_local_tex = texture(tex, uv); fragColor = iris_local_tex + texture(tex, uv);")),
            Arguments.of("local depthtex0",
                shader("uniform sampler2D gdepthtex;", "float depthtex0 = texture(gdepthtex, uv).r; fragColor = vec4(depthtex0);"),
                shader("uniform sampler2D depthtex0;", "float iris_local_depthtex0 = texture(depthtex0, uv).r; fragColor = vec4(iris_local_depthtex0);")),
            Arguments.of("local dhDepthTex0",
                shader("uniform sampler2D dhDepthTex;", "float dhDepthTex0 = texture(dhDepthTex, uv).r; fragColor = vec4(dhDepthTex0);"),
                shader("uniform sampler2D dhDepthTex0;", "float iris_local_dhDepthTex0 = texture(dhDepthTex0, uv).r; fragColor = vec4(iris_local_dhDepthTex0);")),
            Arguments.of("both samplers, local tex",
                shader("uniform sampler2D tex; uniform sampler2D gtexture;", "vec4 tex = texture(tex, uv); fragColor = tex + texture(gtexture, uv);"),
                shader("uniform sampler2D tex;", "vec4 iris_local_tex = texture(tex, uv); fragColor = iris_local_tex + texture(tex, uv);")),
            Arguments.of("local tex in inner block",
                shader("uniform sampler2D tex; uniform sampler2D gtexture;", "{ vec4 tex = vec4(uv, 0.0, 1.0); fragColor = tex + texture(gtexture, uv); } fragColor += texture(gtexture, uv);"),
                shader("uniform sampler2D tex;", "{ vec4 iris_local_tex = vec4(uv, 0.0, 1.0); fragColor = iris_local_tex + texture(tex, uv); } fragColor += texture(tex, uv);")),
            Arguments.of("local named like the alias",
                shader("uniform sampler2D tex; uniform sampler2D gtexture;", "vec4 gtexture = texture(gtexture, uv); fragColor = gtexture + texture(tex, uv);"),
                shader("uniform sampler2D tex;", "vec4 iris_local_gtexture = texture(tex, uv); fragColor = iris_local_gtexture + texture(tex, uv);")),
            Arguments.of("struct member named tex",
                shader("struct S { vec4 tex; }; uniform sampler2D gtexture;", "S s = S(vec4(1.0)); vec4 tex = texture(gtexture, uv); fragColor = s.tex + tex;"),
                shader("struct S { vec4 tex; }; uniform sampler2D tex;", "S s = S(vec4(1.0)); vec4 iris_local_tex = texture(tex, uv); fragColor = s.tex + iris_local_tex;")),
            Arguments.of("parameter named tex",
                shader("uniform sampler2D gtexture; vec4 read(vec2 tex) { return texture(gtexture, tex); }", "fragColor = read(uv);"),
                shader("uniform sampler2D tex; vec4 read(vec2 iris_local_tex) { return texture(tex, iris_local_tex); }", "fragColor = read(uv);")),
            unchanged("function named tex",
                shader("uniform sampler2D gtexture; vec4 tex(vec2 p) { return vec4(p, 0.0, 1.0); }", "fragColor = tex(uv) + texture(gtexture, uv);")),
            unchanged("local gtexture without alias sampler",
                shader("uniform sampler2D tex;", "vec4 gtexture = texture(tex, uv); fragColor = gtexture;")),
            unchanged("local tex without alias sampler",
                shader("uniform sampler2D tex;", "vec4 tex = texture(tex, uv); fragColor = tex;"))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("localNameCases")
    void localNames(String label, String src, String expected) {
        assertEquals(format(parse(expected)), transformFragment(src));
    }

    @Test
    void packCustomSamplerIsNotAnAlias() {
        String src =
            "#version 330 core\n" +
            "uniform sampler2D tex;\n" +
            "uniform sampler2D textureAtlas;\n" +
            "out vec4 fragColor;\n" +
            "void main() { fragColor = texture(textureAtlas, vec2(0.5)) + texture(tex, vec2(0.5)); }\n";

        String out = transformFragment(src);
        assertTrue(out.contains("uniform sampler2D textureAtlas"), "a pack-defined sampler keeps its own binding: " + out);
        assertTrue(out.contains("texture(textureAtlas"), "its reads must not be redirected to tex: " + out);
    }
}
