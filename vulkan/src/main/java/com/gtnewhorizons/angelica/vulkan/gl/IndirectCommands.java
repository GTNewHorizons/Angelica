package com.gtnewhorizons.angelica.vulkan.gl;

import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VkDispatchIndirectCommand;
import org.lwjgl.vulkan.VkDrawIndexedIndirectCommand;

final class IndirectCommands {

    private IndirectCommands() {}

    static int stride(int glStride) {
        return glStride == 0 ? VkDrawIndexedIndirectCommand.SIZEOF : glStride;
    }

    static int check(long offset, int drawCount, int glStride, long bufferSize) {
        if (drawCount < 0 || glStride < 0 || glStride % Integer.BYTES != 0) return GL11.GL_INVALID_VALUE;
        if (drawCount == 0) return within(offset, 0L, Long.MAX_VALUE);
        return within(offset, (long) (drawCount - 1) * stride(glStride) + VkDrawIndexedIndirectCommand.SIZEOF, bufferSize);
    }

    static int checkDispatch(long offset, long bufferSize) {
        return within(offset, VkDispatchIndirectCommand.SIZEOF, bufferSize);
    }

    private static int within(long offset, long bytes, long bufferSize) {
        if (offset < 0L || offset % Integer.BYTES != 0L) return GL11.GL_INVALID_VALUE;
        return offset <= bufferSize - bytes ? GL11.GL_NO_ERROR : GL11.GL_INVALID_OPERATION;
    }

    static int batch(int stride, int maxDrawCount) {
        return stride < VkDrawIndexedIndirectCommand.SIZEOF ? 1 : maxDrawCount;
    }
}
