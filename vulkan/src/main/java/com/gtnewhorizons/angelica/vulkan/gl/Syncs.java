package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.vulkan.frame.GlSyncTable;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

import java.nio.IntBuffer;

final class Syncs {

    private final VulkanSession session;
    private final GlSyncTable table = new GlSyncTable();

    Syncs(VulkanSession session) {
        this.session = session;
    }

    long fenceSync(int condition, int flags) {
        if (condition != GL32.GL_SYNC_GPU_COMMANDS_COMPLETE) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return 0L;
        }
        if (flags != 0) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return 0L;
        }
        return table.fence(session.operation().recorder);
    }

    int clientWaitSync(long sync, int flags, long timeoutNanos) {
        final int result = (flags & ~GL32.GL_SYNC_FLUSH_COMMANDS_BIT) != 0 ? GL32.GL_WAIT_FAILED : table.clientWait(sync, flags, timeoutNanos, session.recorder().recorder, session.recorders);
        if (result == GL32.GL_WAIT_FAILED) GLStateManager.recordError(GL11.GL_INVALID_VALUE);
        return result;
    }

    void waitSync(long sync, int flags, long timeoutNanos) {
        if (flags != 0 || timeoutNanos != GL32.GL_TIMEOUT_IGNORED || !table.waitSync(sync, session.operation().recorder)) GLStateManager.recordError(GL11.GL_INVALID_VALUE);
    }

    int getSynci(long sync, int pname, @Nullable IntBuffer length) {
        final int status = table.status(sync, session.recorder().recorder, session.recorders.timeline());
        if (status == 0) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return 0;
        }
        final int value;
        switch (pname) {
            case GL32.GL_OBJECT_TYPE -> value = GL32.GL_SYNC_FENCE;
            case GL32.GL_SYNC_STATUS -> value = status;
            case GL32.GL_SYNC_CONDITION -> value = GL32.GL_SYNC_GPU_COMMANDS_COMPLETE;
            case GL32.GL_SYNC_FLAGS -> value = 0;
            default -> {
                GLStateManager.recordError(GL11.GL_INVALID_ENUM);
                return 0;
            }
        }
        if (length != null && length.hasRemaining()) length.put(length.position(), 1);
        return value;
    }

    void deleteSync(long sync) {
        if (sync != 0L && !table.delete(sync)) GLStateManager.recordError(GL11.GL_INVALID_VALUE);
    }
}
