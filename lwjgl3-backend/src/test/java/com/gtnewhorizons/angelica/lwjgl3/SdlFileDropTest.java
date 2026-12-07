package com.gtnewhorizons.angelica.lwjgl3;

import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDL_DropEvent;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SdlFileDropTest {

    private static void pushDrop(ByteBuffer path) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_Event event = SDL_Event.calloc(stack);
            final long addr = event.address();
            SDL_DropEvent.ntype(addr, SDLEvents.SDL_EVENT_DROP_FILE);
            SDL_DropEvent.ndata(addr, path);
            SDLEvents.SDL_PushEvent(event);
        }
    }

    @Test
    void droppedFilesArePolledWhileWatching() {
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_EVENTS), "SDL_INIT_EVENTS");
        final ByteBuffer path = MemoryUtil.memUTF8("/tmp/pack.zip");
        try {
            SdlFileDrop.start();
            pushDrop(path);
            assertEquals(List.of("/tmp/pack.zip"), SdlFileDrop.poll());
            assertTrue(SdlFileDrop.poll().isEmpty());

            SdlFileDrop.stop();
            pushDrop(path);
            assertTrue(SdlFileDrop.poll().isEmpty());
        } finally {
            SDLEvents.SDL_FlushEvent(SDLEvents.SDL_EVENT_DROP_FILE);
            MemoryUtil.memFree(path);
            SdlFileDrop.stop();
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_EVENTS);
        }
    }
}
