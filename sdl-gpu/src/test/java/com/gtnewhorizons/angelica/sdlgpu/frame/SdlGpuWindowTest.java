package com.gtnewhorizons.angelica.sdlgpu.frame;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.device.Submits;
import com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig;
import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;

@Tag("sdl-gpu-window")
class SdlGpuWindowTest {

    private static final int W = 320;
    private static final int H = 240;
    private static final int[] BOTTOM_UP = { GlsmSdlHeadlessRig.RED, GlsmSdlHeadlessRig.GREEN, GlsmSdlHeadlessRig.BLUE, GlsmSdlHeadlessRig.TEXEL };
    private static final int[] TOP_DOWN = { GlsmSdlHeadlessRig.BLUE, GlsmSdlHeadlessRig.TEXEL, GlsmSdlHeadlessRig.RED, GlsmSdlHeadlessRig.GREEN };
    private static final int[] BLACK = new int[4];
    private static final int ROUNDS = 100;
    private static final int RESIZE_EVERY = 10;

    private long window;

    @Test
    void showsTheTextureOfThePresentAndClosesWhileCopiesRunAndAnotherThreadSubmits() throws Exception {
        GlsmSdlHeadlessRig.createDevice();
        MainStartOnFirstThread.play(() -> {
            GlsmSdlHeadlessRig.start();
            MainThreadExec.runOnMainThread(() -> { window = SDLVideo.SDL_CreateWindow("extra", W, H, BackendManager.RENDER_BACKEND.extraWindowFlags() | SDLVideo.SDL_WINDOW_NOT_FOCUSABLE); });
            aNameUsedAgainBeforeTheCopyShowsTheOldPicture();
            final AtomicBoolean done = new AtomicBoolean();
            final TestThreads.Worker submitter = TestThreads.start("submitter", () -> {
                while (!done.get()) assertTrue(Submits.flushCompleted(SDLGPUGate.device().getDevice()), SDLError::SDL_GetError);
            });
            try {
                openResizeAndClose();
            } finally {
                done.set(true);
                submitter.join();
            }
            return null;
        });
    }

    private void aNameUsedAgainBeforeTheCopyShowsTheOldPicture() {
        final SdlGpuWindowOutput output = open();
        final int texture = GlsmSdlHeadlessRig.newNearestTexture();
        upload(texture, BOTTOM_UP);
        final AtomicBoolean mainThreadIsFree = new AtomicBoolean();
        MainStartOnFirstThread.instance().execute(() -> await(mainThreadIsFree::get));
        try {
            present(output, texture);
            GLSMTextures.glDeleteTextures(texture);
            for (int i = 0; i < 20; i++) upload(GlsmSdlHeadlessRig.newNearestTexture(), BLACK);
            upload(texture, BLACK);
            assertArrayEquals(TOP_DOWN, copied(Reflect.<Long>get(output, "source")));
        } finally {
            mainThreadIsFree.set(true);
        }
        await(() -> !output.busy());
        output.close();
    }

    private void openResizeAndClose() {
        final int texture = GlsmSdlHeadlessRig.newNearestTexture();
        upload(texture, BLACK);
        for (int i = 0; i < ROUNDS; i++) {
            final SdlGpuWindowOutput output = open();
            output.setVsync(i % 2 == 0);
            present(output, texture);
            if (i % RESIZE_EVERY == 0) {
                final int width = W + i;
                MainThreadExec.runOnMainThread(() -> assertTrue(SDLVideo.SDL_SetWindowSize(window, width, H)));
                await(() -> shows(texture));
            }
            output.close();
        }
    }

    private SdlGpuWindowOutput open() {
        return (SdlGpuWindowOutput) BackendManager.RENDER_BACKEND.openExtraWindow(window);
    }

    private static void present(SdlGpuWindowOutput output, int texture) {
        GlsmSdlHeadlessRig.beginFrame();
        output.present(texture, 2, 2, W, H);
        assertTrue(output.busy());
        GlsmSdlHeadlessRig.endFrame();
    }

    private boolean shows(int texture) {
        final boolean[] shown = new boolean[1];
        MainThreadExec.runOnMainThread(() -> {
            SDLEvents.SDL_PumpEvents();
            shown[0] = GlsmSdlHeadlessRig.frameManager().blitToWindow(window, new LongArrayFIFOQueue(), null, handle(texture), 2, 2, SdlGpuWindowOutput.FLIP_MODE);
        });
        return shown[0];
    }

    private static void upload(int texture, int[] pixels) {
        GlsmSdlHeadlessRig.beginFrame();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer texels = stack.malloc(pixels.length * Integer.BYTES);
            texels.asIntBuffer().put(pixels);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 2, 0, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, texels);
        }
        GlsmSdlHeadlessRig.endFrame();
    }

    private static int[] copied(long source) {
        final int target = GlsmSdlHeadlessRig.newNearestTexture();
        upload(target, BLACK);
        final long commands = SDL_AcquireGPUCommandBuffer(SDLGPUGate.device().getDevice());
        FrameManager.blit(commands, source, 2, 2, handle(target), 2, 2, SdlGpuWindowOutput.FLIP_MODE);
        assertTrue(Submits.submit(commands));
        return GlsmSdlHeadlessRig.readTextureLevel(target, 0);
    }

    private static long handle(int texture) {
        return GlsmSdlHeadlessRig.resourceManager().getTextureHandle(texture);
    }

    private static void await(BooleanSupplier condition) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline);
            Thread.onSpinWait();
        }
    }
}
