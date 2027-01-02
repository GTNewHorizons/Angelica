package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLESCaps;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.DebugMessageHandler;
import com.gtnewhorizons.angelica.glsm.backend.MainThreadPump;
import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import com.gtnewhorizons.angelica.glsm.GLScreenCapture;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.ScreenCapture;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import com.gtnewhorizons.angelica.glsm.loading.Lwjgl3ifyVersion;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import org.jetbrains.annotations.Nullable;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjgl.PointerBuffer;
import org.lwjglx.Lwjgl3ifyEventLoop;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.ARBClearTexture;
import org.lwjgl.opengl.ARBParallelShaderCompile;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.EXTDirectStateAccess;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.opengl.GL41C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GL46C;
import org.lwjgl.opengl.ARBPolygonOffsetClamp;
import org.lwjgl.opengl.EXTPolygonOffsetClamp;
import org.lwjgl.opengl.EXTShaderImageLoadStore;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.GLDebugMessageCallback;
import org.lwjgl.opengl.KHRParallelShaderCompile;
import org.lwjgl.opengl.NVXGPUMemoryInfo;
import org.lwjgl.sdl.SDL_DisplayMode;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLTimer;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjglx.opengl.Display;

import java.lang.ref.Reference;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.ShortBuffer;
import java.util.Locale;

/**
 * LWJGL3 GL implementation of {@link RenderBackend}.
 *
 * NOTE: This is _not_ redirected by lwjgl3ify at runtime and targets lwjgl3 directly
 */
@Lwjgl3Aware
public final class Lwjgl3GLRenderBackend extends RenderBackend {
    private static final Logger LOGGER = LogManager.getLogger("Lwjgl3GLRenderBackend");

    private GLCapabilities caps;
    private InstancedBaseVertexDraw instancedBaseVertexDraw;
    private GLDebugMessageCallback debugCallback;
    private boolean debugOutputActive;
    private boolean amdShaderSourceWorkaround;

    private boolean swapIntervalHonored = true;

    @Override
    public void init() {
        caps = GL.getCapabilities();
        instancedBaseVertexDraw = !RenderSystem.isGLES() && (caps.OpenGL42 || caps.GL_ARB_base_instance)
            ? GL42C::glDrawElementsInstancedBaseVertexBaseInstance
            : Lwjgl3GLRenderBackend::drawElementsInstancedBaseVertexWithoutBaseInstance;
        if (GLStateManager.isWindows()) {
            final String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
            if (vendor != null) {
                final String normalizedVendor = vendor.toLowerCase(Locale.ROOT);
                amdShaderSourceWorkaround = normalizedVendor.startsWith("amd")
                    || normalizedVendor.startsWith("ati technologies")
                    || normalizedVendor.startsWith("advanced micro devices");
            }
        }
        final FunctionProvider functions = GL.getFunctionProvider();
        if (RenderSystem.isGLES()) {
            pfnClearDepthf = functions.getFunctionAddress("glClearDepthf");
            pfnDepthRangef = functions.getFunctionAddress("glDepthRangef");
            proxyTexture = new ProxyTexture(GL11C.glGetInteger(GL11C.GL_MAX_TEXTURE_SIZE), GL11C.glGetInteger(GL12C.GL_MAX_3D_TEXTURE_SIZE),
                GL11C.glGetInteger(GL13C.GL_MAX_CUBE_MAP_TEXTURE_SIZE), GL11C.glGetInteger(GL30C.GL_MAX_ARRAY_TEXTURE_LAYERS));
        }
        pfnGenSamplers = requireFunction(functions, "glGenSamplers");
        pfnDeleteSamplers = requireFunction(functions, "glDeleteSamplers");
        pfnBindSampler = requireFunction(functions, "glBindSampler");
        pfnSamplerParameteri = requireFunction(functions, "glSamplerParameteri");
        pfnSamplerParameterf = requireFunction(functions, "glSamplerParameterf");
        pfnIsSampler = requireFunction(functions, "glIsSampler");
        pfnVertexAttribDivisor = requireFunction(functions, "glVertexAttribDivisor");
    }

    private static long requireFunction(FunctionProvider functions, String name) {
        final long address = functions.getFunctionAddress(name);
        if (address == 0L) throw new IllegalStateException(name + " is not exported by the GL driver");
        return address;
    }

    private long pfnClearDepthf;
    private long pfnDepthRangef;
    private @Nullable ProxyTexture proxyTexture;
    // GL33C slots stay unloaded on an ES 3.2 context: LWJGL builds desktop caps only up to the reported 3.2.
    private long pfnGenSamplers;
    private long pfnDeleteSamplers;
    private long pfnBindSampler;
    private long pfnSamplerParameteri;
    private long pfnSamplerParameterf;
    private long pfnIsSampler;
    private long pfnVertexAttribDivisor;

    private boolean recordProxy(int target, int level, int internalFormat, int width, int height, int depth) {
        if (proxyTexture == null || !TextureInfoCache.isProxyTarget(target)) return false;
        proxyTexture.record(target, level, internalFormat, width, height, depth, true);
        return true;
    }

    @Override
    public void shutdown() {
        // Legitimate no-op: lwjgl3ify owns the GL context and window
    }

