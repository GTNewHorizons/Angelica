package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.FIRST;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.SECOND;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.attachLayer;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.attachWhole;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.bind;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.box;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class FramebufferSuite extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int READ = GL30.GL_READ_FRAMEBUFFER;
    private static final int DRAW = GL30.GL_DRAW_FRAMEBUFFER;
    private static final int RB = GL30.GL_RENDERBUFFER;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int VOLUME = GL12.GL_TEXTURE_3D;
    private static final int LINES = GL30.GL_TEXTURE_1D_ARRAY;
    private static final int ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int CUBE = GL13.GL_TEXTURE_CUBE_MAP;
    private static final int FACE = GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X;
    private static final int D = GL30.GL_DEPTH_ATTACHMENT;
    private static final int S = GL30.GL_STENCIL_ATTACHMENT;
    private static final int DS = GL30.GL_DEPTH_STENCIL_ATTACHMENT;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int D24 = GL14.GL_DEPTH_COMPONENT24;
    private static final int D24S8 = GL30.GL_DEPTH24_STENCIL8;
    private static final int COMPLETE = GL30.GL_FRAMEBUFFER_COMPLETE;
    private static final int NAME = GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME;
    private static final int KIND = GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE;
    private static final int LEVEL = GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL;
    private static final int RED_SIZE = GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE;
    private static final int BLUE_SIZE = GL30.GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE;
    private static final int COMPONENT = GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE;
    private static final int BAD = GL11.GL_BLEND;
    private static final int UNKNOWN = 123456;

    private static int parameter(int point, int pname) { return GLSMFramebuffer.glGetFramebufferAttachmentParameteri(FBO, point, pname); }
    private static int status(int target) { return GLSMFramebuffer.glCheckFramebufferStatus(target); }

    private static void level(int target, int level, int internalFormat, int width, int height, int depth) {
        final boolean stencil = internalFormat == D24S8;
        Tex.define(target, level, internalFormat, width, height, depth, stencil ? GL30.GL_DEPTH_STENCIL : internalFormat == D24 ? GL11.GL_DEPTH_COMPONENT : RGBA,
            stencil ? GL30.GL_UNSIGNED_INT_24_8 : internalFormat == D24 ? GL11.GL_UNSIGNED_INT : UBYTE, null);
    }

    private int image(int target, int internalFormat, int width, int height, int depth) {
        final int name = tex.texture(target);
        level(target, 0, internalFormat, width, height, depth);
        return name;
    }

    private int image(int internalFormat, int size) { return image(T2D, internalFormat, size, size, 1); }

    private int cube(int internalFormat, int faces) {
        final int name = tex.texture(CUBE);
        for (int face = 0; face < faces; face++) level(FACE + face, 0, internalFormat, 4, 4, 1);
        return name;
    }

    private static void attach(int point, int texture) { Tex.attach(FBO, point, texture); }
    private static void attachLevel(int texture, int level) { GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, T2D, texture, level); }
    private static void attachFace(int point, int texture, int face) { GLSMFramebuffer.glFramebufferTexture2D(FBO, point, FACE + face, texture, 0); }
    private static void attachBuffer(int point, int renderbuffer) { GLSMFramebuffer.glFramebufferRenderbuffer(FBO, point, RB, renderbuffer); }
    private static Arguments scene(String name, Consumer<FramebufferSuite> attach) { return Arguments.of(name, attach); }

    static Stream<Arguments> completeScenes() {
        return Stream.of(
            scene("depth texture alone", s -> attach(D, s.image(D24, 4))),
            scene("combined depth and stencil", s -> attach(DS, s.image(D24S8, 4))),
            scene("draw buffer without attachment", s -> attach(C0 + 1, s.image(RGBA8, 4))),
            scene("texture deleted while its framebuffer is not bound", s -> {
                final int texture = s.image(RGBA8, 4);
                final int fbo = s.tex.fbo(FBO, C0, texture);
                bind(0);
                GLSMTextures.glDeleteTextures(texture);
                bind(fbo);
            }),
            scene("texture attached by name", s -> {
                require(Need.GL_45);
                final int fbo = GLSMQueries.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
                bind(0);
                GLSMFramebuffer.glNamedFramebufferTexture(fbo, C0, s.image(RGBA8, 4), 0);
                bind(fbo);
            }),
            scene("level of a whole chain", s -> {
                final int chain = s.image(RGBA8, 4);
                level(T2D, 1, RGBA8, 2, 2, 1);
                level(T2D, 2, RGBA8, 1, 1, 1);
                attachLevel(chain, 2);
            }),
            scene("base level above a level with another size", s -> {
                final int base = s.image(RGBA8, 64);
                level(T2D, 1, RGBA8, 8, 8, 1);
                GLSMTextures.glTexParameteri(T2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
                attachLevel(base, 1);
            }),
            scene("last slice of a 3D texture", s -> attachLayer(C0, s.image(VOLUME, RGBA8, 4, 4, 4), 3)),
            scene("last layer of a 1D array", s -> attachLayer(C0, s.image(LINES, RGBA8, 4, 3, 1), 2)),
            scene("all faces of a cube", s -> attachWhole(C0, s.cube(RGBA8, 6))),
            scene("depth and stencil of the same image, one by one", s -> {
                final int same = s.image(D24S8, 4);
                attach(D, same);
                attach(S, same);
            }),
            scene("stencil renderbuffer", s -> attachBuffer(S, s.tex.renderbuffer(GL30.GL_STENCIL_INDEX8, 4, 4, 0))),
            scene("renderbuffers with as many samples", s -> {
                attachBuffer(C0, s.tex.renderbuffer(RGBA8, 4, 4, 4));
                attachBuffer(DS, s.tex.renderbuffer(D24S8, 4, 4, 4));
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("completeScenes")
    void theseFramebuffersAreComplete(String name, Consumer<FramebufferSuite> attach) {
        tex.fbo(FBO);
        attach.accept(this);
        Tex.assertComplete();
    }

    private static Arguments scene(String name, int status, Consumer<FramebufferSuite> attach) { return Arguments.of(name, status, attach); }

    static Stream<Arguments> incompleteScenes() {
        final int attachment = GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT;
        final int multisample = GL30.GL_FRAMEBUFFER_INCOMPLETE_MULTISAMPLE;
        final int layerTargets = GL32.GL_FRAMEBUFFER_INCOMPLETE_LAYER_TARGETS;
        return Stream.of(
            scene("nothing attached", GL30.GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT, s -> {}),
            scene("texture without an image", attachment, s -> attach(C0, s.tex.texture(T2D))),
            scene("texture with an empty image", attachment, s -> attach(C0, s.image(RGBA8, 0))),
            scene("renderbuffer without storage", attachment, s -> attachBuffer(C0, s.tex.renderbuffer())),
            scene("renderbuffer with empty storage", attachment, s -> attachBuffer(C0, s.tex.renderbuffer(RGBA8, 0, 4, 0))),
            scene("level that was never defined", attachment, s -> attachLevel(s.image(RGBA8, 4), 1)),
            scene("depth format on a color point", attachment, s -> attach(C0, s.image(D24S8, 4))),
            scene("color format on the depth point", attachment, s -> attach(D, s.image(RGBA8, 4))),
            scene("depth without stencil on the stencil point", attachment, s -> attach(S, s.image(D24, 4))),
            scene("block format", attachment, s -> attach(C0, s.image(EXTTextureCompressionS3TC.GL_COMPRESSED_RGB_S3TC_DXT1_EXT, 4))),
            scene("slice behind a 3D texture", attachment, s -> attachLayer(C0, s.image(VOLUME, RGBA8, 4, 4, 4), 4)),
            scene("layer behind a 1D array", attachment, s -> attachLayer(C0, s.image(LINES, RGBA8, 4, 3, 1), 3)),
            scene("layer behind a 2D array", attachment, s -> attachLayer(C0, s.image(ARRAY, RGBA8, 4, 4, 2), 2)),
            scene("layers beside a single image", layerTargets, s -> {
                attachWhole(C0, s.image(ARRAY, RGBA8, 4, 4, 2));
                attach(C0 + 1, s.image(RGBA8, 4));
            }),
            scene("layers of two targets", layerTargets, s -> {
                attachWhole(C0, s.image(ARRAY, RGBA8, 4, 4, 2));
                attachWhole(C0 + 1, s.image(VOLUME, RGBA8, 4, 4, 2));
            }),
            scene("multisampled beside single-sampled", multisample, s -> {
                attachBuffer(C0, s.tex.renderbuffer(RGBA8, 4, 4, 4));
                attach(C0 + 1, s.image(RGBA8, 4));
            }),
            scene("multisampled color with single-sampled depth", multisample, s -> {
                attachBuffer(C0, s.tex.renderbuffer(RGBA8, 4, 4, 4));
                attachBuffer(D, s.tex.renderbuffer(D24S8, 4, 4, 0));
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("incompleteScenes")
    void theseFramebuffersAreIncomplete(String name, int status, Consumer<FramebufferSuite> attach) {
        tex.fbo(FBO);
        attach.accept(this);
        assertEquals(status, status(FBO));
    }

    static Stream<Arguments> statusOfMesa() {
        final int attachment = GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT;
        final int unsupported = GL30.GL_FRAMEBUFFER_UNSUPPORTED;
        return Stream.of(
            scene("level of a chain with gaps", attachment, s -> {
                final int gaps = s.image(RGBA8, 4);
                level(T2D, 2, RGBA8, 1, 1, 1);
                attachLevel(gaps, 2);
            }),
            scene("all faces of a cube with one missing", attachment, s -> attachWhole(C0, s.cube(RGBA8, 5))),
            scene("depth and stencil of two textures", unsupported, s -> {
                attach(D, s.image(D24S8, 4));
                attach(S, s.image(D24S8, 4));
            }),
            scene("depth texture and stencil renderbuffer", unsupported, s -> {
                attach(D, s.image(D24S8, 4));
                attachBuffer(S, s.tex.renderbuffer(D24S8, 4, 4, 0));
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("statusOfMesa")
    void whereDriversDifferTheStatusIsMesas(String name, int status, Consumer<FramebufferSuite> attach) {
        theseFramebuffersAreIncomplete(name, status, attach);
    }

    @Test
    void theStatusFollowsTheAttachedTexture() {
        final int color = tex.colors(RGBA8);
        tex.fbo(FBO, C0, color);
        level(T2D, 0, RGBA8, 0, 0, 1);
        assertEquals(GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT, status(FBO), "empty");
        level(T2D, 0, GL30.GL_R32F, 16, 16, 1);
        assertEquals(COMPLETE, status(FBO), "larger, with another format");
        assertEquals(32, parameter(C0, RED_SIZE));
        GLSMTextures.glDeleteTextures(color);
        assertEquals(0, parameter(C0, NAME));
        assertEquals(GL30.GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT, status(FBO), "deleted");
    }

    @Test
    void aNameIsAnObjectFromItsFirstBind() {
        final int fbo = GLSMFramebuffer.glGenFramebuffers();
        final int renderbuffer = GLSMFramebuffer.glGenRenderbuffers();
        final boolean[] generated = {GLSMFramebuffer.glIsFramebuffer(fbo), GLSMFramebuffer.glIsRenderbuffer(renderbuffer)};
        bind(fbo);
        GLSMFramebuffer.glBindRenderbuffer(RB, renderbuffer);
        final boolean[] bound = {GLSMFramebuffer.glIsFramebuffer(fbo), GLSMFramebuffer.glIsRenderbuffer(renderbuffer)};
        GLSMFramebuffer.glDeleteFramebuffers(fbo);
        GLSMFramebuffer.glDeleteRenderbuffers(renderbuffer);
        assertArrayEquals(new boolean[] {false, false}, generated);
        assertArrayEquals(new boolean[] {true, true}, bound);
    }

    @Test
    void aDeletedObjectIsGoneAndUnbound() {
        final int fbo = GLSMFramebuffer.glGenFramebuffers();
        final int renderbuffer = GLSMFramebuffer.glGenRenderbuffers();
        bind(fbo);
        GLSMFramebuffer.glBindRenderbuffer(RB, renderbuffer);
        GLSMFramebuffer.glRenderbufferStorage(RB, RGBA8, 4, 4);
        assertTrue(GLSMFramebuffer.glIsFramebuffer(fbo));
        assertTrue(GLSMFramebuffer.glIsRenderbuffer(renderbuffer));
        GLSMFramebuffer.glDeleteFramebuffers(fbo);
        GLSMFramebuffer.glDeleteRenderbuffers(renderbuffer);
        assertFalse(GLSMFramebuffer.glIsFramebuffer(fbo));
        assertFalse(GLSMFramebuffer.glIsRenderbuffer(renderbuffer));
        assertEquals(0, GLSMQueries.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING));
        assertEquals(0, GLSMQueries.glGetInteger(GL30.GL_RENDERBUFFER_BINDING));
        assertEquals(COMPLETE, status(FBO), "framebuffer 0");
    }

    private void with(int target, IntConsumer call) {
        call.accept(tex.texture(target));
        attach(C0, color);
    }

    private void storage(int samples, int internalFormat, int size) {
        GLSMFramebuffer.glBindRenderbuffer(RB, depth);
        GLSMFramebuffer.glRenderbufferStorageMultisample(RB, samples, internalFormat, size, size);
    }

    private int color;
    private int array;
    private int depth;

    private static Arguments named(String name, Consumer<FramebufferSuite> call) {
        return scene(name, GL11.GL_INVALID_OPERATION, s -> {
            require(Need.GL_45);
            call.accept(s);
        });
    }

    static Stream<Arguments> errors() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int value = GL11.GL_INVALID_VALUE;
        final int operation = GL11.GL_INVALID_OPERATION;
        return Stream.of(
            scene("bind to an unknown target", enumeration, s -> GLSMFramebuffer.glBindFramebuffer(BAD, 0)),
            scene("bind of a name never generated", operation, s -> bind(UNKNOWN)),
            scene("status of an unknown target", enumeration, s -> assertEquals(0, status(BAD))),
            scene("parameter of an unknown target", enumeration, s -> GLSMFramebuffer.glGetFramebufferAttachmentParameteri(BAD, C0, KIND)),
            scene("attach to an unknown target", enumeration, s -> Tex.attach(BAD, C0, s.color)),
            scene("attach an unknown texture", operation, s -> attach(C0, UNKNOWN)),
            scene("attach a layer of an unknown texture", operation, s -> attachLayer(C0, UNKNOWN, 0)),
            scene("attach a texture with another target", operation, s -> attach(C0, s.array)),
            scene("attach a layer of a texture without layers", operation, s -> attachLayer(C0, s.color, 0)),
            scene("attach a negative layer", value, s -> attachLayer(C0, s.array, -1)),
            scene("attach a slice beyond the limit", value, s -> s.with(VOLUME, name -> GLSMFramebuffer.glFramebufferTexture3D(FBO, C0, VOLUME, name, 0, 1 << 20))),
            scene("attach a face of a texture without faces", operation, s -> attachFace(C0, s.color, 2)),
            scene("attach with no texture target", enumeration, s -> GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, BAD, s.color, 0)),
            scene("attach a level beyond the largest texture", value, s -> attachLevel(s.color, 30)),
            scene("attach a level beyond immutable storage", value, s -> s.with(T2D, name -> {
                require(Need.GL_43);
                GLSMTextures.glTexStorage2D(T2D, 2, RGBA8, 8, 8);
                attachLevel(name, 2);
            })),
            scene("attach a negative level", value, s -> GLSMFramebuffer.glFramebufferTexture(FBO, C0, s.color, -1)),
            scene("attach to no attachment point", enumeration, s -> attach(GL11.GL_BACK, s.color)),
            scene("a bad level comes before a bad point", value, s -> GLSMFramebuffer.glFramebufferTexture2D(FBO, GL11.GL_BACK, T2D, s.color, -1)),
            scene("attach to framebuffer 0", operation, s -> {
                bind(0);
                attach(C0, s.color);
            }),
            scene("detach from framebuffer 0", operation, s -> {
                bind(0);
                attach(C0, 0);
            }),
            scene("attach no renderbuffer target", enumeration, s -> GLSMFramebuffer.glFramebufferRenderbuffer(FBO, DS, BAD, s.depth)),
            scene("attach an unknown renderbuffer", operation, s -> attachBuffer(DS, UNKNOWN)),
            scene("bind a renderbuffer never generated", operation, s -> GLSMFramebuffer.glBindRenderbuffer(RB, UNKNOWN)),
            scene("storage without a renderbuffer", operation, s -> GLSMFramebuffer.glRenderbufferStorage(RB, RGBA8, 4, 4)),
            scene("storage of a format nothing renders to", enumeration, s -> s.storage(0, GL11.GL_LUMINANCE8, 4)),
            scene("storage of a negative size", value, s -> s.storage(0, RGBA8, -1)),
            scene("storage past the limit", value, s -> s.storage(0, RGBA8, GLSMQueries.glGetInteger(GL30.GL_MAX_RENDERBUFFER_SIZE) + 1)),
            scene("storage of a negative number of samples", value, s -> s.storage(-1, RGBA8, 4)),
            scene("storage with too many samples", operation, s -> s.storage(65, RGBA8, 4)),
            named("attach to a name never generated", s -> GLSMFramebuffer.glNamedFramebufferTexture(UNKNOWN, C0, s.color, 0)),
            named("draw buffers of a name never generated", s -> GLSMFramebuffer.glNamedFramebufferDrawBuffers(UNKNOWN, Buf.intBuffer(C0))),
            named("a read buffer of a name never generated", s -> GLSMFramebuffer.glNamedFramebufferReadBuffer(UNKNOWN, C0)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorChangesNothing(String name, int expected, Consumer<FramebufferSuite> call) {
        array = image(ARRAY, RGBA8, 8, 8, 2);
        depth = tex.renderbuffer(D24S8, 8, 8, 0);
        color = tex.colors(RGBA8);
        final int fbo = tex.fbo(FBO, C0, color);
        GlState.assertError(expected, () -> call.accept(this), name);
        bind(fbo);
        assertEquals(color, parameter(C0, NAME));
        Tex.assertComplete();
    }

    static Stream<Arguments> errorsOfMesa() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int value = GL11.GL_INVALID_VALUE;
        final int operation = GL11.GL_INVALID_OPERATION;
        return Stream.of(
            scene("attach all layers of an unknown texture", value, s -> attachWhole(C0, UNKNOWN)),
            scene("attach a texture with another dimension", operation, s -> GLSMFramebuffer.glFramebufferTexture3D(FBO, C0, T2D, s.color, 0, 0)),
            scene("attach a layer beyond the limit", value, s -> attachLayer(C0, s.array, 1 << 20)),
            scene("attach a negative slice", value, s -> s.with(VOLUME, name -> GLSMFramebuffer.glFramebufferTexture3D(FBO, C0, VOLUME, name, 0, -1))),
            scene("attach a seventh face", value, s -> s.with(CUBE, name -> attachLayer(C0, name, 6))),
            scene("attach a cube without a face", operation, s -> s.with(CUBE, name -> GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, CUBE, name, 0))),
            scene("attach to a color point beyond the limit", operation, s -> attach(C0 + 8, s.color)),
            scene("a bad point comes before a bad layer", enumeration, s -> GLSMFramebuffer.glFramebufferTextureLayer(FBO, GL11.GL_BACK, s.array, 0, -1)),
            scene("a bad point comes before a bad level of a whole texture", enumeration, s -> GLSMFramebuffer.glFramebufferTexture(FBO, GL11.GL_BACK, s.color, -1)),
            scene("attach a buffer texture", operation, s -> {
                final int name = s.tex.gen();
                GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, name);
                attachWhole(C0, name);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errorsOfMesa")
    void whereDriversDifferTheErrorIsMesas(String name, int expected, Consumer<FramebufferSuite> call) {
        anErrorChangesNothing(name, expected, call);
    }

    private void attachOneOfEach() {
        tex.fbo(FBO);
        attach(C0, image(GL30.GL_RGBA16F, 4));
        attach(C0 + 4, tex.texture(T2D));
        attach(C0 + 5, tex.texture(GL30.GL_R11F_G11F_B10F, 4, 4, GL11.GL_RGB, GL11.GL_FLOAT));
        attachBuffer(DS, tex.renderbuffer(GL30.GL_DEPTH32F_STENCIL8, 4, 4, 0));
    }

    @Test
    void anAttachmentHasTheSizesOfItsFormat() {
        attachOneOfEach();
        final int[][] rows = {
            {C0, KIND, GL11.GL_TEXTURE}, {C0, LEVEL, 0}, {C0, RED_SIZE, 16}, {C0 + 3, KIND, GL11.GL_NONE}, {C0 + 3, NAME, 0},
            {C0 + 5, GL30.GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE, 11}, {C0 + 5, BLUE_SIZE, 10},
            {D, GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE, 32}, {S, GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE, 8}};
        for (int[] row : rows) assertEquals(row[2], parameter(row[0], row[1]), "0x" + Integer.toHexString(row[1]) + " of 0x" + Integer.toHexString(row[0]));
        assertEquals(parameter(D, NAME), parameter(S, NAME));
        assertEquals(parameter(D, NAME), parameter(DS, NAME));
    }

    static Stream<Arguments> answers() {
        final int face = GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE;
        final int layer = GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER;
        final int layered = GL32.GL_FRAMEBUFFER_ATTACHMENT_LAYERED;
        final int encoding = GL30.GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING;
        final int enumeration = -GL11.GL_INVALID_ENUM;
        return Stream.of(
            Arguments.of("renderbuffer", D, KIND, RB),
            Arguments.of("component type", C0, COMPONENT, GL11.GL_FLOAT),
            Arguments.of("depth type", D, COMPONENT, GL11.GL_FLOAT),
            Arguments.of("encoding of a float format", C0, encoding, GL11.GL_LINEAR),
            Arguments.of("encoding without an image", C0 + 4, encoding, GL11.GL_LINEAR),
            Arguments.of("encoding", C0 + 2, encoding, GL21.GL_SRGB),
            Arguments.of("face", C0 + 6, face, FACE + 1),
            Arguments.of("face of an array", C0 + 2, face, 0),
            Arguments.of("layer", C0 + 2, layer, 1),
            Arguments.of("slice", C0 + 7, layer, 2),
            Arguments.of("layered", C0 + 1, layered, GL11.GL_TRUE),
            Arguments.of("not layered", C0, layered, GL11.GL_FALSE),
            Arguments.of("level of a renderbuffer", D, LEVEL, enumeration),
            Arguments.of("unknown parameter of nothing", C0 + 3, BAD, enumeration),
            Arguments.of("buffer of framebuffer 0", GL11.GL_BACK, KIND, enumeration));
    }

    private static void assertAnswer(int expected, int point, int pname) {
        final int answer = parameter(point, pname);
        assertEquals(expected < 0 ? -expected : GL11.GL_NO_ERROR, GlState.takeError(), "error");
        if (expected >= 0) assertEquals(expected, answer);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("answers")
    void anAttachmentAnswersForItsImage(String name, int point, int pname, int expected) {
        attachOneOfEach();
        attachWhole(C0 + 1, image(ARRAY, RGBA8, 4, 4, 2));
        attachLayer(C0 + 2, image(ARRAY, GL21.GL_SRGB8_ALPHA8, 4, 4, 2), 1);
        attachFace(C0 + 6, cube(GL30.GL_RGBA16F, 6), 1);
        GLSMFramebuffer.glFramebufferTexture3D(FBO, C0 + 7, VOLUME, image(VOLUME, RGBA8, 4, 4, 3), 0, 2);
        assertAnswer(expected, point, pname);
    }

    static Stream<Arguments> answersOfMesa() {
        final int operation = -GL11.GL_INVALID_OPERATION;
        final int enumeration = -GL11.GL_INVALID_ENUM;
        return Stream.of(
            Arguments.of("stencil type", false, S, COMPONENT, GL30.GL_INDEX),
            Arguments.of("component type of two buffers", false, DS, COMPONENT, operation),
            Arguments.of("level of nothing", false, C0 + 3, LEVEL, operation),
            Arguments.of("size of nothing", false, C0 + 3, RED_SIZE, operation),
            Arguments.of("size of the right buffer of framebuffer 0", true, GL11.GL_BACK_RIGHT, RED_SIZE, operation),
            Arguments.of("name of the depth buffer of framebuffer 0", true, GL11.GL_DEPTH, NAME, enumeration),
            Arguments.of("name of the right buffer of framebuffer 0", true, GL11.GL_BACK_RIGHT, NAME, enumeration));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("answersOfMesa")
    void whereDriversDifferTheAnswerIsMesas(String name, boolean window, int point, int pname, int expected) {
        attachOneOfEach();
        if (window) bind(0);
        assertAnswer(expected, point, pname);
    }

    @Test
    void anAttachedLevelAnswersForItself() {
        final int texture = tex.texture(T2D);
        for (int level = 0; level < 3; level++) level(T2D, level, level == 2 ? GL30.GL_RG16F : RGBA8, 8 >> level, 8 >> level, 1);
        tex.fbo(FBO);
        for (int level = 2; level >= 1; level--) {
            attachLevel(texture, level);
            assertEquals(level, parameter(C0, LEVEL));
            assertEquals(level == 2 ? 16 : 8, parameter(C0, RED_SIZE), "red bits of level " + level);
            assertEquals(level == 2 ? 0 : 8, parameter(C0, BLUE_SIZE), "blue bits of level " + level);
            assertEquals(level == 2 ? GL11.GL_FLOAT : GL30.GL_UNSIGNED_NORMALIZED, parameter(C0, COMPONENT));
        }
    }

    @Test
    void framebufferZeroHasNamesOfItsOwn() {
        assertEquals(COMPLETE, status(FBO));
        assertEquals(GL11.GL_BACK, GLSMQueries.glGetInteger(GL11.GL_DRAW_BUFFER));
        assertAnswer(GL30.GL_FRAMEBUFFER_DEFAULT, GL11.GL_BACK_LEFT, KIND);
        assertTrue(parameter(GL11.GL_BACK_LEFT, RED_SIZE) >= 8);
        assertAnswer(8, GL11.GL_STENCIL, GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE);
        assertAnswer(0, GL11.GL_DEPTH, RED_SIZE);
        assertTrue(parameter(GL11.GL_DEPTH, GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE) >= 24);
        assertEquals(parameter(GL11.GL_DEPTH, GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE), GLSMQueries.glGetInteger(GL11.GL_DEPTH_BITS));
    }

    @Test
    void drawAndReadFramebuffersAreApart() {
        final int renderbuffer = tex.renderbuffer(D24S8, 8, 8, 0);
        final int fbo = tex.fbo(FBO, C0, tex.colors(RGBA8));
        final int other = tex.fbo(READ);
        GLSMFramebuffer.glFramebufferRenderbuffer(READ, DS, RB, renderbuffer);
        assertEquals(COMPLETE, status(READ));
        assertEquals(0, parameter(DS, NAME), "GL_FRAMEBUFFER means the draw framebuffer");
        assertEquals(renderbuffer, GLSMFramebuffer.glGetFramebufferAttachmentParameteri(READ, DS, NAME));
        GLSMFramebuffer.glDeleteFramebuffers(other);
        assertEquals(0, GLSMQueries.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
        assertEquals(fbo, GLSMQueries.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
    }

    @Test
    void aDeletedRenderbufferLeavesOnlyTheBoundFramebuffers() {
        final int renderbuffer = tex.renderbuffer(D24S8, 8, 8, 0);
        final int[] fbos = new int[3];
        for (int i = 0; i < 3; i++) {
            fbos[i] = tex.fbo(FBO, C0, tex.colors(RGBA8));
            attachBuffer(DS, renderbuffer);
        }
        GLSMFramebuffer.glBindFramebuffer(DRAW, fbos[1]);
        GLSMFramebuffer.glDeleteRenderbuffers(renderbuffer);
        final String[] what = {"not bound", "draw", "read"};
        for (int i = 0; i < 3; i++) {
            bind(fbos[i]);
            assertEquals(i == 0 ? renderbuffer : 0, parameter(DS, NAME), what[i]);
            Tex.assertComplete();
        }
    }

    @Test
    void theSampleCountIsThatOfTheDrawFramebuffer() {
        tex.fbo(FBO, C0, tex.colors(RGBA8));
        assertEquals(0, GLSMQueries.glGetInteger(GL13.GL_SAMPLES));
        tex.fbo(FBO);
        attachBuffer(DS, tex.renderbuffer(D24S8, 8, 8, 4));
        Tex.assertComplete();
        assertEquals(4, GLSMQueries.glGetInteger(GL13.GL_SAMPLES));
        assertEquals(1, GLSMQueries.glGetInteger(GL13.GL_SAMPLE_BUFFERS));
    }

    private static void clear(boolean whole, int rgba) {
        if (!whole) Tex.scissor(1, 1, 3, 3);
        Tex.clear(rgba);
        Tex.noScissor();
    }

    @ParameterizedTest(name = "whole clear before: {0}")
    @ValueSource(booleans = {true, false})
    void aRenderbufferWithNewStorageStaysAttached(boolean whole) {
        final int renderbuffer = tex.renderbuffer(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, 0);
        tex.fbo(FBO);
        attachBuffer(C0, renderbuffer);
        clear(whole, FIRST);
        GLSMFramebuffer.glBindRenderbuffer(RB, renderbuffer);
        GLSMFramebuffer.glRenderbufferStorage(RB, RGBA8, 32, 16);
        Tex.assertComplete();
        Tex.clear(SECOND);
        Tex.assertAll(SECOND, Tex.readRgba(0, 0, 32, 16), "the new storage");
    }

    @ParameterizedTest(name = "whole clear before: {0}")
    @ValueSource(booleans = {true, false})
    void aTextureDefinedAnewIsTheOneThatIsCleared(boolean whole) {
        final int texture = tex.colors(RGBA8);
        tex.fbo(FBO, C0, texture);
        clear(whole, FIRST);
        final Tex.Texel fresh = (x, y) -> Tex.texel(y, x);
        Tex.image(T2D, 0, RGBA8, 16, 4, RGBA, UBYTE, Tex.texels(16, 4, fresh));
        Tex.scissor(10, 1, 4, 2);
        Tex.clear(SECOND);
        Tex.assertTexels(16, box(10, 1, 4, 2, SECOND, fresh), Tex.rgbaOf(texture, 0, 16, 4), "texture");
    }

    private static void clearDepthAndStencil(double depth, int stencil) {
        GLSMDepthStencilAlpha.glClearDepth(depth);
        GLSMDepthStencilAlpha.glClearStencil(stencil);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
    }

    @ParameterizedTest(name = "whole clear before: {0}")
    @ValueSource(booleans = {true, false})
    void aDepthStencilTextureDefinedAnewIsTheOneThatIsCleared(boolean whole) {
        final Tex.Texel fresh = (x, y) -> (x * 9 + y * 70 + 11) << 24 | x * 5 + y * 7 + 3;
        tex.fbo(FBO, C0, tex.black(RGBA8, 16, 8));
        attach(DS, tex.texture(D24S8, 16, 8, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8));
        if (!whole) Tex.scissor(1, 1, 3, 3);
        clearDepthAndStencil(0.5, 0x11);
        Tex.image(T2D, 0, D24S8, 16, 4, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, Tex.texels(16, 4, fresh));
        Tex.scissor(10, 1, 4, 2);
        clearDepthAndStencil(0.875, 0x6E);
        final float[] depths = Tex.readDepth(0, 0, 16, 4);
        for (int i = 0; i < depths.length; i++) {
            final int word = fresh.at(i % 16, i / 16);
            assertEquals(box(10, 1, 4, 2, 1, (x, y) -> 0).at(i % 16, i / 16) == 1 ? 0.875f : (word >>> 8) / 16777215f, depths[i], 1e-6f, "depth " + i);
        }
        Tex.assertTexels(16, box(10, 1, 4, 2, 0x6E, (x, y) -> fresh.at(x, y) & 0xFF), Tex.readStencil(0, 0, 16, 4), "stencil");
    }

    private int attachedColor(boolean renderbuffer) {
        final int name = renderbuffer ? tex.renderbuffer(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, 0) : tex.colors(RGBA8);
        tex.fbo(FBO);
        if (renderbuffer) attachBuffer(C0, name);
        else attach(C0, name);
        return name;
    }

    private static void delete(boolean renderbuffer, int name) {
        if (renderbuffer) GLSMFramebuffer.glDeleteRenderbuffers(name);
        else GLSMTextures.glDeleteTextures(name);
    }

    @ParameterizedTest(name = "renderbuffer: {0}, whole clear before: {1}")
    @CsvSource({"false, true", "false, false", "true, true", "true, false"})
    void aDeletedAttachmentLeavesTheBoundFramebuffer(boolean renderbuffer, boolean whole) {
        final int kept = tex.colors(RGBA8);
        // SDL GPU loses an upload that nothing has read, but only until its transfer thread runs.
        Tex.rgbaOf(kept, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        final int gone = attachedColor(renderbuffer);
        attach(C0 + 1, kept);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0, C0 + 1});
        clear(whole, FIRST);
        delete(renderbuffer, gone);
        assertEquals(0, parameter(C0, NAME));
        Tex.assertComplete();
        Tex.scissor(5, 2, 2, 4);
        Tex.clear(SECOND);
        final Tex.Texel before = whole ? (x, y) -> FIRST : box(1, 1, 3, 3, FIRST, Tex::texel);
        Tex.assertTexels(TEXTURE_SIZE, box(5, 2, 2, 4, SECOND, before), Tex.rgbaOf(kept, 0, TEXTURE_SIZE, TEXTURE_SIZE), "the attachment that stayed");
    }

    @ParameterizedTest(name = "renderbuffer: {0}, read before: {1}")
    @CsvSource({"false, true", "false, false", "true, true", "true, false"})
    void aDeletedAttachmentOfAnUnboundFramebufferIsStillWritten(boolean renderbuffer, boolean read) {
        final int name = attachedColor(renderbuffer);
        final int fbo = GLSMQueries.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        Tex.clear(FIRST);
        if (read) Tex.readRgba(0, 0, 1, 1);
        bind(0);
        delete(renderbuffer, name);
        bind(fbo);
        Tex.assertAll(FIRST, Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "cleared before the delete");
        Tex.scissor(5, 2, 2, 4);
        Tex.clear(SECOND);
        Tex.assertTexels(TEXTURE_SIZE, box(5, 2, 2, 4, SECOND, (x, y) -> FIRST), Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "written after the delete");
    }

    private interface Attach {
        void part(int point, int texture, int part);
    }

    private static Arguments parts(String name, int target, int height, int depth, int parts, Attach attach) { return Arguments.of(name, target, height, depth, parts, attach); }

    static Stream<Arguments> parts() {
        return Stream.of(
            parts("faces", CUBE, 4, 1, 6, FramebufferSuite::attachFace),
            parts("faces as layers", CUBE, 4, 1, 6, (point, t, part) -> {
                require(Need.GL_45);
                attachLayer(point, t, part);
            }),
            parts("layers", ARRAY, 4, 3, 3, Tex::attachLayer),
            parts("layers of a 1D array", LINES, 3, 1, 3, Tex::attachLayer),
            parts("faces of a cube array", GL40.GL_TEXTURE_CUBE_MAP_ARRAY, 4, 12, 12, Tex::attachLayer),
            parts("slices as layers", VOLUME, 4, 3, 3, Tex::attachLayer),
            parts("slices", VOLUME, 4, 3, 3, (point, t, part) -> GLSMFramebuffer.glFramebufferTexture3D(FBO, point, VOLUME, t, 0, part)));
    }

    private int[] texels(int target, int texture, int height, int depth) {
        if (target != CUBE) return draw.texels(target, texture, 0, 4, height, depth);
        final int[] out = new int[6 * 16];
        for (int face = 0; face < 6; face++) System.arraycopy(Buf.ints(Tex.level(FACE + face, texture, 0, RGBA, UBYTE, 64)), 0, out, face * 16, 16);
        return out;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("parts")
    void everyPartIsWrittenAloneAndTogether(String name, int target, int height, int depth, int parts, Attach attach) {
        final int texture = target == CUBE ? cube(RGBA8, 6) : image(target, RGBA8, 4, height, depth);
        final int fbo = tex.fbo(FBO);
        for (int part = 0; part < parts; part++) {
            attach.part(C0, texture, part);
            Tex.clear(10 * (part + 1));
        }
        final int[] alone = texels(target, texture, height, depth);
        Tex.assertTexels(alone.length / parts, (x, part) -> 10 * (part + 1), alone, "alone");
        bind(fbo);
        attachWhole(C0, texture);
        Tex.clear(77);
        Tex.assertAll(77, texels(target, texture, height, depth), "together");
    }

    @ParameterizedTest(name = "rectangle: {0}")
    @ValueSource(booleans = {false, true})
    void aTextureWithoutLayersIsWritten(boolean rectangle) {
        final int target = rectangle ? GL31.GL_TEXTURE_RECTANGLE : GL11.GL_TEXTURE_1D;
        final Attach line = (point, texture, part) -> GLSMFramebuffer.glFramebufferTexture1D(FBO, point, target, texture, 0);
        everyPartIsWrittenAloneAndTogether("", target, rectangle ? 4 : 1, 1, 1, rectangle ? (point, texture, part) -> GLSMFramebuffer.glFramebufferTexture2D(FBO, point, target, texture, 0) : line);
    }

    @ParameterizedTest(name = "with glDrawBuffers: {0}")
    @ValueSource(booleans = {false, true})
    void oneDrawBufferIsWrittenOrNone(boolean list) {
        final int[] colors = {tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE), tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE)};
        tex.fbo(FBO);
        Tex.attachAll(colors);
        final int[] buffers = {C0 + 1, GL11.GL_NONE};
        for (int i = 0; i < 2; i++) {
            if (list) GLSMFramebuffer.glDrawBuffers(new int[] {buffers[i]});
            else GLSMFramebuffer.glDrawBuffer(buffers[i]);
            Tex.clear(i == 0 ? FIRST : SECOND);
        }
        for (int i = 0; i < 2; i++) Tex.assertAll(i == 0 ? 0 : FIRST, Tex.rgbaOf(colors[i], 0, TEXTURE_SIZE, TEXTURE_SIZE), "attachment " + i);
    }

    @Test
    void drawsFollowTheDrawBuffer() {
        final int[] colors = {tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE), tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE)};
        tex.fbo(FBO);
        Tex.attachAll(colors);
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        for (int i = 1; i >= 0; i--) {
            GLSMFramebuffer.glDrawBuffer(C0 + i);
            draw.cover(programs.link(Draw.COVER_VS, "out vec4 color;\nvoid main() { color = vec4(" + i + ".0, 0.0, " + (1 - i) + ".0, 1.0); }\n"));
        }
        for (int i = 0; i < 2; i++) Tex.assertAll(i == 0 ? BLUE : RED, Tex.rgbaOf(colors[i], 0, TEXTURE_SIZE, TEXTURE_SIZE), "attachment " + i);
    }

    @Test
    void depthAndStencilOfALayerAreWritten() {
        final int texture = image(ARRAY, D24S8, 4, 4, 2);
        final int[] fbos = {tex.fbo(FBO), tex.fbo(FBO)};
        for (int layer = 0; layer < 2; layer++) {
            bind(fbos[layer]);
            attachLayer(DS, texture, layer);
            clearDepthAndStencil(0.5 + layer / 4.0, 3 + layer);
        }
        for (int layer = 0; layer < 2; layer++) {
            bind(fbos[layer]);
            assertEquals(0.5f + layer / 4.0f, Tex.readDepth(1, 1, 1, 1)[0], 1.0e-6f, "layer " + layer);
            assertEquals(3 + layer, Tex.readStencil(1, 1, 1, 1)[0], "layer " + layer);
        }
    }

    @Test
    void anOutputGoesToTheAttachmentOfItsDrawBuffer() {
        final int[] colors = {tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE), tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE), tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE)};
        tex.fbo(FBO);
        Tex.attachAll(colors);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0 + 2, GL11.GL_NONE, C0});
        assertEquals(C0, GLSMQueries.glGetInteger(GL20.GL_DRAW_BUFFER0 + 2));
        Tex.clear(0);
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        Tex.scissor(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        draw.cover(programs.link(Draw.COVER_VS, "layout(location = 0) out vec4 a;\nlayout(location = 1) out vec4 b;\nlayout(location = 2) out vec4 c;\n"
            + "void main() { a = vec4(1.0, 0.0, 0.0, 1.0); b = vec4(0.0, 1.0, 0.0, 1.0); c = vec4(0.0, 0.0, 1.0, 1.0); }\n"));
        final int[] expected = {BLUE, 0, RED};
        for (int i = 0; i < 3; i++) {
            GLSMFramebuffer.glReadBuffer(C0 + i);
            Tex.assertAll(expected[i], Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "attachment " + i);
        }
    }
}
