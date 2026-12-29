package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.dsa.DSAARB;
import com.gtnewhorizons.angelica.glsm.dsa.DSAAccess;
import com.gtnewhorizons.angelica.glsm.dsa.DSACore;
import com.gtnewhorizons.angelica.glsm.dsa.DSAEXT;
import com.gtnewhorizons.angelica.glsm.dsa.DSAUnsupported;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.taumc.celeritas.lwjgl.LWJGLServiceProvider;
import org.taumc.glsl.grammar.GLSLParser;
import lombok.Getter;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3i;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBShaderImageLoadStore;
import org.lwjgl.opengl.ARBShaderStorageBufferObject;
import org.lwjgl.opengl.EXTShaderImageLoadStore;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/**
 * This class is responsible for abstracting calls to OpenGL and asserting that calls are run on the render thread.
 */
public class RenderSystem {
    private static DSAAccess dsaState;
    private static boolean supportsCompute;
    private static boolean supportsImageLoadStore;
    private static boolean supportsSSBO;
    private static boolean supportsMultiDrawIndirect;
    private static boolean supportsBufferStorage;
    private static boolean supportsClearTexture;
    private static boolean supportsStencilTexturing;
    private static boolean supportsTextureStorage;
    private static boolean supportsTesselation;
    private static int textureTargets = TextureTargets.ALL_TARGETS;
    private static boolean supportsSamplerObjects;
    private static boolean supportsProgramBinary;
    private static int maxImageUnits;
    @Getter private static int maxCombinedTextureImageUnits;
    private static int maxSSBOBindings;
    private static int maxGlslVersion;
    private static boolean supportsGpuShader4;
    @Getter private static int glMajor;
    @Getter private static int glMinor;
    @Getter private static boolean coreProfile;

    private static volatile boolean isGLES;
    private static volatile int glesVersion;
    private static volatile boolean glesDetected;
    private static boolean clipDistanceEmulated;
    private static boolean requiresEarlyDraws;

    private static volatile boolean isLTW;
    private static volatile boolean ltwDetected;

    private static final Pattern SEMVER_PATTERN = Pattern.compile("(?<major>\\d+)\\.(?<minor>\\d+)\\.*(?<bugfix>\\d*)(.*)");

    private RenderSystem() {}

    private static boolean rendererInitialized;

