package com.gtnewhorizons.angelica.vulkan.sync;

import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.vulkan.VK13;

public final class MemoryBarrierMap {

    private static final long ALL_MEMORY_ACCESS = VK13.VK_ACCESS_2_MEMORY_READ_BIT | VK13.VK_ACCESS_2_MEMORY_WRITE_BIT;
    private static final long STORAGE_ACCESS = VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT;
    private static final long TRANSFER_ACCESS = VK13.VK_ACCESS_2_TRANSFER_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;

    private static final long[] ACCESS = new long[Integer.SIZE];
    private static int known;

    static {
        map(GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT, VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT);
        map(GL42.GL_ELEMENT_ARRAY_BARRIER_BIT, VK13.VK_ACCESS_2_INDEX_READ_BIT);
        map(GL42.GL_UNIFORM_BARRIER_BIT, VK13.VK_ACCESS_2_UNIFORM_READ_BIT);
        map(GL42.GL_TEXTURE_FETCH_BARRIER_BIT, VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
        map(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT, STORAGE_ACCESS);
        map(GL42.GL_COMMAND_BARRIER_BIT, VK13.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT);
        map(GL42.GL_PIXEL_BUFFER_BARRIER_BIT, TRANSFER_ACCESS);
        map(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT, TRANSFER_ACCESS);
        map(GL42.GL_BUFFER_UPDATE_BARRIER_BIT, TRANSFER_ACCESS | VK13.VK_ACCESS_2_HOST_READ_BIT);
        map(GL42.GL_FRAMEBUFFER_BARRIER_BIT, VK13.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK13.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT | VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
        map(GL42.GL_TRANSFORM_FEEDBACK_BARRIER_BIT, ALL_MEMORY_ACCESS);
        map(GL42.GL_ATOMIC_COUNTER_BARRIER_BIT, STORAGE_ACCESS);
        map(GL43.GL_SHADER_STORAGE_BARRIER_BIT, STORAGE_ACCESS);
        map(GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT, VK13.VK_ACCESS_2_HOST_READ_BIT);
        map(GL44.GL_QUERY_BUFFER_BARRIER_BIT, VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT);
    }

    private MemoryBarrierMap() {}

    private static void map(int bit, long access) {
        ACCESS[Integer.numberOfTrailingZeros(bit)] = access;
        known |= bit;
    }

    public static long access(int barriers) {
        if (barriers == GL42.GL_ALL_BARRIER_BITS) return ALL_MEMORY_ACCESS;
        long access = 0L;
        for (int rest = barriers & known; rest != 0; rest &= rest - 1) {
            access |= ACCESS[Integer.numberOfTrailingZeros(rest)];
        }
        return access;
    }
}
