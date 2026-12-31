package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import org.lwjgl.opengl.GL32;

final class SyncRig {

    static final long SECOND = 1_000_000_000L;
    private static final long SLICE = 10_000_000L;
    private static final long LIMIT = 5 * SECOND;
    private static final long COPY_BYTES = 64L << 20;
    private static final long LONG_ENOUGH = SECOND / 5;

    private static int copies;

    private SyncRig() {}

    static long fence() {
        return GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
    }

    static boolean signalled(int status) {
        return status == GL32.GL_ALREADY_SIGNALED || status == GL32.GL_CONDITION_SATISFIED;
    }

    private static void copy(int a, int b, int count) {
        for (int i = 0; i < count; i++) {
            Buf.copy((i & 1) == 0 ? a : b, 0L, (i & 1) == 0 ? b : a, 0L, COPY_BYTES);
        }
    }

    static void longCopies(Buf buf) {
        final int a = buf.empty(COPY_BYTES);
        final int b = buf.empty(COPY_BYTES);
        for (int count = 100; copies == 0; count *= 2) {
            GLSMDraws.glFinish();
            final long start = System.nanoTime();
            copy(a, b, count);
            GLSMDraws.glFinish();
            if (System.nanoTime() - start >= LONG_ENOUGH || count >= 6400) copies = count;
        }
        copy(a, b, copies);
    }

    static boolean waitFlushing(long fence) {
        final long deadline = System.nanoTime() + LIMIT;
        int status;
        do {
            status = GLSMBuffers.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, SLICE);
        } while (status == GL32.GL_TIMEOUT_EXPIRED && System.nanoTime() < deadline);
        return signalled(status);
    }
}
