package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.sdlgpu.pipeline.EBOSplitScanner;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class UboShadowSubDataTest {

    private static SDLGPURenderBackend backend;
    private static ResourceManager resourceManager;

    @BeforeAll
    static void createBackend() {
        backend = new SDLGPURenderBackend();
        resourceManager = SdlTestRig.resourceManagerOf(backend);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void subDataFromANonZeroPositionLandsAtTheAbsoluteShadowOffset(boolean direct) {
        final int glId = backend.genBuffers();
        backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, glId);
        backend.bufferData(GL31.GL_UNIFORM_BUFFER, 64, GL15.GL_DYNAMIC_DRAW);

        final ByteBuffer payload = direct ? ByteBuffer.allocateDirect(32) : ByteBuffer.allocate(32);
        try {
            for (int i = 16; i < 24; i++) payload.put(i, (byte) (0x10 + (i - 16)));
            payload.position(16).limit(24);

            backend.bufferSubData(GL31.GL_UNIFORM_BUFFER, 40, payload);

            final ByteBuffer shadow = resourceManager.getUboShadow(glId);
            for (int i = 0; i < 8; i++) {
                assertEquals((byte) (0x10 + i), shadow.get(40 + i), "byte " + i + " must land at the absolute shadow offset, not payload.position()+offset");
            }
            assertEquals(16, payload.position(), "bufferSubData must not move the caller's buffer position");
            assertEquals(24, payload.limit(), "bufferSubData must not move the caller's buffer limit");
        } finally {
            backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            backend.deleteBuffers(glId);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 12, 16, 20})
    void sizeOnlyRespecifyZeroesTheWholeStore(int size) {
        final int glId = backend.genBuffers();
        final ByteBuffer old = MemoryUtil.memAlloc(32);
        try {
            MemoryUtil.memSet(old, 0xFF);
            backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, glId);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, old, GL15.GL_DYNAMIC_DRAW);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, (long) size, GL15.GL_DYNAMIC_DRAW);

            final ByteBuffer shadow = resourceManager.getUboShadow(glId);
            for (int i = 0; i < size; i++) assertEquals((byte) 0, shadow.get(i), "byte " + i);
        } finally {
            MemoryUtil.memFree(old);
            backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            backend.deleteBuffers(glId);
        }
    }

    @Test
    void restartSplitsAreCachedPerIndexUntilTheBufferChanges() {
        final int glId = backend.genBuffers();
        backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, glId);
        final ByteBuffer shadow = resourceManager.getOrAllocEboShadow(glId, 8);
        final ByteBuffer payload = ByteBuffer.allocateDirect(2).order(ByteOrder.nativeOrder());
        try {
            for (int i = 0; i < 4; i++) shadow.putShort(i * 2, (short) i);
            final EBOSplitScanner.EboSplit[] atOne = resourceManager.getOrScanSplits(glId, GL11.GL_UNSIGNED_SHORT, 1);
            final EBOSplitScanner.EboSplit[] atThree = resourceManager.getOrScanSplits(glId, GL11.GL_UNSIGNED_SHORT, 3);
            assertEquals(2, atOne.length);
            assertEquals(1, atThree.length);
            assertSame(atOne, resourceManager.getOrScanSplits(glId, GL11.GL_UNSIGNED_SHORT, 1));
            assertSame(atThree, resourceManager.getOrScanSplits(glId, GL11.GL_UNSIGNED_SHORT, 3));

            payload.putShort(0, (short) 9);
            backend.bufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 2, payload);
            assertEquals(1, resourceManager.getOrScanSplits(glId, GL11.GL_UNSIGNED_SHORT, 1).length);
        } finally {
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            backend.deleteBuffers(glId);
        }
        assertNull(resourceManager.getOrScanSplits(glId, GL11.GL_UNSIGNED_SHORT, 1));
    }

    @Test
    void indexShadowFollowsArrayTargetWritesAndDropsWhenOutOfRange() {
        final int glId = backend.genBuffers();
        backend.bindBuffer(GL15.GL_ARRAY_BUFFER, glId);
        final ByteBuffer shadow = resourceManager.getOrAllocEboShadow(glId, 8);
        final ByteBuffer payload = ByteBuffer.allocateDirect(4).put(0, (byte) 7);
        try {
            backend.bufferSubData(GL15.GL_ARRAY_BUFFER, 4, payload);
            assertEquals((byte) 7, shadow.get(4));
            backend.bufferSubData(GL15.GL_ARRAY_BUFFER, 6, payload);
            assertNull(resourceManager.getEboShadow(glId));
        } finally {
            backend.bindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            backend.deleteBuffers(glId);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void eboSubDataCopiesPositionedSourcesExactlyOnce(boolean direct) {
        final int glId = backend.genBuffers();
        backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, glId);
        final ByteBuffer shadow = resourceManager.getOrAllocEboShadow(glId, 64);
        final ByteBuffer payload = direct ? ByteBuffer.allocateDirect(32) : ByteBuffer.allocate(32);
        try {
            for (int i = 0; i < 32; i++) payload.put(i, (byte) (i + 1));
            payload.position(8).limit(16);
            shadow.position(3);
            backend.bufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 24, payload);
            for (int i = 0; i < 8; i++) assertEquals((byte) (9 + i), shadow.get(24 + i));
            assertEquals(8, payload.position());
            assertEquals(16, payload.limit());
        } finally {
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            backend.deleteBuffers(glId);
        }
    }

    @Test
    void secondSubDataDoesNotDriftFromAStalePriorShadowPosition() {
        final int glId = backend.genBuffers();
        backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, glId);
        backend.bufferData(GL31.GL_UNIFORM_BUFFER, 64, GL15.GL_DYNAMIC_DRAW);

        final ByteBuffer a = MemoryUtil.memAlloc(8);
        final ByteBuffer b = MemoryUtil.memAlloc(8);
        try {
            for (int i = 0; i < 8; i++) a.put(i, (byte) 1);
            for (int i = 0; i < 8; i++) b.put(i, (byte) 2);

            backend.bufferSubData(GL31.GL_UNIFORM_BUFFER, 0, a);
            backend.bufferSubData(GL31.GL_UNIFORM_BUFFER, 8, b);

            final ByteBuffer shadow = resourceManager.getUboShadow(glId);
            for (int i = 0; i < 8; i++) assertEquals((byte) 1, shadow.get(i));
            for (int i = 0; i < 8; i++) assertEquals((byte) 2, shadow.get(8 + i));
        } finally {
            MemoryUtil.memFree(a);
            MemoryUtil.memFree(b);
        }
    }
}
