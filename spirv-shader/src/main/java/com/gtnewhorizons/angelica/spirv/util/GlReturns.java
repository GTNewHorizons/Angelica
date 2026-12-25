package com.gtnewhorizons.angelica.spirv.util;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

public final class GlReturns {

    private GlReturns() {}

    public static int copyUtf8(String text, ByteBuffer out) {
        final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        final int pos = out.position();
        final int max = out.remaining();
        final int n = Math.max(0, Math.min(bytes.length, max - 1));
        for (int i = 0; i < n; i++) out.put(pos + i, bytes[i]);
        if (max > 0) out.put(pos + n, (byte) 0);
        return n;
    }

    public static int stringLength(String text) {
        return text == null || text.isEmpty() ? 0 : text.getBytes(StandardCharsets.UTF_8).length + 1;
    }

    public static int roundHalfAwayFromZero(float f) {
        final double r = Math.floor(Math.abs((double) f) + 0.5);
        return (int) (f < 0 ? -r : r);
    }
}
