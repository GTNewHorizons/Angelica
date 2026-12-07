package com.gtnewhorizons.angelica.lwjgl3;

import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;
import org.lwjgl.sdl.SDL_DropEvent;
import org.lwjgl.sdl.SDL_EventFilter;
import org.lwjgl.sdl.SDLEvents;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

@Lwjgl3Aware
public final class SdlFileDrop {
    private static SDL_EventFilter dropEventFilter;
    private static final ConcurrentLinkedQueue<String> droppedFiles = new ConcurrentLinkedQueue<>();

    private SdlFileDrop() {}

    public static void start() {
        if (dropEventFilter != null) return;
        dropEventFilter = SDL_EventFilter.create((userData, eventPtr) -> {
            if (SDL_DropEvent.ntype(eventPtr) == SDLEvents.SDL_EVENT_DROP_FILE) {
                final String path = SDL_DropEvent.ndataString(eventPtr);
                if (path != null && !path.isEmpty()) {
                    droppedFiles.add(path);
                }
            }
            return true;
        });
        SDLEvents.SDL_AddEventWatch(dropEventFilter, 0L);
    }

    public static void stop() {
        if (dropEventFilter == null) return;
        SDLEvents.SDL_RemoveEventWatch(dropEventFilter, 0L);
        dropEventFilter.free();
        dropEventFilter = null;
        droppedFiles.clear();
    }

    public static List<String> poll() {
        if (droppedFiles.isEmpty()) return Collections.emptyList();
        final List<String> out = new ArrayList<>();
        String p;
        while ((p = droppedFiles.poll()) != null) {
            out.add(p);
        }
        return out;
    }
}
