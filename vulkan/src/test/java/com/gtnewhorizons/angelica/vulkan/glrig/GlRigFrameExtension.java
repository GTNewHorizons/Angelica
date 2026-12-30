package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GlsmRedirectAgent;
import com.gtnewhorizons.angelica.glsm.suite.GlBackend;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.KnownFailures;
import com.gtnewhorizons.angelica.glsm.suite.Need;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

public final class GlRigFrameExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback {

    private static final GlBackend BACKEND = new GlBackend() {
        @Override
        public void nextFrame() {
            GlRig.nextFrame();
        }

        @Override
        public int[] window() {
            return new int[] {GlRig.SIZE, GlRig.SIZE};
        }

        @Override
        public boolean has(Need need) {
            return switch (need) {
                case CLIP_DISTANCES -> GlRig.device().caps().has(DeviceFeature.SHADER_CLIP_DISTANCE);
                case GEOMETRY -> GlRig.device().caps().has(DeviceFeature.GEOMETRY_SHADER);
                case SAMPLE_COUNTS -> GlRig.device().caps().has(DeviceFeature.OCCLUSION_QUERY_PRECISE);
                case TESSELLATED_POINTS, TESSELLATION, VERTEX_LAYER -> false;
                case BUFFER_STORAGE, CLEAR_TEXTURE, COMPUTE, GLSL_460, GL_43, GL_45, MULTI_DRAW_INDIRECT, SSBO -> true;
                case FORMATLESS_STORES -> GlRig.device().caps().has(DeviceFeature.SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT);
                case TIMESTAMPS -> GlRig.device().caps().timestampValidBits() != 0;
            };
        }

        @Override
        public KnownFailures knownFailures() {
            return VkKnownFailures.ofDevice();
        }
    };

    @Override
    public void beforeAll(ExtensionContext context) {
        GlRig.boot(context);
        GlSuite.setBackend(BACKEND);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        GlRig.assertAlive();
        final Approximation approximation = approximation(context);
        if (approximation != null) Approximations.forget(approximation);
        begin();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        if (GlRig.lostIn != null) return;
        final String row = row(context);
        verify(row);
        final Approximation approximation = approximation(context);
        if (approximation != null && context.getExecutionException().map(aborted -> aborted.getCause() != null).orElse(true)) assertTrue(Approximations.reported(approximation), () -> row + " did not report " + approximation);
    }

    private static String every(ExtensionContext context) {
        final Method method = context.getRequiredTestMethod();
        return method.getDeclaringClass().getSimpleName() + "." + method.getName();
    }

    private static String row(ExtensionContext context) {
        return every(context) + "[" + context.getDisplayName() + "]";
    }

    private static Approximation approximation(ExtensionContext context) {
        return VkKnownFailures.reportOf(row(context), every(context));
    }

    static void begin() {
        GlRig.beginFrame();
        GlState.reset();
    }

    static void verify(String test) {
        final List<String> problems = new ArrayList<>();
        Throwable cause = null;
        try {
            for (String leak : GlState.closeLeaks()) {
                problems.add("left " + leak);
            }
            checkError(problems);
        } catch (Throwable t) {
            cause = t;
        }
        try {
            GlRig.endFrame();
            GlRig.settle();
            checkError(problems);
        } catch (Throwable t) {
            GlRig.lostIn = test + ": " + t;
            if (cause == null) cause = t;
            else cause.addSuppressed(t);
        }
        problems.addAll(Worker.takeUnjoined());
        GlRigAccess.forgetSharedContexts(GlRig.session());
        for (String message : VkRig.drainErrors()) {
            problems.add("validation: " + message);
        }
        problems.addAll(Failures.drain());
        try {
            GlsmRedirectAgent.assertNoFailures();
        } catch (AssertionError e) {
            problems.add(e.getMessage());
        }
        if (cause != null) problems.add(cause.toString());
        if (!problems.isEmpty()) throw new AssertionError(test + " " + String.join("; ", problems), cause);
    }

    private static void checkError(List<String> problems) {
        final int error = GLSMQueries.glGetError();
        if (error != GL11.GL_NO_ERROR) problems.add("GL error 0x" + Integer.toHexString(error));
    }
}
