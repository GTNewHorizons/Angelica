package net.coderbot.iris.shaderpack.option;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import kroppeb.stareval.function.FunctionReturn;
import kroppeb.stareval.function.Type;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.include.IncludeProcessor;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.coderbot.iris.uniforms.custom.cached.CachedUniform;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealtimeSettingsTest {
    private static final AbsolutePackPath FINAL = AbsolutePackPath.fromAbsolutePath("/final.fsh");

    private static final String SOURCE = String.join("\n",
        "#version 330 core",
        "#extension GL_ARB_explicit_attrib_location : enable",
        "#define FLOAT_OPT 0.5 // [0.25 0.5 1.0]",
        "#define INT_OPT 2 // [1 2 3]",
        "#define BOOL_OPT true // [true false]",
        "#define HYBRID 2 // [0 1 2 3 4]",
        "#define MACRO_OPT 1 // [1 2]",
        "#define DERIVED (MACRO_OPT * 2)",
        "#define UNUSED_OPT 1.0 // [1.0 2.0]",
        "#define TOGGLE",
        "const float sunPathRotation = 0.0; // [0.0 10.0]",
        "#define BAD_TYPE 1 // [1 2]",
        "#define INT_WITH_FLOAT_VALUES 1 // [1 1.5]",
        "#define UNSUPPORTED_COND 1 // [0 1]",
        "#define FLOAT_COMPARED 1 // [1 2]",
        "#define PROPS_COMPARED 1 // [1 2]",
        "#if HYBRID > 1 && HYBRID != 4",
        "#define HYBRID_ON",
        "#endif",
        "#if DERIVED == 2",
        "#endif",
        "#ifdef TOGGLE",
        "#endif",
        "#if UNSUPPORTED_COND",
        "#endif",
        "#if FLOAT_COMPARED > 0",
        "#endif",
        "#define CHAIN_OPT 1 // [1 2]",
        "#define CHAIN_A CHAIN_OPT",
        "#define CHAIN_B CHAIN_A",
        "#if CHAIN_B > 1",
        "#endif",
        "#define BLOCK_COMPARED 1 // [1 2]",
        "out vec4 color;",
        "void main() {",
        "#ifdef HYBRID_ON",
        "    color = vec4(FLOAT_OPT, float(INT_OPT + HYBRID + MACRO_OPT + PROPS_COMPARED), BOOL_OPT ? 1.0 : 0.0, sunPathRotation);",
        "#endif",
        "}",
        "");

    private static final String REALTIME_PROPERTIES = String.join("\n",
        "FLOAT_OPT=float",
        "INT_OPT=int",
        "BOOL_OPT=bool",
        "HYBRID=int",
        "MACRO_OPT=int",
        "UNUSED_OPT=float",
        "TOGGLE=bool",
        "sunPathRotation=float",
        "BAD_TYPE=vec3",
        "INT_WITH_FLOAT_VALUES=int",
        "UNSUPPORTED_COND=int",
        "FLOAT_COMPARED=float",
        "PROPS_COMPARED=float",
        "CHAIN_OPT=int",
        "BLOCK_COMPARED=int",
        "");

    private static final String SHADERS_PROPERTIES = "#if PROPS_COMPARED == 1\nsunPathRotation = 1.0\n#endif\n";
    private static final String BLOCK_PROPERTIES = "# 08/33/58 - Cyan-blue\n#if BLOCK_COMPARED == 1\nblock.1=stone\n#endif\n";

    @TempDir
    Path dir;

    private ShaderPackOptions load(String packName, String source, String realtimeProperties) throws IOException {
        final Path root = Files.createDirectories(dir.resolve(packName).resolve("shaders"));
        Files.writeString(root.resolve("final.fsh"), source);
        final Properties properties = new Properties();
        properties.load(new StringReader(realtimeProperties));
        return new ShaderPackOptions(new IncludeGraph(root, ImmutableList.of(FINAL)), Map.of(), properties, Map.of("shaders.properties", SHADERS_PROPERTIES, "block.properties", BLOCK_PROPERTIES));
    }

    private static String sourceOf(ShaderPackOptions options) {
        return String.join("\n", new IncludeProcessor(options.getIncludes()).getIncludedFile(FINAL)) + "\n";
    }

    private static String preprocess(ShaderPackOptions options) {
        return JcppProcessor.glslPreprocessSource(sourceOf(options), List.of(), options.getRealtimeSettings());
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "FLOAT_OPT, true, float, vec4(settingsUniform_FLOAT_OPT,",
        "INT_OPT, true, int, float(settingsUniform_INT_OPT +",
        "BOOL_OPT, true, bool, settingsUniform_BOOL_OPT ?",
        "HYBRID, true, int, (2 + settingsUniform_HYBRID)",
        "UNUSED_OPT, true, -, -",
        "MACRO_OPT, false, -, -",
        "TOGGLE, false, -, -",
        "sunPathRotation, false, -, -",
        "BAD_TYPE, false, -, -",
        "INT_WITH_FLOAT_VALUES, false, -, -",
        "UNSUPPORTED_COND, false, -, -",
        "FLOAT_COMPARED, false, -, -",
        "PROPS_COMPARED, false, -, -",
        "CHAIN_OPT, false, -, -",
        "BLOCK_COMPARED, true, -, -",
    })
    void classifiesOptionAndDeclaresOnlyUsedUniformsAfterExtensions(String name, boolean realtime, String glslType, String use) throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final String output = preprocess(options);
        final String uniform = RealtimeSettings.uniformName(name);

        assertEquals(realtime, options.getRealtimeSettings().isRealtime(name));
        if (glslType == null) {
            assertFalse(output.contains(uniform), output);
            return;
        }
        final String declaration = "uniform " + glslType + " " + uniform + ";\n";
        final int declared = output.indexOf(declaration);
        assertEquals(declared, output.lastIndexOf(declaration), output);
        assertTrue(declared > output.indexOf("#extension GL_ARB_explicit_attrib_location"), output);
        assertTrue(declared < output.indexOf("out vec4 color;"), output);
        assertTrue(output.indexOf(use) > output.indexOf("out vec4 color;"), output);
    }

    @ParameterizedTest
    @CsvSource({
        "FLOAT_OPT, 1.0, true",
        "HYBRID, 2, true",
        "HYBRID, 3, true",
        "HYBRID, 1, false",
        "HYBRID, 4, false",
        "MACRO_OPT, 2, false",
        "BLOCK_COMPARED, 2, false",
    })
    void canApplyLiveOnlyWhenEveryComparisonKeepsItsResult(String name, String value, boolean live) throws IOException {
        assertEquals(live, load("pack", SOURCE, REALTIME_PROPERTIES).getRealtimeSettings().canApplyLive(name, value));
    }

    @ParameterizedTest
    @CsvSource({
        "FLOAT_OPT, 0.25, 0.25",
        "INT_OPT, 3, 3",
        "BOOL_OPT, true, true",
        "BOOL_OPT, false, false",
        "HYBRID, 2, 0",
        "HYBRID, 3, 1",
        "HYBRID, 0, -2",
    })
    void setParsesValueIntoUniformAndOptionValues(String name, String value, String uniformValue) throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final RealtimeSettings settings = options.getRealtimeSettings();

        assertTrue(settings.set(name, value));
        assertEquals(value, options.getOptionValues().getStringValueOrDefault(name));

        final CustomUniformFixedInputUniformsHolder.Builder builder = new CustomUniformFixedInputUniformsHolder.Builder();
        settings.registerUniforms(builder);
        final CustomUniformFixedInputUniformsHolder holder = builder.build();
        holder.updateAll();
        final CachedUniform uniform = holder.getUniform(RealtimeSettings.uniformName(name));
        final FunctionReturn ret = new FunctionReturn();
        uniform.writeTo(ret);
        final Type type = uniform.getType();
        assertEquals(uniformValue, type == Type.Float ? String.valueOf(ret.floatReturn) : type == Type.Int ? String.valueOf(ret.intReturn) : String.valueOf(ret.booleanReturn));
    }

    @ParameterizedTest
    @CsvSource({"FLOAT_OPT, x", "INT_OPT, 1.5", "BOOL_OPT, 1", "MACRO_OPT, 2"})
    void setRejectsInvalidValueOrNonRealtimeOption(String name, String value) throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final String before = options.getOptionValues().getStringValueOrDefault(name);

        assertFalse(options.getRealtimeSettings().set(name, value));
        assertEquals(before, options.getOptionValues().getStringValueOrDefault(name));
    }

    @Test
    void aLiveChangeIsReportedForOneUpdate() throws IOException {
        final RealtimeSettings settings = load("pack", SOURCE, REALTIME_PROPERTIES).getRealtimeSettings();
        final CustomUniformFixedInputUniformsHolder.Builder builder = new CustomUniformFixedInputUniformsHolder.Builder();
        settings.registerUniforms(builder);
        final CachedUniform uniform = builder.build().getUniform("isChangingRealtimeSetting");
        final FunctionReturn ret = new FunctionReturn();

        for (boolean change : new boolean[] {false, true, false}) {
            if (change) assertTrue(settings.applyLive("FLOAT_OPT", "1.0"));
            uniform.update();
            uniform.writeTo(ret);
            assertEquals(change, ret.booleanReturn);
        }
    }

    @Test
    void customUniformsFollowRealtimeValues() throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final RealtimeSettings settings = options.getRealtimeSettings();
        final CustomUniforms uniforms = new ShaderProperties("uniform.float.probe = FLOAT_OPT * 2.0\n", options, List.of()).getCustomUniforms().build(settings::registerUniforms);
        final FunctionReturn ret = new FunctionReturn();

        uniforms.update();
        ((CachedUniform) uniforms.getVariable("probe")).writeTo(ret);
        assertEquals(1.0f, ret.floatReturn);

        assertTrue(settings.set("FLOAT_OPT", "1.0"));
        uniforms.update();
        ((CachedUniform) uniforms.getVariable("probe")).writeTo(ret);
        assertEquals(2.0f, ret.floatReturn);
    }

    @Test
    void preprocessedCacheKeyChangesWithDeclaredType() throws Exception {
        final String source = "#version 330 core\n#define X 1 // [1 2]\nout vec4 color;\nvoid main() { color = vec4(float(X)); }\n";
        final ShaderPackOptions asFloat = load("float", source, "X=float\n");
        final ShaderPackOptions asInt = load("int", source, "X=int\n");
        assertEquals(sourceOf(asFloat), sourceOf(asInt));

        final byte[] hash = {1, 2, 3, 4};
        final AtomicInteger misses = new AtomicInteger();
        final Supplier<String> supplier = () -> {
            misses.incrementAndGet();
            return sourceOf(asFloat);
        };
        ShaderDiskCache.configure(dir.resolve("cache"), "t");
        try {
            final String first = JcppProcessor.glslPreprocessSource(hash, supplier, List.of(), asFloat.getRealtimeSettings());
            final String hit = JcppProcessor.glslPreprocessSource(hash, supplier, List.of(), asFloat.getRealtimeSettings());
            final String retyped = JcppProcessor.glslPreprocessSource(hash, supplier, List.of(), asInt.getRealtimeSettings());

            assertEquals(first, hit);
            assertTrue(first.contains("uniform float settingsUniform_X;\n"), first);
            assertTrue(retyped.contains("uniform int settingsUniform_X;\n"), retyped);
            assertEquals(2, misses.get());
        } finally {
            Reflect.setStatic(ShaderDiskCache.class, "root", null);
        }
    }
}
