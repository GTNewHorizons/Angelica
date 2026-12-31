package com.gtnewhorizons.angelica.glsm.texture;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

public final class TextureTargets {

    private TextureTargets() {}

    public static boolean isProxyTarget(int target) {
        return switch (target) {
            case GL11.GL_PROXY_TEXTURE_1D,
                 GL11.GL_PROXY_TEXTURE_2D,
                 GL12.GL_PROXY_TEXTURE_3D,
                 GL13.GL_PROXY_TEXTURE_CUBE_MAP,
                 GL30.GL_PROXY_TEXTURE_1D_ARRAY,
                 GL30.GL_PROXY_TEXTURE_2D_ARRAY,
                 GL31.GL_PROXY_TEXTURE_RECTANGLE,
                 GL32.GL_PROXY_TEXTURE_2D_MULTISAMPLE,
                 GL32.GL_PROXY_TEXTURE_2D_MULTISAMPLE_ARRAY,
                 GL40.GL_PROXY_TEXTURE_CUBE_MAP_ARRAY -> true;
            default -> false;
        };
    }

    private static final int TEXTURE_1D = 0;
    public static final int TEXTURE_2D = 1;
    private static final int TEXTURE_3D = 2;
    private static final int TEXTURE_CUBE_MAP = 3;
    private static final int TEXTURE_1D_ARRAY = 4;
    private static final int TEXTURE_2D_ARRAY = 5;
    private static final int TEXTURE_RECTANGLE = 6;
    public static final int TEXTURE_BUFFER = 7;
    private static final int TEXTURE_2D_MULTISAMPLE = 8;
    private static final int TEXTURE_2D_MULTISAMPLE_ARRAY = 9;
    private static final int TEXTURE_CUBE_MAP_ARRAY = 10;
    public static final int TARGET_COUNT = 11;
    public static final int ALL_TARGETS = (1 << TARGET_COUNT) - 1;

    private static final int[] TARGETS = {
        GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY,
        GL31.GL_TEXTURE_RECTANGLE, GL31.GL_TEXTURE_BUFFER, GL32.GL_TEXTURE_2D_MULTISAMPLE, GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY
    };

    private static final int[] BINDING_QUERIES = {
        GL11.GL_TEXTURE_BINDING_1D, GL11.GL_TEXTURE_BINDING_2D, GL12.GL_TEXTURE_BINDING_3D, GL13.GL_TEXTURE_BINDING_CUBE_MAP, GL30.GL_TEXTURE_BINDING_1D_ARRAY,
        GL30.GL_TEXTURE_BINDING_2D_ARRAY, GL31.GL_TEXTURE_BINDING_RECTANGLE, GL31.GL_TEXTURE_BINDING_BUFFER, GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE,
        GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE_ARRAY, GL40.GL_TEXTURE_BINDING_CUBE_MAP_ARRAY
    };

    public static int index(int target) {
        return switch (target) {
            case GL11.GL_TEXTURE_1D -> TEXTURE_1D;
            case GL11.GL_TEXTURE_2D -> TEXTURE_2D;
            case GL12.GL_TEXTURE_3D -> TEXTURE_3D;
            case GL13.GL_TEXTURE_CUBE_MAP -> TEXTURE_CUBE_MAP;
            case GL30.GL_TEXTURE_1D_ARRAY -> TEXTURE_1D_ARRAY;
            case GL30.GL_TEXTURE_2D_ARRAY -> TEXTURE_2D_ARRAY;
            case GL31.GL_TEXTURE_RECTANGLE -> TEXTURE_RECTANGLE;
            case GL31.GL_TEXTURE_BUFFER -> TEXTURE_BUFFER;
            case GL32.GL_TEXTURE_2D_MULTISAMPLE -> TEXTURE_2D_MULTISAMPLE;
            case GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY -> TEXTURE_2D_MULTISAMPLE_ARRAY;
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> TEXTURE_CUBE_MAP_ARRAY;
            default -> -1;
        };
    }

    public static boolean isLayered(int target) {
        return switch (target) {
            case GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY,
                 GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY -> true;
            default -> false;
        };
    }

    public static int bindingQueryIndex(int pname) {
        for (int i = 0; i < TARGET_COUNT; i++) {
            if (BINDING_QUERIES[i] == pname) return i;
        }
        return -1;
    }

    public static int bindingTarget(int imageTarget) {
        return switch (imageTarget) {
            case GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X, GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_X, GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_Y,
                 GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Y, GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_Z, GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z -> GL13.GL_TEXTURE_CUBE_MAP;
            default -> {
                if (index(imageTarget) < 0) throw new UnsupportedOperationException("No texture binding target for 0x" + Integer.toHexString(imageTarget));
                yield imageTarget;
            }
        };
    }

    public static boolean savedByTextureBit(int index) {
        return index != TEXTURE_2D_MULTISAMPLE && index != TEXTURE_2D_MULTISAMPLE_ARRAY;
    }

    public static int supportedTargets(boolean desktop, boolean buffer, boolean multisample, boolean multisampleArray, boolean cubeMapArray) {
        int mask = ALL_TARGETS;
        if (!desktop) mask &= ~(1 << TEXTURE_1D | 1 << TEXTURE_1D_ARRAY | 1 << TEXTURE_RECTANGLE);
        if (!buffer) mask &= ~(1 << TEXTURE_BUFFER);
        if (!multisample) mask &= ~(1 << TEXTURE_2D_MULTISAMPLE);
        if (!multisampleArray) mask &= ~(1 << TEXTURE_2D_MULTISAMPLE_ARRAY);
        if (!cubeMapArray) mask &= ~(1 << TEXTURE_CUBE_MAP_ARRAY);
        return mask;
    }

    public static int target(int index) {
        return TARGETS[index];
    }

    public static int bindingQuery(int target) {
        final int index = index(target);
        return index < 0 ? GL11.GL_TEXTURE_BINDING_2D : BINDING_QUERIES[index];
    }
}