    public static void initRenderer() {
        if (rendererInitialized) return;
        rendererInitialized = true;

        final boolean wasDetected = glesDetected;
        if (isGLES() && !wasDetected) {
            GLStateManager.LOGGER.info("OpenGL ES {}.{} detected", glesVersion / 100, (glesVersion / 10) % 10);
        }

        if (!isGLES) {
            try {
                if (GLStateManager.vendorIsIntel() && GLStateManager.isWindows()) {
                    dsaState = new DSAUnsupported();
                    GLStateManager.LOGGER.info("Detected Intel drivers on Windows, disabling DSA.");
                } else if (!GLStateManager.getInitConfig().isDSAEnabled()) {
                    dsaState = new DSAUnsupported();
                    GLStateManager.LOGGER.info("enableDSA is set to false, disabling DSA.");
                } else if (GLStateManager.capabilities.OpenGL45) {
                    dsaState = (Runtime.version().feature() > 8 && GLStateManager.capabilities.GL_EXT_direct_state_access) ? new DSAEXT() : new DSACore();
                    GLStateManager.LOGGER.info("OpenGL 4.5 detected, enabling DSA.");
                }

            } catch (NoSuchFieldError ignored) {
            }
            try {
                if (dsaState == null && GLStateManager.capabilities.GL_ARB_direct_state_access) {
                    dsaState = new DSAARB();
                    GLStateManager.LOGGER.info("ARB_direct_state_access detected, enabling DSA.");
                }
            } catch (NoSuchFieldError ignored) {
            }
        }
        if (dsaState == null) {
            dsaState = new DSAUnsupported();
            GLStateManager.LOGGER.info("{}", isGLES ? "GLES context, using DSAUnsupported (bind-based) fallback." : "No DSA support detected, falling back to legacy OpenGL.");
        }

        BackendManager.init();

        try {
            // Force init on client thread
            GLStateManager.LOGGER.info("Celeritas LWJGL service: {}", LWJGLServiceProvider.LWJGL.getClass().getName());
        } catch (Throwable t) {
            GLStateManager.LOGGER.debug("Could not resolve the celeritas LWJGL service: {}", t.toString());
        }

        supportsCompute = supportsCompute();
        supportsTesselation = GLStateManager.capabilities.GL_ARB_tessellation_shader || GLStateManager.capabilities.OpenGL40;

        supportsImageLoadStore = GLStateManager.capabilities.OpenGL42
                || GLStateManager.capabilities.GL_ARB_shader_image_load_store
                || GLStateManager.capabilities.GL_EXT_shader_image_load_store;
        supportsSSBO = GLStateManager.capabilities.OpenGL43 || GLStateManager.capabilities.GL_ARB_shader_storage_buffer_object;
        supportsMultiDrawIndirect = GLStateManager.capabilities.OpenGL43 || GLStateManager.capabilities.GL_ARB_multi_draw_indirect;
        supportsBufferStorage = !isGLES && (GLStateManager.capabilities.OpenGL44 || GLStateManager.capabilities.GL_ARB_buffer_storage);
        supportsClearTexture = GLStateManager.capabilities.OpenGL44 || GLStateManager.capabilities.GL_ARB_clear_texture;
        supportsStencilTexturing = GLStateManager.capabilities.OpenGL43 || GLStateManager.capabilities.GL_ARB_stencil_texturing;
        supportsTextureStorage = isGLES ? glesVersion >= 300 : GLStateManager.capabilities.OpenGL42 || GLStateManager.capabilities.GL_ARB_texture_storage;
        textureTargets = TextureTargets.supportedTargets(!isGLES,
            !isGLES || glesVersion >= 320 || hasExtension("GL_EXT_texture_buffer") || hasExtension("GL_OES_texture_buffer"),
            !isGLES || glesVersion >= 310,
            !isGLES || glesVersion >= 320 || hasExtension("GL_OES_texture_storage_multisample_2d_array"),
            isGLES
                ? glesVersion >= 320 || hasExtension("GL_EXT_texture_cube_map_array") || hasExtension("GL_OES_texture_cube_map_array")
                : GLStateManager.capabilities.OpenGL40 || GLStateManager.capabilities.GL_ARB_texture_cube_map_array);
        final boolean esClipExt = !isGLES || hasExtension("GL_EXT_clip_cull_distance");
        final int maxClipDistances = esClipExt ? RENDER_BACKEND.getInteger(GL30.GL_MAX_CLIP_DISTANCES) : 0;
        clipDistanceEmulated = SystemProperties.EMULATE_CLIP_DISTANCES || maxClipDistances < GLStateManager.MAX_CLIP_PLANES;
        if (clipDistanceEmulated) {
            GLStateManager.LOGGER.info("Clip distances emulated (GL_MAX_CLIP_DISTANCES={}, forced={})", maxClipDistances, SystemProperties.EMULATE_CLIP_DISTANCES);
        }

        // Cache maximum image units
        if (supportsImageLoadStore) {
            if (GLStateManager.capabilities.OpenGL42) {
                maxImageUnits = RENDER_BACKEND.getInteger(GL42.GL_MAX_IMAGE_UNITS);
            } else if (GLStateManager.capabilities.GL_ARB_shader_image_load_store) {
                maxImageUnits = RENDER_BACKEND.getInteger(ARBShaderImageLoadStore.GL_MAX_IMAGE_UNITS);
            } else {
                maxImageUnits = RENDER_BACKEND.getInteger(EXTShaderImageLoadStore.GL_MAX_IMAGE_UNITS_EXT);
            }
        } else {
            maxImageUnits = 0;
        }

        // Cache maximum SSBO bindings
        if (supportsSSBO) {
            if (GLStateManager.capabilities.OpenGL43) {
                maxSSBOBindings = RENDER_BACKEND.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
            } else {
                maxSSBOBindings = RENDER_BACKEND.getInteger(ARBShaderStorageBufferObject.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
            }
        } else {
            maxSSBOBindings = 0;
        }

        supportsSamplerObjects = isGLES ? glesVersion >= 300
            : GLStateManager.capabilities.OpenGL33 || GLStateManager.capabilities.GL_ARB_sampler_objects;
        if (supportsSamplerObjects) {
            maxCombinedTextureImageUnits = RENDER_BACKEND.getInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
        }

        supportsProgramBinary = RENDER_BACKEND.supportsProgramBinary();
        GLStateManager.LOGGER.info("Program Binary: {}", supportsProgramBinary);

        final String vendor = RENDER_BACKEND.getString(GL11.GL_VENDOR);
        requiresEarlyDraws = RENDER_BACKEND.isOpenGL() && vendor != null && vendor.startsWith("ATI Technologies");

        maxGlslVersion = parseGlslVersion(RENDER_BACKEND.getString(GL20.GL_SHADING_LANGUAGE_VERSION));
        supportsGpuShader4 = GLStateManager.capabilities.GL_EXT_gpu_shader4;

        GLStateManager.LOGGER.info("Max GLSL version: {}, GPU Shader4: {}", maxGlslVersion, supportsGpuShader4);
        GLStateManager.LOGGER.info("Image Load/Store: {}, Max Image Units: {}", supportsImageLoadStore, maxImageUnits);
        GLStateManager.LOGGER.info("SSBO: {}, Max SSBO Bindings: {}", supportsSSBO, maxSSBOBindings);
        GLStateManager.LOGGER.info("Buffer Storage: {}, Clear Texture: {}, Sampler Objects: {}", supportsBufferStorage, supportsClearTexture, supportsSamplerObjects);

        if (isGLES) {
            GLStateManager.LOGGER.info("GL ES context detected, enabling shader transformer.");
            ShaderManager.enable();
        } else if (GLStateManager.capabilities.OpenGL32) {
            final int profileMask = RENDER_BACKEND.getInteger(GL32.GL_CONTEXT_PROFILE_MASK);
            if ((profileMask & GL32.GL_CONTEXT_CORE_PROFILE_BIT) != 0) {
                coreProfile = true;
                GLStateManager.LOGGER.info("GL 3.3 core profile detected, enabling FFP shader emulation.");
                ShaderManager.enable();
            } else {
                throw new IllegalStateException("Non-core GL context (profile mask 0x" + Integer.toHexString(profileMask)
                    + "); FFP emulation requires a core profile and nothing would render. Context creation should have rejected this.");
            }
        }

        final Matcher glVerMatcher = SEMVER_PATTERN.matcher(RENDER_BACKEND.getString(GL11.GL_VERSION));
        if (glVerMatcher.matches()) {
            glMajor = Integer.parseInt(glVerMatcher.group("major"));
            glMinor = Integer.parseInt(glVerMatcher.group("minor"));
        }
    }

    public static void generateMipmaps(int texture, int mipmapTarget) {
        GLStateManager.rejectExitCapture();
        dsaState.generateMipmaps(texture, mipmapTarget);
    }

    public static void bindAttributeLocation(int program, int index, CharSequence name) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.bindAttribLocation(program, index, name);
    }

