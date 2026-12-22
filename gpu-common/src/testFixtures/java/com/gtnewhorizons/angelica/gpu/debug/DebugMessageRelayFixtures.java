package com.gtnewhorizons.angelica.gpu.debug;

import java.nio.ByteBuffer;

public final class DebugMessageRelayFixtures {
    private DebugMessageRelayFixtures() {}

    public static void drainAll() {
        final ByteBuffer log = ByteBuffer.allocate(4096);
        while (DebugMessageRelay.drain(64, null, null, null, null, null, log) > 0) {
            log.clear();
        }
    }
}
