package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import com.gtnewhorizons.angelica.glsm.backend.Lwjgl2GLRenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.gpu.display.WindowTakeover;
import com.gtnewhorizons.angelica.vulkan.device.FakeLoss;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanLWJGLService;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanRenderBackend;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanSession;
import com.gtnewhorizons.angelica.vulkan.present.PresentAccess;
import com.gtnewhorizons.angelica.vulkan.present.SwapchainPresenter;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import me.eigenraven.lwjgl3ify.api.DisplayEvents;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VKCapabilitiesDevice;
import org.lwjglx.opengl.Display;
import org.lwjglx.opengl.PixelFormat;
import org.lwjglx.opengl.SharedDrawable;
import sun.misc.Unsafe;

import java.io.File;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-start")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class VulkanStartGpuTest {

    private static final String SERVICE = SystemProperties.KEY_CELERITAS_LWJGL_SERVICE;
    private static final Unsafe UNSAFE = Reflect.getStatic(Unsafe.class, "theUnsafe");
    private static final Field CHOSEN = Reflect.field(BackendManager.class, "RENDER_BACKEND");

    private static final List<String> TAKEN = List.of("glContext false", "Vulkan window");
    private static final List<String> UNDONE = List.of("grabbed false", "glContext true", "destroy window", "clear close request", "icons 2", "no capability names");

    private enum Failure {
        SURFACE(StartStage.SURFACE, Display.Trouble.NONE, "ERROR Vulkan could not take the window / simulated failure: SURFACE", TAKEN, UNDONE),
        SWAPCHAIN(StartStage.SWAPCHAIN, Display.Trouble.NONE, "ERROR Vulkan could not take the window / simulated failure: SWAPCHAIN", List.of("glContext false", "Vulkan window", "capability names"), UNDONE),
        NO_VULKAN_WINDOW(null, Display.Trouble.NO_VULKAN_FLAG, "ERROR Vulkan could not take the window / the window has no Vulkan surface: it was not created with SDL_WINDOW_VULKAN", List.of("glContext false", "window"), UNDONE),
        NO_WINDOW(null, Display.Trouble.BEFORE_THE_WINDOW, "ERROR The window for Vulkan could not be created / Could not create the Display window",
            List.of("glContext false"), List.of("grabbed false", "glContext true", "clear close request", "icons 2", "no capability names")),
        HALF_A_WINDOW(StartStage.SURFACE, Display.Trouble.AFTER_THE_LISTENERS, "ERROR The window for Vulkan could not be created / Could not create the Mouse",
            TAKEN, List.of("destroy window", "grabbed false", "glContext true", "clear close request", "icons 2", "no capability names"));

        final Set<StartStage> stages;
        final Display.Trouble trouble;
        final String line;
        final List<String> taken;
        final List<String> undone;

        Failure(StartStage stage, Display.Trouble trouble, String line, List<String> taken, List<String> undone) {
            stages = stage == null ? Set.of() : EnumSet.of(stage);
            this.trouble = trouble;
            this.line = line;
            this.taken = taken;
            this.undone = undone;
        }
    }

    @TempDir Path guard;

    @BeforeAll
    static void video() {
        VkRig.closeShared();
        VkRig.initVideo();
    }

    @AfterAll
    static void quit() {
        SDLInit.SDL_Quit();
    }

    @BeforeEach
    void begin() {
        Display.reset();
        WindowTakeover.rememberIcons(new ByteBuffer[2]);
        VkRig.listen();
        assertFalse(BackendStartGuard.VULKAN.beginUntilFirstScreen(guard.toFile(), true, false));
    }

    @AfterEach
    void nothingIsLeft() {
        BackendStartGuard.VULKAN.beginUntilFirstScreen(new File(guard.toFile(), "off"), false, false);
        assertFalse(Display.isCreated());
        assertEquals(0L, Display.getWindow());
        assertNull(System.getProperty(SERVICE));
        assertNull(Reflect.getStatic(VulkanSession.class, "engaged"));
        assertEquals(List.of(), Thread.getAllStackTraces().keySet().stream().map(Thread::getName).filter(name -> name.startsWith("Angelica Vulkan")).toList());
        VkRig.assertNoErrors();
    }

    private String marker() throws Exception {
        final Path file = guard.resolve("vulkan-starting");
        return Files.isRegularFile(file) ? Files.readString(file) : null;
    }

    private static void play(Executable game) throws Exception {
        MainStartOnFirstThread.play(() -> {
            try {
                game.execute();
            } catch (Exception | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
            return null;
        });
    }

    private static List<String> calls() {
        final List<String> calls = List.copyOf(Display.calls);
        Display.calls.clear();
        return calls;
    }

    private static List<String> warningsExceptValidation(Executable calls) {
        return LogLines.of(Level.WARN, calls).stream().filter(line -> !line.startsWith("WARN Vulkan validation [")).toList();
    }

    private static VulkanStart probed(Set<StartStage> failing) {
        final VulkanStart start = new VulkanStart(failing);
        assertTrue(start.probe());
        return start;
    }

    private static void nextBackendTakesAWindow() {
        assertTrue(new WindowTakeover("next", "next", null, _ -> Display.calls.add("next takes it")).createWindow(null, null));
        assertEquals(List.of("glContext false", "window", "next takes it"), calls(), "Vulkan's listeners are off");
        Display.destroy();
    }

    @ParameterizedTest
    @EnumSource(value = StartStage.class, names = {"PROBE", "DEVICE"})
    void withoutADeviceNoWindowIsMade(StartStage stage) throws Exception {
        final List<String> log = warningsExceptValidation(() -> play(() -> {
            final VulkanStart start = new VulkanStart(EnumSet.of(stage));
            assertFalse(start.probe());
            assertTrue(start.shutdown());
        }));
        assertEquals(List.of("ERROR The Vulkan device could not be created / simulated failure: " + stage), log);
        assertEquals(List.of(), calls());
        assertNull(marker(), "an orderly failure does not count");
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void aFailedWindowIsGoneBeforeTheNextBackendStarts(Failure failure) throws Exception {
        final List<String> log = warningsExceptValidation(() -> play(() -> {
            final VulkanStart start = probed(failure.stages);
            assertEquals("1", marker(), "a crash from here on counts");
            Display.nextTrouble = failure.trouble;
            assertFalse(start.createWindow(new PixelFormat()));
            assertEquals(failure.taken, calls());

            start.fallBack();
            assertNull(marker());
            assertTrue(start.shutdown());
            assertEquals(failure.undone, calls());
            nextBackendTakesAWindow();
        }));
        assertEquals(List.of(failure.line), log);
    }

    private static void withHungDriver(VulkanStart start, Executable body) throws Throwable {
        final VulkanSession session = Reflect.get(start, "session");
        final Object frames = Reflect.get(session, "frames");
        final SwapchainPresenter presenter = Reflect.get(frames, "presenter");
        final CountDownLatch free = new CountDownLatch(1);
        final CountDownLatch inDriver = new CountDownLatch(1);
        final TestThreads.Worker stuck = TestThreads.start("stuck", () -> {
            Reflect.set(frames, "presenter", PresentAccess.stuck(Thread.currentThread()));
            inDriver.countDown();
            free.await();
        });
        inDriver.await();
        try {
            body.execute();
        } finally {
            free.countDown();
            stuck.join();
            Reflect.set(frames, "presenter", presenter);
            Reflect.setStatic(VulkanSession.class, "engaged", session);
        }
    }

    private static long realWait;

    @SuppressWarnings("unused")
    private static int waitAndLose(long device) {
        JNI.callPI(device, realWait);
        return VK10.VK_ERROR_DEVICE_LOST;
    }

    private static void loseDevice(VulkanStart start) throws ReflectiveOperationException {
        final VulkanDevice device = Reflect.get(start, "device");
        FakeLoss.begin(device);
        final VKCapabilitiesDevice functions = device.handle().getCapabilities();
        realWait = functions.vkDeviceWaitIdle;
        final MethodHandle lost = MethodHandles.lookup().findStatic(VulkanStartGpuTest.class, "waitAndLose", MethodType.methodType(int.class, long.class));
        final FunctionDescriptor signature = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
        Reflect.set(functions, "vkDeviceWaitIdle", Linker.nativeLinker().upcallStub(lost, signature, Arena.global()).address());
    }

    @Test
    void aDriverThatHangsStopsTheFallback() throws Exception {
        play(() -> {
            final VulkanStart start = probed(EnumSet.of(StartStage.SWAPCHAIN));
            assertFalse(start.createWindow(null));
            calls();
            withHungDriver(start, () -> {
                assertTrue(assertThrows(IllegalStateException.class, () -> start.fallBack()).getMessage().startsWith("The Vulkan driver does not answer"));
                assertEquals(List.of(), calls(), "the window and the instance stay");
                assertEquals("1", marker(), "the failed start was not counted");
                assertFalse(start.shutdown());
            });
            start.fallBack();
        });
    }

    @Test
    void aLostDeviceDoesNotStopTheFallback() throws Exception {
        play(() -> {
            final VulkanStart start = probed(EnumSet.of(StartStage.SWAPCHAIN));
            assertFalse(start.createWindow(null));
            loseDevice(start);
            start.fallBack();
            assertNull(marker());
            calls();
            nextBackendTakesAWindow();
        });
    }

    @Test
    @Order(Integer.MAX_VALUE - 1)
    void vulkanTakesTheWindowAndQuits() throws Exception {
        play(() -> {
            assertNull(chosen(), "a start that failed has used BackendManager");
            final VulkanStart start = probed(Set.of());
            assertTrue(start.createWindow(new PixelFormat()));
            assertEquals(List.of("glContext false", "Vulkan window", "capability names"), calls());
            assertEquals("1", marker(), "counts until the first screen");
            assertEquals(VulkanLWJGLService.class.getName(), System.getProperty(SERVICE));
            final RenderBackend backend = assertInstanceOf(VulkanRenderBackend.class, BackendManager.RENDER_BACKEND);
            final VulkanSession session = Reflect.get(start, "session");
            assertNotNull(GlRigAccess.presenter(session));

            final List<String> second = warningsExceptValidation(() -> MainThreadExec.runOnMainThread(() -> DisplayEvents.firePost(Display.getWindow())));
            assertEquals(List.of("ERROR A second window was created while Vulkan is running; nothing will be drawn to it"), second);
            assertEquals(List.of(), calls());

            start.installDrawable();
            assertFalse(Display.getDrawable().isCurrent());
            assertTrue(session.recorder().recorder.isAlone());
            new SharedDrawable(Display.getDrawable());
            assertFalse(session.recorder().recorder.isAlone(), "the new context was not announced");

            assertTrue(assertThrows(IllegalStateException.class, () -> start.fallBack()).getMessage().contains("renderBackend to OPENGL"));

            backend.shutdown();
            assertDoesNotThrow(session::operation, "the backend ended before its session");
            assertTrue(start.shutdown());
            assertNull(Reflect.get(start, "instance"));
            assertFalse(backend.isAvailable());
            assertTrue(start.shutdown(), "a second shutdown failed");
            Display.destroy();
            VulkanLWJGLService.unbind();

            cannotGoBackOnceAnotherBackendIsChosen();
            cannotGoBackWhenTheDisplayFailsAfterwards();
        });
    }

    private static VulkanStart running() {
        final VulkanStart start = probed(Set.of());
        assertTrue(start.createWindow(null));
        return start;
    }

    private static void quit(VulkanStart start) {
        assertTrue(start.shutdown());
        assertNull(Reflect.get(start, "instance"));
        Display.destroy();
        VulkanLWJGLService.unbind();
    }

    @Test
    @Order(Integer.MAX_VALUE)
    void aDriverThatHangsAtQuitKeepsTheWindow() throws Exception {
        play(() -> {
            final VulkanStart start = running();
            final String kept = "ERROR Vulkan did not shut down, so the game's window and the Vulkan instance stay until the process ends";
            withHungDriver(start, () -> {
                assertEquals(List.of(kept), warningsExceptValidation(() -> assertFalse(start.shutdown())).stream().filter(line -> line.startsWith("ERROR Vulkan did")).toList());
                assertEquals(List.of(kept + " / this Vulkan session is not engaged"), warningsExceptValidation(() -> assertFalse(start.shutdown(), "a throw may not reach vanilla")));
                assertNotNull(Reflect.get(start, "instance"));
            });
            quit(start);
        });
    }

    @Test
    @Order(Integer.MAX_VALUE)
    void aLostDeviceAtQuitStillFreesTheWindow() throws Exception {
        play(() -> {
            final VulkanStart start = running();
            loseDevice(start);
            quit(start);
        });
    }

    private void cannotGoBackOnceAnotherBackendIsChosen() throws Exception {
        final RenderBackend vulkan = BackendManager.RENDER_BACKEND;
        choose(Reflect.allocate(Lwjgl2GLRenderBackend.class));
        try {
            stops(Display.Trouble.NONE, "ERROR Vulkan could not take the window / the chosen backend is ");
        } finally {
            choose(vulkan);
        }
    }

    private static Object chosen() {
        return Reflect.getStaticUninitialized(BackendManager.class, "RENDER_BACKEND");
    }

    @SuppressWarnings("removal")
    private static void choose(RenderBackend backend) {
        UNSAFE.putObject(UNSAFE.staticFieldBase(CHOSEN), UNSAFE.staticFieldOffset(CHOSEN), backend);
    }

    private void cannotGoBackWhenTheDisplayFailsAfterwards() throws Exception {
        stops(Display.Trouble.AFTER_THE_LISTENERS, null);
    }

    private void stops(Display.Trouble trouble, String logged) throws Exception {
        Display.reset();
        final VulkanStart start = probed(Set.of());
        Display.nextTrouble = trouble;
        final List<String> log = warningsExceptValidation(() -> {
            final String message = assertThrows(IllegalStateException.class, () -> start.createWindow(null)).getMessage();
            assertTrue(message.startsWith("Vulkan has the game's window, but the game could not start on it"), message);
        });
        if (logged == null) assertEquals(List.of(), log);
        else assertTrue(log.size() == 1 && log.get(0).startsWith(logged), log::toString);
        assertEquals("1", marker(), "the failed start was not counted");
        assertTrue(start.shutdown());
        Display.destroy();
        VulkanLWJGLService.unbind();
    }
}
