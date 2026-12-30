package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanInstance;
import com.gtnewhorizons.angelica.vulkan.device.VulkanProbe;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.present.PresentAccess;
import com.gtnewhorizons.angelica.vulkan.present.PresentLimits;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class VulkanSessionGpuTest {

    private VulkanSession session;

    @BeforeEach
    void engage() {
        VkRig.closeShared();
        final VulkanProbe.Result probe = VkRig.probe(VulkanInstance.Loader.SYSTEM);
        VulkanDevice device = null;
        try {
            device = VulkanDevice.create(probe.instance(), probe.physicalDevice(), probe.caps());
            final VulkanDevice created = device;
            session = VkRig.onWindowsThread(() -> VulkanSession.engage(probe.instance(), created, PresentLimits.GAME));
        } finally {
            if (session == null) {
                if (device != null) device.destroy();
                probe.instance().destroy();
            }
        }
    }

    @AfterEach
    void shutdown() {
        if (session == null) return;
        if (session.isEngaged()) {
            assertTrue(session.shutdown());
            session.instance.destroy();
        }
        VkRig.assertNoErrors();
    }

    @Test
    void aSecondSessionIsRefused() {
        assertThrows(IllegalStateException.class, () -> VulkanSession.engage(session.instance, session.device, PresentLimits.GAME));
        assertTrue(new VulkanRenderBackend().isAvailable());
    }

    @Test
    void theBackendIsThereUntilTheSessionEnds() {
        final VulkanRenderBackend backend = new VulkanRenderBackend();
        final VulkanInstance instance = session.instance;
        backend.shutdown();
        assertTrue(backend.isAvailable(), "the backend ended before its session");
        assertTrue(session.shutdown());
        instance.destroy();
        assertFalse(backend.isAvailable());
        assertTrue(backend.handleReleaseContext("display"));
        backend.flush();
        backend.finish();
    }

    @Test
    void aLiveWorkerKeepsEveryObject() throws Exception {
        final RecorderState[] live = new RecorderState[1];
        final CountDownLatch recording = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final Thread worker = new Thread(() -> {
            live[0] = session.operation();
            recording.countDown();
            try {
                done.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException _) {
            }
        }, "worker");
        worker.start();
        try {
            assertTrue(recording.await(10, TimeUnit.SECONDS), "the worker did not get a recorder");
            assertFalse(session.shutdown());
            assertFalse(Reflect.<List<?>>get(session.fallbacks, "owned").isEmpty(), "a live thread can still use them");
        } finally {
            done.countDown();
            worker.join();
        }
        live[0].recorder.destroy();
        session.pipelines.destroy();
        session.fallbacks.destroy();
        session.samplerCache.destroy();
        session.layouts.destroyAll();
        session.device.destroy();
        session.instance.destroy();
        final List<String> leaks = VkRig.drainErrors();
        assertTrue(leaks.stream().allMatch(e -> e.contains("VkSemaphore")), leaks::toString);
    }

    @Test
    void aPresentThreadStuckInTheDriverKeepsEveryObject() throws Exception {
        final CountDownLatch free = new CountDownLatch(1);
        final TestThreads.Worker stuck = TestThreads.start("stuck", () -> {
            Reflect.set(session.frames, "presenter", PresentAccess.stuck(Thread.currentThread()));
            free.await();
        });
        while (Reflect.get(session.frames, "presenter") == null) {
            Thread.onSpinWait();
        }
        try {
            assertFalse(session.shutdown());
            assertFalse(Reflect.<List<?>>get(session.fallbacks, "owned").isEmpty(), "the driver can still use them");
        } finally {
            free.countDown();
            stuck.join();
            Reflect.set(session.frames, "presenter", null);
            Reflect.setStatic(VulkanSession.class, "engaged", session);
        }
        assertTrue(session.shutdown());
        session.instance.destroy();
    }

    @Test
    void theNextBackendGetsAMessageRelayWithoutAListener() {
        final List<Integer> heard = new ArrayList<>();
        new VulkanRenderBackend().debugMessageCallback((_, _, id, _, _, _, _) -> heard.add(id), 0L);
        final VulkanInstance instance = session.instance;
        assertTrue(session.shutdown());
        instance.destroy();
        while (DebugMessageRelay.drain(64, null, null, null, null, null, null) > 0) {
            Thread.onSpinWait();
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            DebugMessageRelay.deliver(GL43.GL_DEBUG_SEVERITY_LOW, GL43.GL_DEBUG_TYPE_OTHER, MemoryUtil.memAddress(stack.UTF8("low")));
        } finally {
            VkRig.listen();
        }
        assertEquals(List.of(), heard);
        assertEquals(1, DebugMessageRelay.drain(64, null, null, null, null, null, null));
    }

    @Test
    void framebuffer0WithoutColorFollowsANewTarget() {
        final GLContextState shared = Reflect.allocate(GLContextState.class);
        session.contexts.enter(shared, true, "loader");
        final RenderTargets old = session.contexts.movedTarget(shared, -1);
        assertSame(old, session.contexts.movedTarget(shared, -1));
        session.contexts.release("loader");
        session.contexts.retireShared();
        session.contexts.enter(shared, true, "loader");
        final RenderTargets now = session.contexts.movedTarget(shared, -1);
        assertNotSame(old, now);
        assertSame(session.contexts.defaultTarget(shared).depth, now.depth);
    }

    @Test
    void aContextComesBackWithoutThePixelStoreStateItHadOnThisThread() {
        final GLContextState primary = Reflect.allocate(GLContextState.class);
        primary.pixelUnpackState = PixelStoreState.DEFAULT;
        session.contexts.enter(primary, false, "display");
        final PixelStore store = session.recorder().textureUploads.pixelStore;
        store.set(primary, GL11.GL_UNPACK_ROW_LENGTH, 9);
        assertEquals(9, store.unpack(primary).rowLength());
        session.contexts.enter(Reflect.allocate(GLContextState.class), true, "loader");
        session.contexts.enter(primary, false, "display");
        assertSame(store, session.recorder().textureUploads.pixelStore);
        assertSame(primary.pixelUnpackState, store.unpack(primary));
    }
}
