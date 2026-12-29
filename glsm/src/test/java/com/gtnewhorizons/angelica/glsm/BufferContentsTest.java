package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BufferContentsTest {

    private static final int FULL = BufferContents.MAX_BYTES / BufferContents.MAX_BUFFER_BYTES;

    private final ByteBuffer data = ByteBuffer.allocateDirect(BufferContents.MAX_BUFFER_BYTES + 1);

    @AfterEach
    void forgetAll() {
        for (int buffer = 1; buffer <= FULL + 1; buffer++) BufferContents.onDelete(buffer);
    }

    private void store(int buffer, int size) {
        data.put(size - 1, (byte) buffer);
        BufferContents.store(buffer, memAddress0(data), size, true);
    }

    private static boolean isKept(int buffer) {
        final ByteBuffer last = ByteBuffer.allocateDirect(1);
        if (!BufferContents.read(buffer, BufferContents.MAX_BUFFER_BYTES - 1L, last)) return false;
        assertEquals((byte) buffer, last.get(0));
        return true;
    }

    @Test
    void theLeastRecentlyReadCopyMakesRoom() {
        for (int buffer = 1; buffer <= FULL; buffer++) store(buffer, BufferContents.MAX_BUFFER_BYTES);
        assertTrue(isKept(1));
        store(FULL + 1, BufferContents.MAX_BUFFER_BYTES);
        assertFalse(isKept(2));
        assertTrue(isKept(1));
        for (int buffer = 3; buffer <= FULL + 1; buffer++) assertTrue(isKept(buffer), "buffer " + buffer);
    }

    @Test
    void aBufferThatTheGpuWritesGetsNoCopyUntilItsDelete() {
        BufferContents.onGpuWritable(1);
        store(1, BufferContents.MAX_BUFFER_BYTES);
        assertFalse(isKept(1));
        BufferContents.onDelete(1);
        store(1, BufferContents.MAX_BUFFER_BYTES);
        assertTrue(isKept(1));
    }

    @Test
    void aBufferThatGrewTooLargeLosesItsCopy() {
        store(1, BufferContents.MAX_BUFFER_BYTES);
        store(1, BufferContents.MAX_BUFFER_BYTES + 1);
        assertFalse(isKept(1));
    }
}
