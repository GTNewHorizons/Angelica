package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_TextureUploadGeneration_GLTest {

    private static int allocate(int size) {
        final int texId = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texId);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(size * size * 4));
        return texId;
    }

    @Test
    void aLevelBeyondTheShiftWidthClampsToOne() {
        final int texId = allocate(64);
        try {
            assertEquals(64, GLSMTextures.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH));
            assertEquals(1, GLSMTextures.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 6, GL11.GL_TEXTURE_WIDTH));
            assertEquals(1, GLSMTextures.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 31, GL11.GL_TEXTURE_WIDTH));
            assertEquals(1, GLSMTextures.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 32, GL11.GL_TEXTURE_WIDTH));
            assertEquals(1, GLSMTextures.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 64, GL11.GL_TEXTURE_HEIGHT));
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(texId);
        }
    }

    @Test
    void recreatingATextureAtAReusedIdYieldsAFreshInfo() {
        final int texId = allocate(4);
        try {
            final TextureInfo first = TextureInfoCache.INSTANCE.getInfo(texId);
            final int firstGeneration = first.getUploadGeneration();

            TextureInfoCache.INSTANCE.onDeleteTexture(texId);
            final ByteBuffer pixels = BufferUtils.createByteBuffer(4 * 4 * 4);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);

            final TextureInfo second = TextureInfoCache.INSTANCE.getInfo(texId);
            assertNotSame(first, second, "a deleted id drops its entry, so the replacement must be a distinct instance");
            assertEquals(firstGeneration, second.getUploadGeneration(), "generations alias across a delete/recreate cycle, which is exactly why identity has to carry the distinction");
        } finally {
            GLSMTextures.glDeleteTextures(texId);
        }
    }

    @Test
    void anInPlaceRewriteBumpsTheGeneration() {
        final int texId = allocate(4);
        try {
            final TextureInfo info = TextureInfoCache.INSTANCE.getInfo(texId);
            final int afterAlloc = info.getUploadGeneration();
            assertNotEquals(0, afterAlloc);

            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 2, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(2 * 2 * 4));
            assertNotEquals(afterAlloc, info.getUploadGeneration(), "content changed, so anything caching the pixels is stale");

            final int afterSub = info.getUploadGeneration();
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 1, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4));
            assertEquals(afterSub, info.getUploadGeneration(), "only level 0 is tracked");
            // Level 1 was never allocated, so the driver rejects that upload.
            assertEquals(GL11.GL_INVALID_OPERATION, GL11.glGetError());
        } finally {
            GLSMTextures.glDeleteTextures(texId);
        }
    }

    @Test
    void clearingATextureWritesTheColor() {
        assumeTrue(GLStateManager.capabilities.OpenGL44 || GLStateManager.capabilities.GL_ARB_clear_texture, "needs GL 4.4 or ARB_clear_texture");
        final int texId = allocate(4);
        try {
            final ByteBuffer color = BufferUtils.createByteBuffer(4).put(new byte[] {10, 20, 30, 40}).flip();
            GLSMTextures.glClearTexImage(texId, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
            final ByteBuffer out = BufferUtils.createByteBuffer(4 * 4 * 4);
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, out);
            for (int i = 0; i < out.capacity(); i++) assertEquals(color.get(i % 4), out.get(i), "byte " + i);
        } finally {
            GLSMTextures.glDeleteTextures(texId);
        }
    }
}
