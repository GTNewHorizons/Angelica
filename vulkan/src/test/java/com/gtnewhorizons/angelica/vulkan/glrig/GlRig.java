package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GlsmRedirectAgent;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.hooks.FrameHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.DeviceExt;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.DisabledPaths;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanInstance;
import com.gtnewhorizons.angelica.vulkan.device.VulkanProbe;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderCounters;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanRenderBackend;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanSession;
import com.gtnewhorizons.angelica.vulkan.present.PresentLimits;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.lwjgl.opengl.GL15;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public final class GlRig {

    public static final int SIZE = 64;

    private static final PresentLimits LIMITS = new PresentLimits(TimeUnit.MILLISECONDS.toNanos(300L), PresentLimits.GAME.exitNanos());

    private static VulkanSession session;
    private static VulkanDevice device;
    private static RigWindow window;
    private static Throwable bootFailure;
    private static boolean booted;
    private static boolean frameOpen;
    static String lostIn;

    private GlRig() {}

    static void boot(ExtensionContext context) {
        assertAlive();
        if (bootFailure != null) throw new AssertionError("GLSM did not start on the Vulkan backend", bootFailure);
        if (booted) return;
        try {
            context.getRoot().getStore(ExtensionContext.Namespace.create(GlRig.class)).put("close", (AutoCloseable) GlRig::close);
            start();
            booted = true;
        } catch (Throwable t) {
            bootFailure = t;
            throw t;
        }
    }

    static void assertAlive() {
        if (lostIn != null) fail("the device was lost in " + lostIn);
    }

    private static void start() {
        Failures.install();
        RigTracy.latch();
        engage();
        final RenderBackend backend = BackendManager.RENDER_BACKEND;
        assertInstanceOf(VulkanRenderBackend.class, backend, "selected backend is " + backend.getName());
        assertNull(Reflect.getStaticUninitialized(GLStateManager.class, "MainThread"), "GLStateManager was loaded on the window's thread, which it now takes for the main thread");
        Reflect.setStaticFinal(GLStateManager.class, "MainThread", Thread.class, Thread.currentThread());
        RigCapabilities.advertise();
        GLStateManager.initialize(GLSMInitConfig.builder()
            .displaySize(SIZE, SIZE)
            .directDrawer(TessellatorStreamingDrawer::drawDirect)
            .build());
        GLStateManager.setRunningSplash(false);
        GLStateManager.markSplashComplete("vulkanGlRig");
        RigTracy.start();

        assertTrue(GlsmRedirectAgent.transformedCount() > 0, "redirect agent transformed no classes");
        GlsmRedirectAgent.assertNoFailures();
        assertNoFailures("the start");
    }

    private static void engage() {
        if (RigWindow.WANTED) VkRig.initVideo();
        final VulkanProbe.Result probe = VkRig.probe(RigWindow.WANTED ? VulkanInstance.Loader.SDL : VulkanInstance.Loader.SYSTEM);
        try {
            assertSwitchedOff(probe.caps());
            device = VulkanDevice.create(probe.instance(), probe.physicalDevice(), probe.caps());
            if (RigWindow.WANTED) window = new RigWindow();
            session = VkRig.onWindowsThread(() -> VulkanSession.engage(probe.instance(), device, LIMITS));
            if (window != null) {
                session.openWindow(window, window.handle);
                assertFalse(VkRig.onWindowsThread(session.recorders::othersRecord), "openWindow left a recorder on the window's thread");
            }
        } finally {
            if (session == null) {
                if (device != null) device.destroy();
                probe.instance().destroy();
            }
        }
    }

    private static void assertSwitchedOff(VkCaps caps) {
        final Consumer<String> unknown = message -> fail(message);
        final DisabledPaths off = DisabledPaths.parse(SystemProperties.VULKAN_DISABLED_EXTENSIONS, unknown);
        for (DeviceExt extension : off.extensions()) {
            assertFalse(caps.enabled(extension), () -> extension + " is still on");
        }
        for (DeviceFeature feature : off.features()) {
            assertFalse(caps.has(feature), () -> feature + " is still on");
        }
        if (off.allOptional()) {
            for (DeviceFeature feature : DeviceFeature.values()) {
                if (feature.tier() == DeviceFeature.Tier.OPTIONAL) assertFalse(caps.has(feature), () -> feature + " is still on");
            }
        }
        if (off.rebar() || off.allOptional()) assertFalse(caps.rebar(), "rebar is still on");
        System.out.println("vk-gl-rig switched off: " + "[" + SystemProperties.VULKAN_DISABLED_EXTENSIONS + "]");
    }

    static void close() {
        if (!booted) return;
        booted = false;
        if (lostIn == null) {
            endFrame();
            settle();
            quitGame();
        }
        final VulkanInstance instance = session.instance;
        assertTrue(session.shutdown(), "a live thread still has a recorder");
        if (window != null) window.destroy();
        instance.destroy();
        assertNoFailures("the shutdown");
    }

    private static void quitGame() {
        final int buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, 256L, GL15.GL_STATIC_DRAW);
        FrameHooks.shutdown();
        GLSMBuffers.glDeleteBuffers(buffer);
        assertFalse(GLSMBuffers.glIsBuffer(buffer));
    }

    private static void assertNoFailures(String when) {
        assertEquals(List.of(), VkRig.drainErrors(), () -> "validation errors in " + when);
        assertEquals(List.of(), Failures.drain(), () -> "errors in " + when);
    }

    public static VulkanSession session() {
        return session;
    }

    public static VulkanDevice device() {
        return device;
    }

    static RigWindow window() {
        return window;
    }

    public static VulkanRenderBackend backend() {
        return (VulkanRenderBackend) BackendManager.RENDER_BACKEND;
    }

    public static void require(DeviceFeature feature) {
        assumeTrue(device.caps().has(feature), () -> "the device has no " + feature);
    }

    public static void beginFrame() {
        if (frameOpen) return;
        BackendManager.RENDER_BACKEND.onFrameBegin();
        frameOpen = true;
    }

    public static void endFrame() {
        if (!frameOpen) return;
        frameOpen = false;
        BackendManager.RENDER_BACKEND.onFrameEnd();
    }

    public static void nextFrame() {
        endFrame();
        beginFrame();
    }

    public static void settle() {
        final Recorders recorders = session.recorders;
        recorders.waitFor(recorders.submittedPoint());
    }

    static long[] submitAndTakeCounters() {
        GLSMDraws.glFinish();
        final long[] out = new long[RecorderCounters.COUNT];
        session.recorders.takeCounters(out);
        return out;
    }

    static long submits() {
        return session.recorders.submittedPoint();
    }
}
