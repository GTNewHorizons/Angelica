package com.gtnewhorizons.angelica.vulkan.resource;

import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

public final class Swizzle {

    public static final int IDENTITY = pack(VK10.VK_COMPONENT_SWIZZLE_R, VK10.VK_COMPONENT_SWIZZLE_G, VK10.VK_COMPONENT_SWIZZLE_B, VK10.VK_COMPONENT_SWIZZLE_A);

    private Swizzle() {}

    public static int pack(int r, int g, int b, int a) {
        return r | g << 8 | b << 16 | a << 24;
    }

    public static int component(int packed, int index) {
        return packed >>> (index << 3) & 0xFF;
    }

    public static int fromGl(int gl) {
        return switch (gl) {
            case GL11.GL_RED -> VK10.VK_COMPONENT_SWIZZLE_R;
            case GL11.GL_GREEN -> VK10.VK_COMPONENT_SWIZZLE_G;
            case GL11.GL_BLUE -> VK10.VK_COMPONENT_SWIZZLE_B;
            case GL11.GL_ALPHA -> VK10.VK_COMPONENT_SWIZZLE_A;
            case GL11.GL_ZERO -> VK10.VK_COMPONENT_SWIZZLE_ZERO;
            case GL11.GL_ONE -> VK10.VK_COMPONENT_SWIZZLE_ONE;
            default -> throw new IllegalArgumentException("Unknown GL swizzle: 0x" + Integer.toHexString(gl));
        };
    }

    public static int compose(int base, int glR, int glG, int glB, int glA) {
        return pack(select(base, fromGl(glR)), select(base, fromGl(glG)), select(base, fromGl(glB)), select(base, fromGl(glA)));
    }

    private static int select(int base, int user) {
        return user >= VK10.VK_COMPONENT_SWIZZLE_R ? component(base, user - VK10.VK_COMPONENT_SWIZZLE_R) : user;
    }
}
