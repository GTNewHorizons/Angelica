package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.GlTestSupport.floats;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public abstract class SamplerSuite extends GlSuite {

    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int VOLUME = GL12.GL_TEXTURE_3D;
    private static final int LINES = GL30.GL_TEXTURE_1D_ARRAY;
    private static final int ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int CUBE = GL13.GL_TEXTURE_CUBE_MAP;
    private static final int FACE = GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int DXT1 = EXTTextureCompressionS3TC.GL_COMPRESSED_RGB_S3TC_DXT1_EXT;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int LINEAR = GL11.GL_LINEAR;
    private static final int MIN_FILTER = GL11.GL_TEXTURE_MIN_FILTER;
    private static final int MAG_FILTER = GL11.GL_TEXTURE_MAG_FILTER;
    private static final int WRAP_S = GL11.GL_TEXTURE_WRAP_S;
    private static final int ANISOTROPY = EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT;
    private static final String TEX = "uniform sampler2D tex;";
    private static final float STEP = 1f / 255f;

    private static void parameter(int target, int pname, int value) { GLSMTextures.glTexParameteri(target, pname, value); }

    private static void linear(int target) {
        parameter(target, MIN_FILTER, LINEAR);
        parameter(target, MAG_FILTER, LINEAR);
    }

    private void row() { tex.filled(RGBA8, 4, 1, Tex.texels(4, 1, (x, y) -> rgba(x * 60, 0, 0, 255))); }

    private float[] reds(double... places) {
        final StringBuilder list = new StringBuilder();
        for (double place : places) list.append(list.length() == 0 ? "" : ", ").append(place);
        final float[] texels = draw.fetch(places.length, TEX + "\nconst float S[" + places.length + "] = float[](" + list + ");", "texture(tex, vec2(S[i], 0.5))");
        final float[] out = new float[places.length];
        for (int i = 0; i < out.length; i++) out[i] = texels[i * 4] / (60 * STEP);
        return out;
    }

    static Stream<Arguments> wrapModes() {
        return Stream.of(
            Arguments.of("repeat", GL11.GL_REPEAT, 2, 2, 0), Arguments.of("mirrored repeat", GL14.GL_MIRRORED_REPEAT, 1, 1, 0),
            Arguments.of("clamp to edge", GL12.GL_CLAMP_TO_EDGE, 0, 3, 3), Arguments.of("clamp to border", GL13.GL_CLAMP_TO_BORDER, 0, 0, 0),
            Arguments.of("mirror clamp to edge", GL44.GL_MIRROR_CLAMP_TO_EDGE, 1, 3, 3));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wrapModes")
    void aWrapModeChoosesTheTexelOutsideTheTexture(String name, int mode, float below, float above, float farAbove) {
        if (mode == GL44.GL_MIRROR_CLAMP_TO_EDGE) require(Need.GL_45);
        row();
        parameter(T2D, WRAP_S, mode);
        assertArrayEquals(new float[] {below, above, farAbove, 2}, reds(-0.375, 1.625, 2.125, 0.625), 0.02f);
    }

    @ParameterizedTest(name = "{0}, {1}, {2}, {3}")
    @CsvSource({"0, 0, 0, 1", "1, 1, 1, 1", "0.9, 0.8, 0.7, 0.6"})
    void theBorderHasItsColor(float r, float g, float b, float a) {
        row();
        parameter(T2D, WRAP_S, GL13.GL_CLAMP_TO_BORDER);
        GLSMTextures.glTexParameter(T2D, GL11.GL_TEXTURE_BORDER_COLOR, floats(r, g, b, a));
        assertArrayEquals(new float[] {r, g, b, a}, draw.fetch(1, TEX, "texture(tex, vec2(-0.125, 0.5))"), 1.5f * STEP);
    }

    @Test
    void aSamplerObjectWinsOverTheTexture() {
        row();
        final int sampler = GLSMTextures.glGenSamplers();
        for (int pname : new int[] {MIN_FILTER, MAG_FILTER}) GLSMTextures.glSamplerParameteri(sampler, pname, GL11.GL_NEAREST);
        GLSMTextures.glSamplerParameteri(sampler, WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        assertEquals(2, reds(-0.375)[0], 0.02f, "the texture repeats");
        GLSMTextures.glBindSampler(0, sampler);
        assertEquals(0, reds(-0.375)[0], 0.02f, "the sampler clamps");
        GLSMTextures.glSamplerParameteri(sampler, WRAP_S, GL14.GL_MIRRORED_REPEAT);
        assertEquals(1, reds(-0.375)[0], 0.02f, "changed while it is bound");
        GLSMTextures.glDeleteSamplers(sampler);
        assertEquals(2, reds(-0.375)[0], 0.02f, "deleted while it is bound");
    }

    @Test
    void a32BitFloatTextureIsFiltered() {
        tex.texture(GL30.GL_R32F, 2, 1, GL11.GL_RED, GL11.GL_FLOAT, 0, Float.floatToRawIntBits(8));
        linear(T2D);
        assertEquals(3, draw.fetch(1, TEX, "texture(tex, vec2(0.4375, 0.5))")[0], 0.1f);
    }

    private void redAndGreenLevels() {
        tex.filled(RGBA8, 2, 2, RED, RED, RED, RED);
        Tex.image(T2D, 1, RGBA8, 1, 1, RGBA, UBYTE, GREEN);
        Tex.maxLevel(T2D, 1);
        parameter(T2D, MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
    }

    static Stream<Arguments> clamps() {
        return Stream.of(
            Arguments.of("minimum", GL12.GL_TEXTURE_MIN_LOD, 1, 0, 1), Arguments.of("maximum", GL12.GL_TEXTURE_MAX_LOD, 0, 1, 0),
            Arguments.of("maximum", GL12.GL_TEXTURE_MAX_LOD, 1, 1, 1), Arguments.of("base", GL12.GL_TEXTURE_BASE_LEVEL, 1, 0, 1),
            Arguments.of("bias", GL14.GL_TEXTURE_LOD_BIAS, 1, 0, 1));
    }

    @ParameterizedTest(name = "{0} {2} and level {3}")
    @MethodSource("clamps")
    void aClampPicksTheLevel(String name, int pname, float value, float lod, int level) {
        redAndGreenLevels();
        GLSMTextures.glTexParameterf(T2D, pname, value);
        assertArrayEquals(new float[] {1 - level, level, 0, 1}, draw.fetch(1, TEX, "textureLod(tex, vec2(0.5), " + lod + ")"), STEP);
    }

    static Stream<Arguments> clampedLevels() {
        return Stream.of(Arguments.of("a base level past the last", GL12.GL_TEXTURE_BASE_LEVEL, 10, 1), Arguments.of("a maximum below the last", GL12.GL_TEXTURE_MAX_LEVEL, 0, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clampedLevels")
    void theLevelsOfImmutableStorageAreClamped(String name, int pname, int value, int level) {
        require(Need.GL_43);
        tex.texture(T2D);
        GLSMTextures.glTexStorage2D(T2D, 3, RGBA8, 4, 4);
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 4, 4, RGBA, UBYTE, Buf.words(Tex.texels(4, 4, (x, y) -> RED)));
        GLSMTextures.glTexSubImage2D(T2D, 2, 0, 0, 1, 1, RGBA, UBYTE, Buf.words(GREEN));
        parameter(T2D, pname, value);
        assertArrayEquals(new float[] {1 - level, level, 0, 1}, draw.fetch(1, TEX, "textureLod(tex, vec2(0.5), 0.0)"), STEP);
    }

    @ParameterizedTest(name = "seamless: {0}")
    @ValueSource(booleans = {false, true})
    void theEdgesOfACubeAreFilteredAcrossFaces(boolean seamless) {
        tex.texture(CUBE);
        for (int face = 0; face < 6; face++) {
            final int color = face == 0 ? RED : face == 4 ? GREEN : BLUE;
            Tex.image(FACE + face, 0, RGBA8, 2, 2, RGBA, UBYTE, color, color, color, color);
        }
        linear(CUBE);
        if (seamless) GLSMEnable.glEnable(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS);
        final float[] edge = draw.fetch(1, "uniform samplerCube tex;", "texture(tex, vec3(1.0, 0.0, 0.999))");
        GLSMEnable.glDisable(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS);
        assertArrayEquals(seamless ? new float[] {0.5f, 0.5f, 0, 1} : new float[] {1, 0, 0, 1}, edge, 0.02f);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"without an image", "without mipmaps", "texture 0"})
    void anIncompleteTextureReadsOpaqueBlack(String why) {
        final boolean image = why.equals("without mipmaps");
        tex.texture(T2D);
        if (image) {
            Tex.image(T2D, 0, RGBA8, 2, 2, RGBA, UBYTE, WHITE, WHITE, WHITE, WHITE);
            parameter(T2D, MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        }
        if (why.equals("texture 0")) GLSMTextures.glBindTexture(T2D, 0);
        assertArrayEquals(new float[] {0, 0, 0, 1}, draw.fetch(1, TEX, "texture(tex, vec2(0.5))"), 0);
        if (!image) return;
        Tex.image(T2D, 1, RGBA8, 1, 1, RGBA, UBYTE, WHITE);
        assertArrayEquals(new float[] {1, 1, 1, 1}, draw.fetch(1, TEX, "texture(tex, vec2(0.5))"), 0, "with its last level");
    }

    private static void white(int target, int level, int internalFormat, int width, int height, int depth) {
        final byte[] texels = new byte[width * height * depth * 4];
        Arrays.fill(texels, (byte) 0xFF);
        final int format = switch (internalFormat) {
            case GL30.GL_RGBA8UI -> GL30.GL_RGBA_INTEGER;
            case GL30.GL_DEPTH24_STENCIL8 -> GL30.GL_DEPTH_STENCIL;
            case GL30.GL_STENCIL_INDEX8 -> GL11.GL_STENCIL_INDEX;
            default -> RGBA;
        };
        Tex.define(target, level, internalFormat, width, height, depth, format, internalFormat == GL30.GL_DEPTH24_STENCIL8 ? GL30.GL_UNSIGNED_INT_24_8 : UBYTE, Buf.direct(texels));
    }

    private static void whites(int target, int internalFormat, int levels, int width, int height, int depth) {
        for (int i = 0; i < levels; i++) {
            white(target, i, internalFormat, Math.max(1, width >> i), target == LINES ? height : Math.max(1, height >> i), target == VOLUME ? Math.max(1, depth >> i) : depth);
        }
    }

    private static void whiteFaces(int faces, int level, int size) {
        for (int face = 0; face < faces; face++) white(FACE + face, level, RGBA8, size, size, 1);
    }

    private static Arguments levels(String name, boolean complete, String sampler, int target, Runnable define) {
        return Arguments.of(name, complete, sampler, target, define);
    }

    private static Arguments flat(String name, boolean complete, Runnable define) {
        return levels(name, complete, "sampler2D", T2D, define);
    }

    static Stream<Arguments> chains() {
        final Runnable chain = () -> whites(T2D, RGBA8, 4, 8, 8, 1);
        return Stream.of(
            flat("without its last level", false, () -> whites(T2D, RGBA8, 3, 8, 8, 1)),
            flat("up to the maximum level", true, () -> {
                whites(T2D, RGBA8, 3, 8, 8, 1);
                Tex.maxLevel(T2D, 2);
            }),
            flat("from base level 1", true, () -> {
                chain.run();
                parameter(T2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
            }),
            flat("from base level 1 without its last level", false, () -> {
                whites(T2D, RGBA8, 3, 8, 8, 1);
                parameter(T2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
            }),
            flat("a maximum below the base level", false, () -> {
                chain.run();
                parameter(T2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
                Tex.maxLevel(T2D, 0);
            }),
            flat("a maximum below the base level, without mipmaps", true, () -> {
                chain.run();
                parameter(T2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
                Tex.maxLevel(T2D, 0);
                parameter(T2D, MIN_FILTER, LINEAR);
            }),
            flat("a base level without an image", false, () -> {
                white(T2D, 0, RGBA8, 8, 8, 1);
                parameter(T2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
                parameter(T2D, MIN_FILTER, LINEAR);
            }),
            flat("a level of another format", false, () -> {
                chain.run();
                white(T2D, 2, GL30.GL_RGBA16F, 2, 2, 1);
            }),
            flat("a level of another size", false, () -> {
                chain.run();
                white(T2D, 2, RGBA8, 3, 3, 1);
            }),
            flat("two levels of immutable storage", true, () -> {
                require(Need.GL_43);
                GLSMTextures.glTexStorage2D(T2D, 2, RGBA8, 8, 8);
                GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 8, 8, RGBA, UBYTE, Buf.words(Tex.texels(8, 8, (x, y) -> WHITE)));
            }),
            flat("not square", true, () -> whites(T2D, RGBA8, 4, 8, 2, 1)),
            flat("not square, up to the last of the shorter side", false, () -> whites(T2D, RGBA8, 2, 8, 2, 1)),
            levels("a volume whose depth is the longest", true, "sampler3D", VOLUME, () -> whites(VOLUME, RGBA8, 4, 4, 4, 8)),
            levels("a volume without the last level of its depth", false, "sampler3D", VOLUME, () -> whites(VOLUME, RGBA8, 3, 4, 4, 8)),
            levels("a 2D array with more layers than texels", true, "sampler2DArray", ARRAY, () -> whites(ARRAY, RGBA8, 3, 4, 4, 8)),
            levels("a 1D array with more lines than texels", true, "sampler1DArray", LINES, () -> whites(LINES, RGBA8, 3, 4, 8, 1)),
            levels("a cube", true, "samplerCube", CUBE, () -> {
                for (int level = 0; level < 3; level++) whiteFaces(6, level, 4 >> level);
            }),
            levels("a cube without one face of its last level", false, "samplerCube", CUBE, () -> {
                for (int level = 0; level < 3; level++) whiteFaces(level == 2 ? 5 : 6, level, 4 >> level);
            }),
            levels("five faces", false, "samplerCube", CUBE, () -> {
                whiteFaces(5, 0, 8);
                parameter(CUBE, MIN_FILTER, LINEAR);
            }),
            levels("a face of another size", false, "samplerCube", CUBE, () -> {
                whiteFaces(6, 0, 8);
                white(FACE + 5, 0, RGBA8, 4, 4, 1);
                parameter(CUBE, MIN_FILTER, LINEAR);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("chains")
    void onlyACompleteTextureIsSampled(String name, boolean complete, String sampler, int target, Runnable define) {
        tex.texture(target);
        parameter(target, MIN_FILTER, GL11.GL_NEAREST_MIPMAP_LINEAR);
        parameter(target, MAG_FILTER, LINEAR);
        define.run();
        final String place = sampler.endsWith("2D") || sampler.endsWith("1DArray") ? "vec2(0.5)" : "vec3(0.5)";
        assertEquals(complete, draw.fetch(1, "uniform " + sampler + " tex;", "vec4(texture(tex, " + place + "))")[0] > 0);
    }

    private static Arguments filtered(String name, boolean complete, String sampler, int internalFormat, int minFilter, int magFilter, Runnable setUp) {
        return levels(name, complete, sampler, T2D, () -> {
            setUp.run();
            whites(T2D, internalFormat, minFilter == LINEAR || minFilter == GL11.GL_NEAREST ? 1 : 4, 8, 8, 1);
            parameter(T2D, MIN_FILTER, minFilter);
            parameter(T2D, MAG_FILTER, magFilter);
        });
    }

    static Stream<Arguments> filters() {
        final int nearest = GL11.GL_NEAREST;
        final int both = GL30.GL_DEPTH24_STENCIL8;
        final Runnable nothing = () -> {};
        final Runnable readsStencil = () -> {
            require(Need.GL_43);
            parameter(T2D, GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, GL11.GL_STENCIL_INDEX);
        };
        final Runnable stencilAlone = () -> require(Need.GL_45);
        return Stream.of(
            filtered("integers from the nearest level", true, "usampler2D", GL30.GL_RGBA8UI, GL11.GL_NEAREST_MIPMAP_NEAREST, nearest, nothing),
            filtered("integers between two levels", false, "usampler2D", GL30.GL_RGBA8UI, GL11.GL_NEAREST_MIPMAP_LINEAR, nearest, nothing),
            filtered("integers between texels", false, "usampler2D", GL30.GL_RGBA8UI, LINEAR, nearest, nothing),
            filtered("depth beside stencil between texels", true, "sampler2D", both, LINEAR, LINEAR, nothing),
            filtered("stencil beside depth", true, "usampler2D", both, nearest, nearest, readsStencil),
            filtered("stencil beside depth between texels", false, "usampler2D", both, LINEAR, LINEAR, readsStencil),
            filtered("stencil alone", true, "usampler2D", GL30.GL_STENCIL_INDEX8, nearest, nearest, stencilAlone),
            filtered("stencil alone between texels", false, "usampler2D", GL30.GL_STENCIL_INDEX8, LINEAR, LINEAR, stencilAlone));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void aFilterThatTheFormatDoesNotTakeMakesItIncomplete(String name, boolean complete, String sampler, int target, Runnable define) {
        onlyACompleteTextureIsSampled(name, complete, sampler, target, define);
    }

    private static String declaration(String sampler) { return (sampler.contains("CubeArray") ? "#version 400 core\n" : "") + "uniform " + sampler + " tex;"; }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "sampler1D | texture(tex, 0.5)", "sampler1DArray | texture(tex, vec2(0.5, 0.0))", "sampler2D | texture(tex, vec2(0.5))", "sampler2DRect | texture(tex, vec2(0.5))",
        "sampler2DArray | texture(tex, vec3(0.5, 0.5, 0.0))", "sampler3D | texture(tex, vec3(0.5))", "samplerCube | texture(tex, vec3(1.0, 0.0, 0.0))",
        "samplerCubeArray | texture(tex, vec4(1.0, 0.0, 0.0, 0.0))", "sampler2DMS | texelFetch(tex, ivec2(0), 0)", "sampler2DMSArray | texelFetch(tex, ivec3(0), 0)"})
    void anEmptyUnitReadsOpaqueBlack(String sampler, String lookup) {
        for (String type : new String[] {"", "i", "u"}) {
            assertArrayEquals(new float[] {0, 0, 0, 1}, draw.fetch(1, declaration(type + sampler), "vec4(" + lookup + ")"), 0, type + sampler);
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "sampler1DShadow | texture(tex, vec3(0.5))", "sampler1DArrayShadow | texture(tex, vec3(0.5, 0.0, 0.5))", "sampler2DShadow | texture(tex, vec3(0.5))",
        "sampler2DRectShadow | texture(tex, vec3(0.5))", "sampler2DArrayShadow | texture(tex, vec4(0.5, 0.5, 0.0, 0.5))", "samplerCubeShadow | texture(tex, vec4(1.0, 0.0, 0.0, 0.5))",
        "samplerCubeArrayShadow | texture(tex, vec4(1.0, 0.0, 0.0, 0.0), 0.5)"})
    void anEmptyUnitFailsEveryComparison(String sampler, String lookup) {
        assertEquals(0, draw.fetch(1, declaration(sampler), "vec4(" + lookup + ")")[0]);
    }

    private static void bind(int unit, int texture) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(T2D, texture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private void target(int width) {
        tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.target(RGBA8, width, 1));
        GLSMRasterizer.glViewport(0, 0, width, 1);
        Tex.clear(0.5f, 0.5f, 0.5f, 0.5f);
    }

    private void coverPixel(int x, int program) {
        Tex.scissor(x, 0, 1, 1);
        draw.cover(program);
    }

    private static int solid(int i) { return rgba(i * 10, 255 - i * 10, i * 5 + 3, 255); }

    @ParameterizedTest(name = "{0} samplers")
    @ValueSource(ints = {16, 24})
    void eachSamplerReadsItsUnit(int samplers) {
        assumeTrue(GLSMQueries.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS) >= samplers, "the device has fewer units");
        final StringBuilder fs = new StringBuilder("uniform int u_which;\nout vec4 color;\n");
        final StringBuilder main = new StringBuilder("void main() {\n    color = vec4(0.0);\n");
        for (int i = 0; i < samplers; i++) {
            fs.append("uniform sampler2D t").append(i).append(";\n");
            main.append("    if (u_which == ").append(i).append(") color = ").append(i < 16 ? "texture(t" + i + ", vec2(0.5));\n" : "texelFetch(t" + i + ", ivec2(0), 0);\n");
        }
        final int program = programs.link(Draw.COVER_VS, fs.append(main).append("}\n").toString());
        for (int i = 0; i < samplers; i++) bind(samplers - 1 - i, tex.filled(RGBA8, 1, 1, solid(i)));
        target(samplers);
        GLSMPrograms.glUseProgram(program);
        for (int i = 0; i < samplers; i++) GLSMPrograms.glUniform1i(Programs.location(program, "t" + i), samplers - 1 - i);
        for (int i = 0; i < samplers; i++) {
            GLSMPrograms.glUniform1i(Programs.location(program, "u_which"), i);
            coverPixel(i, program);
        }
        Tex.assertTexels(samplers, (x, y) -> solid(x), Tex.readRgba(0, 0, samplers, 1), "sampler");
    }

    @Test
    void aSamplerFollowsItsUnitAndItsBindingFromDrawToDraw() {
        final int last = GLSMQueries.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - 1;
        final int program = programs.link(Draw.COVER_VS, TEX + "\nout vec4 color;\nvoid main() { color = texture(tex, vec2(0.5)); }\n");
        final int[] solids = {tex.filled(RGBA8, 1, 1, RED), tex.filled(RGBA8, 1, 1, GREEN), tex.filled(RGBA8, 1, 1, BLUE)};
        target(4);
        bind(last, solids[0]);
        bind(1, solids[2]);
        bind(0, 0);
        GLSMPrograms.glUseProgram(program);
        final int location = Programs.location(program, "tex");
        GLSMPrograms.glUniform1i(location, last);
        coverPixel(0, program);
        bind(last, solids[1]);
        coverPixel(1, program);
        GLSMPrograms.glUniform1i(location, 1);
        coverPixel(2, program);
        GLSMPrograms.glUniform1i(location, 0);
        coverPixel(3, program);
        assertArrayEquals(new int[] {RED, GREEN, BLUE, rgba(0, 0, 0, 255)}, Tex.readRgba(0, 0, 4, 1), "the last unit, another texture, unit 1, an empty unit");
    }

    @Test
    void eachElementOfASamplerArrayReadsItsUnit() {
        final int program = programs.link(Draw.COVER_VS, "uniform sampler2D t[3];\nout vec4 color;\n"
            + "void main() { int i = int(gl_FragCoord.x); vec2 p = vec2(0.5); color = i == 0 ? texture(t[0], p) : i == 1 ? texture(t[1], p) : texture(t[2], p); }\n");
        for (int unit = 2; unit >= 0; unit--) bind(unit, tex.filled(RGBA8, 1, 1, solid(unit)));
        target(3);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1(Programs.location(program, "t"), Buf.intBuffer(2, 0, 1));
        draw.cover(program);
        assertArrayEquals(new int[] {solid(2), solid(0), solid(1)}, Tex.readRgba(0, 0, 3, 1));
    }

    private void depths(int func) {
        tex.texture(GL30.GL_DEPTH_COMPONENT32F, 2, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, Float.floatToRawIntBits(0.25f), Float.floatToRawIntBits(0.75f));
        parameter(T2D, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
        parameter(T2D, GL14.GL_TEXTURE_COMPARE_FUNC, func);
    }

    private static final String SHADOW = "uniform sampler2DShadow tex;";
    private static final String BOTH = "vec4(texture(tex, vec3(0.25, 0.5, i == 0 ? 0.5 : 0.25)), texture(tex, vec3(0.75, 0.5, i == 0 ? 0.5 : 0.25)), 0.0, 1.0)";

    static Stream<Arguments> comparisons() {
        return Stream.of(
            Arguments.of("LEQUAL", GL11.GL_LEQUAL, 0, 1, 1, 1), Arguments.of("GEQUAL", GL11.GL_GEQUAL, 1, 0, 1, 0), Arguments.of("LESS", GL11.GL_LESS, 0, 1, 0, 1), Arguments.of("GREATER", GL11.GL_GREATER, 1, 0, 0, 0),
            Arguments.of("EQUAL", GL11.GL_EQUAL, 0, 0, 1, 0), Arguments.of("NOTEQUAL", GL11.GL_NOTEQUAL, 1, 1, 0, 1), Arguments.of("ALWAYS", GL11.GL_ALWAYS, 1, 1, 1, 1), Arguments.of("NEVER", GL11.GL_NEVER, 0, 0, 0, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("comparisons")
    void theReferenceIsComparedWithTheDepth(String name, int func, float left, float right, float leftEqual, float rightEqual) {
        depths(func);
        assertArrayEquals(new float[] {left, right, 0, 1, leftEqual, rightEqual, 0, 1}, draw.fetch(2, SHADOW, BOTH), STEP);
    }

    @Test
    void aLinearFilterAveragesTheComparisons() {
        depths(GL11.GL_LEQUAL);
        linear(T2D);
        assertEquals(0.5f, draw.fetch(1, SHADOW, "vec4(texture(tex, vec3(0.5, 0.5, 0.5)))")[0], 0.02f);
    }

    private static IntBuffer swizzle(int... values) {
        final IntBuffer out = BufferUtils.createIntBuffer(4);
        out.put(values).flip();
        return out;
    }

    @Test
    void theSwizzleOfADepthTextureIsAppliedWithAndWithoutTheComparison() {
        depths(GL11.GL_LEQUAL);
        GLSMTextures.glTexParameter(T2D, GL33.GL_TEXTURE_SWIZZLE_RGBA, swizzle(GL11.GL_RED, GL11.GL_RED, GL11.GL_RED, GL11.GL_ONE));
        assertArrayEquals(new float[] {0, 1, 0, 1}, Arrays.copyOf(draw.fetch(2, SHADOW, BOTH), 4), STEP, "sampler2DShadow");
        parameter(T2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        assertArrayEquals(new float[] {0.25f, 0.25f, 0.25f, 1}, draw.fetch(1, TEX, "texture(tex, vec2(0.25, 0.5))"), STEP, "sampler2D");
    }

    @Test
    void aSwizzleIsSetWithoutABinding() {
        final int texture = tex.filled(RGBA8, 1, 1, rgba(51, 102, 0, 0));
        RenderSystem.texParameteriv(texture, T2D, GL33.GL_TEXTURE_SWIZZLE_RGBA, swizzle(GL11.GL_GREEN, GL11.GL_ZERO, GL11.GL_RED, GL11.GL_ONE));
        assertArrayEquals(new float[] {0.4f, 0, 0.2f, 1}, draw.fetch(1, TEX, "texture(tex, vec2(0.5))"), STEP);
    }

    private static void assertParameter(int pname, int value) {
        parameter(VOLUME, pname, value);
        assertEquals(value, GLSMTextures.glGetTexParameteri(VOLUME, pname), "0x" + Integer.toHexString(pname));
    }

    @Test
    void parametersReadBack() {
        GLSMTextures.glBindTexture(VOLUME, tex.gen());
        assertEquals(GL11.GL_NEAREST_MIPMAP_LINEAR, GLSMTextures.glGetTexParameteri(VOLUME, MIN_FILTER));
        assertEquals(1000, GLSMTextures.glGetTexParameteri(VOLUME, GL12.GL_TEXTURE_MAX_LEVEL));
        assertEquals(-1000, GLSMTextures.glGetTexParameterf(VOLUME, GL12.GL_TEXTURE_MIN_LOD));
        assertParameter(MIN_FILTER, GL11.GL_LINEAR_MIPMAP_NEAREST);
        assertParameter(MAG_FILTER, GL11.GL_NEAREST);
        assertParameter(WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        assertParameter(GL11.GL_TEXTURE_WRAP_T, GL14.GL_MIRRORED_REPEAT);
        assertParameter(GL12.GL_TEXTURE_BASE_LEVEL, 2);
        assertParameter(GL12.GL_TEXTURE_MAX_LEVEL, 5);
        assertParameter(GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
        assertParameter(GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_GREATER);
        GLSMTextures.glTexParameterf(VOLUME, GL12.GL_TEXTURE_MAX_LOD, 2.5f);
        assertEquals(2.5f, GLSMTextures.glGetTexParameterf(VOLUME, GL12.GL_TEXTURE_MAX_LOD));
        final int[] order = {GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_RED, GL11.GL_GREEN};
        GLSMTextures.glTexParameter(VOLUME, GL33.GL_TEXTURE_SWIZZLE_RGBA, swizzle(order));
        for (int i = 0; i < 4; i++) assertEquals(order[i], GLSMTextures.glGetTexParameteri(VOLUME, GL33.GL_TEXTURE_SWIZZLE_R + i), "swizzle " + i);
        assertParameter(GL33.GL_TEXTURE_SWIZZLE_G, GL11.GL_ONE);
        GLSMTextures.glTexParameter(VOLUME, GL11.GL_TEXTURE_BORDER_COLOR, swizzle(Integer.MAX_VALUE, 0, 0, 0));
        assertEquals(1, GLSMTextures.glGetTexParameterf(VOLUME, GL11.GL_TEXTURE_BORDER_COLOR), 1e-6f);
    }

    @Test
    void parametersOfLaterVersionsReadBack() {
        require(Need.GL_43);
        GLSMTextures.glBindTexture(VOLUME, tex.gen());
        assertParameter(GL12.GL_TEXTURE_WRAP_R, GL44.GL_MIRROR_CLAMP_TO_EDGE);
        assertParameter(GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, GL11.GL_STENCIL_INDEX);
        assertEquals(GL11.GL_FALSE, GLSMTextures.glGetTexParameteri(VOLUME, GL42.GL_TEXTURE_IMMUTABLE_FORMAT));
        GLSMTextures.glTexParameterf(VOLUME, ANISOTROPY, 1000);
        final float anisotropy = GLSMTextures.glGetTexParameterf(VOLUME, ANISOTROPY);
        assertTrue(anisotropy > 1 && anisotropy < 1000, () -> "clamped to " + anisotropy);
    }

    private static Arguments refused(String name, int expected, int target, IntConsumer set) {
        return Arguments.of(name, expected, target, set);
    }

    static Stream<Arguments> refusedParameters() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int value = GL11.GL_INVALID_VALUE;
        return Stream.of(
            refused("a border color of one number", enumeration, VOLUME, t -> parameter(t, GL11.GL_TEXTURE_BORDER_COLOR, 0)),
            refused("a negative base level", value, VOLUME, t -> parameter(t, GL12.GL_TEXTURE_BASE_LEVEL, -1)),
            refused("less anisotropy than none", value, VOLUME, t -> GLSMTextures.glTexParameterf(t, ANISOTROPY, 0.5f)),
            refused("a last level of a rectangle", value, GL31.GL_TEXTURE_RECTANGLE, t -> parameter(t, GL12.GL_TEXTURE_MAX_LEVEL, 1)),
            refused("a lod of a multisample texture", enumeration, GL32.GL_TEXTURE_2D_MULTISAMPLE, t -> parameter(t, GL12.GL_TEXTURE_MIN_LOD, 1)),
            refused("a base level of a multisample texture", GL11.GL_INVALID_OPERATION, GL32.GL_TEXTURE_2D_MULTISAMPLE, t -> parameter(t, GL12.GL_TEXTURE_BASE_LEVEL, 1)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedParameters")
    void aParameterThatTheTargetDoesNotTakeIsAnError(String name, int expected, int target, IntConsumer set) {
        GLSMTextures.glBindTexture(target, tex.gen());
        GlState.assertError(expected, () -> set.accept(target), name);
    }

    static Stream<Arguments> refusedValues() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        return Stream.of(
            refused("a type as minifying filter", enumeration, VOLUME, t -> parameter(t, MIN_FILTER, GL11.GL_FLOAT)),
            refused("a mipmap filter for magnifying", enumeration, VOLUME, t -> parameter(t, MAG_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST)),
            refused("a type as compare mode", enumeration, VOLUME, t -> parameter(t, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_FLOAT)),
            refused("a type as compare function", enumeration, VOLUME, t -> parameter(t, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_FLOAT)),
            refused("a rectangle mirrored and clamped", enumeration, GL31.GL_TEXTURE_RECTANGLE, t -> parameter(t, GL12.GL_TEXTURE_WRAP_R, GL44.GL_MIRROR_CLAMP_TO_EDGE)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedValues")
    void aValueThatTheTargetDoesNotTakeIsNoEnum(String name, int expected, int target, IntConsumer set) {
        aParameterThatTheTargetDoesNotTakeIsAnError(name, expected, target, set);
    }

    @Test
    void samplerObjectsRefuseWhatTheyDoNotHave() {
        final int sampler = GLSMTextures.glGenSamplers();
        final int unknown = sampler + 100;
        assertTrue(GLSMTextures.glIsSampler(sampler));
        assertFalse(GLSMTextures.glIsSampler(unknown));
        GLSMTextures.glSamplerParameteri(sampler, WRAP_S, GL13.GL_CLAMP_TO_BORDER);
        for (int pname : new int[] {MIN_FILTER, MAG_FILTER, WRAP_S, GL14.GL_TEXTURE_COMPARE_MODE, GL14.GL_TEXTURE_COMPARE_FUNC}) {
            GlState.assertError(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glSamplerParameteri(sampler, pname, GL11.GL_CLAMP), "GL_CLAMP for 0x" + Integer.toHexString(pname));
        }
        GlState.assertError(GL11.GL_INVALID_ENUM, () -> GLSMTextures.glSamplerParameteri(sampler, GL12.GL_TEXTURE_BASE_LEVEL, 1), "a level");
        GlState.assertError(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glSamplerParameterf(sampler, ANISOTROPY, 0), "no anisotropy");
        GlState.assertError(GL11.GL_INVALID_OPERATION, () -> GLSMTextures.glSamplerParameteri(unknown, MAG_FILTER, LINEAR), "a parameter of an unknown sampler");
        GlState.assertError(GL11.GL_INVALID_OPERATION, () -> GLSMTextures.glBindSampler(0, unknown), "an unknown sampler");
        GLSMTextures.glBindSampler(0, 0);
        GlState.assertError(GL11.GL_INVALID_VALUE, () -> GLSMTextures.glBindSampler(100_000, sampler), "an unknown unit");
        GLSMTextures.glDeleteSamplers(sampler);
    }

    private static int level(int target, int level, int pname) { return GLSMTextures.glGetTexLevelParameteri(target, level, pname); }

    @Test
    void aLevelAnswersForItsImage() {
        GLSMTextures.glBindTexture(VOLUME, tex.gen());
        assertEquals(0, level(VOLUME, 0, GL11.GL_TEXTURE_WIDTH), "without an image");
        GlState.assertError(GL11.GL_INVALID_VALUE, () -> level(VOLUME, 40, GL11.GL_TEXTURE_WIDTH), "a level beyond the limit");
        GlState.assertError(GL11.GL_INVALID_ENUM, () -> level(VOLUME, 0, MIN_FILTER), "a parameter of the texture");
        tex.texture(ARRAY);
        Tex.image3D(ARRAY, GL30.GL_RGBA16F, 8, 4, 3, RGBA, UBYTE);
        final int[][] rows = {{GL11.GL_TEXTURE_INTERNAL_FORMAT, GL30.GL_RGBA16F}, {GL11.GL_TEXTURE_WIDTH, 8}, {GL11.GL_TEXTURE_HEIGHT, 4}, {GL12.GL_TEXTURE_DEPTH, 3},
            {GL11.GL_TEXTURE_ALPHA_SIZE, 16}, {GL30.GL_TEXTURE_RED_TYPE, GL11.GL_FLOAT}, {GL30.GL_TEXTURE_DEPTH_TYPE, GL11.GL_NONE}, {GL13.GL_TEXTURE_COMPRESSED, GL11.GL_FALSE}};
        for (int[] row : rows) assertEquals(row[1], level(ARRAY, 0, row[0]), "0x" + Integer.toHexString(row[0]));
        tex.texture(CUBE);
        Tex.image(FACE + 3, 0, DXT1, 8, 8, RGBA, UBYTE);
        assertEquals(DXT1, level(FACE + 3, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT));
        assertEquals(0, level(FACE, 0, GL11.GL_TEXTURE_WIDTH), "another face");
    }

    @Test
    void aCompressedLevelTellsItsSize() {
        tex.texture(ARRAY);
        Tex.image3D(ARRAY, GL30.GL_RGBA16F, 8, 4, 3, RGBA, UBYTE);
        GlState.assertError(GL11.GL_INVALID_OPERATION, () -> level(ARRAY, 0, GL13.GL_TEXTURE_COMPRESSED_IMAGE_SIZE), "the compressed size of an image that is not");
        tex.texture(CUBE);
        Tex.image(FACE + 3, 0, DXT1, 8, 8, RGBA, UBYTE);
        assertEquals(GL11.GL_TRUE, level(FACE + 3, 0, GL13.GL_TEXTURE_COMPRESSED));
        assertEquals(32, level(FACE + 3, 0, GL13.GL_TEXTURE_COMPRESSED_IMAGE_SIZE));
    }
}