    public static void texImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, @Nullable ByteBuffer pixels) {
        GLStateManager.rejectExitCapture();
        final GLSMTextures.GLESTexImageRemap remap = GLSMTextures.remapTexImageForGLES(internalformat, format, type);
        internalformat = remap.internalFormat();
        format = remap.format();
        type = remap.type();
        GLSMTextures.glBindTexture(target, texture);
        GLSMBuffers.suspendPixelUnpackBuffer();
        RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        GLSMBuffers.restorePixelUnpackBuffer();
        if (target == GL11.GL_TEXTURE_2D && level == 0) {
            TextureInfoCache.INSTANCE.onTexImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        }
    }

    public static void uniformMatrix4fv(int location, boolean transpose, FloatBuffer matrix) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniformMatrix4(location, transpose, matrix);
    }

    public static void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        GLSMTextures.glCopyTexImage2D(target, level, internalFormat, x, y, width, height, border);
    }

    public static void uniform1f(int location, float v0) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform1f(location, v0);
    }

    public static void uniform1i(int location, int v0) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform1i(location, v0);
    }

    public static void uniform2f(int location, float v0, float v1) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform2f(location, v0, v1);
    }

    public static void uniform2i(int location, int v0, int v1) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform2i(location, v0, v1);
    }

    public static void uniform3f(int location, float v0, float v1, float v2) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform3f(location, v0, v1, v2);
    }

    public static void uniform3i(int location, int v0, int v1, int v2) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform3i(location, v0, v1, v2);
    }

    public static void uniform4f(int location, float v0, float v1, float v2, float v3) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform4f(location, v0, v1, v2, v3);
    }

    public static void uniform4i(int location, int v0, int v1, int v2, int v3) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform4i(location, v0, v1, v2, v3);
    }

    public static int getAttribLocation(int programId, String name) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getAttribLocation(programId, name);
    }

    public static int getUniformLocation(int programId, String name) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getUniformLocation(programId, name);
    }

    public static void texParameteriv(int texture, int target, int pname, IntBuffer params) {
        GLStateManager.rejectExitCapture();
        dsaState.texParameteriv(texture, target, pname, params);
    }

    public static void copyTexSubImage2D(int destTexture, int target, int i, int i1, int i2, int i3, int i4, int width, int height) {
        GLStateManager.rejectExitCapture();
        dsaState.copyTexSubImage2D(destTexture, target, i, i1, i2, i3, i4, width, height);
        if (i == 0) TextureInfoCache.INSTANCE.onContentsChanged(destTexture);
    }

    public static void texParameteri(int texture, int target, int pname, int param) {
        GLStateManager.rejectExitCapture();
        dsaState.texParameteri(texture, target, pname, param);
    }

    public static void texParameterf(int texture, int target, int pname, float param) {
        GLStateManager.rejectExitCapture();
        dsaState.texParameterf(texture, target, pname, param);
    }

    public static void textureImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        GLStateManager.rejectExitCapture();
        GLSMBuffers.suspendPixelUnpackBuffer();
        dsaState.textureImage2D(texture, target, level, internalformat, width, height, border, format, type, pixels);
        GLSMBuffers.restorePixelUnpackBuffer();
        TextureInfoCache.INSTANCE.onTextureImage2D(texture, target, level, internalformat, width, height);
    }

    public static void textureImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        GLStateManager.rejectExitCapture();
        GLSMBuffers.suspendPixelUnpackBuffer();
        dsaState.textureImage2D(texture, target, level, internalformat, width, height, border, format, type, pixels);
        GLSMBuffers.restorePixelUnpackBuffer();
        TextureInfoCache.INSTANCE.onTextureImage2D(texture, target, level, internalformat, width, height);
    }

    public static void textureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        GLStateManager.rejectExitCapture();
        GLSMBuffers.suspendPixelUnpackBuffer();
        dsaState.textureSubImage2D(texture, target, level, xoffset, yoffset, width, height, format, type, pixels);
        GLSMBuffers.restorePixelUnpackBuffer();
        if (level == 0) TextureInfoCache.INSTANCE.onContentsChanged(texture);
    }

    public static void textureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        GLStateManager.rejectExitCapture();
        GLSMBuffers.suspendPixelUnpackBuffer();
        dsaState.textureSubImage2D(texture, target, level, xoffset, yoffset, width, height, format, type, pixels);
        GLSMBuffers.restorePixelUnpackBuffer();
        if (level == 0) TextureInfoCache.INSTANCE.onContentsChanged(texture);
    }

    public static void texImage1D(int texture, int target, int level, int internalformat, int width, int border, int format, int type, ByteBuffer pixels) {
        GLStateManager.rejectExitCapture();
        GLSMTextures.glBindTexture(target, texture);
        GLSMBuffers.suspendPixelUnpackBuffer();
        RENDER_BACKEND.texImage1D(target, level, internalformat, width, border, format, type, pixels);
        GLSMBuffers.restorePixelUnpackBuffer();
    }

    public static void texImage3D(int texture, int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        GLStateManager.rejectExitCapture();
        GLSMTextures.glBindTexture(target, texture);
        GLSMBuffers.suspendPixelUnpackBuffer();
        RENDER_BACKEND.texImage3D(target, level, internalformat, width, height, depth, border, format, type, pixels);
        GLSMBuffers.restorePixelUnpackBuffer();
    }

    public static String getProgramInfoLog(int program) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getProgramInfoLog(program, RENDER_BACKEND.getProgrami(program, GL20.GL_INFO_LOG_LENGTH));
    }

    public static String getShaderInfoLog(int shader) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getShaderInfoLog(shader, RENDER_BACKEND.getShaderi(shader, GL20.GL_INFO_LOG_LENGTH));
    }

    public static void drawBuffers(int framebuffer, IntBuffer buffers) {
        GLStateManager.rejectExitCapture();
        dsaState.drawBuffers(framebuffer, buffers);
    }

    public static void readBuffer(int framebuffer, int buffer) {
        GLStateManager.rejectExitCapture();
        dsaState.readBuffer(framebuffer, buffer);
    }

    public static String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getActiveUniform(program, index, maxLength, sizeType);
    }

    public static void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        GLStateManager.rejectExitCapture();
        GLSMBuffers.suspendPixelPackBuffer();
        RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
        GLSMBuffers.restorePixelPackBuffer();
    }

    public static void bufferData(int target, FloatBuffer data, int usage) {
        GLSMBuffers.glBufferData(target, data, usage);
    }

    public static int bufferStorage(int target, FloatBuffer data, int usage) {
        GLStateManager.rejectExitCapture();
        return dsaState.bufferStorage(target, data, usage);
    }

    public static void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        GLSMCurrentAttribs.glVertexAttrib4f(index, v0, v1, v2, v3);
    }

    public static void detachShader(int program, int shader) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.detachShader(program, shader);
    }

    public static void framebufferTexture2D(int fb, int fbtarget, int attachment, int target, int texture, int levels) {
        GLStateManager.rejectExitCapture();
        dsaState.framebufferTexture2D(fb, fbtarget, attachment, target, texture, levels);
    }

    public static int getTexParameteri(int texture, int target, int pname) {
        GLStateManager.rejectExitCapture();
        return dsaState.getTexParameteri(texture, target, pname);
    }

    public static float getTexParameterf(int texture, int target, int pname) {
        GLStateManager.rejectExitCapture();
        return dsaState.getTexParameterf(texture, target, pname);
    }

    public static int getTexLevelParameteri(int texture, int level, int pname) {
        GLStateManager.rejectExitCapture();
        return dsaState.getTexLevelParameteri(texture, level, pname);
    }

    public static void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        GLSMTextures.glBindImageTexture(unit, texture, level, layered, layer, access, format);
    }

    public static int getMaxImageUnits() {
        return maxImageUnits;
    }

    public static boolean supportsImageLoadStore() {
        return supportsImageLoadStore;
    }

    public static boolean requiresSpirvShaders() { return RENDER_BACKEND.requiresSpirvShaders(); }
    public static boolean requiresSamplerAliasDedup() { return RENDER_BACKEND.requiresSamplerAliasDedup(); }
    public static boolean supportsGraphicsStageStorageWrites() { return RENDER_BACKEND.supportsGraphicsStageStorageWrites(); }
    public static boolean supportsIntegerTextureSampling() { return RENDER_BACKEND.supportsIntegerTextureSampling(); }
    public static boolean wantsPerFrameUniformBlocks() { return RENDER_BACKEND.wantsPerFrameUniformBlocks(); }
    public static boolean isOpenGL() { return RENDER_BACKEND.isOpenGL(); }
    public static List<String> shaderPackMacros() { return RENDER_BACKEND.shaderPackMacros(); }
    public static boolean hidesMacOsFromShaderPacks() { return RENDER_BACKEND.hidesMacOsFromShaderPacks(); }
    public static boolean prefersUnorderedBufferWrites() { return RENDER_BACKEND.prefersUnorderedBufferWrites(); }
    public static boolean bufferTexturesAreStorageBuffers() { return RENDER_BACKEND.bufferTexturesAreStorageBuffers(); }
    public static boolean supportsOcclusionQueries() { return RENDER_BACKEND.supportsOcclusionQueries(); }

    public static void prewarmShader(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        RENDER_BACKEND.prewarmShader(transformedSource, bodyTree, headerLen, glShaderType);
    }

    public static void clearShaderPrewarmCache() { RENDER_BACKEND.clearShaderPrewarmCache(); }

    /** AMD's own OpenGL driver compiles a program again at its first draw with each vertex layout, blend, color mask and set of target formats. Mesa calls itself "AMD" and does not. */
    public static boolean requiresEarlyDraws() {
        return requiresEarlyDraws;
    }

    public static boolean isClipDistanceEmulated() {
        return clipDistanceEmulated;
    }

    static boolean hasExtension(String name) {
        final int count = GLSMQueries.glGetInteger(GL30.GL_NUM_EXTENSIONS);
        for (int i = 0; i < count; i++) {
            if (name.equals(GLSMQueries.glGetStringi(GL11.GL_EXTENSIONS, i))) return true;
        }
        return false;
    }

    public static boolean isGLES() {
        if (!glesDetected) detectGLES();
        return isGLES;
    }

    private static synchronized void detectGLES() {
        if (glesDetected) return;
        try {
            final String v = RENDER_BACKEND.getString(GL11.GL_VERSION);
            if (v != null && v.startsWith("OpenGL ES ")) {
                isGLES = true;
                glesVersion = Integer.parseInt(parseGlVersionString(v));
            }
            glesDetected = true;
        } catch (Throwable ignored) {
            // No GL context on this thread yet (splash); retry on next call.
        }
    }

    public static boolean isLTW() {
        if (!ltwDetected) detectLTW();
        return isLTW;
    }

    private static synchronized void detectLTW() {
        if (ltwDetected) return;
        if (SystemProperties.DISABLE_LTW_WORKAROUND) {
            ltwDetected = true;
            return;
        }
        try {
            final String v = RENDER_BACKEND.getString(GL11.GL_VERSION);
            if (v == null) return;
            isLTW = LTWWorkaround.isLtwVersionString(v);
            ltwDetected = true;
        } catch (Throwable ignored) {
        }
    }

    public static boolean supportsSSBO() {
        return supportsSSBO;
    }

    public static boolean supportsMultiDrawIndirect() {
        return supportsMultiDrawIndirect;
    }

    public static boolean supportsBufferStorage() {
        return supportsBufferStorage;
    }

    public static boolean supportsClearTexture() {
        return supportsClearTexture;
    }

    public static boolean supportsStencilTexturing() {
        return supportsStencilTexturing;
    }

    public static boolean supportsTextureStorage() {
        return supportsTextureStorage;
    }

    public static int getMaxSSBOBindings() {
        return maxSSBOBindings;
    }

    public static void getProgramiv(int program, int value, IntBuffer storage) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.getProgramiv(program, value, storage);
    }

    public static void dispatchCompute(int workX, int workY, int workZ) {
        GLStateManager.rejectExitCapture();
        SlowFrameLog.onDispatch();
        RENDER_BACKEND.dispatchCompute(workX, workY, workZ);
    }

    public static void dispatchCompute(Vector3i workGroups) {
        dispatchCompute(workGroups.x, workGroups.y, workGroups.z);
    }

    public static void dispatchComputeIndirect(long offset) {
        GLStateManager.rejectExitCapture();
        SlowFrameLog.onDispatch();
        RENDER_BACKEND.dispatchComputeIndirect(offset);
    }

    public static void bindBuffer(int target, int buffer) {
        GLSMBuffers.glBindBuffer(target, buffer);
    }

    public static void memoryBarrier(int barriers) {
        GLStateManager.rejectExitCapture();
        if (supportsCompute) {
            RENDER_BACKEND.memoryBarrier(barriers);
        }
    }

    public static boolean supportsBufferBlending() {
        return GLStateManager.capabilities.GL_ARB_draw_buffers_blend || GLStateManager.capabilities.OpenGL40;
    }

    public static void disableBufferBlend(int buffer) {
        GLSMEnable.glDisablei(GL11.GL_BLEND, buffer);
    }

    public static void enableBufferBlend(int buffer) {
        GLSMEnable.glEnablei(GL11.GL_BLEND, buffer);
    }

    public static void blendFuncSeparatei(int buffer, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        GLSMBlend.glBlendFuncSeparatei(buffer, srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    public static void bindTextureToUnit(int unit, int texture) {
        if (unit == 0) GLStateManager.recordExitTextureBind(GL11.GL_TEXTURE_2D, 0);
        else if (!unitHolds(0, unit, texture)) GLStateManager.beforeUncapturedStateChange();
        dsaState.bindTextureToUnit(unit, texture);
    }

    public static void bindTextureToUnit(int target, int unit, int texture) {
        if (unit == 0) GLStateManager.recordExitTextureBind(target, 0);
        else if (!unitHolds(target, unit, texture)) GLStateManager.beforeUncapturedStateChange();
        dsaState.bindTextureToUnit(target, unit, texture);
    }

    private static boolean unitHolds(int target, int unit, int texture) {
        final int resolved = target != 0 ? target : texture != 0 ? GLSMTextureLifetime.targetOf(texture) : GL11.GL_TEXTURE_2D;
        return GLSMTextures.getBoundTextureForServerState(unit, resolved) == texture;
    }

    public static void setupProjectionMatrix(Matrix4f matrix) {
        final FloatBuffer projectionMatrixBuffer = GLStateManager.ctx().projectionMatrixBuffer;
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glPushMatrix();
        matrix.get(0, projectionMatrixBuffer);
        GLSMMatrices.glLoadMatrix(projectionMatrixBuffer);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
    }

    public static void restoreProjectionMatrix() {
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glPopMatrix();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
    }

    public static void blitFramebuffer(int source, int dest, int offsetX, int offsetY, int width, int height, int offsetX2, int offsetY2, int width2, int height2, int bufferChoice, int filter) {
        GLStateManager.rejectExitCapture();
        final boolean scissor = GLSMEnable.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (scissor) GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
        try {
            dsaState.blitFramebuffer(source, dest, offsetX, offsetY, width, height, offsetX2, offsetY2, width2, height2, bufferChoice, filter);
        } finally {
            if (scissor) GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }

    public static int createFramebuffer() {
        GLStateManager.rejectExitCapture();
        return dsaState.createFramebuffer();
    }

    public static int createTexture(int target) {
        GLStateManager.rejectExitCapture();
        return dsaState.createTexture(target);
    }

    // TODO: Proper notification of compute support
    public static boolean supportsCompute() {
        try {
            return GLStateManager.capabilities.GL_ARB_compute_shader || GLStateManager.capabilities.OpenGL43;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static int createBuffers() {
        return GLSMBuffers.glGenBuffers();
    }

    public static int getIndexedBufferBinding(int target, int index) {
        GLStateManager.rejectExitCapture();
        return GLSMBuffers.getIndexedBufferBinding(target, index);
    }

    public static void bindBufferBase(int target, int index, int buffer) {
        GLSMBuffers.glBindBufferBase(target, index, buffer);
    }

    public static void bufferStorage(int target, long size, int flags) {
        GLSMBuffers.glBufferStorage(target, size, flags);
    }

    public static void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, int[] data) {
        final ByteBuffer buf = BufferUtils.createByteBuffer(data.length * 4);
        buf.asIntBuffer().put(data);
        GLSMBuffers.glClearBufferSubData(target, internalFormat, offset, size, format, type, buf);
    }

    public static void deleteBuffers(int buffer) {
        GLSMBuffers.glDeleteBuffers(buffer);
    }

    public static long getVRAM() {
        return RENDER_BACKEND.availableVideoMemoryBytes();
    }

    public static void clearTexImage(int texture, int target, int level, int format, int type) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.clearTexImage(texture, level, format, type, null);
    }

    public static int getMaxGlslVersion() {
        return maxGlslVersion;
    }

    public static boolean supportsGpuShader4() {
        return supportsGpuShader4;
    }

    public static boolean supportsSnormFormats() {
        if (isGLES()) return false;
        return GLStateManager.capabilities.OpenGL31;
    }

    public static boolean supportsPackedFloatRenderable() {
        return GLStateManager.capabilities.OpenGL30 && maxGlslVersion >= 130;
    }

    static int textureTargets() {
        return textureTargets;
    }

    public static boolean supportsTesselation() {
        return supportsTesselation;
    }

    public static boolean supportsSamplerObjects() {
        return supportsSamplerObjects;
    }

    public static boolean supportsProgramBinary() {
        return supportsProgramBinary;
    }

    public static int genSampler() {
        if (!supportsSamplerObjects) return 0;
        return GLSMTextures.glGenSamplers();
    }

    public static void destroySampler(int sampler) {
        if (!supportsSamplerObjects || sampler == 0) return;
        GLSMTextures.glDeleteSamplers(sampler);
    }

    public static void samplerParameteri(int sampler, int pname, int param) {
        if (!supportsSamplerObjects || sampler == 0) return;
        GLSMTextures.glSamplerParameteri(sampler, pname, param);
    }

    public static void samplerParameterf(int sampler, int pname, float param) {
        if (!supportsSamplerObjects || sampler == 0) return;
        GLSMTextures.glSamplerParameterf(sampler, pname, param);
    }

    public static void bindSamplerToUnit(int unit, int sampler) {
        if (!supportsSamplerObjects) return;
        GLSMTextures.glBindSampler(unit, sampler);
    }

    public static void unbindAllSamplers() {
        if (!supportsSamplerObjects) return;
        GLSMTextures.unbindAllSamplers();
    }

    /** Parse a GL version string (e.g. "4.6.0 NVIDIA ...") into concatenated digits "460". Strips
     *  "OpenGL ES " / "OpenGL ES GLSL ES " prefixes so ES contexts parse too. */
    public static String parseGlVersionString(String info) {
        final Matcher matcher = semverMatcher(info);
        String bugfix = matcher.group("bugfix");
        if (bugfix == null || bugfix.isEmpty()) bugfix = "0";
        return matcher.group("major") + matcher.group("minor") + bugfix;
    }

    public static int parseGlslVersion(String info) {
        final Matcher matcher = semverMatcher(info);
        String minor = matcher.group("minor");
        if (minor.length() == 1) minor += "0";
        return Integer.parseInt(matcher.group("major")) * 100 + Integer.parseInt(minor.substring(0, 2));
    }

    private static Matcher semverMatcher(String info) {
        Objects.requireNonNull(info);
        String stripped = info;
        if (stripped.startsWith("OpenGL ES GLSL ES ")) {
            stripped = stripped.substring("OpenGL ES GLSL ES ".length());
        } else if (stripped.startsWith("OpenGL ES ")) {
            stripped = stripped.substring("OpenGL ES ".length());
        }
        final Matcher matcher = SEMVER_PATTERN.matcher(stripped);
        if (!matcher.matches()) {
            throw new IllegalStateException("Could not parse GL version from \"" + info + "\"");
        }
        return matcher;
    }

    /** Parse a GL version string into packed major*10+minor (e.g. "4.3.0 - Build ..." -> 43), or -1 if unparseable. */
    public static int parseMajorMinor(String glVersion) {
        if (glVersion == null) return -1;
        final Matcher matcher = SEMVER_PATTERN.matcher(glVersion.trim());
        if (!matcher.matches()) return -1;
        return Integer.parseInt(matcher.group("major")) * 10 + Integer.parseInt(matcher.group("minor"));
    }

    public static boolean isContextValid(int requestedMajor, int requestedMinor, int actualVersion, boolean coreBitSet) {
        if (!coreBitSet) return false;
        if (actualVersion < 0) return true;
        return actualVersion >= requestedMajor * 10 + requestedMinor;
    }

    public static final int MIN_CORE_VERSION = 33;

    public static int probeCapAfterRejection(int requested, int actual) {
        if (actual >= MIN_CORE_VERSION && actual < requested) return actual;
        if (actual >= 0 && actual < MIN_CORE_VERSION && requested > MIN_CORE_VERSION) return MIN_CORE_VERSION;
        return requested - 1;
    }
}
