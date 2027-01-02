package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.lang.ref.WeakReference;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@VkGlRig
class UploadSourceTest extends GlSuite {

    private static final int UPLOADS_UNTIL_COMPILED = 20_000;
    private static final int UPLOADS_PER_COLLECTION = 200;
    private static final int COLLECTIONS = 100;

    private WeakReference<Buffer> source;
    private int upload;
    private int kept;

    enum Upload { BYTES, LONGS, TEXTURE }

    @ParameterizedTest
    @EnumSource
    void aSourceIsNotFreedDuringItsUpload(Upload kind) {
        final int name = buf.gen();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, name);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex.gen());
        final Faults.Handler collecting = (method, _, real) -> {
            if (upload >= UPLOADS_UNTIL_COMPILED && upload % UPLOADS_PER_COLLECTION == 0 && (method.equals("allocate") || method.equals("createImage"))) {
                System.gc();
                if (source.get() != null) kept++;
            }
            return real.call();
        };
        try (Faults _ = kind == Upload.TEXTURE ? Faults.intercept(Reflect.get(GlRig.session(), "images"), "backing", collecting) : Faults.intercept(GlRigAccess.buffer(GlRig.session(), name), "memory", collecting)) {
            for (; upload < UPLOADS_UNTIL_COMPILED + COLLECTIONS * UPLOADS_PER_COLLECTION; upload++) {
                final int size = 1 + upload % 2;
                switch (kind) {
                    case BYTES -> uploadBytes(size);
                    case LONGS -> uploadLongs(size);
                    case TEXTURE -> uploadTexture(size);
                }
                if (upload % 256 == 0) GlRig.nextFrame();
            }
        }
        assertEquals(COLLECTIONS, kept, "sources still reachable during their upload");
    }

    private void uploadBytes(int size) {
        final ByteBuffer data = BufferUtils.createByteBuffer(size);
        source = new WeakReference<>(data);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
    }

    private void uploadLongs(int size) {
        final LongBuffer data = BufferUtils.createLongBuffer(size);
        source = new WeakReference<>(data);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
    }

    private void uploadTexture(int width) {
        final ShortBuffer pixels = BufferUtils.createShortBuffer(width * 2);
        source = new WeakReference<>(pixels);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
    }
}