    @Override
    public boolean isAvailable() {
        try {
            Class.forName("org.lwjgl.opengl.GL31C");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public String getName() {
        return "OpenGL (LWJGL3)";
    }

    @Override
    public boolean hasContext() {
        try {
            GL.getCapabilities();
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    @Override
    public boolean isCurrent() {
        try {
            return GL.getCapabilities() != null;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    @Override
    public long extraWindowFlags() {
        return Lwjgl3ifyVersion.hasSdlWindow() ? SDLVideo.SDL_WINDOW_OPENGL : NO_EXTRA_WINDOWS;
    }

    @Override
    public WindowOutput openExtraWindow(long sdlWindow) {
        return new OpenGlWindowOutput(sdlWindow, Display.sdlHiddenWindow, Display.sdlCloneableGlContext);
    }

    @Override
    public int getPriority() { return 50; }

    @Override
    public int getMinGLSLVersion() {return 330;}

    @Override
    protected VSyncMode applyVSyncMode(VSyncMode preferred) {
        final int want = preferred.tearFree() ? 1 : 0;
        final boolean setOk = SDLVideo.SDL_GL_SetSwapInterval(want);
        final String setError = setOk ? null : SDLError.SDL_GetError();
        int got = want;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer readback = stack.callocInt(1);
            if (SDLVideo.SDL_GL_GetSwapInterval(readback)) got = readback.get(0);
        }
        if (!setOk) {
            LOGGER.warn("SDL_GL_SetSwapInterval({}) failed: {}", want, setError);
        } else if (got != want && !(want == 1 && got == -1)) {
            LOGGER.warn("Requested swap interval {} but the driver reports {}", want, got);
        }
        swapIntervalHonored = want == 0 || got != 0;
        return want != 0 && swapIntervalHonored ? VSyncMode.ON : VSyncMode.OFF;
    }

    @Override
    protected boolean applyHonored() {
        return swapIntervalHonored;
    }

    @Override
    protected long queryRefreshPeriodNanos() {
        final long window = Display.getWindow();
        final int displayId = window == 0 ? SDLVideo.SDL_GetPrimaryDisplay() : SDLVideo.SDL_GetDisplayForWindow(window);
        if (displayId == 0) return 0L;
        final SDL_DisplayMode mode = SDLVideo.SDL_GetCurrentDisplayMode(displayId);
        if (mode == null) return 0L;
        return periodFromRational(mode.refresh_rate_numerator(), mode.refresh_rate_denominator(), mode.refresh_rate());
    }

    @Override
    public void parkNanos(long nanos) {
        SDLTimer.SDL_DelayNS(nanos);
    }

    private static final class Pump {
        static final MainThreadPump INSTANCE = new MainThreadPump(MainStartOnFirstThread.instance(), MainThreadExec::isMainThread, Lwjgl3ifyEventLoop::pumpEvents, MainThreadPump::pollInput);
    }

    @Override
    public void pumpDisplayMessages() {
        Pump.INSTANCE.pumpMessages();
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
    public void flush() {GL11C.glFlush();}

    @Override
    public void finish() {GL11C.glFinish();}

    private static boolean capAllowed(int cap) {
        return GLESCaps.isCapAllowed(cap, RenderSystem.isGLES());
    }

    @Override
    public void enable(int cap) {
        if (!capAllowed(cap)) return;
        GL11C.glEnable(cap);
    }

    @Override
    public void enablei(int cap, int index) {
        if (!capAllowed(cap)) return;
        GL30C.glEnablei(cap, index);
    }

    @Override
    public void disable(int cap) {
        if (!capAllowed(cap)) return;
        GL11C.glDisable(cap);
    }

    @Override
    public void disablei(int cap, int index) {
        if (!capAllowed(cap)) return;
        GL30C.glDisablei(cap, index);
    }

    @Override
    public void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        GL40C.glBlendFuncSeparatei(buf, srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    @Override
    public void blendEquationSeparatei(int buf, int modeRGB, int modeAlpha) {
        GL40C.glBlendEquationSeparatei(buf, modeRGB, modeAlpha);
    }

    @Override
    public void colorMaski(int buf, boolean r, boolean g, boolean b, boolean a) {
        GL30C.glColorMaski(buf, r, g, b, a);
    }

    @Override
    public void viewportIndexed(int index, float x, float y, float w, float h) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glViewportIndexedf is not available on GLES");
        GL41C.glViewportIndexedf(index, x, y, w, h);
    }

    @Override
    public void scissorIndexed(int index, int x, int y, int w, int h) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glScissorIndexed is not available on GLES");
        GL41C.glScissorIndexed(index, x, y, w, h);
    }

    @Override
    public void depthRangeIndexed(int index, double near, double far) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glDepthRangeIndexed is not available on GLES");
        GL41C.glDepthRangeIndexed(index, near, far);
    }

    @Override
    public void clipControl(int origin, int depth) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glClipControl is not available on GLES");
        GL45C.glClipControl(origin, depth);
    }

    @Override
    public void sampleMaski(int maskNumber, int mask) {
        GL32C.glSampleMaski(maskNumber, mask);
    }

    @Override
    public void minSampleShading(float value) {
        GL40C.glMinSampleShading(value);
    }

    @Override
    public void patchParameteri(int pname, int value) {
        GL40C.glPatchParameteri(pname, value);
    }

    @Override
    public void patchParameterfv(int pname, FloatBuffer values) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glPatchParameterfv is not available on GLES");
        GL40C.glPatchParameterfv(pname, values);
    }

    @Override
    public void clampColor(int target, int clamp) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glClampColor is not available on GLES");
        GL30C.glClampColor(target, clamp);
    }

    @Override
    public void blendFunc(int sfactor, int dfactor) {
        GL11C.glBlendFunc(sfactor, dfactor);
    }

    @Override
    public void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        GL14C.glBlendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    @Override
    public void blendEquation(int mode) {
        GL14C.glBlendEquation(mode);
    }

    @Override
    public void blendEquationSeparate(int modeRGB, int modeAlpha) {
        GL20C.glBlendEquationSeparate(modeRGB, modeAlpha);
    }

    @Override
    public void blendColor(float red, float green, float blue, float alpha) {
        GL14C.glBlendColor(red, green, blue, alpha);
    }

    @Override
    public void depthFunc(int func) {
        GL11C.glDepthFunc(func);
    }

    @Override
    public void depthMask(boolean flag) {
        GL11C.glDepthMask(flag);
    }

    @Override
    public void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        GL11C.glColorMask(red, green, blue, alpha);
    }

    @Override
    public void cullFace(int mode) {
        GL11C.glCullFace(mode);
    }

    @Override
    public void frontFace(int mode) {
        GL11C.glFrontFace(mode);
    }

    @Override
    public void polygonMode(int face, int mode) {
        if (RenderSystem.isGLES()) return;
        GL11C.glPolygonMode(face, mode);
    }

    @Override
    public void polygonOffset(float factor, float units) {
        GL11C.glPolygonOffset(factor, units);
    }

    @Override
    public void polygonOffsetClamp(float factor, float units, float clamp) {
        if (caps == null) {
            super.polygonOffsetClamp(factor, units, clamp);
        } else if (caps.OpenGL46) {
            GL46C.glPolygonOffsetClamp(factor, units, clamp);
        } else if (caps.GL_ARB_polygon_offset_clamp) {
            ARBPolygonOffsetClamp.glPolygonOffsetClamp(factor, units, clamp);
        } else if (caps.GL_EXT_polygon_offset_clamp) {
            EXTPolygonOffsetClamp.glPolygonOffsetClampEXT(factor, units, clamp);
        } else {
            super.polygonOffsetClamp(factor, units, clamp);
        }
    }

    @Override
    public void stencilFunc(int func, int ref, int mask) {
        GL11C.glStencilFunc(func, ref, mask);
    }

    @Override
    public void stencilOp(int sfail, int dpfail, int dppass) {
        GL11C.glStencilOp(sfail, dpfail, dppass);
    }

    @Override
    public void stencilMask(int mask) {
        GL11C.glStencilMask(mask);
    }

    @Override
    public void stencilFuncSeparate(int face, int func, int ref, int mask) {
        GL20C.glStencilFuncSeparate(face, func, ref, mask);
    }

