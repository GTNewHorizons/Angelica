package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
public class GLSM_TextureBindingTargetCache_UnitTest {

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
    void popAttribRestoresRecordedTarget() {
        final int t3d = GL11.glGenTextures();
        final int t2d = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);

            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMAttribStack.glPopAttrib();

            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "restore must not re-bind a 3D texture as 2D");
            assertEquals(t3d, GLSMTextures.getBoundTextureForServerState(2), "cache must restore the pre-push binding");
            assertEquals(t3d, GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D), "restore must use the recorded target");
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t3d);
            GLSMTextures.glDeleteTextures(t2d);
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
