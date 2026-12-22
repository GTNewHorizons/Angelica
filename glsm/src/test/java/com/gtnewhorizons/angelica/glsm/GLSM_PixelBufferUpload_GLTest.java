package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
public class GLSM_PixelBufferUpload_GLTest {

    private static final int OFFSET = 8;

    enum Upload {
        TEX_IMAGE_1D(GL11.GL_TEXTURE_1D, 4),
        TEX_SUB_IMAGE_1D(GL11.GL_TEXTURE_1D, 4),
        TEX_IMAGE_3D(GL12.GL_TEXTURE_3D, 8),
        TEX_SUB_IMAGE_3D(GL12.GL_TEXTURE_3D, 8);

        final int target;
        final int texels;

        Upload(int target, int texels) {
            this.target = target;
            this.texels = texels;
        }

        void allocate() {
            switch (this) {
                case TEX_SUB_IMAGE_1D -> GLSMTextures.glTexImage1D(target, 0, GL11.GL_RGBA8, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                case TEX_SUB_IMAGE_3D -> GLSMTextures.glTexImage3D(target, 0, GL11.GL_RGBA8, 2, 2, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                default -> {}
            }
        }

        void uploadFromBoundBuffer() {
            switch (this) {
                case TEX_IMAGE_1D -> GLSMTextures.glTexImage1D(target, 0, GL11.GL_RGBA8, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) OFFSET);
                case TEX_SUB_IMAGE_1D -> GLSMTextures.glTexSubImage1D(target, 0, 0, 4, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) OFFSET);
                case TEX_IMAGE_3D -> GLSMTextures.glTexImage3D(target, 0, GL11.GL_RGBA8, 2, 2, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) OFFSET);
                case TEX_SUB_IMAGE_3D -> GLSMTextures.glTexSubImage3D(target, 0, 0, 0, 0, 2, 2, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) OFFSET);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Upload.class)
    void uploadsFromPixelUnpackBufferAtOffset(Upload upload) {
        final int bytes = upload.texels * 4;
        final ByteBuffer source = BufferUtils.createByteBuffer(OFFSET + bytes);
        for (int i = 0; i < OFFSET; i++) source.put(i, (byte) 0xEE);
        for (int i = 0; i < bytes; i++) source.put(OFFSET + i, (byte) (i + 1));

        final int tex = GLSMTextures.glGenTextures();
        final int pbo = GLSMBuffers.glGenBuffers();
        try {
            GLSMTextures.glBindTexture(upload.target, tex);
            upload.allocate();
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
            GLSMBuffers.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, source, GL15.GL_STREAM_DRAW);
            upload.uploadFromBoundBuffer();

            final ByteBuffer actual = BufferUtils.createByteBuffer(bytes);
            GL11.glGetTexImage(upload.target, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
            for (int i = 0; i < bytes; i++) {
                assertEquals((byte) (i + 1), actual.get(i), "texel " + i / 4 + " channel " + i % 4);
            }
        } finally {
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(pbo);
            GLSMTextures.glBindTexture(upload.target, 0);
            GLSMTextures.glDeleteTextures(tex);
        }
    }
}