    @Override
    public void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        GL20C.glStencilOpSeparate(face, sfail, dpfail, dppass);
    }

    @Override
    public void stencilMaskSeparate(int face, int mask) {
        GL20C.glStencilMaskSeparate(face, mask);
    }

    @Override
    public void viewport(int x, int y, int width, int height) {
        GL11C.glViewport(x, y, width, height);
    }

    @Override
    public void depthRange(double nearVal, double farVal) {
        if (RenderSystem.isGLES()) {
            JNI.callV((float) nearVal, (float) farVal, pfnDepthRangef);
            return;
        }
        GL11C.glDepthRange(nearVal, farVal);
    }

    @Override
    public void scissor(int x, int y, int width, int height) {
        GL11C.glScissor(x, y, width, height);
    }

    @Override
    public void clearColor(float red, float green, float blue, float alpha) {
        GL11C.glClearColor(red, green, blue, alpha);
    }

    @Override
    public void clearDepth(double depth) {
        if (RenderSystem.isGLES()) {
            JNI.callV((float) depth, pfnClearDepthf);
            return;
        }
        GL11C.glClearDepth(depth);
    }

    @Override
    public void clearStencil(int s) {
        GL11C.glClearStencil(s);
    }

    @Override
    public void clear(int mask) {
        GL11C.glClear(mask);
    }

    @Override
    public void lineWidth(float width) {
        GL11C.glLineWidth(width);
    }

    @Override
    public void pointSize(float size) {
        if (RenderSystem.isGLES()) return;
        GL11C.glPointSize(size);
    }

    @Override
    public void logicOp(int opcode) {
        if (RenderSystem.isGLES()) return;
        GL11C.glLogicOp(opcode);
    }

    @Override
    public void hint(int target, int mode) {
        if (RenderSystem.isGLES() && target != GL20C.GL_FRAGMENT_SHADER_DERIVATIVE_HINT) return;
        GL11C.glHint(target, mode);
    }

    @Override
    protected void issueDrawArrays(int mode, int first, int count) {
        GL11C.glDrawArrays(mode, first, count);
    }

    @Override
    protected void issueDrawElements(int mode, int count, int type, long indices) {
        GL11C.glDrawElements(mode, count, type, indices);
    }

    @Override
    protected void issueDrawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        GL31C.glDrawElementsInstanced(mode, count, type, indices, primcount);
    }

    @Override
    protected void issueDrawArraysInstanced(int mode, int first, int count, int primcount) {
        GL31C.glDrawArraysInstanced(mode, first, count, primcount);
    }

    @Override
    public void provokingVertex(int provokeMode) {
        if (RenderSystem.isGLES()) return;
        GL32C.glProvokingVertex(provokeMode);
    }

    @Override
    protected void issueMultiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        GL43C.glMultiDrawElementsIndirect(mode, type, indirect, drawcount, stride);
    }

    @Override
    public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        GL31C.glCopyBufferSubData(readTarget, writeTarget, readOffset, writeOffset, size);
    }

    @Override
    protected void issueDrawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        GL32C.glDrawElementsBaseVertex(mode, count, type, indices, baseVertex);
    }

    @Override
    protected void issueMultiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        GL32C.nglMultiDrawElementsBaseVertex(mode, pCount, type, pIndices, drawcount, pBaseVertex);
    }

    @Override
    protected void issueDrawElementsInstancedBaseVertexBaseInstance(int mode, int count, int type, long indices, int primcount, int basevertex, int baseinstance) {
        instancedBaseVertexDraw.draw(mode, count, type, indices, primcount, basevertex, baseinstance);
    }

    private static void drawElementsInstancedBaseVertexWithoutBaseInstance(int mode, int count, int type, long indices, int primcount, int basevertex, int baseinstance) {
        if (baseinstance != 0) throw new UnsupportedOperationException("A nonzero base instance needs GL 4.2 or ARB_base_instance");
        GL32C.glDrawElementsInstancedBaseVertex(mode, count, type, indices, primcount, basevertex);
    }

    @Override
    public void drawBuffer(int mode) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glDrawBuffer is not available on GLES");
        GL11C.glDrawBuffer(mode);
    }

    @Override
    public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        GL43C.glDispatchCompute(numGroupsX, numGroupsY, numGroupsZ);
    }

    @Override
    public void dispatchComputeIndirect(long offset) {
        GL43C.glDispatchComputeIndirect(offset);
    }

    @Override
    public int genTextures() {
        return GL11C.glGenTextures();
    }

    @Override
    public void genTextures(IntBuffer textures) {
        GL11C.glGenTextures(textures);
    }

    @Override
    public void deleteTextures(int texture) {
        GL11C.glDeleteTextures(texture);
    }

    @Override
    public void bindTexture(int target, int texture) {
        GL11C.glBindTexture(target, texture);
    }

    @Override
    public void activeTexture(int texture) {
        GL13C.glActiveTexture(texture);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixelBufferOffset) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        GL11C.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        GL11C.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        GL11C.glCopyTexSubImage2D(target, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, ByteBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, 1, 1)) return;
        GL11C.glTexImage1D(target, level, internalFormat, width, border, format, type, pixels);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, long pixelBufferOffset) {
        if (recordProxy(target, level, internalFormat, width, 1, 1)) return;
        GL11C.glTexImage1D(target, level, internalFormat, width, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, depth)) return;
        GL12C.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, depth)) return;
        GL12C.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixelBufferOffset) {
        if (recordProxy(target, level, internalFormat, width, height, depth)) return;
        GL12C.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        GL11C.glTexSubImage1D(target, level, xoffset, width, format, type, pixels);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, long pboOffset) {
        GL11C.glTexSubImage1D(target, level, xoffset, width, format, type, pboOffset);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pboOffset) {
        GL11C.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pboOffset);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type,
            ByteBuffer pixels) {
        GL12C.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, long pboOffset) {
        GL12C.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pboOffset);
    }

    @Override
    public void copyTexImage1D(int target, int level, int internalFormat, int x, int y, int width, int border) {
        GL11C.glCopyTexImage1D(target, level, internalFormat, x, y, width, border);
    }

    @Override
    public void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        GL11C.glCopyTexImage2D(target, level, internalFormat, x, y, width, height, border);
    }

    @Override
    public void copyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
        GL11C.glCopyTexSubImage1D(target, level, xoffset, x, y, width);
    }

    @Override
    public void copyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        GL12C.glCopyTexSubImage3D(target, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    @Override
    public void texParameteri(int target, int pname, int param) {
        GL11C.glTexParameteri(target, pname, param);
    }

    @Override
    public void texParameterf(int target, int pname, float param) {
        GL11C.glTexParameterf(target, pname, param);
    }

    @Override
    public void texParameteriv(int target, int pname, IntBuffer params) {
        GL11C.glTexParameteriv(target, pname, params);
    }

    @Override
    public void texParameterfv(int target, int pname, FloatBuffer params) {
        GL11C.glTexParameterfv(target, pname, params);
    }

    @Override
    public int getTexParameteri(int target, int pname) {
        return GL11C.glGetTexParameteri(target, pname);
    }

    @Override
    public float getTexParameterf(int target, int pname) {
        return GL11C.glGetTexParameterf(target, pname);
    }

    @Override
    public int getTexLevelParameteri(int target, int level, int pname) {
        if (proxyTexture != null && TextureInfoCache.isProxyTarget(target)) return proxyTexture.levelParameter(target, level, pname);
        return GL11C.glGetTexLevelParameteri(target, level, pname);
    }

    @Override
    public void generateMipmap(int target) {
        GL30C.glGenerateMipmap(target);
    }

    @Override
    public void pixelStorei(int pname, int param) {
        GL11C.glPixelStorei(pname, param);
    }

    @Override
    public void sampleCoverage(float value, boolean invert) {
        GL13C.glSampleCoverage(value, invert);
    }

    @Override
    public int genSamplers() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer ids = stack.mallocInt(1);
            JNI.callPV(1, MemoryUtil.memAddress(ids), pfnGenSamplers);
            return ids.get(0);
        }
    }

    @Override
    public void deleteSamplers(int sampler) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            JNI.callPV(1, MemoryUtil.memAddress(stack.ints(sampler)), pfnDeleteSamplers);
        }
    }

    @Override
    public void bindSampler(int unit, int sampler) {
        JNI.callV(unit, sampler, pfnBindSampler);
    }

    @Override
    public void samplerParameteri(int sampler, int pname, int param) {
        JNI.callV(sampler, pname, param, pfnSamplerParameteri);
    }

    @Override
    public void samplerParameterf(int sampler, int pname, float param) {
        JNI.callV(sampler, pname, param, pfnSamplerParameterf);
    }

    @Override
    public int genFramebuffers() {
        return GL30C.glGenFramebuffers();
    }

    @Override
    public void deleteFramebuffers(int framebuffer) {
        GL30C.glDeleteFramebuffers(framebuffer);
    }

    @Override
    public void bindFramebuffer(int target, int framebuffer) {
        GL30C.glBindFramebuffer(target, framebuffer);
    }

    @Override
    public void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        GL30C.glFramebufferTexture2D(target, attachment, textarget, texture, level);
    }

    @Override
    public void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        GL30C.glFramebufferTexture1D(target, attachment, textarget, texture, level);
    }

    @Override
    public void framebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        GL30C.glFramebufferTexture3D(target, attachment, textarget, texture, level, zoffset);
    }

    @Override
    public void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        GL30C.glFramebufferTextureLayer(target, attachment, texture, level, layer);
    }

    @Override
    public void framebufferTexture(int target, int attachment, int texture, int level) {
        GL32C.glFramebufferTexture(target, attachment, texture, level);
    }

    @Override
    public int checkFramebufferStatus(int target) {
        return GL30C.glCheckFramebufferStatus(target);
    }

    @Override
    public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        GL30C.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public void drawBuffers(int buffer) {
        GL20C.glDrawBuffers(buffer);
    }

    @Override
    public void drawBuffers(IntBuffer bufs) {
        GL20C.glDrawBuffers(bufs);
    }

    @Override
    public void readBuffer(int mode) {
        GL11C.glReadBuffer(mode);
    }

    @Override
    public ScreenCapture createScreenCapture(int width, int height) {
        return new GLScreenCapture(width, height);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        GL11C.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        GL11C.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        GL11C.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        GL11C.glReadPixels(x, y, width, height, format, type, pixelBufferOffset);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        GL11C.glGetTexImage(target, level, format, type, pixels);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        GL11C.glGetTexImage(target, level, format, type, pixels);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        GL11C.glGetTexImage(target, level, format, type, pixelBufferOffset);
    }

    @Override
    public int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        return GL30C.glGetFramebufferAttachmentParameteri(target, attachment, pname);
    }

    @Override
    public int createShader(int type) {
        return GL20C.glCreateShader(type);
    }

    @Override
    public void deleteShader(int shader) {
        GL20C.glDeleteShader(shader);
    }

    @Override
    public void shaderSource(int shader, CharSequence source) {
        if (!amdShaderSourceWorkaround) {
            GL20C.glShaderSource(shader, source);
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer encodedSource = MemoryUtil.memUTF8(source, true);
            try {
                final PointerBuffer pointers = stack.mallocPointer(1);
                pointers.put(encodedSource);
                GL20C.nglShaderSource(shader, 1, pointers.address0(), 0L);
            } finally {
                MemoryUtil.memFree(encodedSource);
            }
        }
    }

    @Override
    public void compileShader(int shader) {
        GL20C.glCompileShader(shader);
    }

    @Override
    public int createProgram() {
        return GL20C.glCreateProgram();
    }

    @Override
    public void deleteProgram(int program) {
        GL20C.glDeleteProgram(program);
    }

    @Override
    public void attachShader(int program, int shader) {
        GL20C.glAttachShader(program, shader);
    }

    @Override
    public void detachShader(int program, int shader) {
        GL20C.glDetachShader(program, shader);
    }

    @Override
    public void linkProgram(int program) {
        GL20C.glLinkProgram(program);
    }

    @Override
    public boolean useCompilerThreads(int count) {
        if (RenderSystem.isGLES()) return false;
        if (caps.GL_KHR_parallel_shader_compile) {
            KHRParallelShaderCompile.glMaxShaderCompilerThreadsKHR(count);
        } else if (caps.GL_ARB_parallel_shader_compile) {
            ARBParallelShaderCompile.glMaxShaderCompilerThreadsARB(count);
        } else {
            return false;
        }
        return true;
    }

    @Override
    public void useProgram(int program) {
        GL20C.glUseProgram(program);
    }

    @Override
    public String getShaderInfoLog(int shader, int maxLength) {
        return GL20C.glGetShaderInfoLog(shader, maxLength);
    }

    @Override
    public void getShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        GL20C.glGetShaderInfoLog(shader, length, infoLog);
    }

    @Override
    public String getProgramInfoLog(int program, int maxLength) {
        return GL20C.glGetProgramInfoLog(program, maxLength);
    }

    @Override
    public void getProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        GL20C.glGetProgramInfoLog(program, length, infoLog);
    }

    @Override
    public int getShaderi(int shader, int pname) {
        return GL20C.glGetShaderi(shader, pname);
    }

    @Override
    public int getProgrami(int program, int pname) {
        return GL20C.glGetProgrami(program, pname);
    }

    @Override
    public void getProgramiv(int program, int pname, IntBuffer params) {
        GL20C.glGetProgramiv(program, pname, params);
    }

    @Override
    public String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer size = stack.mallocInt(1);
            final IntBuffer type = stack.mallocInt(1);
            final String name = GL20C.glGetActiveUniform(program, index, maxLength, size, type);
            sizeType.put(0, size.get(0));
            sizeType.put(1, type.get(0));
            return name;
        }
    }

    @Override
    public void getActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        GL20C.glGetActiveUniform(program, index, length, size, type, name);
    }

    @Override
    public void bindAttribLocation(int program, int index, CharSequence name) {
        GL20C.glBindAttribLocation(program, index, name);
    }

    @Override
    public int getAttribLocation(int program, CharSequence name) {
        return GL20C.glGetAttribLocation(program, name);
    }

    @Override
    public int getAttribLocation(int program, ByteBuffer name) {
        return GL20C.glGetAttribLocation(program, StandardCharsets.UTF_8.decode(name.slice()).toString().trim());
    }

    @Override
    public int getUniformLocation(int program, CharSequence name) {
        return GL20C.glGetUniformLocation(program, name);
    }

    @Override
    public int getUniformLocation(int program, ByteBuffer name) {
        return GL20C.glGetUniformLocation(program, StandardCharsets.UTF_8.decode(name.slice()).toString().trim());
    }

    @Override
    public boolean isShader(int obj) {
        return GL20C.glIsShader(obj);
    }

    @Override
    public boolean isProgram(int obj) {
        return GL20C.glIsProgram(obj);
    }

    @Override
    public boolean supportsProgramBinary() {
        return !RenderSystem.isGLES() && (caps.OpenGL41 || caps.GL_ARB_get_program_binary)
            && GL11C.glGetInteger(GL41C.GL_NUM_PROGRAM_BINARY_FORMATS) > 0;
    }

    @Override
    public void programParameteri(int program, int pname, int value) {
        GL41C.glProgramParameteri(program, pname, value);
    }

    @Override
    public void getProgramBinary(int program, IntBuffer length, IntBuffer binaryFormat, ByteBuffer binary) {
        GL41C.glGetProgramBinary(program, length, binaryFormat, binary);
    }

    @Override
    public void programBinary(int program, int binaryFormat, ByteBuffer binary) {
        GL41C.glProgramBinary(program, binaryFormat, binary);
    }

    @Override
    public void validateProgram(int program) {
        GL20C.glValidateProgram(program);
    }

    @Override
    public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        GL20C.glGetAttachedShaders(program, count, shaders);
    }

    @Override
    public String getShaderSource(int shader, int maxLength) {
        return GL20C.glGetShaderSource(shader, maxLength);
    }

    @Override
    public void getShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        GL20C.glGetShaderSource(shader, length, source);
    }

    @Override
    public void uniform1i(int location, int v0) {
        GL20C.glUniform1i(location, v0);
    }

    @Override
    public void uniform1f(int location, float v0) {
        GL20C.glUniform1f(location, v0);
    }

    @Override
    public void uniform1fv(int location, FloatBuffer values) {
        GL20C.glUniform1fv(location, values);
    }

    @Override
    public void uniform2f(int location, float v0, float v1) {
        GL20C.glUniform2f(location, v0, v1);
    }

    @Override
    public void uniform2i(int location, int v0, int v1) {
        GL20C.glUniform2i(location, v0, v1);
    }

    @Override
    public void uniform3f(int location, float v0, float v1, float v2) {
        GL20C.glUniform3f(location, v0, v1, v2);
    }

    @Override
    public void uniform3i(int location, int v0, int v1, int v2) {
        GL20C.glUniform3i(location, v0, v1, v2);
    }

    @Override
    public void uniform4f(int location, float v0, float v1, float v2, float v3) {
        GL20C.glUniform4f(location, v0, v1, v2, v3);
    }

    @Override
    public void uniform4i(int location, int v0, int v1, int v2, int v3) {
        GL20C.glUniform4i(location, v0, v1, v2, v3);
    }

    @Override
    public void uniform2(int location, FloatBuffer value) {
        GL20C.glUniform2fv(location, value);
    }

    @Override
    public void uniform3(int location, FloatBuffer value) {
        GL20C.glUniform3fv(location, value);
    }

    @Override
    public void uniform4(int location, FloatBuffer value) {
        GL20C.glUniform4fv(location, value);
    }

    @Override
    public void uniform1iv(int location, IntBuffer value) {
        GL20C.glUniform1iv(location, value);
    }

    @Override
    public void uniform2iv(int location, IntBuffer value) {
        GL20C.glUniform2iv(location, value);
    }

    @Override
    public void uniform3iv(int location, IntBuffer value) {
        GL20C.glUniform3iv(location, value);
    }

    @Override
    public void uniform4iv(int location, IntBuffer value) {
        GL20C.glUniform4iv(location, value);
    }

    @Override
    public void uniformMatrix3(int location, boolean transpose, FloatBuffer value) {
        GL20C.glUniformMatrix3fv(location, transpose, value);
    }

    @Override
    public void uniformMatrix4(int location, boolean transpose, FloatBuffer value) {
        GL20C.glUniformMatrix4fv(location, transpose, value);
    }

    @Override
    public void uniformMatrix2(int location, boolean transpose, FloatBuffer matrices) {
        GL20C.glUniformMatrix2fv(location, transpose, matrices);
    }

    @Override
    public void uniformWords(int location, int glType, IntBuffer words) {
        final FloatBuffer floats = MemoryUtil.memFloatBuffer(MemoryUtil.memAddress(words), words.remaining());
        switch (glType) {
            case GL11C.GL_FLOAT -> GL20C.glUniform1fv(location, floats);
            case GL20C.GL_FLOAT_VEC2 -> GL20C.glUniform2fv(location, floats);
            case GL20C.GL_FLOAT_VEC3 -> GL20C.glUniform3fv(location, floats);
            case GL20C.GL_FLOAT_VEC4 -> GL20C.glUniform4fv(location, floats);
            case GL11C.GL_INT, GL20C.GL_BOOL -> GL20C.glUniform1iv(location, words);
            case GL20C.GL_INT_VEC2 -> GL20C.glUniform2iv(location, words);
            case GL20C.GL_INT_VEC3 -> GL20C.glUniform3iv(location, words);
            case GL20C.GL_INT_VEC4 -> GL20C.glUniform4iv(location, words);
            case GL11C.GL_UNSIGNED_INT -> GL30C.glUniform1uiv(location, words);
            case GL30C.GL_UNSIGNED_INT_VEC2 -> GL30C.glUniform2uiv(location, words);
            case GL30C.GL_UNSIGNED_INT_VEC3 -> GL30C.glUniform3uiv(location, words);
            case GL30C.GL_UNSIGNED_INT_VEC4 -> GL30C.glUniform4uiv(location, words);
            case GL20C.GL_FLOAT_MAT2 -> GL20C.glUniformMatrix2fv(location, false, floats);
            case GL20C.GL_FLOAT_MAT3 -> GL20C.glUniformMatrix3fv(location, false, floats);
            case GL20C.GL_FLOAT_MAT4 -> GL20C.glUniformMatrix4fv(location, false, floats);
            case GL21C.GL_FLOAT_MAT2x3 -> GL21C.glUniformMatrix2x3fv(location, false, floats);
            case GL21C.GL_FLOAT_MAT2x4 -> GL21C.glUniformMatrix2x4fv(location, false, floats);
            case GL21C.GL_FLOAT_MAT3x2 -> GL21C.glUniformMatrix3x2fv(location, false, floats);
            case GL21C.GL_FLOAT_MAT3x4 -> GL21C.glUniformMatrix3x4fv(location, false, floats);
            case GL21C.GL_FLOAT_MAT4x2 -> GL21C.glUniformMatrix4x2fv(location, false, floats);
            case GL21C.GL_FLOAT_MAT4x3 -> GL21C.glUniformMatrix4x3fv(location, false, floats);
            default -> throw new UnsupportedOperationException("uniformWords: type 0x" + Integer.toHexString(glType));
        }
    }

    @Override
    public void getUniformfv(int program, int location, FloatBuffer params) {
        GL20C.glGetUniformfv(program, location, params);
    }

    @Override
    public void getUniformiv(int program, int location, IntBuffer params) {
        GL20C.glGetUniformiv(program, location, params);
    }

    @Override
    public void vertexAttrib2f(int index, float v0, float v1) {
        GL20C.glVertexAttrib2f(index, v0, v1);
    }

    @Override
    public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        GL20C.glVertexAttrib3f(index, v0, v1, v2);
    }

    @Override
    public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        GL20C.glVertexAttrib4f(index, v0, v1, v2, v3);
    }

    @Override
    public void vertexAttribI4i(int index, int v0, int v1, int v2, int v3) {
        GL30C.glVertexAttribI4i(index, v0, v1, v2, v3);
    }

    @Override
    public void vertexAttribI4ui(int index, int v0, int v1, int v2, int v3) {
        GL30C.glVertexAttribI4ui(index, v0, v1, v2, v3);
    }

    @Override
    public int genBuffers() {
        return GL15C.glGenBuffers();
    }

    @Override
    public void deleteBuffers(int buffer) {
        GL15C.glDeleteBuffers(buffer);
    }

    @Override
    public void deleteBuffers(IntBuffer buffers) {
        GL15C.glDeleteBuffers(buffers);
    }

    @Override
    public void bindBuffer(int target, int buffer) {
        GL15C.glBindBuffer(target, buffer);
    }

    @Override
    public void bindBufferBase(int target, int index, int buffer) {
        GL30C.glBindBufferBase(target, index, buffer);
    }

    @Override
    public void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        GL30C.glBindBufferRange(target, index, buffer, offset, size);
    }

    @Override
    public int getUniformBlockIndex(int program, CharSequence name) {
        return GL31C.glGetUniformBlockIndex(program, name);
    }

    @Override
    public void uniformBlockBinding(int program, int blockIndex, int binding) {
        GL31C.glUniformBlockBinding(program, blockIndex, binding);
    }

    @Override
    public int getIndexedBufferBinding(int target, int index) {
        final int pname = (target == GL43C.GL_SHADER_STORAGE_BUFFER) ? GL43C.GL_SHADER_STORAGE_BUFFER_BINDING : GL31C.GL_UNIFORM_BUFFER_BINDING;
        return GL31C.glGetIntegeri(pname, index);
    }

    @Override
    public int getShaderStorageBindingLimit() {
        return getInteger(GL43C.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
    }

    @Override
    public int getIntegerIndexed(int pname, int index) {
        return GL31C.glGetIntegeri(pname, index);
    }

    @Override
    public float getFloatIndexed(int pname, int index) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glGetFloati_v is not available on GLES");
        return GL41C.glGetFloati(pname, index);
    }

    @Override
    public double getDoubleIndexed(int pname, int index) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glGetDoublei_v is not available on GLES");
        return GL41C.glGetDoublei(pname, index);
    }

    @Override
    public long getInteger64Indexed(int pname, int index) {
        return GL32C.glGetInteger64i(pname, index);
    }

    @Override
    public void keepAlive(@Nullable Buffer buffer) {
        Reference.reachabilityFence(buffer);
    }

    @Override
    public void bufferData(int target, long size, int usage) {
        GL15C.glBufferData(target, size, usage);
    }

    @Override
    public void bufferData(int target, ByteBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, FloatBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, ShortBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, IntBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, DoubleBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, int[] data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, float[] data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferSubData(int target, long offset, ByteBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, ShortBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, IntBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, FloatBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, DoubleBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access) {
        return GL15C.glMapBuffer(target, access);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        return GL15C.glMapBuffer(target, access, length, old_buffer);
    }

    @Override
    public boolean unmapBuffer(int target) {
        return GL15C.glUnmapBuffer(target);
    }

    @Override
    public void bufferStorage(int target, ByteBuffer data, int flags) {
        GL44C.glBufferStorage(target, data, flags);
    }

    @Override
    public void bufferStorage(int target, long size, int flags) {
        GL44C.glBufferStorage(target, size, flags);
    }

    @Override
    public void getBufferSubData(int target, long offset, ByteBuffer data) {
        if (RenderSystem.isGLES()) { getBufferSubDataES(target, offset, data); return; }
        GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, ShortBuffer data) {
        if (RenderSystem.isGLES()) { getBufferSubDataES(target, offset, data); return; }
        GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, IntBuffer data) {
        if (RenderSystem.isGLES()) { getBufferSubDataES(target, offset, data); return; }
        GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, FloatBuffer data) {
        if (RenderSystem.isGLES()) { getBufferSubDataES(target, offset, data); return; }
        GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, DoubleBuffer data) {
        if (RenderSystem.isGLES()) { getBufferSubDataES(target, offset, data); return; }
        GL15C.glGetBufferSubData(target, offset, data);
    }

    private static void getBufferSubDataES(int target, long offset, Buffer dst) {
        final int elementBytes;
        if (dst instanceof ByteBuffer) elementBytes = 1;
        else if (dst instanceof ShortBuffer) elementBytes = 2;
        else if (dst instanceof IntBuffer || dst instanceof FloatBuffer) elementBytes = 4;
        else if (dst instanceof DoubleBuffer) elementBytes = 8;
        else throw new IllegalArgumentException("unsupported buffer: " + dst.getClass().getName());

        final long length = (long) dst.remaining() * elementBytes;
        final ByteBuffer mapped = GL30C.glMapBufferRange(target, offset, length, GL30C.GL_MAP_READ_BIT);
        if (mapped == null) {
            LOGGER.warn("glMapBufferRange returned null in getBufferSubDataES (target=0x{}, offset={}, length={})", Integer.toHexString(target), offset, length);
            return;
        }
        try {
            if (dst.isDirect()) {
                MemoryUtil.memCopy(MemoryUtil.memAddress(mapped), MemoryUtil.memAddress(dst), length);
            } else {
                switch (dst) {
                    case ByteBuffer bb -> bb.duplicate().put(mapped.duplicate());
                    case ShortBuffer sb -> sb.duplicate().put(mapped.asShortBuffer());
                    case IntBuffer ib -> ib.duplicate().put(mapped.asIntBuffer());
                    case FloatBuffer fb -> fb.duplicate().put(mapped.asFloatBuffer());
                    case DoubleBuffer db -> db.duplicate().put(mapped.asDoubleBuffer());
                    default -> {
                    }
                }
            }
        } finally {
            GL30C.glUnmapBuffer(target);
        }
    }

    @Override
    public int getBufferParameteri(int target, int pname) {
        return GL15C.glGetBufferParameteri(target, pname);
    }

    @Override
    public boolean isBuffer(int buffer) {
        return GL15C.glIsBuffer(buffer);
    }

    @Override
    public boolean isTexture(int texture) {
        return GL11C.glIsTexture(texture);
    }

    @Override public boolean isFramebuffer(int framebuffer) { return GL30C.glIsFramebuffer(framebuffer); }
    @Override public boolean isRenderbuffer(int renderbuffer) { return GL30C.glIsRenderbuffer(renderbuffer); }
    @Override public boolean isSampler(int sampler) { return JNI.callZ(sampler, pfnIsSampler); }
    @Override public boolean isQuery(int query) { return GL15C.glIsQuery(query); }

    @Override
    public ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        return GL30C.glMapBufferRange(target, offset, length, access);
    }

    @Override
    public void flushMappedBufferRange(int target, long offset, long length) {
        GL30C.glFlushMappedBufferRange(target, offset, length);
    }

    @Override
    public long mapBufferRangeAddress(int target, long offset, long length, int access) {
        return GL30C.nglMapBufferRange(target, offset, length, access);
    }

    @Override
    public int genVertexArrays() {
        return GL30C.glGenVertexArrays();
    }

    @Override
    public void deleteVertexArrays(int array) {
        GL30C.glDeleteVertexArrays(array);
    }

    @Override
    public void bindVertexArray(int array) {
        GL30C.glBindVertexArray(array);
    }

    @Override
    public boolean isVertexArray(int array) {
        return GL30C.glIsVertexArray(array);
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {
        GL20C.glVertexAttribPointer(index, size, type, normalized, stride, pointer);
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, ByteBuffer pointer) {
        GL20C.glVertexAttribPointer(index, size, type, normalized, stride, MemoryUtil.memAddress(pointer));
    }

    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        GL30C.glVertexAttribIPointer(index, size, type, stride, pointer);
    }

    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, ByteBuffer pointer) {
        GL30C.glVertexAttribIPointer(index, size, type, stride, MemoryUtil.memAddress(pointer));
    }

    @Override
    public void enableVertexAttribArray(int index) {
        GL20C.glEnableVertexAttribArray(index);
    }

    @Override
    public void disableVertexAttribArray(int index) {
        GL20C.glDisableVertexAttribArray(index);
    }

    @Override
    public void vertexAttribDivisor(int index, int divisor) {
        JNI.callV(index, divisor, pfnVertexAttribDivisor);
    }

    @Override
    public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        GL43C.glBindVertexBuffer(bindingindex, buffer, offset, stride);
    }

    @Override
    public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) {
        GL43C.glVertexAttribFormat(attribindex, size, type, normalized, relativeoffset);
    }

    @Override
    public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        GL43C.glVertexAttribIFormat(attribindex, size, type, relativeoffset);
    }

    @Override
    public void vertexAttribBinding(int attribindex, int bindingindex) {
        GL43C.glVertexAttribBinding(attribindex, bindingindex);
    }

    @Override
    public void vertexBindingDivisor(int bindingindex, int divisor) {
        GL43C.glVertexBindingDivisor(bindingindex, divisor);
    }

    @Override
    public int getVertexAttribi(int index, int pname) {
        return GL20C.glGetVertexAttribi(index, pname);
    }

    @Override
    public void getVertexAttribiv(int index, int pname, IntBuffer params) {
        GL20C.glGetVertexAttribiv(index, pname, params);
    }

    @Override
    public void getVertexAttribfv(int index, int pname, FloatBuffer params) {
        GL20C.glGetVertexAttribfv(index, pname, params);
    }

    @Override
    public void getVertexAttribdv(int index, int pname, DoubleBuffer params) {
        GL20C.glGetVertexAttribdv(index, pname, params);
    }

    @Override
    public void getVertexAttribIiv(int index, int pname, IntBuffer params) {
        GL30C.glGetVertexAttribIiv(index, pname, params);
    }

    @Override
    public void getVertexAttribIuiv(int index, int pname, IntBuffer params) {
        GL30C.glGetVertexAttribIuiv(index, pname, params);
    }

    @Override
    public long getVertexAttribPointer(int index, int pname) {
        return GL20C.glGetVertexAttribPointer(index, pname);
    }

    @Override
    public int createTextures(int target) {
        return GL45C.glCreateTextures(target);
    }

    @Override
    public void bindTextureUnit(int unit, int texture) {
        GL45C.glBindTextureUnit(unit, texture);
    }

    @Override
    public void textureParameteri(int texture, int target, int pname, int param) {
        GL45C.glTextureParameteri(texture, pname, param);
    }

    @Override
    public void textureParameterf(int texture, int target, int pname, float param) {
        GL45C.glTextureParameterf(texture, pname, param);
    }

    @Override
    public void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        GL45C.glTextureParameteriv(texture, pname, params);
    }

    @Override
    public void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        GL42C.glTexStorage2D(target, levels, internalFormat, width, height);
    }

    @Override
    public void texBuffer(int target, int internalFormat, int buffer) {
        GL31C.glTexBuffer(target, internalFormat, buffer);
    }

    @Override
    public void texBufferRange(int target, int internalformat, int buffer, long offset, long size) {
        GL43C.glTexBufferRange(target, internalformat, buffer, offset, size);
    }

    @Override
    public void generateTextureMipmap(int texture) {
        GL45C.glGenerateTextureMipmap(texture);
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
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        GL45C.glTextureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        GL45C.glTextureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public int createFramebuffers() {
        return GL45C.glCreateFramebuffers();
    }

    @Override
    public void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        GL45C.glNamedFramebufferTexture(framebuffer, attachment, texture, level);
    }

    @Override
    public void namedFramebufferReadBuffer(int framebuffer, int mode) {
        GL45C.glNamedFramebufferReadBuffer(framebuffer, mode);
    }

    @Override
    public void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        GL45C.glNamedFramebufferDrawBuffers(framebuffer, bufs);
    }

    @Override
    public void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        GL45C.glBlitNamedFramebuffer(readFramebuffer, drawFramebuffer, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public int createBuffers() {
        return GL45C.glCreateBuffers();
    }

    @Override
    public void namedBufferData(int buffer, long size, int usage) {
        GL45C.glNamedBufferData(buffer, size, usage);
    }

    @Override
    public void namedBufferData(int buffer, ByteBuffer data, int usage) {
        GL45C.glNamedBufferData(buffer, data, usage);
    }

    @Override
    public void namedBufferData(int buffer, FloatBuffer data, int usage) {
        GL45C.glNamedBufferData(buffer, data, usage);
    }

    @Override
    public void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        GL45C.glNamedBufferSubData(buffer, offset, data);
    }

    @Override
    public void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        GL45C.glCopyTextureSubImage2D(texture, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public int getTextureParameteri(int texture, int target, int pname) {
        return GL45C.glGetTextureParameteri(texture, pname);
    }

    @Override
    public float getTextureParameterf(int texture, int target, int pname) {
        return GL45C.glGetTextureParameterf(texture, pname);
    }

    @Override
    public int getTextureLevelParameteri(int texture, int level, int pname) {
        return GL45C.glGetTextureLevelParameteri(texture, level, pname);
    }

    @Override
    public int getInteger(int pname) {
        return GL11C.glGetInteger(pname);
    }

    @Override
    public long getInteger64(int pname) {
        return GL32C.glGetInteger64(pname);
    }

    @Override
    public void getInteger(int pname, IntBuffer params) {
        GL11C.glGetIntegerv(pname, params);
    }

    @Override
    public long availableVideoMemoryBytes() {
        if (caps != null && caps.GL_ATI_meminfo) {
            final int[] free = new int[4];
            GL11C.glGetIntegerv(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, free);
            return Math.max(free[1], free[3]) * 1024L;
        }
        if (caps != null && caps.GL_NVX_gpu_memory_info) {
            return GL11C.glGetInteger(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX) * 1024L;
        }
        return super.availableVideoMemoryBytes();
    }

    @Override
    public float getFloat(int pname) {
        return GL11C.glGetFloat(pname);
    }

    @Override
    public void getFloat(int pname, FloatBuffer params) {
        GL11C.glGetFloatv(pname, params);
    }

    @Override
    public double getDouble(int pname) {
        return GL11C.glGetDouble(pname);
    }

    @Override
    public void getDouble(int pname, DoubleBuffer params) {
        GL11C.glGetDoublev(pname, params);
    }

    @Override
    public boolean getBoolean(int pname) {
        return GL11C.glGetBoolean(pname);
    }

    @Override
    public void getBoolean(int pname, ByteBuffer params) {
        GL11C.glGetBooleanv(pname, params);
    }

    @Override
    public String getString(int pname) {
        return GL11C.glGetString(pname);
    }

    @Override
    public String getStringi(int name, int index) {
        return GL30C.glGetStringi(name, index);
    }

    @Override
    public int getError() {
        return GL11C.glGetError();
    }

    @Override
    public long fenceSync(int condition, int flags) {
        return GL32C.glFenceSync(condition, flags);
    }

    @Override
    public int clientWaitSync(long sync, int flags, long timeout) {
        return GL32C.glClientWaitSync(sync, flags, timeout);
    }

    @Override
    public void deleteSync(long sync) {
        GL32C.glDeleteSync(sync);
    }

    @Override
    public boolean supportsGpuProfiling() {
        if (!caps.OpenGL33 && !caps.GL_ARB_timer_query) return false;
        return GL15C.glGetQueryi(GL33C.GL_TIMESTAMP, GL15C.GL_QUERY_COUNTER_BITS) > 0;
    }

    @Override
    public int genQuery() {
        return GL15C.glGenQueries();
    }

    @Override
    public void deleteQuery(int query) {
        GL15C.glDeleteQueries(query);
    }

    @Override
    public void queryCounter(int query) {
        GL33C.glQueryCounter(query, GL33C.GL_TIMESTAMP);
    }

    @Override
    public boolean isQueryResultAvailable(int query) {
        return GL15C.glGetQueryObjecti(query, GL15C.GL_QUERY_RESULT_AVAILABLE) != 0;
    }

    @Override
    public long getQueryResult64(int query) {
        return GL33C.glGetQueryObjectui64(query, GL15C.GL_QUERY_RESULT);
    }

    @Override
    public long getGpuTimestamp() {
        return GL32C.glGetInteger64(GL33C.GL_TIMESTAMP);
    }

    @Override public void genQueries(IntBuffer ids) { GL15C.glGenQueries(ids); }
    @Override public int genQueries() { return GL15C.glGenQueries(); }
    @Override public void deleteQueries(int id) { GL15C.glDeleteQueries(id); }
    @Override public void beginQuery(int target, int id) { GL15C.glBeginQuery(target, id); }
    @Override public void endQuery(int target) { GL15C.glEndQuery(target); }
    @Override public void getQueryObjectui(int id, int pname, IntBuffer params) { GL15C.glGetQueryObjectuiv(id, pname, params); }
    @Override public int getQueryObjecti(int id, int pname) { return GL15C.glGetQueryObjecti(id, pname); }

    @Override public void waitSync(long sync, int flags, long timeout) { GL32C.glWaitSync(sync, flags, timeout); }
    @Override public int getSynci(long sync, int pname, IntBuffer length) { return GL32C.glGetSynci(sync, pname, length); }
    @Override public void queryCounter(int id, int target) { GL33C.glQueryCounter(id, target); }
    @Override public long getQueryObjectui64(int id, int pname) { return GL33C.glGetQueryObjectui64(id, pname); }
    @Override public void uniform3fv(int location, float[] values) { GL20C.glUniform3fv(location, values); }
    @Override public void uniform4fv(int location, float[] values) { GL20C.glUniform4fv(location, values); }
    @Override public void getInteger(int pname, int[] params) { GL11C.glGetIntegerv(pname, params); }
    @Override public void bindFragDataLocation(int program, int colorNumber, CharSequence name) { GL30C.glBindFragDataLocation(program, colorNumber, name); }

    @Override
    public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        GL43C.glClearBufferSubData(target, internalFormat, offset, size, format, type, data);
    }

    @Override
    public void clearTexImage(int texture, int level, int format, int type, ByteBuffer data) {
        if (caps.OpenGL44) {
            GL44C.glClearTexImage(texture, level, format, type, data);
        } else {
            ARBClearTexture.glClearTexImage(texture, level, format, type, data);
        }
    }

    @Override
    public void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        if (caps.OpenGL42 || caps.GL_ARB_shader_image_load_store) {
            GL42C.glBindImageTexture(unit, texture, level, layered, layer, access, format);
        } else if (caps.GL_EXT_shader_image_load_store) {
            EXTShaderImageLoadStore.glBindImageTextureEXT(unit, texture, level, layered, layer, access, format);
        } else {
            GLStateManager.warnOnce("bindImageTexture", "glBindImageTexture ignored: no image load/store support");
        }
    }

    @Override
    public void memoryBarrier(int barriers) {
        GL42C.glMemoryBarrier(barriers);
    }

    @Override
    public void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ,
                                  int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ,
                                  int srcWidth, int srcHeight, int srcDepth) {
        GL43C.glCopyImageSubData(srcName, srcTarget, srcLevel, srcX, srcY, srcZ,
            dstName, dstTarget, dstLevel, dstX, dstY, dstZ,
            srcWidth, srcHeight, srcDepth);
    }

    @Override
    public boolean supportsDebugOutput() {
        return caps != null && (caps.OpenGL43 || caps.GL_KHR_debug);
    }

    @Override
    public boolean supportsDebugGroups() {
        return supportsDebugOutput();
    }

    @Override
    public int setupDebugOutput(DebugMessageHandler handler) {
        if (caps == null || !(caps.OpenGL43 || caps.GL_KHR_debug)) {
            return 0;
        }
        debugCallback = GLDebugMessageCallback.create(
            (source, type, id, severity, length, message, userParam) -> {
                final String msg = GLDebugMessageCallback.getMessage(length, message);
                handler.handleMessage(source, type, id, severity, msg);
            });

        // Enable high severity only
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_HIGH, (IntBuffer) null, true);
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_MEDIUM, (IntBuffer) null, false);
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_LOW, (IntBuffer) null, false);
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_NOTIFICATION, (IntBuffer) null, false);

        GL43C.glDebugMessageCallback(debugCallback, 0L);
        GL11C.glEnable(GL43C.GL_DEBUG_OUTPUT_SYNCHRONOUS);

        final int contextFlags = GL11C.glGetInteger(GL30C.GL_CONTEXT_FLAGS);
        if ((contextFlags & GL43C.GL_CONTEXT_FLAG_DEBUG_BIT) == 0) {
            GL11C.glEnable(GL43C.GL_DEBUG_OUTPUT);
            debugOutputActive = true;
            return 2; // non-debug context
        }
        debugOutputActive = true;
        return 1;
    }

    @Override
    public int disableDebugOutput() {
        if (caps == null || !(caps.OpenGL43 || caps.GL_KHR_debug)) {
            return 0;
        }
        GL43C.glDebugMessageCallback(null, 0L);
        if (debugCallback != null) {
            debugCallback.free();
            debugCallback = null;
        }
        if (debugOutputActive) {
            GL11C.glDisable(GL43C.GL_DEBUG_OUTPUT);
            debugOutputActive = false;
        }
        return 1;
    }

    @Override
    public void objectLabel(int identifier, int name, CharSequence label) {
        GL43C.glObjectLabel(identifier, name, label);
    }

    @Override
    public String getObjectLabel(int identifier, int name) {
        return GL43C.glGetObjectLabel(identifier, name, 256);
    }

    @Override
    public void pushDebugGroup(int source, int id, CharSequence message) {
        GL43C.glPushDebugGroup(source, id, message);
    }

    @Override
    public void popDebugGroup() {
        GL43C.glPopDebugGroup();
    }

    @Override
    public void debugMessageInsert(int source, int type, int id, int severity, CharSequence message) {
        GL43C.glDebugMessageInsert(source, type, id, severity, message);
    }

    @Override
    public void debugMessageControl(int source, int type, int severity, IntBuffer ids, boolean enabled) {
        GL43C.glDebugMessageControl(source, type, severity, ids, enabled);
    }

    @Override
    protected void issueMultiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        GL14C.glMultiDrawArrays(mode, firsts, counts);
    }

    @Override
    public void primitiveRestartIndex(int index) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glPrimitiveRestartIndex is not available on GLES");
        GL31C.glPrimitiveRestartIndex(index);
    }

    @Override
    public void pointParameterf(int pname, float param) {
        if (RenderSystem.isGLES()) return;
        GL14C.glPointParameterf(pname, param);
    }

    @Override
    public void pointParameteri(int pname, int param) {
        if (RenderSystem.isGLES()) return;
        GL14C.glPointParameteri(pname, param);
    }

    @Override
    public void getActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        final String nameStr = GL20C.glGetActiveAttrib(program, index, size, type);
        if (name != null && nameStr != null) {
            final byte[] bytes = nameStr.getBytes(StandardCharsets.UTF_8);
            final int n = Math.min(bytes.length, name.remaining());
            name.put(bytes, 0, n);
            if (length != null && length.remaining() > 0) length.put(0, n);
        }
    }

    @Override
    public String getActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer size = stack.callocInt(1);
            final IntBuffer type = stack.callocInt(1);
            final String name = GL20C.glGetActiveAttrib(program, index, size, type);
            if (sizeType != null && sizeType.remaining() >= 2) {
                sizeType.put(0, size.get(0));
                sizeType.put(1, type.get(0));
            }
            return name;
        }
    }

    @Override
    public int genRenderbuffers() {
        return GL30C.glGenRenderbuffers();
    }

    @Override
    public void deleteRenderbuffers(int renderbuffer) {
        GL30C.glDeleteRenderbuffers(renderbuffer);
    }

    @Override
    public void bindRenderbuffer(int target, int renderbuffer) {
        GL30C.glBindRenderbuffer(target, renderbuffer);
    }

    @Override
    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        GL30C.glRenderbufferStorage(target, internalformat, width, height);
    }

    @Override
    public void renderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        GL30C.glRenderbufferStorageMultisample(target, samples, internalformat, width, height);
    }

    @Override
    public void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        GL30C.glFramebufferRenderbuffer(target, attachment, renderbuffertarget, renderbuffer);
    }

    @Override
    public void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        GL43C.glClearBufferData(target, internalformat, format, type, data);
    }

}
