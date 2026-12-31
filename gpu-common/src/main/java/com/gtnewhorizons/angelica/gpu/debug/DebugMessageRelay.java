package com.gtnewhorizons.angelica.gpu.debug;

import java.nio.charset.StandardCharsets;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

public final class DebugMessageRelay {

    private static final Logger LOG = LogManager.getLogger("Angelica/GPU");
    private static final int RING_CAPACITY = 64;

    private record Registration(GLDebugMessageListener listener, long userParam) {}

    // One reference, so the callback thread never pairs a listener with another's userParam.
    private static volatile Registration registration;

    private static final String[] ringMessages = new String[RING_CAPACITY];
    private static final int[] ringSeverities = new int[RING_CAPACITY];
    private static final int[] ringTypes = new int[RING_CAPACITY];
    private static final int[] ringSources = new int[RING_CAPACITY];
    private static final int[] ringIds = new int[RING_CAPACITY];
    private static int ringHead;
    private static int ringCount;

    private DebugMessageRelay() {}

    public static synchronized void setListener(GLDebugMessageListener newListener, long userParam) {
        registration = newListener != null ? new Registration(newListener, userParam) : null;
    }

    public static synchronized void release(@Nullable GLDebugMessageListener listener) {
        final Registration now = registration;
        if (now != null && now.listener == listener) registration = null;
    }

    public static void deliver(int severity, int type, long utf8Message) {
        deliver(KHRDebug.GL_DEBUG_SOURCE_API, type, 0, severity, utf8Message);
    }

    public static void deliver(int source, int type, int id, int severity, long utf8Message) {
        final Registration target = registration;

        record(source, type, id, severity, utf8Message);

        if (target == null) return;
        final int length = MemoryUtil.memByteBufferNT1(utf8Message).remaining();
        try {
            target.listener().onMessage(source, type, id, severity, length, utf8Message, target.userParam());
        } catch (Throwable t) {
            LOG.warn("GL debug message callback threw", t);
        }
    }

    private static synchronized void record(int source, int type, int id, int severity, long message) {
        ringMessages[ringHead] = MemoryUtil.memUTF8(message);
        ringSeverities[ringHead] = severity;
        ringTypes[ringHead] = type;
        ringSources[ringHead] = source;
        ringIds[ringHead] = id;
        ringHead = (ringHead + 1) % RING_CAPACITY;
        if (ringCount < RING_CAPACITY) ringCount++;
    }

    public static synchronized int drain(int count, IntBuffer sources, IntBuffer types, IntBuffer ids,
        IntBuffer severities, IntBuffer lengths, ByteBuffer messageLog) {
        int written = 0;
        while (written < count && ringCount > 0) {
            final int tail = (ringHead - ringCount + RING_CAPACITY) % RING_CAPACITY;
            final byte[] utf8 = ringMessages[tail].getBytes(StandardCharsets.UTF_8);
            final int needed = utf8.length + 1; // GL counts the NUL terminator in `lengths`
            if (messageLog != null && messageLog.remaining() < needed) break;

            if (messageLog != null) {
                messageLog.put(utf8).put((byte) 0);
            }
            final int severity = ringSeverities[tail];
            if (sources != null) sources.put(ringSources[tail]);
            if (types != null) types.put(ringTypes[tail]);
            if (ids != null) ids.put(ringIds[tail]);
            if (severities != null) severities.put(severity);
            if (lengths != null) lengths.put(needed);

            ringMessages[tail] = null;
            ringCount--;
            written++;
        }
        return written;
    }
}
