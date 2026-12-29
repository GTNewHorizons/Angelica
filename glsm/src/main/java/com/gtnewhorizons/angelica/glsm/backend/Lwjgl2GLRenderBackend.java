package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.glsm.GLScreenCapture;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.AMDDebugOutput;
import org.lwjgl.opengl.AMDDebugOutputCallback;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.ARBClearTexture;
import org.lwjgl.opengl.ARBDebugOutput;
import org.lwjgl.opengl.ARBDebugOutputCallback;
import org.lwjgl.opengl.ARBDirectStateAccess;
import org.lwjgl.opengl.ARBTimerQuery;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.EXTDirectStateAccess;
import org.lwjgl.opengl.EXTShaderImageLoadStore;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.opengl.KHRDebugCallback;
import org.lwjgl.opengl.NVXGpuMemoryInfo;
import org.lwjgl.opengl.Display;


import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.Pointer.POINTER_SIZE;
import static org.taumc.celeritas.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * LWJGL2 GL implementation of {@link RenderBackend}.
 */
public final class Lwjgl2GLRenderBackend extends RenderBackend {
    private static final ByteBuffer ZERO_ELEMENT = ByteBuffer.allocateDirect(4 * Integer.BYTES);

    private ContextCapabilities caps;
    private InstancedBaseVertexDraw instancedBaseVertexDraw;
    private IntBuffer intArrayBuffer = BufferUtils.createIntBuffer(16);
    private FloatBuffer floatArrayBuffer = BufferUtils.createFloatBuffer(16);

    // Debug output state: 0=none, 1=GL43/KHR, 2=ARB, 3=AMD
    private int activeDebugExtension;
    private KHRDebugCallback khrCallback;
    private ARBDebugOutputCallback arbCallback;
    private AMDDebugOutputCallback amdCallback;

    private IntBuffer getIntArrayBuffer(int size) {
        if (intArrayBuffer.capacity() < size) {
            intArrayBuffer = BufferUtils.createIntBuffer(size);
        }
        intArrayBuffer.clear();
        return intArrayBuffer;
    }

    private FloatBuffer getFloatArrayBuffer(int size) {
        if (floatArrayBuffer.capacity() < size) {
            floatArrayBuffer = BufferUtils.createFloatBuffer(size);
        }
        floatArrayBuffer.clear();
        return floatArrayBuffer;
    }

    @Override
    public void init() {
        caps = GLContext.getCapabilities();
        activeDebugExtension = 0;
        instancedBaseVertexDraw = caps.OpenGL42 || caps.GL_ARB_base_instance
            ? GL42::glDrawElementsInstancedBaseVertexBaseInstance
            : Lwjgl2GLRenderBackend::drawElementsInstancedBaseVertexWithoutBaseInstance;
    }

    @Override
    public void shutdown() {
        // no-op
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String getName() {
        return "OpenGL (LWJGL2)";
    }

    @Override
    public boolean hasContext() {
        try {
            return GLContext.getCapabilities() != null;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean isCurrent() {
        try {
            return Display.isCurrent();
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public int getMinGLSLVersion() {return 330;}

    @Override
    protected VSyncMode applyVSyncMode(VSyncMode preferred) {
        final boolean enabled = preferred.tearFree();
        Display.setVSyncEnabled(enabled);
        return enabled ? VSyncMode.ON : VSyncMode.OFF;
    }

    @Override
    protected long queryRefreshPeriodNanos() {
        final DisplayMode mode = Display.getDisplayMode();
        if (mode != null && mode.getFrequency() > 0) return periodFromIntegerHz(mode.getFrequency());
        final DisplayMode desktop = Display.getDesktopDisplayMode();
        return desktop == null ? 0L : periodFromIntegerHz(desktop.getFrequency());
    }

    @Override
    public boolean isAnisotropicSupported() {
        return caps != null && caps.GL_EXT_texture_filter_anisotropic;
    }

    @Override
    public boolean supportsSeparateVertexFormat() {
        return caps.OpenGL43 || caps.GL_ARB_vertex_attrib_binding;
    }

    @Override
    public void updateDisplayFromWorkerThread(boolean processMessages) {
        if (processMessages) pumpDisplayMessages();
        Display.update(false);
    }

    @Override
    public void flush() {GL11.glFlush();}

    @Override
    public void finish() {GL11.glFinish();}

    @Override
    public void enable(int cap) {
        GL11.glEnable(cap);
    }

    @Override
    public void enablei(int cap, int index) {
        GL30.glEnablei(cap, index);
    }

    @Override
    public void disable(int cap) {
        GL11.glDisable(cap);
    }

    @Override
    public void disablei(int cap, int index) {
        GL30.glDisablei(cap, index);
    }

    @Override
    public void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        GL40.glBlendFuncSeparatei(buf, srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    @Override
    public void blendEquationSeparatei(int buf, int modeRGB, int modeAlpha) {
        GL40.glBlendEquationSeparatei(buf, modeRGB, modeAlpha);
    }

    @Override
    public void colorMaski(int buf, boolean r, boolean g, boolean b, boolean a) {
        GL30.glColorMaski(buf, r, g, b, a);
    }

    @Override
    public void viewportIndexed(int index, float x, float y, float w, float h) {
        GL41.glViewportIndexedf(index, x, y, w, h);
    }

    @Override
    public void scissorIndexed(int index, int x, int y, int w, int h) {
        GL41.glScissorIndexed(index, x, y, w, h);
    }

    @Override
    public void depthRangeIndexed(int index, double near, double far) {
        GL41.glDepthRangeIndexed(index, near, far);
    }

    @Override
    public void clipControl(int origin, int depth) {
        GL45.glClipControl(origin, depth);
    }

    @Override
    public void sampleMaski(int maskNumber, int mask) {
        GL32.glSampleMaski(maskNumber, mask);
    }

    @Override
    public void minSampleShading(float value) {
        GL40.glMinSampleShading(value);
    }

    @Override
    public void patchParameteri(int pname, int value) {
        GL40.glPatchParameteri(pname, value);
    }

    @Override
    public void patchParameterfv(int pname, FloatBuffer values) {
        GL40.glPatchParameter(pname, values);
    }

    @Override
    public void clampColor(int target, int clamp) {
        GL30.glClampColor(target, clamp);
    }

    @Override
    public void blendFunc(int sfactor, int dfactor) {
        GL11.glBlendFunc(sfactor, dfactor);
    }

    @Override
    public void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        GL14.glBlendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    @Override
    public void blendEquation(int mode) {
        GL14.glBlendEquation(mode);
    }

    @Override
    public void blendEquationSeparate(int modeRGB, int modeAlpha) {
        GL20.glBlendEquationSeparate(modeRGB, modeAlpha);
    }

    @Override
    public void blendColor(float red, float green, float blue, float alpha) {
        GL14.glBlendColor(red, green, blue, alpha);
    }

    @Override
    public void depthFunc(int func) {
        GL11.glDepthFunc(func);
    }

    @Override
    public void depthMask(boolean flag) {
        GL11.glDepthMask(flag);
    }

    @Override
    public void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        GL11.glColorMask(red, green, blue, alpha);
    }

    @Override
    public void cullFace(int mode) {
        GL11.glCullFace(mode);
    }

    @Override
    public void frontFace(int mode) {
        GL11.glFrontFace(mode);
    }

    @Override
    public void polygonMode(int face, int mode) {
        GL11.glPolygonMode(face, mode);
    }

    @Override
    public void polygonOffset(float factor, float units) {
        GL11.glPolygonOffset(factor, units);
    }

    @Override
    public void stencilFunc(int func, int ref, int mask) {
        GL11.glStencilFunc(func, ref, mask);
    }

    @Override
    public void stencilOp(int sfail, int dpfail, int dppass) {
        GL11.glStencilOp(sfail, dpfail, dppass);
    }

    @Override
    public void stencilMask(int mask) {
        GL11.glStencilMask(mask);
    }

    @Override
    public void stencilFuncSeparate(int face, int func, int ref, int mask) {
        GL20.glStencilFuncSeparate(face, func, ref, mask);
    }

    @Override
    public void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        GL20.glStencilOpSeparate(face, sfail, dpfail, dppass);
    }

    @Override
    public void stencilMaskSeparate(int face, int mask) {
        GL20.glStencilMaskSeparate(face, mask);
    }

    @Override
    public void viewport(int x, int y, int width, int height) {
        GL11.glViewport(x, y, width, height);
    }

    @Override
    public void depthRange(double nearVal, double farVal) {
        GL11.glDepthRange(nearVal, farVal);
    }

    @Override
    public void scissor(int x, int y, int width, int height) {
        GL11.glScissor(x, y, width, height);
    }

    @Override
    public void clearColor(float red, float green, float blue, float alpha) {
        GL11.glClearColor(red, green, blue, alpha);
    }

    @Override
    public void clearDepth(double depth) {
        GL11.glClearDepth(depth);
    }

    @Override
    public void clearStencil(int s) {
        GL11.glClearStencil(s);
    }

    @Override
    public void clear(int mask) {
        GL11.glClear(mask);
    }

    @Override
    public void lineWidth(float width) {
        GL11.glLineWidth(width);
    }

    @Override
    public void pointSize(float size) {
        GL11.glPointSize(size);
    }

    @Override
    public void logicOp(int opcode) {
        GL11.glLogicOp(opcode);
    }

    @Override
    public void hint(int target, int mode) {
        GL11.glHint(target, mode);
    }

    @Override
    protected void issueDrawArrays(int mode, int first, int count) {
        GL11.glDrawArrays(mode, first, count);
    }

    @Override
    protected void issueDrawElements(int mode, int count, int type, long indices) {
        GL11.glDrawElements(mode, count, type, indices);
    }

    @Override
    protected void issueDrawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        GL31.glDrawElementsInstanced(mode, count, type, indices, primcount);
    }

    @Override
    protected void issueDrawArraysInstanced(int mode, int first, int count, int primcount) {
        GL31.glDrawArraysInstanced(mode, first, count, primcount);
    }

    @Override
    public void provokingVertex(int provokeMode) {
        GL32.glProvokingVertex(provokeMode);
    }

    @Override
    protected void issueMultiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        GL43.glMultiDrawElementsIndirect(mode, type, indirect, drawcount, stride);
    }

    @Override
    public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        GL31.glCopyBufferSubData(readTarget, writeTarget, readOffset, writeOffset, size);
    }

    @Override
    protected void issueDrawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        GL32.glDrawElementsBaseVertex(mode, count, type, indices, baseVertex);
    }

