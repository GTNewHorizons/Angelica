package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.stacks.RetainedState;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_DeferredTextureDelete_GLTest {

    private static final int RELEASE_DELAY_FRAMES = Reflect.getStatic(GLSMTextureLifetime.class, "RELEASE_DELAY_FRAMES");
    private static final int SIZE = 4;
    private static final int LEVELS = 3;

    private static int immutableTexture() {
        assumeTrue(GLStateManager.capabilities.OpenGL42, "no glTexStorage2D on this context");
        final int tex = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GLSMTextures.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R8, 4, 4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return tex;
    }

    private static int mipmappedTexture() {
        final int tex = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        for (int level = 0; level < LEVELS; level++) {
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, SIZE >> level, SIZE >> level, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        }
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return tex;
    }

    private static int levelWidth(int tex, int level) {
        final int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        final int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        return width;
    }

    private static int bufferStore(int tex) {
        final int previous = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, tex);
        final int store = GL11.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, previous);
        return store;
    }

    private static int cachedBinding(int unit) {
        return GLSMTextures.getTextures().getTextureUnitBindings(unit).getBinding();
    }

    private static void framesPass(int frames) {
        for (int i = 0; i < frames; i++) GLSMTextureLifetime.onFrameEnd();
    }

    enum Attachment {
        NONE {
            @Override int attach(int tex) { return 0; }
        },
        FRAMEBUFFER {
            @Override int attach(int tex) {
                final int fbo = GLSMFramebuffer.glGenFramebuffers();
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
                GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                return fbo;
            }
        },
        NAMED_EXT {
            @Override int attach(int tex) {
                final int fbo = GLSMFramebuffer.glGenFramebuffers();
                GLSMFramebuffer.glNamedFramebufferTexture2DEXT(fbo, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
                assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), "named attach must restore the draw binding");
                return fbo;
            }
        };

        abstract int attach(int tex);
    }

    @ParameterizedTest
    @EnumSource(Attachment.class)
    void storageIsReleasedOnlyAfterTheDelayFramesUnattached(Attachment attachment) {
        framesPass(RELEASE_DELAY_FRAMES);
        final int before = GLSMTextureLifetime.deferredTexturesAwaitingRelease();
        final int tex = mipmappedTexture();
        final int fbo = attachment.attach(tex);

        GLSMTextures.glDeleteTextures(tex);
        assertEquals(before + 1, GLSMTextureLifetime.deferredTexturesAwaitingRelease());
        framesPass(RELEASE_DELAY_FRAMES - 1);
        assertEquals(SIZE, levelWidth(tex, 0), "storage must outlive the delete by the delay frames");
        if (fbo != 0) {
            framesPass(RELEASE_DELAY_FRAMES);
            assertEquals(SIZE, levelWidth(tex, 0), "an attached texture keeps its storage");
            assertEquals(before + 1, GLSMTextureLifetime.deferredTexturesAwaitingRelease());
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GLSMTextures.glDeleteTextures(GLSMTextures.glGenTextures());
            assertEquals(tex, GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME), "a flush must not delete an attached texture");
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(BufferUtils.createIntBuffer(1).put(fbo).flip());
            framesPass(RELEASE_DELAY_FRAMES - 1);
            assertEquals(SIZE, levelWidth(tex, 0), "storage must outlive the detach by the delay frames");
        }
        framesPass(1);

        for (int level = 0; level < LEVELS; level++) assertEquals(0, levelWidth(tex, level), "level " + level);
        assertEquals(before, GLSMTextureLifetime.deferredTexturesAwaitingRelease(), "released storage leaves nothing awaiting release");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static int volumeTexture() {
        final int tex = GLSMTextures.glGenTextures();
        RenderSystem.texImage3D(tex, GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, SIZE, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        return tex;
    }

    private static int volumeWidth(int tex) {
        final int previous = GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, tex);
        final int width = GL11.glGetTexLevelParameteri(GL12.GL_TEXTURE_3D, 0, GL11.GL_TEXTURE_WIDTH);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, previous);
        return width;
    }

    @Test
    void capturedDeletesReleaseTheirStorageAtOnceAndNoOthers() {
        framesPass(RELEASE_DELAY_FRAMES);
        final int before = GLSMTextureLifetime.deferredTexturesAwaitingRelease();
        final int bound = mipmappedTexture();
        final int earlier = mipmappedTexture();
        final int plain = mipmappedTexture();
        final int volume = volumeTexture();
        final int detached = mipmappedTexture();
        final int attached = mipmappedTexture();
        final int rescued = mipmappedTexture();
        final int later = mipmappedTexture();
        final int deletedFbo = Attachment.FRAMEBUFFER.attach(detached);
        final int liveFbo = Attachment.FRAMEBUFFER.attach(attached);
        try {
            GLSMTextures.glDeleteTextures(earlier);
            GLSMTextureLifetime.captureDeletes();
            GLSMTextures.glDeleteTextures(new int[] {plain, volume, detached, attached, rescued});
            GLSMFramebuffer.glDeleteFramebuffers(deletedFbo);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, rescued);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, bound);

            GLSMTextureLifetime.releaseCapturedDeletes();
            GLSMTextures.glDeleteTextures(later);

            for (int level = 0; level < LEVELS; level++) assertEquals(0, levelWidth(plain, level), "level " + level);
            assertEquals(0, volumeWidth(volume), "3D texture");
            assertEquals(0, levelWidth(detached, 0), "texture of a framebuffer deleted in the same capture");
            assertEquals(SIZE, levelWidth(attached, 0), "an attached texture keeps its storage");
            assertEquals(SIZE, levelWidth(rescued, 0), "a rescued texture is in use again");
            assertEquals(SIZE, levelWidth(earlier, 0), "deleted before the capture");
            assertEquals(SIZE, levelWidth(later, 0), "deleted after the capture");
            assertEquals(before + 3, GLSMTextureLifetime.deferredTexturesAwaitingRelease());
            assertEquals(bound, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "driver binding");
            assertEquals(bound, cachedBinding(0), "cached binding");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMFramebuffer.glDeleteFramebuffers(liveFbo);
            GLSMTextures.glDeleteTextures(new int[] {bound, rescued});
            framesPass(RELEASE_DELAY_FRAMES);
        }
    }

    enum Rejection { ATTACH, BIND_TEXTURE_UNIT }

    @ParameterizedTest
    @EnumSource(Rejection.class)
    void deletedNamesAreRejected(Rejection rejection) {
        final int tex = mipmappedTexture();
        final int other = mipmappedTexture();
        GLSMTextures.glDeleteTextures(tex);
        try {
            switch (rejection) {
                case ATTACH -> {
                    final int fbo = GLSMFramebuffer.glGenFramebuffers();
                    try {
                        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
                        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
                        assertEquals(GL11.GL_NONE, GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
                    } finally {
                        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                        GLSMFramebuffer.glDeleteFramebuffers(fbo);
                    }
                }
                case BIND_TEXTURE_UNIT -> {
                    GLSMTextures.glBindTextureUnit(2, other);
                    GLSMTextures.glBindTextureUnit(2, tex);
                    GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
                    assertEquals(other, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "driver binding");
                    assertEquals(other, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "cached binding");
                }
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTextureUnit(2, 0);
            GLSMTextures.glDeleteTextures(other);
        }
    }

    @Test
    void bindTexturesBindsEachTextureToItsTarget() {
        final int t2d = mipmappedTexture();
        final int t3d = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        try {
            GLSMTextures.glBindTextures(1, new int[] {t2d, t3d});

            assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE), "active unit unchanged");
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            assertEquals(t2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "unit 1 driver binding");
            assertEquals(t2d, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "unit 1 cached binding");
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "unit 2 driver binding");
            assertEquals(t3d, cachedBinding(2), "unit 2 cached binding");
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);

            final int unit0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GLSMTextures.glBindTextures(GLStateManager.MAX_TEXTURE_UNITS - 1, new int[] {t3d, t2d});
            assertEquals(unit0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "an out-of-range multi-bind must not land on the active unit");

            GLSMTextures.glDeleteTextures(t2d);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "delete unbinds a multi-bound texture");
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTextures(1, new int[] {0, 0});
            GLSMTextures.glDeleteTextures(t3d);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void dsaCreated3DTextureIsBoundAs3D() {
        final int tex = RenderSystem.createTexture(GL12.GL_TEXTURE_3D);
        final int other = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, other);
        RenderSystem.texImage3D(tex, GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, SIZE, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        assertEquals(tex, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "texImage3D binds the texture as 3D");
        assertEquals(tex, cachedBinding(0), "cached 3D binding");
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        GLSMTextures.glDeleteTextures(tex);
        GLSMTextures.glDeleteTextures(other);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void createdNon2DTextureIsNotReleasedAs2D() {
        assumeTrue(GLStateManager.capabilities.OpenGL45, "no glCreateTextures on this context");
        final int tex = GLSMTextures.glCreateTextures(GL12.GL_TEXTURE_3D);
        GLSMTextures.glDeleteTextures(tex);
        framesPass(RELEASE_DELAY_FRAMES);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void deletingDetachesOnlyFromBoundFramebuffers() {
        final int tex = mipmappedTexture();
        final int unbound = Attachment.FRAMEBUFFER.attach(tex);
        final int bound = Attachment.FRAMEBUFFER.attach(tex);
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bound);

            GLSMTextures.glDeleteTextures(tex);

            assertEquals(GL11.GL_NONE, GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, unbound);
            assertEquals(tex, GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME));
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(bound);
            GLSMFramebuffer.glDeleteFramebuffers(unbound);
        }
    }

    enum Rescue { PENDING, RELEASED, ATTACHED }

    @ParameterizedTest
    @EnumSource(Rescue.class)
    void rescuedTextureIsEmptyWithDefaultParameters(Rescue rescue) {
        final int tex = mipmappedTexture();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 2);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_R, GL11.GL_GREEN);
        GLSMTextures.glTexParameterf(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_LOD_BIAS, 1.5f);
        GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, (FloatBuffer) BufferUtils.createFloatBuffer(4).put(new float[] {1, 1, 1, 1}).flip());
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        final int fbo = rescue == Rescue.ATTACHED ? Attachment.FRAMEBUFFER.attach(tex) : 0;
        GLSMTextures.glDeleteTextures(tex);
        if (rescue != Rescue.PENDING) framesPass(RELEASE_DELAY_FRAMES);

        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        try {
            assertEquals(rescue == Rescue.ATTACHED ? SIZE : 0, levelWidth(tex, 0), "only an attached texture keeps its storage");
            final int[][] defaults = {
                {GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_LINEAR},
                {GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR},
                {GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT},
                {GL12.GL_TEXTURE_BASE_LEVEL, 0},
                {GL12.GL_TEXTURE_MAX_LEVEL, 1000},
                {GL33.GL_TEXTURE_SWIZZLE_R, GL11.GL_RED},
            };
            for (int[] pair : defaults) {
                assertEquals(pair[1], GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, pair[0]), "driver pname 0x" + Integer.toHexString(pair[0]));
                assertEquals(pair[1], GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, pair[0]), "cached pname 0x" + Integer.toHexString(pair[0]));
            }
            assertEquals(0.0f, GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_LOD_BIAS));
            final FloatBuffer border = BufferUtils.createFloatBuffer(16);
            GL11.glGetTexParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, border);
            assertEquals(0.0f, border.get(0) + border.get(1) + border.get(2) + border.get(3), "border color");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(tex);
            if (fbo != 0) GLSMFramebuffer.glDeleteFramebuffers(fbo);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Rescue.class, names = {"PENDING", "RELEASED"})
    void deletedBufferTextureReleasesItsBufferAndIsReusable(Rescue rescue) {
        final int buffer = GLSMBuffers.glGenBuffers();
        final int tex = GLSMTextures.glGenTextures();
        final int other = GLSMTextures.glGenTextures();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tex);
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL11.GL_RGBA8, buffer);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, other);
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);

            GLSMTextures.glDeleteTextures(tex);
            framesPass(RELEASE_DELAY_FRAMES - 1);
            assertEquals(buffer, bufferStore(tex), "the store must outlive the delete by the delay frames");
            if (rescue == Rescue.RELEASED) {
                framesPass(1);
                assertEquals(other, GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "the release restores the unit's buffer binding");
                assertEquals(0, bufferStore(tex), "the released texture no longer holds its buffer");
                assertEquals(buffer, bufferStore(other), "the release must leave the bound buffer texture alone");
            }

            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tex);
            assertEquals(tex, GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "the deleted name binds again");
            assertEquals(0, bufferStore(tex), "a rescued buffer texture is empty");
            assertEquals(0, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "cached store of the rescued texture");
            assertEquals(GL30.GL_R8, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT), "a rescued buffer texture has the default format");
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
            assertEquals(buffer, bufferStore(tex), "the rescued name takes a buffer again");
            GLSMTextures.glDeleteTextures(tex);
            assertEquals(0, GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "driver binding after deleting the bound buffer texture");
            assertEquals(0, GLSMQueries.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "cached binding after deleting the bound buffer texture");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glDeleteTextures(tex);
            GLSMTextures.glDeleteTextures(other);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void rescuingWithADifferentTargetLeavesTheBoundTextureAlone() {
        final int t3d = GLSMTextures.glGenTextures();
        final int tex = mipmappedTexture();
        try {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMTextures.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GLSMTextures.glDeleteTextures(tex);

            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, tex);

            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "GLSM drops the bind");
            assertEquals(t3d, cachedBinding(0), "cached 3D binding");
            assertEquals(GL11.GL_LINEAR, GL11.glGetTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER));
            framesPass(RELEASE_DELAY_FRAMES);
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "the release must not unbind the 3D texture");
            assertEquals(0, levelWidth(tex, 0), "the mismatched bind must leave the texture deferred");
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glDeleteTextures(t3d);
        }
    }

    @Test
    void deletingAStaleNameKeepsTheBoundTexture() {
        final int live = mipmappedTexture();
        final int stale = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glDeleteTextures(stale);
            GLSMTextures.glDeleteTextures(GLSMTextures.glGenTextures());
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, live);

            GLSMTextures.glDeleteTextures(stale);
            framesPass(RELEASE_DELAY_FRAMES);

            assertEquals(SIZE, levelWidth(live, 0), "a stale delete must not empty the bound texture");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(live);
        }
    }

    enum Pop { NO_PUSH, BEFORE_THE_FLUSH, AFTER_THE_FLUSH, AFTER_THE_NAME_RETURNS }

    @ParameterizedTest
    @EnumSource(Pop.class)
    void aRecycledNameIsReallyBound(Pop pop) {
        final int depth = GLSMAttribStack.getAttribDepth();
        final IntArrayList names = new IntArrayList();
        final int lowerName = mipmappedTexture();
        final int tex = mipmappedTexture();
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            if (pop != Pop.NO_PUSH) GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glDeleteTextures(tex);
            GLSMTextures.glDeleteTextures(lowerName);
            if (pop == Pop.BEFORE_THE_FLUSH) GLSMAttribStack.glPopAttrib();
            names.add(GLSMTextures.glGenTextures());
            if (pop == Pop.AFTER_THE_FLUSH) GLSMAttribStack.glPopAttrib();
            while (!names.contains(tex) && names.size() < 4096) names.add(GLSMTextures.glGenTextures());
            assumeTrue(names.contains(tex), "the driver does not reuse the deleted name");
            if (pop == Pop.AFTER_THE_NAME_RETURNS) GLSMAttribStack.glPopAttrib();

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);

            assertEquals(tex, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "driver binding");
            assertEquals(tex, cachedBinding(0), "cached binding");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMAttribStack.popStateTo(depth);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            for (int i = 0; i < names.size(); i++) GLSMTextures.glDeleteTextures(names.getInt(i));
        }
    }

    @Test
    void retainedStateDoesNotRebindADeletedTexture() {
        final RetainedState retained = new RetainedState();
        final int tex = mipmappedTexture();
        int flushed = 0;
        try {
            final int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_TEXTURE_BIT));
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GLSMAttribStack.retainModifiedState(depth, retained);
            GLSMAttribStack.popStateTo(depth);
            GLSMTextures.glDeleteTextures(tex);
            flushed = GLSMTextures.glGenTextures();

            GLSMAttribStack.applyRetainedState(retained);

            assertEquals(0, cachedBinding(0), "cached binding");
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "driver binding");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(flushed);
        }
    }

    @Test
    void deletingAnImmutableTextureRaisesNoError() {
        final int tex = immutableTexture();

        GLSMTextures.glDeleteTextures(tex);

        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void rescuedImmutableTextureResetsParametersAndDeletesAgain() {
        final int tex = immutableTexture();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMTextures.glDeleteTextures(tex);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);

        assertEquals(GL11.GL_NEAREST_MIPMAP_LINEAR, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
        GLSMTextures.glDeleteTextures(tex);

        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deletingA2DTextureWhileA3DTextureIsBound(boolean deletedIsHidden2D) {
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        final int other = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);

            GLSMTextures.glDeleteTextures(deletedIsHidden2D ? t2d : other);

            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(deletedIsHidden2D ? 0 : t2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "only the deleted texture leaves the hidden 2D binding");
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D));
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(t3d);
            GLSMTextures.glDeleteTextures(deletedIsHidden2D ? other : t2d);
        }
    }
}
