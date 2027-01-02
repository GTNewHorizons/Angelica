package com.gtnewhorizons.angelica.gpu;

import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.sdl.SDLTimer;
import org.lwjgl.system.MemoryUtil;

import java.lang.ref.Reference;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

public abstract class GpuRenderBackend extends RenderBackend {

    // Null buffers: passed on to let each backend give its own answer
    private static ByteBuffer bytes(@Nullable ShortBuffer data) { return data == null ? null : MemoryUtil.memByteBuffer(data); }
    private static ByteBuffer bytes(@Nullable IntBuffer data) { return data == null ? null : MemoryUtil.memByteBuffer(data); }
    private static ByteBuffer bytes(@Nullable FloatBuffer data) { return data == null ? null : MemoryUtil.memByteBuffer(data); }
    private static ByteBuffer bytes(@Nullable DoubleBuffer data) { return data == null ? null : MemoryUtil.memByteBuffer(data); }

    @Override public boolean isOpenGL() { return false; }
    @Override public boolean requiresSpirvShaders() { return true; }
    @Override public int getMinGLSLVersion() { return 460; }
    @Override public boolean hidesMacOsFromShaderPacks() { return true; }
    @Override public boolean hasSwapchainBackpressure() { return true; }
    @Override public boolean wantsDisplayUpdateGateTiming() { return false; }
    @Override public boolean preparesDraws() { return true; }
    @Override public void keepAlive(@Nullable Buffer buffer) { Reference.reachabilityFence(buffer); }
    @Override public void parkNanos(long nanos) { SDLTimer.SDL_DelayNS(nanos); }

    @Override public void genTextures(IntBuffer textures) {
        for (int i = textures.position(); i < textures.limit(); i++) textures.put(i, genTextures());
    }
    @Override public void genQueries(IntBuffer ids) {
        for (int i = ids.position(); i < ids.limit(); i++) ids.put(i, genQueries());
    }

    @Override public void deleteBuffers(IntBuffer buffers) {
        for (int i = buffers.position(); i < buffers.limit(); i++) deleteBuffers(buffers.get(i));
    }
    @Override public void bufferData(int target, int[] data, int usage) {
        final IntBuffer copy = MemoryUtil.memAllocInt(data.length);
        try {
            bufferData(target, copy.put(0, data), usage);
        } finally {
            MemoryUtil.memFree(copy);
        }
    }
    @Override public void bufferData(int target, float[] data, int usage) {
        final FloatBuffer copy = MemoryUtil.memAllocFloat(data.length);
        try {
            bufferData(target, copy.put(0, data), usage);
        } finally {
            MemoryUtil.memFree(copy);
        }
    }

    @Override public void bufferData(int target, ShortBuffer data, int usage) { bufferData(target, bytes(data), usage); }
    @Override public void bufferData(int target, IntBuffer data, int usage) { bufferData(target, bytes(data), usage); }
    @Override public void bufferData(int target, FloatBuffer data, int usage) { bufferData(target, bytes(data), usage); }
    @Override public void bufferData(int target, DoubleBuffer data, int usage) { bufferData(target, bytes(data), usage); }
    @Override public void namedBufferData(int buffer, FloatBuffer data, int usage) { namedBufferData(buffer, bytes(data), usage); }
    @Override public void bufferSubData(int target, long offset, ShortBuffer data) { bufferSubData(target, offset, bytes(data)); }
    @Override public void bufferSubData(int target, long offset, IntBuffer data) { bufferSubData(target, offset, bytes(data)); }
    @Override public void bufferSubData(int target, long offset, FloatBuffer data) { bufferSubData(target, offset, bytes(data)); }
    @Override public void bufferSubData(int target, long offset, DoubleBuffer data) { bufferSubData(target, offset, bytes(data)); }
    @Override public void getBufferSubData(int target, long offset, ShortBuffer data) { getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data)); }
    @Override public void getBufferSubData(int target, long offset, IntBuffer data) { getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data)); }
    @Override public void getBufferSubData(int target, long offset, FloatBuffer data) { getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data)); }
    @Override public void getBufferSubData(int target, long offset, DoubleBuffer data) { getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data)); }

    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) { texImage2D(target, level, internalFormat, width, height, border, format, type, bytes(pixels)); }
    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) { texImage2D(target, level, internalFormat, width, height, border, format, type, bytes(pixels)); }
    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) { texImage2D(target, level, internalFormat, width, height, border, format, type, bytes(pixels)); }
    @Override public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) { texImage3D(target, level, internalFormat, width, height, depth, border, format, type, bytes(pixels)); }
    @Override public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) { texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, bytes(pixels)); }
    @Override public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) { textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, bytes(pixels)); }
    @Override public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) { textureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, bytes(pixels)); }
    @Override public void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) { readPixels(x, y, width, height, format, type, bytes(pixels)); }
    @Override public void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) { readPixels(x, y, width, height, format, type, bytes(pixels)); }
    @Override public void getTexImage(int target, int level, int format, int type, IntBuffer pixels) { getTexImage(target, level, format, type, bytes(pixels)); }

    @Override public int getDebugMessageLog(int count, IntBuffer sources, IntBuffer types, IntBuffer ids, IntBuffer severities, IntBuffer lengths, ByteBuffer messageLog) { return DebugMessageRelay.drain(count, sources, types, ids, severities, lengths, messageLog); }
}
