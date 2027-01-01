package com.gtnewhorizons.angelica.api.glstate;

import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.stacks.FogStateStack;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;

import java.nio.FloatBuffer;

/** Read-only access to the GL state Angelica tracks. Call from the render thread. */
public final class GLState {

    private GLState() {}

    public static boolean isFogEnabled() {
        return GLSMFog.getFogMode().isEnabled();
    }

    /** @return The fog mode: GL_EXP, GL_EXP2 or GL_LINEAR. */
    public static int getFogMode() {
        return GLSMFog.getFogState().getFogMode();
    }

    public static float getFogStart() {
        return GLSMFog.getFogState().getStart();
    }

    public static float getFogEnd() {
        return GLSMFog.getFogState().getEnd();
    }

    public static float getFogDensity() {
        return GLSMFog.getFogState().getDensity();
    }

    public static Vector4f getFogColor(Vector4f dest) {
        final FogStateStack fog = GLSMFog.getFogState();
        return dest.set((float) fog.getFogColor().x, (float) fog.getFogColor().y, (float) fog.getFogColor().z, fog.getFogAlpha());
    }

    public static Vector3d getFogColor(Vector3d dest) {
        return dest.set(GLSMFog.getFogState().getFogColor());
    }

    /** Writes the fog color as RGBA at the buffer's position. The position is not changed. */
    public static void getFogColor(FloatBuffer rgba) {
        final FogStateStack fog = GLSMFog.getFogState();
        final int pos = rgba.position();
        rgba.put(pos, (float) fog.getFogColor().x);
        rgba.put(pos + 1, (float) fog.getFogColor().y);
        rgba.put(pos + 2, (float) fog.getFogColor().z);
        rgba.put(pos + 3, fog.getFogAlpha());
    }

    public static Matrix4f getModelViewMatrix(Matrix4f dest) {
        return dest.set(GLSMMatrices.getModelViewMatrix());
    }

    public static Matrix4f getProjectionMatrix(Matrix4f dest) {
        return dest.set(GLSMMatrices.getProjectionMatrix());
    }

    public static String getRenderBackendName() {
        return GLStateManager.getRenderBackendName();
    }

    public static boolean isRenderThread() {
        return GLStateManager.isMainThread();
    }

    public static boolean isRecording() {
        return DisplayListManager.isRecording();
    }

    public static boolean isCachingEnabled() {
        return GLStateManager.isCachingEnabled();
    }

    public static boolean supportsGpuProfiling() {
        return BackendManager.RENDER_BACKEND.supportsGpuProfiling();
    }

    public static boolean depthWriteEnabled() {
        return GLSMDepthStencilAlpha.getDepthState().isEnabled();
    }

    public static double getDepthClearValue() {
        return GLSMDepthStencilAlpha.getDepthState().getClearValue();
    }

    public static int getMatrixMode() {
        return GLSMMatrices.getMatrixMode().getMode();
    }

    public static int getActiveProgram() {
        return GLSMPrograms.getActiveProgram();
    }

    public static int getBoundVAO() {
        return GLSMVertexInput.getBoundVAO();
    }

    public static int getBoundVBO() {
        return GLSMBuffers.getBoundVBO();
    }

    public static int getReadFramebuffer() {
        return GLSMFramebuffer.getReadFramebuffer();
    }

    public static int getDrawFramebuffer() {
        return GLSMFramebuffer.getDrawFramebuffer();
    }

    public static int getActiveTextureUnitForServerState() {
        return GLSMTextures.getActiveTextureUnitForServerState();
    }

    public static int getClientActiveTextureUnit() {
        return GLSMTextures.getClientActiveTextureUnit();
    }

    /** Writes x, y, width and height in GL_VIEWPORT order. */
    public static void getViewport(int[] dest) {
        final var viewport = GLSMRasterizer.getViewportState();
        dest[0] = viewport.x;
        dest[1] = viewport.y;
        dest[2] = viewport.width;
        dest[3] = viewport.height;
    }

    public static int getBoundTextureForServerState(int unit) {
        return GLSMTextures.getBoundTextureForServerState(unit);
    }

    public static void getProjectionMatrix(float[] values) {
        GLSMMatrices.getProjectionMatrix().get(values);
    }

    public static void getModelViewMatrix(float[] values) {
        GLSMMatrices.getModelViewMatrix().get(values);
    }

    public static Matrix4f getModelViewProjection(Matrix4f dest) {
        return getProjectionMatrix(dest).mul(GLSMMatrices.getModelViewMatrix());
    }
}
