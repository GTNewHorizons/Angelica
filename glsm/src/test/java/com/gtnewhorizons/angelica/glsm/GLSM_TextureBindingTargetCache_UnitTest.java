package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.dsa.DSAARB;
import com.gtnewhorizons.angelica.glsm.stacks.RetainedState;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_TextureBindingTargetCache_UnitTest {

    private static final int[] TARGETS = {GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL30.GL_TEXTURE_2D_ARRAY};
    private static final int[] BINDING_PNAMES = {GL11.GL_TEXTURE_BINDING_2D, GL12.GL_TEXTURE_BINDING_3D, GL13.GL_TEXTURE_BINDING_CUBE_MAP, GL30.GL_TEXTURE_BINDING_2D_ARRAY};

    @Test
    void flattenedCacheTracksNon2DTargets() {
        final int t3d = GL11.glGenTextures();
        final int t2d = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            assertEquals(t3d, GLSMTextures.getBoundTextureForServerState(3), "cache must track a 3D bind");
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "3D bind must reach the driver");

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            assertEquals(t2d, GLSMTextures.getBoundTextureForServerState(3), "cache must track the 2D bind after a 3D bind");
            assertEquals(t2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));

            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            assertEquals(t3d, GLSMTextures.getBoundTextureForServerState(3), "cache must track the 3D re-bind");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t3d);
            GLSMTextures.glDeleteTextures(t2d);
        }
    }

    @Test
    void proxyTargetBindIsNeitherForwardedNorCached() {
        final int t2d = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE5);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);

            GLSMTextures.glBindTexture(GL11.GL_PROXY_TEXTURE_2D, 0);
            GLSMTextures.glBindTexture(GL12.GL_PROXY_TEXTURE_3D, t2d);

            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "a proxy target must never reach the driver");
            assertEquals(t2d, GLSMTextures.getBoundTextureForServerState(5), "a proxy bind must not disturb the cache");
            assertEquals(t2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t2d);
        }
    }

    @Test
    void everyTargetKeepsItsOwnBinding() {
        final int[] textures = new int[TARGETS.length];
        for (int i = 0; i < TARGETS.length; i++) textures[i] = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE6);
            for (int i = 0; i < TARGETS.length; i++) GLSMTextures.glBindTexture(TARGETS[i], textures[i]);

            for (int i = 0; i < TARGETS.length; i++) {
                assertEquals(textures[i], GL11.glGetInteger(BINDING_PNAMES[i]), "driver binding for target 0x" + Integer.toHexString(TARGETS[i]));
                assertEquals(textures[i], GLSMQueries.glGetInteger(BINDING_PNAMES[i]), "cached binding for target 0x" + Integer.toHexString(TARGETS[i]));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            for (int target : TARGETS) GLSMTextures.glBindTexture(target, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            for (int texture : textures) GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void popAttribRestoresRecordedTarget() {
        final int t3d = GLSMTextures.glGenTextures();
        final int t2d = GLSMTextures.glGenTextures();
        final int pre2d = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, pre2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);

            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMAttribStack.glPopAttrib();

            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "restore must not re-bind a 3D texture as 2D");
            assertEquals(t3d, GLSMTextures.getBoundTextureForServerState(2), "cache must restore the pre-push binding");
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "restore must use the recorded target");
            assertEquals(pre2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "restore must rebind the 2D target too");
            assertEquals(t3d, GLSMQueries.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "cached 3D binding after pop");
            assertEquals(pre2d, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "cached 2D binding after pop");
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t3d);
            GLSMTextures.glDeleteTextures(t2d);
            GLSMTextures.glDeleteTextures(pre2d);
        }
    }

    @Test
    void popAttribRestoresALastTargetOnlyChange() {
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);

            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            final long calls = GLSMAttribStack.attribBackendCalls;
            GLSMAttribStack.glPopAttrib();

            assertNotEquals(calls, GLSMAttribStack.attribBackendCalls, "a pop that flips only the last target must rebind the unit");
            assertEquals(t2d, GLSMTextures.getBoundTextureForServerState(3), "cache restores the pre-push last target");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t2d);
            GLSMTextures.glDeleteTextures(t3d);
        }
    }

    @Test
    void retainedApplyRestoresALastTargetOnlyChange() {
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        final RetainedState retained = new RetainedState();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);

            final int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_ALL_ATTRIB_BITS));
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMAttribStack.retainModifiedState(depth, retained);
            GLSMAttribStack.popStateTo(depth);
            assertEquals(t2d, GLSMTextures.getBoundTextureForServerState(3), "setup: the pop restores the 2D last target");

            GLSMAttribStack.applyRetainedState(retained);
            assertEquals(t3d, GLSMTextures.getBoundTextureForServerState(3), "the retained apply restores the 3D last target");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t2d);
            GLSMTextures.glDeleteTextures(t3d);
        }
    }

    @Test
    void texImageDefinesTheTargetsTextureNotTheLastBound() {
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            final int uploads2D = TextureInfoCache.INSTANCE.getInfo(t2d).getUploadGeneration();
            final int uploads3D = TextureInfoCache.INSTANCE.getInfo(t3d).getUploadGeneration();

            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);

            assertEquals(uploads2D + 1, TextureInfoCache.INSTANCE.getInfo(t2d).getUploadGeneration(), "the 2D upload defines the 2D texture");
            assertEquals(uploads3D, TextureInfoCache.INSTANCE.getInfo(t3d).getUploadGeneration(), "the 2D upload must not touch the last-bound 3D texture");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t2d);
            GLSMTextures.glDeleteTextures(t3d);
        }
    }

    @Test
    void unitBeyondImageUnitsIsCached() {
        final int unit = GLStateManager.MAX_TEXTURE_UNITS;
        assumeTrue(GLStateManager.MAX_ACTIVE_TEXTURE_UNITS > unit, "driver exposes no units beyond GL_MAX_TEXTURE_IMAGE_UNITS");
        final int t2d = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);

            assertEquals(GL13.GL_TEXTURE0 + unit, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE), "a legal unit beyond the image units must reach the driver");
            assertEquals(GL13.GL_TEXTURE0 + unit, GLSMQueries.glGetInteger(GL13.GL_ACTIVE_TEXTURE), "cached active unit");
            assertEquals(t2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "driver 2D binding");
            assertEquals(t2d, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "cached 2D binding");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t2d);
        }
    }

    @Test
    void bindingATextureToASecondTargetIsInvalidOperation() {
        final int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE12);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());

            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture);
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "a texture keeps the target of its first bind");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "the rejected bind must not reach the driver");
            assertEquals(0, GLSMQueries.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "cached 3D binding stays unbound");
            assertEquals(0, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "driver 3D binding stays unbound");
            assertEquals(texture, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "cached 2D binding is untouched");
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void nameNotGeneratedByGlsmIsForwardedToASecondTarget() {
        final int raw = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE11);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, raw);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, raw);
            assertEquals(GL11.GL_NO_ERROR, GLStateManager.ctx().errorValue, "GLSM does not own this name's lifetime and must not reject it");
            assertEquals(GL11.GL_INVALID_OPERATION, GL11.glGetError(), "the second-target bind must reach the driver");
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(raw);
        }
    }

    @Test
    void deleteClearsANonLastTarget() {
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE11);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMTextures.glDeleteTextures(t2d);

            assertEquals(0, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "cached 2D binding of the deleted texture");
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "driver 2D binding of the deleted texture");
            assertEquals(t3d, GLSMQueries.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "cached 3D binding survives");
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "driver 3D binding survives");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t3d);
        }
    }

    @Test
    void replayRebindsEveryTarget() {
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        final int stray = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE14);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, stray);

            GLSMAttribStack.replayStateToBackend();

            assertEquals(t2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "replay restores a driver-side 2D change");
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "replay restores the 3D binding");
            assertEquals(0, GL11.glGetInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY), "replay unbinds a target the cache holds as 0");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t2d);
            GLSMTextures.glDeleteTextures(t3d);
            GLSMTextures.glDeleteTextures(stray);
        }
    }

    @Test
    void multisampleBindingIsNotPartOfTheTextureBit() {
        assumeTrue(GLStateManager.capabilities.OpenGL32, "multisample textures need GL 3.2");
        final int pushed = GLSMTextures.glGenTextures();
        final int current = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE15);
            GLSMTextures.glBindTexture(GL32.GL_TEXTURE_2D_MULTISAMPLE, pushed);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTexture(GL32.GL_TEXTURE_2D_MULTISAMPLE, current);
            GLSMAttribStack.glPopAttrib();

            assertEquals(current, GLSMQueries.glGetInteger(GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE), "cached multisample binding survives the pop");
            assertEquals(current, GL11.glGetInteger(GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE), "driver multisample binding survives the pop");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL32.GL_TEXTURE_2D_MULTISAMPLE, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(pushed);
            GLSMTextures.glDeleteTextures(current);
        }
    }

    @Test
    void dsaUnitBindCachesTheTexturesOwnTarget() {
        assumeTrue(GLStateManager.capabilities.GL_ARB_direct_state_access, "test requires GL_ARB_direct_state_access");
        final int t3d = GLSMTextures.glCreateTextures(GL12.GL_TEXTURE_3D);
        try {
            new DSAARB().bindTextureToUnit(13, t3d);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE13);

            assertEquals(t3d, GLSMQueries.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "cached 3D binding");
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "driver 3D binding");
            assertEquals(0, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "the 2D slot stays empty");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE13);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t3d);
        }
    }

    @Test
    void textureBufferAttachesToTheBufferTargetAfterA2DBindOnTheSameUnit() {
        final int tbo = GL11.glGenTextures();
        final int t2d = GL11.glGenTextures();
        final int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE7);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);
            assertEquals(tbo, GLSMQueries.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "cache must track a buffer-texture bind");
            assertEquals(tbo, GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "buffer-texture bind must reach the driver");
            assertEquals(GL30.GL_R8, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT), "an unattached buffer texture reports R8");
            assertEquals(0, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING));

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);

            assertEquals(t2d, GLSMTextures.getBoundTextureForServerState(7), "the 2D binding survives the buffer-texture bind");
            assertEquals(tbo, GLSMQueries.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER));
            assertEquals(buffer, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "cached store must belong to the buffer texture");
            assertEquals(GL30.GL_R32UI, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT));
            assertEquals(buffer, GL11.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "driver agrees");
            assertEquals(GL30.GL_R32UI, GL11.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT), "driver internal format");
            assertEquals(t2d, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));

            GLSMBuffers.glDeleteBuffers(buffer);
            if (GLStateManager.vendorIsMesa()) {
                assertEquals(buffer, GL11.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "the texture keeps the deleted buffer");
            }
            assertEquals(buffer, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "the cache keeps the deleted buffer");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMTextures.glDeleteTextures(t2d);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        }
    }

    @Test
    void textureBufferWithoutABoundBufferTextureRaisesInvalidOperation() {
        final int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE8);
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
            assertEquals(GL11.GL_INVALID_OPERATION, GL11.glGetError());
            assertEquals(0, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "texture 0 must not receive the store");
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void popAttribRebindsBufferTexturesOnlyOnUnitsHoldingOne() {
        final int tbo = GL11.glGenTextures();
        final int t2d = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE9);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);

            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            final long calls = GLSMAttribStack.attribBackendCalls;
            GLSMAttribStack.glPopAttrib();
            assertEquals(calls + 3, GLSMAttribStack.attribBackendCalls, "a unit without a buffer texture restores only its 2D binding");

            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE9);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMAttribStack.glPopAttrib();
            assertEquals(tbo, GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "pop restores the buffer texture");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE9);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMTextures.glDeleteTextures(t2d);
        }
    }

    @Test
    void bindTextureUnitZeroUnbindsTheBufferTexture() {
        final int tbo = GL11.glGenTextures();
        final int t2d = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE10);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTextureUnit(10, 0);

            assertEquals(0, GLSMQueries.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "cached buffer binding");
            assertEquals(0, GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "driver buffer binding");
            assertEquals(0, GLSMTextures.getBoundTextureForServerState(10), "cached 2D binding");
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "driver 2D binding");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMTextures.glDeleteTextures(t2d);
        }
    }

    @Test
    void unbindIsNotElidedAcrossTargets() {
        final int t2d = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), "2D unbind after a 3D unbind must reach the driver");
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t2d);
        }
    }
}
