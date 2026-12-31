package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL21;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

final class Getters {

    private final VulkanSession session;

    Getters(VulkanSession session) {
        this.session = session;
    }

    int getInteger(int pname) {
        return toInt(value(pname, 0));
    }

    long getInteger64(int pname) {
        return Math.round(value(pname, 0));
    }

    float getFloat(int pname) {
        return (float) value(pname, 0);
    }

    double getDouble(int pname) {
        return value(pname, 0);
    }

    boolean getBoolean(int pname) {
        return value(pname, 0) != 0.0;
    }

    void getInteger(int pname, IntBuffer out) {
        for (int i = 0, n = Math.min(session.limits.components(pname), out.remaining()); i < n; i++) {
            out.put(out.position() + i, toInt(value(pname, i)));
        }
    }

    void getInteger(int pname, int[] out) {
        for (int i = 0, n = Math.min(session.limits.components(pname), out.length); i < n; i++) {
            out[i] = toInt(value(pname, i));
        }
    }

    void getFloat(int pname, FloatBuffer out) {
        for (int i = 0, n = Math.min(session.limits.components(pname), out.remaining()); i < n; i++) {
            out.put(out.position() + i, (float) value(pname, i));
        }
    }

    void getDouble(int pname, DoubleBuffer out) {
        for (int i = 0, n = Math.min(session.limits.components(pname), out.remaining()); i < n; i++) {
            out.put(out.position() + i, value(pname, i));
        }
    }

    void getBoolean(int pname, ByteBuffer out) {
        for (int i = 0, n = Math.min(session.limits.components(pname), out.remaining()); i < n; i++) {
            out.put(out.position() + i, (byte) (value(pname, i) != 0.0 ? GL11.GL_TRUE : GL11.GL_FALSE));
        }
    }

    static int toInt(double value) {
        return Math.clamp(Math.round(value), Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    private double value(int pname, int component) {
        final double limit = session.limits.get(pname, component);
        if (!Double.isNaN(limit)) return limit;
        session.requireContext();
        final GLContextState c = GLStateManager.ctx();
        return switch (pname) {
            case GL21.GL_PIXEL_PACK_BUFFER_BINDING -> IssuedState.boundBuffer(c, GL21.GL_PIXEL_PACK_BUFFER);
            case GL21.GL_PIXEL_UNPACK_BUFFER_BINDING -> IssuedState.boundBuffer(c, GL21.GL_PIXEL_UNPACK_BUFFER);
            case GL13.GL_SAMPLES, GL13.GL_SAMPLE_BUFFERS -> 0;
            default -> error(GL11.GL_INVALID_ENUM);
        };
    }

    private static int error(int error) {
        GLStateManager.recordError(error);
        return 0;
    }

    int getIndexed(int pname, int index) {
        final int[] limits = session.limits.indexed(pname);
        if (limits == null) return error(GL11.GL_INVALID_ENUM);
        return index >= 0 && index < limits.length ? limits[index] : error(GL11.GL_INVALID_VALUE);
    }

    @Nullable String getString(int name) {
        final String value = session.limits.string(name);
        if (value == null) error(GL11.GL_INVALID_ENUM);
        return value;
    }

    @Nullable String getStringi(int name, int index) {
        if (name == GL11.GL_EXTENSIONS && index >= 0 && index < GlLimits.EXTENSIONS.size()) return GlLimits.EXTENSIONS.get(index);
        error(name == GL11.GL_EXTENSIONS ? GL11.GL_INVALID_VALUE : GL11.GL_INVALID_ENUM);
        return null;
    }
}