    @Override
    protected void issueMultiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        for (int i = 0; i < drawcount; i++) {
            GL32.glDrawElementsBaseVertex(mode, memGetInt(pCount + 4L * i), type, memGetAddress(pIndices + (long) i * POINTER_SIZE), memGetInt(pBaseVertex + 4L * i));
        }
    }

    @Override
    protected void issueDrawElementsInstancedBaseVertexBaseInstance(int mode, int count, int type, long indices, int primcount, int basevertex, int baseinstance) {
        instancedBaseVertexDraw.draw(mode, count, type, indices, primcount, basevertex, baseinstance);
    }

    private static void drawElementsInstancedBaseVertexWithoutBaseInstance(int mode, int count, int type, long indices, int primcount, int basevertex, int baseinstance) {
        if (baseinstance != 0) throw new UnsupportedOperationException("A nonzero base instance needs GL 4.2 or ARB_base_instance");
        GL32.glDrawElementsInstancedBaseVertex(mode, count, type, indices, primcount, basevertex);
    }

    @Override
    public void drawBuffer(int mode) {
        GL11.glDrawBuffer(mode);
    }

    @Override
    public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        GL43.glDispatchCompute(numGroupsX, numGroupsY, numGroupsZ);
    }

    @Override
    public void dispatchComputeIndirect(long offset) {
        GL43.glDispatchComputeIndirect(offset);
    }

    @Override
    public int genTextures() {
        return GL11.glGenTextures();
    }

    @Override
    public void genTextures(IntBuffer textures) {
        GL11.glGenTextures(textures);
    }

    @Override
    public void deleteTextures(int texture) {
        GL11.glDeleteTextures(texture);
    }

    @Override
    public void bindTexture(int target, int texture) {
        GL11.glBindTexture(target, texture);
    }

    @Override
    public void activeTexture(int texture) {
        GL13.glActiveTexture(texture);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        GL11.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        GL11.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        GL11.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        GL11.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixelBufferOffset) {
        GL11.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        GL11.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        GL11.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        GL11.glCopyTexSubImage2D(target, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, ByteBuffer pixels) {
        GL11.glTexImage1D(target, level, internalFormat, width, border, format, type, pixels);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, long pixelBufferOffset) {
        GL11.glTexImage1D(target, level, internalFormat, width, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        GL12.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        GL12.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixelBufferOffset) {
        GL12.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        GL11.glTexSubImage1D(target, level, xoffset, width, format, type, pixels);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, long pboOffset) {
        GL11.glTexSubImage1D(target, level, xoffset, width, format, type, pboOffset);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pboOffset) {
        GL11.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pboOffset);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type,
            ByteBuffer pixels) {
        GL12.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, long pboOffset) {
        GL12.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pboOffset);
    }

    @Override
    public void copyTexImage1D(int target, int level, int internalFormat, int x, int y, int width, int border) {
        GL11.glCopyTexImage1D(target, level, internalFormat, x, y, width, border);
    }

    @Override
    public void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        GL11.glCopyTexImage2D(target, level, internalFormat, x, y, width, height, border);
    }

    @Override
    public void copyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
        GL11.glCopyTexSubImage1D(target, level, xoffset, x, y, width);
    }

    @Override
    public void copyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        GL12.glCopyTexSubImage3D(target, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    @Override
    public void texParameteri(int target, int pname, int param) {
        GL11.glTexParameteri(target, pname, param);
    }

    @Override
    public void texParameterf(int target, int pname, float param) {
        GL11.glTexParameterf(target, pname, param);
    }

    @Override
    public void texParameteriv(int target, int pname, IntBuffer params) {
        GL11.glTexParameter(target, pname, params);
    }

    @Override
    public void texParameterfv(int target, int pname, FloatBuffer params) {
        GL11.glTexParameter(target, pname, params);
    }

    @Override
    public int getTexParameteri(int target, int pname) {
        return GL11.glGetTexParameteri(target, pname);
    }

    @Override
    public float getTexParameterf(int target, int pname) {
        return GL11.glGetTexParameterf(target, pname);
    }

    @Override
    public int getTexLevelParameteri(int target, int level, int pname) {
        return GL11.glGetTexLevelParameteri(target, level, pname);
    }

    @Override
    public void generateMipmap(int target) {
        GL30.glGenerateMipmap(target);
    }

    @Override
    public void pixelStorei(int pname, int param) {
        GL11.glPixelStorei(pname, param);
    }

    @Override
    public void sampleCoverage(float value, boolean invert) {
        GL13.glSampleCoverage(value, invert);
    }

    @Override
    public int genSamplers() {
        return GL33.glGenSamplers();
    }

    @Override
    public void deleteSamplers(int sampler) {
        GL33.glDeleteSamplers(sampler);
    }

    @Override
    public void bindSampler(int unit, int sampler) {
        GL33.glBindSampler(unit, sampler);
    }

    @Override
    public void samplerParameteri(int sampler, int pname, int param) {
        GL33.glSamplerParameteri(sampler, pname, param);
    }

    @Override
    public void samplerParameterf(int sampler, int pname, float param) {
        GL33.glSamplerParameterf(sampler, pname, param);
    }

    @Override
    public int genFramebuffers() {
        return GL30.glGenFramebuffers();
    }

    @Override
    public void deleteFramebuffers(int framebuffer) {
        GL30.glDeleteFramebuffers(framebuffer);
    }

    @Override
    public void bindFramebuffer(int target, int framebuffer) {
        GL30.glBindFramebuffer(target, framebuffer);
    }

    @Override
    public void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        GL30.glFramebufferTexture2D(target, attachment, textarget, texture, level);
    }

    @Override
    public void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        GL30.glFramebufferTexture1D(target, attachment, textarget, texture, level);
    }

    @Override
    public void framebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        GL30.glFramebufferTexture3D(target, attachment, textarget, texture, level, zoffset);
    }

    @Override
    public void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        GL30.glFramebufferTextureLayer(target, attachment, texture, level, layer);
    }

    @Override
    public void framebufferTexture(int target, int attachment, int texture, int level) {
        GL32.glFramebufferTexture(target, attachment, texture, level);
    }

    @Override
    public int checkFramebufferStatus(int target) {
        return GL30.glCheckFramebufferStatus(target);
    }

    @Override
    public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        GL30.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public void drawBuffers(int buffer) {
        GL20.glDrawBuffers(buffer);
    }

    @Override
    public void drawBuffers(IntBuffer bufs) {
        GL20.glDrawBuffers(bufs);
    }

    @Override
    public void readBuffer(int mode) {
        GL11.glReadBuffer(mode);
    }

    @Override
    public ScreenCapture createScreenCapture(int width, int height) {
        return new GLScreenCapture(width, height);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        GL11.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        GL11.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        GL11.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        GL11.glReadPixels(x, y, width, height, format, type, pixelBufferOffset);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        GL11.glGetTexImage(target, level, format, type, pixels);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        GL11.glGetTexImage(target, level, format, type, pixels);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        GL11.glGetTexImage(target, level, format, type, pixelBufferOffset);
    }

    @Override
    public int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        return GL30.glGetFramebufferAttachmentParameteri(target, attachment, pname);
    }

    @Override
    public int createShader(int type) {
        return GL20.glCreateShader(type);
    }

    @Override
    public void deleteShader(int shader) {
        GL20.glDeleteShader(shader);
    }

    @Override
    public void shaderSource(int shader, CharSequence source) {
        GL20.glShaderSource(shader, source);
    }

    @Override
    public void compileShader(int shader) {
        GL20.glCompileShader(shader);
    }

    @Override
    public int createProgram() {
        return GL20.glCreateProgram();
    }

    @Override
    public void deleteProgram(int program) {
        GL20.glDeleteProgram(program);
    }

    @Override
    public void attachShader(int program, int shader) {
        GL20.glAttachShader(program, shader);
    }

    @Override
    public void detachShader(int program, int shader) {
        GL20.glDetachShader(program, shader);
    }

    @Override
    public void linkProgram(int program) {
        GL20.glLinkProgram(program);
    }

    @Override
    public void useProgram(int program) {
        GL20.glUseProgram(program);
    }

    @Override
    public String getShaderInfoLog(int shader, int maxLength) {
        return GL20.glGetShaderInfoLog(shader, maxLength);
    }

    @Override
    public void getShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        GL20.glGetShaderInfoLog(shader, length, infoLog);
    }

    @Override
    public String getProgramInfoLog(int program, int maxLength) {
        return GL20.glGetProgramInfoLog(program, maxLength);
    }

    @Override
    public void getProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        GL20.glGetProgramInfoLog(program, length, infoLog);
    }

    @Override
    public int getShaderi(int shader, int pname) {
        return GL20.glGetShaderi(shader, pname);
    }

    @Override
    public int getProgrami(int program, int pname) {
        return GL20.glGetProgrami(program, pname);
    }

    @Override
    public void getProgramiv(int program, int pname, IntBuffer params) {
        GL20.glGetProgram(program, pname, params);
    }

    @Override
    public String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        return GL20.glGetActiveUniform(program, index, maxLength, sizeType);
    }

    @Override
    public void getActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        GL20.glGetActiveUniform(program, index, length, size, type, name);
    }

    @Override
    public void bindAttribLocation(int program, int index, CharSequence name) {
        GL20.glBindAttribLocation(program, index, name);
    }

    @Override
    public int getAttribLocation(int program, CharSequence name) {
        return GL20.glGetAttribLocation(program, name);
    }

    @Override
    public int getAttribLocation(int program, ByteBuffer name) {
        return GL20.glGetAttribLocation(program, name);
    }

    @Override
    public int getUniformLocation(int program, CharSequence name) {
        return GL20.glGetUniformLocation(program, name);
    }

    @Override
    public int getUniformLocation(int program, ByteBuffer name) {
        return GL20.glGetUniformLocation(program, name);
    }

    @Override
    public boolean isShader(int obj) {
        return GL20.glIsShader(obj);
    }

    @Override
    public boolean isProgram(int obj) {
        return GL20.glIsProgram(obj);
    }

    @Override
    public boolean supportsProgramBinary() {
        final ContextCapabilities caps = GLStateManager.capabilities;
        return !RenderSystem.isGLES() && (caps.OpenGL41 || caps.GL_ARB_get_program_binary)
            && GL11.glGetInteger(GL41.GL_NUM_PROGRAM_BINARY_FORMATS) > 0;
    }

    @Override
    public void programParameteri(int program, int pname, int value) {
        GL41.glProgramParameteri(program, pname, value);
    }

    @Override
    public void getProgramBinary(int program, IntBuffer length, IntBuffer binaryFormat, ByteBuffer binary) {
        GL41.glGetProgramBinary(program, length, binaryFormat, binary);
    }

    @Override
    public void programBinary(int program, int binaryFormat, ByteBuffer binary) {
        GL41.glProgramBinary(program, binaryFormat, binary);
    }

    @Override
    public void validateProgram(int program) {
        GL20.glValidateProgram(program);
    }

    @Override
    public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        GL20.glGetAttachedShaders(program, count, shaders);
    }

    @Override
    public String getShaderSource(int shader, int maxLength) {
        return GL20.glGetShaderSource(shader, maxLength);
    }

    @Override
    public void getShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        GL20.glGetShaderSource(shader, length, source);
    }

    @Override
    public void uniform1i(int location, int v0) {
        GL20.glUniform1i(location, v0);
    }

    @Override
    public void uniform1f(int location, float v0) {
        GL20.glUniform1f(location, v0);
    }

    @Override
    public void uniform1fv(int location, FloatBuffer values) {
        GL20.glUniform1(location, values);
    }

    @Override
    public void uniform2f(int location, float v0, float v1) {
        GL20.glUniform2f(location, v0, v1);
    }

    @Override
    public void uniform2i(int location, int v0, int v1) {
        GL20.glUniform2i(location, v0, v1);
    }

    @Override
    public void uniform3f(int location, float v0, float v1, float v2) {
        GL20.glUniform3f(location, v0, v1, v2);
    }

    @Override
    public void uniform3i(int location, int v0, int v1, int v2) {
        GL20.glUniform3i(location, v0, v1, v2);
    }

    @Override
    public void uniform4f(int location, float v0, float v1, float v2, float v3) {
        GL20.glUniform4f(location, v0, v1, v2, v3);
    }

    @Override
    public void uniform4i(int location, int v0, int v1, int v2, int v3) {
        GL20.glUniform4i(location, v0, v1, v2, v3);
    }

    @Override
    public void uniform2(int location, FloatBuffer value) {
        GL20.glUniform2(location, value);
    }

    @Override
    public void uniform3(int location, FloatBuffer value) {
        GL20.glUniform3(location, value);
    }

    @Override
    public void uniform4(int location, FloatBuffer value) {
        GL20.glUniform4(location, value);
    }

    @Override
    public void uniform1iv(int location, IntBuffer value) {
        GL20.glUniform1(location, value);
    }

    @Override
    public void uniform2iv(int location, IntBuffer value) {
        GL20.glUniform2(location, value);
    }

    @Override
    public void uniform3iv(int location, IntBuffer value) {
        GL20.glUniform3(location, value);
    }

    @Override
    public void uniform4iv(int location, IntBuffer value) {
        GL20.glUniform4(location, value);
    }

    @Override
    public void uniformMatrix3(int location, boolean transpose, FloatBuffer value) {
        GL20.glUniformMatrix3(location, transpose, value);
    }

    @Override
    public void uniformMatrix4(int location, boolean transpose, FloatBuffer value) {
        GL20.glUniformMatrix4(location, transpose, value);
    }

    @Override
    public void uniformMatrix2(int location, boolean transpose, FloatBuffer matrices) {
        GL20.glUniformMatrix2(location, transpose, matrices);
    }

    @Override
    public void getUniformfv(int program, int location, FloatBuffer params) {
        GL20.glGetUniform(program, location, params);
    }

    @Override
    public void getUniformiv(int program, int location, IntBuffer params) {
        GL20.glGetUniform(program, location, params);
    }

    @Override
    public void vertexAttrib2f(int index, float v0, float v1) {
        GL20.glVertexAttrib2f(index, v0, v1);
    }

    @Override
    public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        GL20.glVertexAttrib3f(index, v0, v1, v2);
    }

    @Override
    public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        GL20.glVertexAttrib4f(index, v0, v1, v2, v3);
    }

    @Override
    public void vertexAttribI4i(int index, int v0, int v1, int v2, int v3) {
        GL30.glVertexAttribI4i(index, v0, v1, v2, v3);
    }

    @Override
    public void vertexAttribI4ui(int index, int v0, int v1, int v2, int v3) {
        GL30.glVertexAttribI4ui(index, v0, v1, v2, v3);
    }

    @Override
    public int genBuffers() {
        return GL15.glGenBuffers();
    }

    @Override
    public void deleteBuffers(int buffer) {
        GL15.glDeleteBuffers(buffer);
    }

    @Override
    public void deleteBuffers(IntBuffer buffers) {
        GL15.glDeleteBuffers(buffers);
    }

    @Override
    public void bindBuffer(int target, int buffer) {
        GL15.glBindBuffer(target, buffer);
    }

    @Override
    public void bindBufferBase(int target, int index, int buffer) {
        GL30.glBindBufferBase(target, index, buffer);
    }

    @Override
    public void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        GL30.glBindBufferRange(target, index, buffer, offset, size);
    }

    @Override
    public int getUniformBlockIndex(int program, CharSequence name) {
        return GL31.glGetUniformBlockIndex(program, name);
    }

    @Override
    public void uniformBlockBinding(int program, int blockIndex, int binding) {
        GL31.glUniformBlockBinding(program, blockIndex, binding);
    }

    @Override
    public int getIndexedBufferBinding(int target, int index) {
        final int pname = (target == GL43.GL_SHADER_STORAGE_BUFFER) ? GL43.GL_SHADER_STORAGE_BUFFER_BINDING : GL31.GL_UNIFORM_BUFFER_BINDING;
        return GL30.glGetInteger(pname, index);
    }

    @Override
    public int getShaderStorageBindingLimit() {
        return getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
    }

    @Override
    public int getIntegerIndexed(int pname, int index) {
        return GL30.glGetInteger(pname, index);
    }

    private final FloatBuffer indexedFloat = BufferUtils.createFloatBuffer(16);
    private final DoubleBuffer indexedDouble = BufferUtils.createDoubleBuffer(16);
    private final LongBuffer indexedLong = BufferUtils.createLongBuffer(16);

    @Override
    public float getFloatIndexed(int pname, int index) {
        indexedFloat.clear();
        GL41.glGetFloat(pname, index, indexedFloat);
        return indexedFloat.get(0);
    }

    @Override
    public double getDoubleIndexed(int pname, int index) {
        indexedDouble.clear();
        GL41.glGetDouble(pname, index, indexedDouble);
        return indexedDouble.get(0);
    }

    @Override
    public long getInteger64Indexed(int pname, int index) {
        indexedLong.clear();
        GL32.glGetInteger64(pname, index, indexedLong);
        return indexedLong.get(0);
    }

    @Override
    public void bufferData(int target, long size, int usage) {
        GL15.glBufferData(target, size, usage);
    }

    @Override
    public void bufferData(int target, ByteBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, FloatBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, ShortBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, IntBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, DoubleBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, int[] data, int usage) {
        final IntBuffer buffer = getIntArrayBuffer(data.length);
        buffer.put(data);
        buffer.flip();
        GL15.glBufferData(target, buffer, usage);
    }

    @Override
    public void bufferData(int target, float[] data, int usage) {
        final FloatBuffer buffer = getFloatArrayBuffer(data.length);
        buffer.put(data);
        buffer.flip();
        GL15.glBufferData(target, buffer, usage);
    }

    @Override
    public void bufferSubData(int target, long offset, ByteBuffer data) {
        GL15.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, ShortBuffer data) {
        GL15.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, IntBuffer data) {
        GL15.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, FloatBuffer data) {
        GL15.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, DoubleBuffer data) {
        GL15.glBufferSubData(target, offset, data);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access) {
        return GL15.glMapBuffer(target, access, null);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        return GL15.glMapBuffer(target, access, length, old_buffer);
    }

    @Override
    public boolean unmapBuffer(int target) {
        return GL15.glUnmapBuffer(target);
    }

    @Override
    public void bufferStorage(int target, ByteBuffer data, int flags) {
        GL44.glBufferStorage(target, data, flags);
    }

    @Override
    public void bufferStorage(int target, long size, int flags) {
        GL44.glBufferStorage(target, size, flags);
    }

    @Override
    public void getBufferSubData(int target, long offset, ByteBuffer data) {
        GL15.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, ShortBuffer data) {
        GL15.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, IntBuffer data) {
        GL15.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, FloatBuffer data) {
        GL15.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, DoubleBuffer data) {
        GL15.glGetBufferSubData(target, offset, data);
    }

    @Override
    public int getBufferParameteri(int target, int pname) {
        return GL15.glGetBufferParameteri(target, pname);
    }

    @Override
    public boolean isBuffer(int buffer) {
        return GL15.glIsBuffer(buffer);
    }

    @Override
    public boolean isTexture(int texture) {
        return GL11.glIsTexture(texture);
    }

    @Override public boolean isFramebuffer(int framebuffer) { return GL30.glIsFramebuffer(framebuffer); }
    @Override public boolean isRenderbuffer(int renderbuffer) { return GL30.glIsRenderbuffer(renderbuffer); }
    @Override public boolean isSampler(int sampler) { return GL33.glIsSampler(sampler); }
    @Override public boolean isQuery(int query) { return GL15.glIsQuery(query); }

    @Override
    public ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        return GL30.glMapBufferRange(target, offset, length, access, null);
    }

    @Override
    public void flushMappedBufferRange(int target, long offset, long length) {
        GL30.glFlushMappedBufferRange(target, offset, length);
    }

    @Override
    public int genVertexArrays() {
        return GL30.glGenVertexArrays();
    }

    @Override
    public void deleteVertexArrays(int array) {
        GL30.glDeleteVertexArrays(array);
    }

    @Override
    public void bindVertexArray(int array) {
        GL30.glBindVertexArray(array);
    }

    @Override
    public boolean isVertexArray(int array) {
        return GL30.glIsVertexArray(array);
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {
        GL20.glVertexAttribPointer(index, size, type, normalized, stride, pointer);
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, ByteBuffer pointer) {
        GL20.glVertexAttribPointer(index, size, type, normalized, stride, pointer);
    }

    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        GL30.glVertexAttribIPointer(index, size, type, stride, pointer);
    }

    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, ByteBuffer pointer) {
        GL30.glVertexAttribIPointer(index, size, type, stride, pointer);
    }

    @Override
    public void enableVertexAttribArray(int index) {
        GL20.glEnableVertexAttribArray(index);
    }

    @Override
    public void disableVertexAttribArray(int index) {
        GL20.glDisableVertexAttribArray(index);
    }

    @Override
    public void vertexAttribDivisor(int index, int divisor) {
        GL33.glVertexAttribDivisor(index, divisor);
    }

    @Override
    public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        GL43.glBindVertexBuffer(bindingindex, buffer, offset, stride);
    }

    @Override
    public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) {
        GL43.glVertexAttribFormat(attribindex, size, type, normalized, relativeoffset);
    }

    @Override
    public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        GL43.glVertexAttribIFormat(attribindex, size, type, relativeoffset);
    }

    @Override
    public void vertexAttribBinding(int attribindex, int bindingindex) {
        GL43.glVertexAttribBinding(attribindex, bindingindex);
    }

    @Override
    public void vertexBindingDivisor(int bindingindex, int divisor) {
        GL43.glVertexBindingDivisor(bindingindex, divisor);
    }

    private final IntBuffer vertexAttribInt = BufferUtils.createIntBuffer(4);
    private final ByteBuffer vertexAttribPointer = BufferUtils.createByteBuffer(8);

    @Override
    public int getVertexAttribi(int index, int pname) {
        vertexAttribInt.clear();
        GL20.glGetVertexAttrib(index, pname, vertexAttribInt);
        return vertexAttribInt.get(0);
    }

    @Override
    public void getVertexAttribiv(int index, int pname, IntBuffer params) {
        GL20.glGetVertexAttrib(index, pname, params);
    }

    @Override
    public void getVertexAttribfv(int index, int pname, FloatBuffer params) {
        GL20.glGetVertexAttrib(index, pname, params);
    }

    @Override
    public void getVertexAttribdv(int index, int pname, DoubleBuffer params) {
        GL20.glGetVertexAttrib(index, pname, params);
    }

    @Override
    public void getVertexAttribIiv(int index, int pname, IntBuffer params) {
        GL30.glGetVertexAttribI(index, pname, params);
    }

    @Override
    public void getVertexAttribIuiv(int index, int pname, IntBuffer params) {
        GL30.glGetVertexAttribIu(index, pname, params);
    }

    @Override
    public long getVertexAttribPointer(int index, int pname) {
        vertexAttribPointer.putLong(0, 0L);
        GL20.glGetVertexAttribPointer(index, pname, vertexAttribPointer);
        return vertexAttribPointer.getLong(0);
    }

    @Override
    public int createTextures(int target) {
        return ARBDirectStateAccess.glCreateTextures(target);
    }

    @Override
    public void bindTextureUnit(int unit, int texture) {
        ARBDirectStateAccess.glBindTextureUnit(unit, texture);
    }

    @Override
    public void textureParameteri(int texture, int target, int pname, int param) {
        ARBDirectStateAccess.glTextureParameteri(texture, pname, param);
    }

    @Override
    public void textureParameterf(int texture, int target, int pname, float param) {
        ARBDirectStateAccess.glTextureParameterf(texture, pname, param);
    }

    @Override
    public void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        ARBDirectStateAccess.glTextureParameter(texture, pname, params);
    }

    @Override
    public void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        GL42.glTexStorage2D(target, levels, internalFormat, width, height);
    }

    @Override
    public void texBuffer(int target, int internalFormat, int buffer) {
        GL31.glTexBuffer(target, internalFormat, buffer);
    }

    @Override
    public void texBufferRange(int target, int internalformat, int buffer, long offset, long size) {
        GL43.glTexBufferRange(target, internalformat, buffer, offset, size);
    }

    @Override
    public void generateTextureMipmap(int texture) {
        ARBDirectStateAccess.glGenerateTextureMipmap(texture);
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        EXTDirectStateAccess.glTextureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, pixels);
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        EXTDirectStateAccess.glTextureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, pixels);
    }

    @Override
    public void namedBufferData(int buffer, FloatBuffer data, int usage) {
        GL45.glNamedBufferData(buffer, data, usage);
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        ARBDirectStateAccess.glTextureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        ARBDirectStateAccess.glTextureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public int createFramebuffers() {
        return ARBDirectStateAccess.glCreateFramebuffers();
    }

    @Override
    public void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        ARBDirectStateAccess.glNamedFramebufferTexture(framebuffer, attachment, texture, level);
    }

    @Override
    public void namedFramebufferReadBuffer(int framebuffer, int mode) {
        ARBDirectStateAccess.glNamedFramebufferReadBuffer(framebuffer, mode);
    }

    @Override
    public void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        ARBDirectStateAccess.glNamedFramebufferDrawBuffers(framebuffer, bufs);
    }

    @Override
    public void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1,
            int dstY1, int mask, int filter) {
        ARBDirectStateAccess.glBlitNamedFramebuffer(readFramebuffer, drawFramebuffer, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public int createBuffers() {
        return GL45.glCreateBuffers();
    }

    @Override
    public void namedBufferData(int buffer, long size, int usage) {
        GL45.glNamedBufferData(buffer, size, usage);
    }

    @Override
    public void namedBufferData(int buffer, ByteBuffer data, int usage) {
        GL45.glNamedBufferData(buffer, data, usage);
    }

    @Override
    public void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        GL45.glNamedBufferSubData(buffer, offset, data);
    }

    @Override
    public void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        ARBDirectStateAccess.glCopyTextureSubImage2D(texture, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public int getTextureParameteri(int texture, int target, int pname) {
        return ARBDirectStateAccess.glGetTextureParameteri(texture, pname);
    }

    @Override
    public float getTextureParameterf(int texture, int target, int pname) {
        return ARBDirectStateAccess.glGetTextureParameterf(texture, pname);
    }

    @Override
    public int getTextureLevelParameteri(int texture, int level, int pname) {
        return ARBDirectStateAccess.glGetTextureLevelParameteri(texture, level, pname);
    }

    @Override
    public int getInteger(int pname) {
        return GL11.glGetInteger(pname);
    }

    @Override
    public long getInteger64(int pname) {
        return GL32.glGetInteger64(pname);
    }

    @Override
    public void getInteger(int pname, IntBuffer params) {
        GL11.glGetInteger(pname, params);
    }

    @Override
    public long availableVideoMemoryBytes() {
        if (caps != null && caps.GL_ATI_meminfo) {
            final IntBuffer free = getIntArrayBuffer(16);
            GL11.glGetInteger(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, free);
            return Math.max(free.get(1), free.get(3)) * 1024L;
        }
        if (caps != null && caps.GL_NVX_gpu_memory_info) {
            return GL11.glGetInteger(NVXGpuMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX) * 1024L;
        }
        return super.availableVideoMemoryBytes();
    }

    @Override
    public long freeDedicatedVideoMemoryBytes() {
        if (caps != null && caps.GL_ATI_meminfo) {
            final IntBuffer free = getIntArrayBuffer(16);
            GL11.glGetInteger(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, free);
            return free.get(0) * 1024L;
        }
        if (caps != null && caps.GL_NVX_gpu_memory_info) {
            return GL11.glGetInteger(NVXGpuMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX) * 1024L;
        }
        return super.freeDedicatedVideoMemoryBytes();
    }

    @Override
    public float getFloat(int pname) {
        return GL11.glGetFloat(pname);
    }

    @Override
    public void getFloat(int pname, FloatBuffer params) {
        GL11.glGetFloat(pname, params);
    }

    @Override
    public double getDouble(int pname) {
        return GL11.glGetDouble(pname);
    }

    @Override
    public void getDouble(int pname, DoubleBuffer params) {
        GL11.glGetDouble(pname, params);
    }

    @Override
    public boolean getBoolean(int pname) {
        return GL11.glGetBoolean(pname);
    }

    @Override
    public void getBoolean(int pname, ByteBuffer params) {
        GL11.glGetBoolean(pname, params);
    }

    @Override
    public String getString(int pname) {
        return GL11.glGetString(pname);
    }

    @Override
    public String getStringi(int name, int index) {
        return GL30.glGetStringi(name, index);
    }

    @Override
    public int getError() {
        return GL11.glGetError();
    }

    // LWJGL2 uses GLSync objects, not longs. The LWJGL service in celeritas already handles this, so we delegate
    @Override
    public long fenceSync(int condition, int flags) {
        return LWJGL.glFenceSync(condition, flags);
    }

    @Override
    public int clientWaitSync(long sync, int flags, long timeout) {
        return LWJGL.glClientWaitSync(sync, flags, timeout);
    }

    @Override
    public void deleteSync(long sync) {
        LWJGL.glDeleteSync(sync);
    }

    @Override
    public boolean supportsGpuProfiling() {
        if (!caps.OpenGL33 && !caps.GL_ARB_timer_query) return false;
        return GL15.glGetQuery(GL33.GL_TIMESTAMP, GL15.GL_QUERY_COUNTER_BITS) > 0;
    }

    @Override
    public int genQuery() {
        return GL15.glGenQueries();
    }

    @Override
    public void deleteQuery(int query) {
        GL15.glDeleteQueries(query);
    }

    @Override
    public void queryCounter(int query) {
        if (caps.OpenGL33) {
            GL33.glQueryCounter(query, GL33.GL_TIMESTAMP);
        } else {
            ARBTimerQuery.glQueryCounter(query, GL33.GL_TIMESTAMP);
        }
    }

    @Override
    public boolean isQueryResultAvailable(int query) {
        return GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) != 0;
    }

    @Override
    public long getQueryResult64(int query) {
        return caps.OpenGL33 ? GL33.glGetQueryObjectui64(query, GL15.GL_QUERY_RESULT) : ARBTimerQuery.glGetQueryObjectui64(query, GL15.GL_QUERY_RESULT);
    }

    @Override
    public long getGpuTimestamp() {
        return GL32.glGetInteger64(GL33.GL_TIMESTAMP);
    }

    @Override public void genQueries(IntBuffer ids) { GL15.glGenQueries(ids); }
    @Override public int genQueries() { return GL15.glGenQueries(); }
    @Override public void deleteQueries(int id) { GL15.glDeleteQueries(id); }
    @Override public void beginQuery(int target, int id) { GL15.glBeginQuery(target, id); }
    @Override public void endQuery(int target) { GL15.glEndQuery(target); }
    @Override public void getQueryObjectui(int id, int pname, IntBuffer params) { GL15.glGetQueryObjectu(id, pname, params); }
    @Override public int getQueryObjecti(int id, int pname) { return GL15.glGetQueryObjecti(id, pname); }

    @Override public void waitSync(long sync, int flags, long timeout) { LWJGL.glWaitSync(sync, flags, timeout); }
    @Override public int getSynci(long sync, int pname, IntBuffer length) { return LWJGL.glGetSynci(sync, pname, length); }
    @Override public void queryCounter(int id, int target) {
        if (caps.OpenGL33) GL33.glQueryCounter(id, target); else ARBTimerQuery.glQueryCounter(id, target);
    }
    @Override public long getQueryObjectui64(int id, int pname) {
        return caps.OpenGL33 ? GL33.glGetQueryObjectui64(id, pname) : ARBTimerQuery.glGetQueryObjectui64(id, pname);
    }
    @Override public void uniform3fv(int location, float[] values) { GL20.glUniform3f(location, values[0], values[1], values[2]); }
    @Override public void uniform4fv(int location, float[] values) { GL20.glUniform4f(location, values[0], values[1], values[2], values[3]); }
    @Override public void bindFragDataLocation(int program, int colorNumber, CharSequence name) { GL30.glBindFragDataLocation(program, colorNumber, name); }

    @Override
    public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        GL43.glClearBufferSubData(target, internalFormat, offset, size, format, type, data != null ? data : ZERO_ELEMENT);
    }

    @Override
    public void clearTexImage(int texture, int level, int format, int type, ByteBuffer data) {
        if (caps.OpenGL44) {
            GL44.glClearTexImage(texture, level, format, type, data);
        } else {
            ARBClearTexture.glClearTexImage(texture, level, format, type, data);
        }
    }

    @Override
    public void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        if (GLStateManager.capabilities.OpenGL42 || GLStateManager.capabilities.GL_ARB_shader_image_load_store) {
            GL42.glBindImageTexture(unit, texture, level, layered, layer, access, format);
        } else if (GLStateManager.capabilities.GL_EXT_shader_image_load_store) {
            EXTShaderImageLoadStore.glBindImageTextureEXT(unit, texture, level, layered, layer, access, format);
        } else {
            GLStateManager.warnOnce("bindImageTexture", "glBindImageTexture ignored: no image load/store support");
        }
    }

    @Override
    public void memoryBarrier(int barriers) {
        GL42.glMemoryBarrier(barriers);
    }

    @Override
    public void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ,
                                  int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ,
                                  int srcWidth, int srcHeight, int srcDepth) {
        GL43.glCopyImageSubData(srcName, srcTarget, srcLevel, srcX, srcY, srcZ,
            dstName, dstTarget, dstLevel, dstX, dstY, dstZ,
            srcWidth, srcHeight, srcDepth);
    }

    @Override
    public boolean supportsDebugOutput() {
        return caps.OpenGL43 || caps.GL_KHR_debug || caps.GL_ARB_debug_output || caps.GL_AMD_debug_output;
    }

    @Override
    public boolean supportsDebugGroups() {
        return caps.OpenGL43 || caps.GL_KHR_debug;
    }

    @Override
    public int setupDebugOutput(DebugMessageHandler handler) {
        if (caps.OpenGL43 || caps.GL_KHR_debug) {
            khrCallback = new KHRDebugCallback(handler::handleMessage);
            GL43.glDebugMessageControl(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_HIGH, null, true);
            GL43.glDebugMessageControl(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_MEDIUM, null, false);
            GL43.glDebugMessageControl(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_LOW, null, false);
            GL43.glDebugMessageControl(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_NOTIFICATION, null, false);
            GL43.glDebugMessageCallback(khrCallback);
            GL11.glEnable(GL43.GL_DEBUG_OUTPUT_SYNCHRONOUS);
            activeDebugExtension = 1;

            if ((GL11.glGetInteger(GL30.GL_CONTEXT_FLAGS) & GL43.GL_CONTEXT_FLAG_DEBUG_BIT) == 0) {
                GL11.glEnable(GL43.GL_DEBUG_OUTPUT);
                return 2;
            }
            return 1;
        } else if (caps.GL_ARB_debug_output) {
            arbCallback = new ARBDebugOutputCallback(handler::handleMessage);
            ARBDebugOutput.glDebugMessageControlARB(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_HIGH, null, true);
            ARBDebugOutput.glDebugMessageControlARB(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_MEDIUM, null, false);
            ARBDebugOutput.glDebugMessageControlARB(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_LOW, null, false);
            ARBDebugOutput.glDebugMessageControlARB(GL11.GL_DONT_CARE, GL11.GL_DONT_CARE, GL43.GL_DEBUG_SEVERITY_NOTIFICATION, null, false);
            ARBDebugOutput.glDebugMessageCallbackARB(arbCallback);
            GL11.glEnable(ARBDebugOutput.GL_DEBUG_OUTPUT_SYNCHRONOUS_ARB);
            activeDebugExtension = 2;
            return 1;
        } else if (caps.GL_AMD_debug_output) {
            amdCallback = new AMDDebugOutputCallback((id, category, severity, message) -> {
                // Map AMD severity to GL43 severity constants (values are identical, but be explicit)
                int mappedSeverity = switch (severity) {
                    case AMDDebugOutput.GL_DEBUG_SEVERITY_HIGH_AMD -> GL43.GL_DEBUG_SEVERITY_HIGH;
                    case AMDDebugOutput.GL_DEBUG_SEVERITY_MEDIUM_AMD -> GL43.GL_DEBUG_SEVERITY_MEDIUM;
                    case AMDDebugOutput.GL_DEBUG_SEVERITY_LOW_AMD -> GL43.GL_DEBUG_SEVERITY_LOW;
                    default -> GL43.GL_DEBUG_SEVERITY_NOTIFICATION;
                };
                String categoryName = switch (category) {
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_API_ERROR_AMD -> "API_ERROR";
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_WINDOW_SYSTEM_AMD -> "WINDOW_SYSTEM";
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_DEPRECATION_AMD -> "DEPRECATION";
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_UNDEFINED_BEHAVIOR_AMD -> "UNDEFINED_BEHAVIOR";
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_PERFORMANCE_AMD -> "PERFORMANCE";
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_SHADER_COMPILER_AMD -> "SHADER_COMPILER";
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_APPLICATION_AMD -> "APPLICATION";
                    case AMDDebugOutput.GL_DEBUG_CATEGORY_OTHER_AMD -> "OTHER";
                    default -> "UNKNOWN_" + category;
                };
                handler.handleMessage(
                    GL43.GL_DEBUG_SOURCE_OTHER, // AMD doesn't distinguish source
                    GL43.GL_DEBUG_TYPE_OTHER,   // AMD uses category instead of type
                    id,
                    mappedSeverity,
                    "[AMD cat=" + categoryName + "] " + message);
            });
            AMDDebugOutput.glDebugMessageEnableAMD(0, GL43.GL_DEBUG_SEVERITY_HIGH, null, true);
            AMDDebugOutput.glDebugMessageEnableAMD(0, GL43.GL_DEBUG_SEVERITY_MEDIUM, null, false);
            AMDDebugOutput.glDebugMessageEnableAMD(0, GL43.GL_DEBUG_SEVERITY_LOW, null, false);
            AMDDebugOutput.glDebugMessageEnableAMD(0, GL43.GL_DEBUG_SEVERITY_NOTIFICATION, null, false);
            AMDDebugOutput.glDebugMessageCallbackAMD(amdCallback);
            activeDebugExtension = 3;
            return 1;
        }
        return 0;
    }

    @Override
    public int disableDebugOutput() {
        switch (activeDebugExtension) {
            case 1 -> {
                if (caps.OpenGL43) {
                    GL43.glDebugMessageCallback(null);
                } else {
                    KHRDebug.glDebugMessageCallback(null);
                    if (caps.OpenGL30 && (GL11.glGetInteger(GL30.GL_CONTEXT_FLAGS) & GL43.GL_CONTEXT_FLAG_DEBUG_BIT) == 0) {
                        GL11.glDisable(GL43.GL_DEBUG_OUTPUT);
                    }
                }
                khrCallback = null;
            }
            case 2 -> {
                ARBDebugOutput.glDebugMessageCallbackARB(null);
                arbCallback = null;
            }
            case 3 -> {
                AMDDebugOutput.glDebugMessageCallbackAMD(null);
                amdCallback = null;
            }
            default -> {
                return 0;
            }
        }
        activeDebugExtension = 0;
        return 1;
    }

    @Override
    public void objectLabel(int identifier, int name, CharSequence label) {
        if (activeDebugExtension == 1) {
            KHRDebug.glObjectLabel(identifier, name, label);
        }
    }

    @Override
    public String getObjectLabel(int identifier, int name) {
        if (activeDebugExtension == 1) {
            int maxLen = GL11.glGetInteger(KHRDebug.GL_MAX_LABEL_LENGTH);
            return KHRDebug.glGetObjectLabel(identifier, name, maxLen);
        }
        return "";
    }

    @Override
    public void pushDebugGroup(int source, int id, CharSequence message) {
        if (activeDebugExtension == 1) {
            KHRDebug.glPushDebugGroup(source, id, message);
        }
    }

    @Override
    public void popDebugGroup() {
        if (activeDebugExtension == 1) {
            KHRDebug.glPopDebugGroup();
        }
    }

    @Override
    public void debugMessageInsert(int source, int type, int id, int severity, CharSequence message) {
        if (activeDebugExtension == 1) {
            KHRDebug.glDebugMessageInsert(source, type, id, severity, message);
        }
    }

    @Override
    public void debugMessageControl(int source, int type, int severity, IntBuffer ids, boolean enabled) {
        if (activeDebugExtension == 1) {
            GL43.glDebugMessageControl(source, type, severity, ids, enabled);
        }
    }

    @Override
    protected void issueMultiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        GL14.glMultiDrawArrays(mode, firsts, counts);
    }

    @Override
    public void primitiveRestartIndex(int index) {
        GL31.glPrimitiveRestartIndex(index);
    }

    @Override
    public void pointParameterf(int pname, float param) {
        GL14.glPointParameterf(pname, param);
    }

    @Override
    public void pointParameteri(int pname, int param) {
        GL14.glPointParameteri(pname, param);
    }

    @Override
    public void getActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        GL20.glGetActiveAttrib(program, index, length, size, type, name);
    }

    @Override
    public String getActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        return GL20.glGetActiveAttrib(program, index, maxLength, sizeType);
    }

    @Override
    public int genRenderbuffers() {
        return GL30.glGenRenderbuffers();
    }

    @Override
    public void deleteRenderbuffers(int renderbuffer) {
        GL30.glDeleteRenderbuffers(renderbuffer);
    }

    @Override
    public void bindRenderbuffer(int target, int renderbuffer) {
        GL30.glBindRenderbuffer(target, renderbuffer);
    }

    @Override
    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        GL30.glRenderbufferStorage(target, internalformat, width, height);
    }

    @Override
    public void renderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        GL30.glRenderbufferStorageMultisample(target, samples, internalformat, width, height);
    }

    @Override
    public void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        GL30.glFramebufferRenderbuffer(target, attachment, renderbuffertarget, renderbuffer);
    }

    @Override
    public void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        GL43.glClearBufferData(target, internalformat, format, type, data != null ? data : ZERO_ELEMENT);
    }

}
