package com.gtnewhorizons.angelica.gpu.debug;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebugMessageRelayTest {

    private static final int APPLICATION = KHRDebug.GL_DEBUG_SOURCE_APPLICATION;
    private static final int MARKER = KHRDebug.GL_DEBUG_TYPE_MARKER;
    private static final int HIGH = KHRDebug.GL_DEBUG_SEVERITY_HIGH;

    @AfterEach
    void reset() {
        DebugMessageRelay.setListener(null, 0L);
        DebugMessageRelayFixtures.drainAll();
    }

    private static void deliverError(MemoryStack stack, String message) {
        DebugMessageRelay.deliver(KHRDebug.GL_DEBUG_SEVERITY_HIGH, KHRDebug.GL_DEBUG_TYPE_ERROR, MemoryUtil.memAddress(stack.UTF8(message)));
    }

    @Test
    void getDebugMessageLogDrainsOldestFirstThenReportsEmpty() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            deliverError(stack, "first");
            DebugMessageRelay.deliver(KHRDebug.GL_DEBUG_SEVERITY_MEDIUM, KHRDebug.GL_DEBUG_TYPE_PERFORMANCE, MemoryUtil.memAddress(stack.UTF8("second")));

            final IntBuffer types = stack.mallocInt(4);
            final IntBuffer severities = stack.mallocInt(4);
            final IntBuffer lengths = stack.mallocInt(4);
            final ByteBuffer log = stack.malloc(256);

            assertEquals(2, DebugMessageRelay.drain(4, null, types, null, severities, lengths, log));

            assertEquals(KHRDebug.GL_DEBUG_TYPE_ERROR, types.get(0));
            assertEquals(KHRDebug.GL_DEBUG_TYPE_PERFORMANCE, types.get(1), "the delivered type is stored, not derived from severity");
            assertEquals(KHRDebug.GL_DEBUG_SEVERITY_HIGH, severities.get(0));
            assertEquals(KHRDebug.GL_DEBUG_SEVERITY_MEDIUM, severities.get(1));
            assertEquals("first".length() + 1, lengths.get(0), "GL counts the NUL terminator");

            log.flip();
            final byte[] bytes = new byte[log.remaining()];
            log.get(bytes);
            final String flat = new String(bytes, StandardCharsets.UTF_8);
            assertTrue(flat.startsWith("first\0"), () -> "oldest first, NUL separated: " + flat);

            assertEquals(0, DebugMessageRelay.drain(4, null, null, null, null, null, stack.malloc(64)));
        }
    }

    @Test
    void nullListenerUnregisters() {
        final int[] calls = new int[1];
        DebugMessageRelay.setListener((source, type, id, severity, length, msg, userParam) -> calls[0]++, 0L);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            deliverError(stack, "before");
        }
        DebugMessageRelay.setListener(null, 0L);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            deliverError(stack, "after");
        }
        assertEquals(1, calls[0], "only the message delivered before unregistering reaches the listener");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            assertTrue(DebugMessageRelay.drain(8, null, null, null, null, null, stack.malloc(512)) > 0);
        }
    }

    @Test
    void sourceAndIdReachTheLog() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            DebugMessageRelay.deliver(APPLICATION, MARKER, 77, HIGH, MemoryUtil.memAddress(stack.UTF8("m")));
        }
        final IntBuffer sources = IntBuffer.allocate(1);
        final IntBuffer ids = IntBuffer.allocate(1);
        assertEquals(1, DebugMessageRelay.drain(1, sources, null, ids, null, null, null));
        assertEquals(APPLICATION, sources.get(0));
        assertEquals(77, ids.get(0));
    }

    @Test
    void drainStopsWhenTheMessageLogIsTooSmall() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            deliverError(stack, "a long message");

            assertEquals(0, DebugMessageRelay.drain(4, null, null, null, null, null, stack.malloc(4)));
        }
    }
}
