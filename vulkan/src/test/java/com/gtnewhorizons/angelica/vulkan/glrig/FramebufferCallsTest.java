package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.util.function.Predicate;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.FIRST;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.box;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@VkGlRig
class FramebufferCallsTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int RB = GL30.GL_RENDERBUFFER;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int COMPLETE = GL30.GL_FRAMEBUFFER_COMPLETE;

    private int fbo;
    private int color;

    @BeforeEach
    void create() {
        color = tex.colors(RGBA8);
        fbo = tex.fbo(FBO, C0, color);
    }

    private static int status() {
        return GLSMFramebuffer.glCheckFramebufferStatus(FBO);
    }

    private static void bind(int fbo) {
        GLSMFramebuffer.glBindFramebuffer(FBO, fbo);
    }

    private static void storage(int internalFormat, int width, int height) {
        GLSMFramebuffer.glRenderbufferStorage(RB, internalFormat, width, height);
    }

    private static void clearBox() {
        ContextRig.clearBox(2, 1, 3, 4, FIRST);
    }

    @Test
    void aRenderbufferTakesTheFormatsThatMesaTakes() {
        tex.renderbuffer();
        final int[] formats = {GL11.GL_RGB, GL11.GL_RGBA, GL11.GL_RED, GL30.GL_RG, GL11.GL_R3_G3_B2, GL11.GL_RGB4, GL11.GL_RGB12, GL11.GL_RGBA2, GL11.GL_RGBA4, GL11.GL_STENCIL_INDEX,
            GL30.GL_STENCIL_INDEX1, GL30.GL_STENCIL_INDEX16, GL11.GL_DEPTH_COMPONENT, GL14.GL_DEPTH_COMPONENT32, GL30.GL_DEPTH_STENCIL, GL30.GL_RGB9_E5, GL30.GL_RGB16UI};
        for (int format : formats) {
            GlState.assertError(GL11.GL_NO_ERROR, () -> storage(format, 4, 4), "0x" + Integer.toHexString(format));
        }
        for (int format : new int[] {GL11.GL_ALPHA8, GL12.GL_BGRA, GL21.GL_SRGB_ALPHA, 4}) {
            GlState.assertError(GL11.GL_INVALID_ENUM, () -> storage(format, 4, 4), "0x" + Integer.toHexString(format));
        }
    }

    static Stream<Arguments> legacyFormats() {
        return Stream.of(
            arguments("alpha", GL11.GL_ALPHA, GL11.GL_ALPHA, 1, 4),
            arguments("luminance", GL11.GL_LUMINANCE, GL11.GL_LUMINANCE, 1, 1),
            arguments("luminance and alpha", GL11.GL_LUMINANCE8_ALPHA8, GL11.GL_LUMINANCE_ALPHA, 2, 4));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legacyFormats")
    void aLegacyTextureKeepsItsTexelsWhenItIsAttached(String name, int internalFormat, int format, int channels, int stored) {
        final byte[] texels = Buf.pattern(64 * channels, format);
        final int texture = tex.texture(GL11.GL_TEXTURE_2D);
        Tex.define(GL11.GL_TEXTURE_2D, 0, internalFormat, 8, 8, 1, format, GL11.GL_UNSIGNED_BYTE, Buf.direct(texels));
        Tex.attach(FBO, C0, texture);
        assertEquals(GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT, status(), "core renders to no legacy format");
        assertEquals(stored, GlRigAccess.image(GlRig.session(), texture).format().channels(), "channels of the image after the attach");
        assertArrayEquals(texels, Tex.level(GL11.GL_TEXTURE_2D, texture, 0, format, GL11.GL_UNSIGNED_BYTE, texels.length));
    }

    @Test
    void aVolumeWithoutViewsOfItsSlicesIsNoTarget() {
        final Object images = Reflect.get(GlRig.session(), "images");
        final Predicate<DeviceFeature> has = Reflect.get(images, "has");
        final int volume = tex.texture(GL12.GL_TEXTURE_3D);
        Reflect.set(images, "has", has.and(feature -> feature != DeviceFeature.IMAGE_VIEW_2D_ON_3D_IMAGE));
        try {
            Tex.image3D(GL12.GL_TEXTURE_3D, RGBA8, 2, 2, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, Tex.texels(2, 4, (_, _) -> FIRST));
            GLSMFramebuffer.glFramebufferTexture3D(FBO, C0, GL12.GL_TEXTURE_3D, volume, 0, 1);
            assertEquals(GL30.GL_FRAMEBUFFER_UNSUPPORTED, status());
            tex.fbo(FBO, C0, tex.colors(GL11.GL_RGB8));
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, volume);
            GLSMTextures.glCopyTexSubImage3D(GL12.GL_TEXTURE_3D, 0, 0, 0, 1, 0, 0, 2, 2);
        } finally {
            Reflect.set(images, "has", has);
        }
        Tex.assertTexels(2, (x, y) -> y < 2 ? FIRST : Tex.texel(x, y - 2) | 0xFF000000, Buf.ints(Tex.level(GL12.GL_TEXTURE_3D, volume, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 32)), "copied into a slice");
    }

    static Stream<Arguments> refusals() {
        return Stream.of(arguments(1, GL11.GL_NO_ERROR, 8), arguments(1000, GL11.GL_OUT_OF_MEMORY, 4));
    }

    @ParameterizedTest(name = "refused: {0}")
    @MethodSource("refusals")
    void aRenderbufferIsAllocatedOnceMemoryIsFree(int refusals, int error, int size) {
        final int name = tex.renderbuffer(RGBA8, 4, 4, 0);
        GLSMFramebuffer.glFramebufferRenderbuffer(FBO, C0, RB, name);
        Tex.clear(FIRST);
        GLSMFramebuffer.glBindRenderbuffer(RB, name);
        try (Faults none = Faults.noImages(refusals)) {
            storage(RGBA8, 8, 8);
            assertTrue(none.asked() > 0);
        }
        assertEquals(error, GlState.takeError());
        if (error == GL11.GL_NO_ERROR) Tex.clear(FIRST);
        Tex.assertAll(FIRST, Tex.readRgba(0, 0, size, size), "its storage");
    }

    @Test
    void aFramebufferMadeOnAnotherContextWorksHere() throws InterruptedException {
        final int second = tex.colors(RGBA8);
        final int[] made = new int[1];
        final long[] fence = new long[1];
        Worker.withContext("loading", () -> {
            made[0] = tex.fbo(FBO);
            Tex.attachAll(color, second);
            GLSMFramebuffer.glReadBuffer(C0 + 1);
            clearBox();
            fence[0] = SyncRig.fence();
            GLSMDraws.glFlush();
            bind(0);
        }).join();
        GLSMBuffers.glWaitSync(fence[0], 0, GL32.GL_TIMEOUT_IGNORED);
        GLSMBuffers.glDeleteSync(fence[0]);
        bind(made[0]);
        assertEquals(COMPLETE, status());
        assertEquals(C0 + 1, GLSMQueries.glGetInteger(GL20.GL_DRAW_BUFFER1));
        assertEquals(C0 + 1, GLSMQueries.glGetInteger(GL11.GL_READ_BUFFER));
        Tex.assertTexels(TEXTURE_SIZE, box(2, 1, 3, 4, FIRST, Tex::texel), Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "cleared there, read here");
    }

    @Test
    void eachContextEncodesByItsOwnSwitch() throws InterruptedException {
        final int encoded = tex.fbo(FBO, C0, tex.colors(GL21.GL_SRGB8_ALPHA8));
        Tex.clear(0.5f, 0.5f, 0.5f, 1f);
        Worker.withContext("encodes", () -> {
            bind(encoded);
            GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
            Tex.clear(0.5f, 0.5f, 0.5f, 1f);
            bind(0);
        }).join();
        Tex.assertNear(1, (_, _) -> Tex.rgba(188, 188, 188, 255), Tex.readRgba(0, 0, 1, 1), 1, "cleared there");
        Tex.clear(0.5f, 0.5f, 0.5f, 1f);
        Tex.assertNear(1, (_, _) -> Tex.rgba(128, 128, 128, 255), Tex.readRgba(0, 0, 1, 1), 1, "cleared here");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"attaches", "draws into the second attachment", "deletes the texture", "deletes the framebuffer"})
    void whatAnotherContextChangesIsSeenByTheNextClear(String what) throws InterruptedException {
        final int second = tex.colors(RGBA8);
        bind(fbo);
        Tex.attach(FBO, C0 + 1, second);
        Tex.assertComplete();
        GLSMDraws.glFinish();
        Worker.withContext(what, () -> {
            switch (what) {
                case "attaches" -> {
                    bind(fbo);
                    Tex.attach(FBO, C0, second);
                    bind(0);
                }
                case "draws into the second attachment" -> {
                    bind(fbo);
                    GLSMFramebuffer.glDrawBuffer(C0 + 1);
                    GLSMFramebuffer.glReadBuffer(C0 + 1);
                    bind(0);
                }
                case "deletes the texture" -> GLSMTextures.glDeleteTextures(color);
                default -> GLSMFramebuffer.glDeleteFramebuffers(fbo);
            }
            GLSMDraws.glFlush();
        }).join();
        if (what.equals("deletes the framebuffer")) {
            assertFalse(GLSMFramebuffer.glIsFramebuffer(fbo));
            assertEquals(GL30.GL_FRAMEBUFFER_UNDEFINED, status());
            GlState.assertError(GL30.GL_INVALID_FRAMEBUFFER_OPERATION, () -> Tex.clear(FIRST), "clear");
            return;
        }
        bind(fbo);
        clearBox();
        Tex.assertTexels(TEXTURE_SIZE, box(2, 1, 3, 4, FIRST, Tex::texel), Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), what);
        if (!what.startsWith("deletes")) Tex.assertTexels(TEXTURE_SIZE, Tex::texel, Tex.rgbaOf(color, 0, TEXTURE_SIZE, TEXTURE_SIZE), "the old attachment");
    }
}
