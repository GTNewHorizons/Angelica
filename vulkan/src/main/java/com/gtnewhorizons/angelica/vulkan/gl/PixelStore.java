package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

final class PixelStore {

    private @Nullable GLContextState context;
    private @Nullable PixelStoreState unpack;
    private @Nullable PixelStoreState pack;

    static int check(int pname, int param) {
        if (!PixelStoreState.isPixelStore(pname)) return GL11.GL_INVALID_ENUM;
        return switch (pname) {
            case GL11.GL_UNPACK_ALIGNMENT, GL11.GL_PACK_ALIGNMENT -> param == 1 || param == 2 || param == 4 || param == 8 ? GL11.GL_NO_ERROR : GL11.GL_INVALID_VALUE;
            case GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_PACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST, GL11.GL_PACK_LSB_FIRST -> GL11.GL_NO_ERROR;
            default -> param >= 0 ? GL11.GL_NO_ERROR : GL11.GL_INVALID_VALUE;
        };
    }

    void set(GLContextState c, int pname, int param) {
        if (context != c) {
            forget();
            context = c;
        }
        if (PixelStoreState.isPack(pname)) pack = next(pack, c.pixelPackState, pname, param);
        else unpack = next(unpack, c.pixelUnpackState, pname, param);
    }

    private static @Nullable PixelStoreState next(@Nullable PixelStoreState issued, PixelStoreState cached, int pname, int param) {
        final PixelStoreState next = (issued == null ? cached : issued).with(pname, param);
        return next.equals(cached) ? null : next;
    }

    void forget() {
        context = null;
        unpack = null;
        pack = null;
    }

    PixelStoreState unpack(GLContextState c) {
        return context == c && unpack != null ? unpack : c.pixelUnpackState;
    }

    PixelStoreState pack(GLContextState c) {
        return context == c && pack != null ? pack : c.pixelPackState;
    }
}
