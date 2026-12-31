package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.present.PresentAccess;
import com.gtnewhorizons.angelica.vulkan.present.SwapchainPresenter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLVideo;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-gl-rig-window")
@ExtendWith(GlRigFrameExtension.class)
class ExtraWindowTest extends GlSuite {

    private static final int W = 160;
    private static final int H = 120;
    private static final int GREY = Tex.rgba(0x80, 0x80, 0x80, 0xFF);

    private long window;
    private WindowOutput output;

    @BeforeEach
    void open() {
        window = SDLVideo.SDL_CreateWindow("vk-gl-rig extra", W, H, GlRig.backend().extraWindowFlags());
        assertNotEquals(0L, window, () -> "SDL_CreateWindow failed: " + SDLError.SDL_GetError());
        output = GlRig.backend().openExtraWindow(window);
    }

    @AfterEach
    void close() {
        output.close();
        SDLVideo.SDL_DestroyWindow(window);
        SDLEvents.SDL_PumpEvents();
    }

    private int picture() {
        return tex.texture(GL11.GL_RGBA8, W, H, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, Tex.texels(W, H, (x, y) -> y == 0 ? Tex.RED : x == 0 ? Tex.BLUE : GREY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"deleted", "resized", "drawn into"})
    void thePictureIsUprightWhateverHappensToItsTexture(String then) {
        final int texture = picture();
        output.present(texture, W, H, W, H);
        assertTrue(output.busy());
        switch (then) {
            case "deleted" -> GLSMTextures.glDeleteTextures(texture);
            case "resized" -> {
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                Tex.image(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2 * W, H, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            }
            default -> {
                tex.draws(texture);
                Tex.scissor(0, 1, 1, H - 1);
                Tex.clear(Tex.BLUE);
                Tex.noScissor();
            }
        }
        GlRig.nextFrame();
        assertEquals(1L, PresentAccess.presented(GlRigAccess.presenter(output)));
        assertFalse(output.busy());
        final int shown = tex.target(GL11.GL_RGBA8, W, H);
        PresentAccess.blit(GlRig.session().recorder().recorder, GlRigAccess.picture(output), GlRigAccess.image(GlRig.session(), shown), W, H);
        Tex.assertTexels(W, (x, y) -> y == H - 1 ? Tex.RED : x == 0 ? Tex.BLUE : GREY, Tex.rgbaOf(shown, 0, W, H), "the window from its top row down");
    }

    @Test
    void theWindowFollowsItsSizeWhileTheGameGoesOnShowingFrames() {
        final int frames = 10;
        final int texture = picture();
        final SwapchainPresenter game = GlRigAccess.presenter(GlRig.session());
        final SwapchainPresenter extra = GlRigAccess.presenter(output);
        final long before = PresentAccess.presented(game);
        for (int i = 1; i <= frames; i++) {
            final int width = W + 16 * (i / 2);
            assertTrue(SDLVideo.SDL_SetWindowSize(window, width, H));
            SDLVideo.SDL_SyncWindow(window);
            Tex.clear(Tex.GREEN);
            output.present(texture, W, H, width, H);
            GlRig.nextFrame();
            assertEquals(List.of((long) i, before + i), List.of(PresentAccess.presented(extra), PresentAccess.presented(game)));
            assertEquals(List.of(width, H), PresentAccess.size(extra));
        }
    }

    @Test
    void closesWhileACopyRunsAndOpensAgain() throws Exception {
        final int texture = picture();
        GLSMDraws.glFlush();
        final Drawable display = Display.getDrawable();
        final CountDownLatch done = new CountDownLatch(1);
        GLStateManager.releaseContext(display);
        final Worker render = Worker.start("render", () -> {
            try {
                Worker.current(display, () -> showAndReopen(texture));
            } finally {
                done.countDown();
            }
        });
        try {
            for (int i = 0; i < 10_000 && !done.await(1L, TimeUnit.MILLISECONDS); i++) {
                GlRig.backend().pumpDisplayMessages();
            }
            render.join();
        } finally {
            GLStateManager.makeCurrent(display);
        }
    }

    private void showAndReopen(int texture) {
        for (int i = 0; i < 40; i++) {
            output.present(texture, W, H, W, H);
            if (i % 4 != 0) GlRig.nextFrame();
            while (i % 4 == 3 && output.busy()) {
                Thread.onSpinWait();
            }
            if (i % 4 == 3) assertEquals(1L, PresentAccess.presented(GlRigAccess.presenter(output)));
            output.close();
            output = GlRig.backend().openExtraWindow(window);
        }
    }
}
