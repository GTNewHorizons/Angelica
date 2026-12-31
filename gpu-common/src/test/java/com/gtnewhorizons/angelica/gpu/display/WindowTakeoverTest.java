package com.gtnewhorizons.angelica.gpu.display;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjglx.opengl.Display;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.LongConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WindowTakeoverTest {

    private static final ByteBuffer[] ICONS = {ByteBuffer.allocate(4), ByteBuffer.allocate(4)};

    @BeforeEach
    void reset() {
        Display.reset();
        WindowTakeover.rememberIcons(null);
    }

    private static WindowTakeover backend(String name, LongConsumer take) {
        return new WindowTakeover("test", name, properties -> Display.calls.add(name + " requests " + properties), take);
    }

    private static LongConsumer takes(String name) {
        return window -> Display.calls.add(name + " takes " + window);
    }

    private static LongConsumer fails(String name) {
        return window -> {
            throw new IllegalStateException(name + " fails " + window);
        };
    }

    private static List<String> calls() {
        final List<String> calls = List.copyOf(Display.calls);
        Display.calls.clear();
        return calls;
    }

    @Test
    void aBackendTakesTheWindowWithoutAGlContext() {
        assertTrue(backend("A", takes("A")).createWindow(null, null));
        assertEquals(List.of("glContext false", "A requests 5", "window 1", "A takes 1"), calls());
    }

    @Test
    void whatTheBackendThrowsIsKeptAndTheNextBackendStartsClean() {
        final WindowTakeover a = backend("A", fails("A"));
        final WindowTakeover b = backend("B", takes("B"));
        WindowTakeover.rememberIcons(ICONS);

        assertFalse(a.createWindow(null, null));
        assertEquals(List.of("glContext false", "A requests 5", "window 1"), calls(), "lwjgl3ify must not be the one that swallows it");

        a.fallBack(() -> Display.calls.add("destroy A"));
        assertEquals(List.of("destroy A", "grabbed false", "glContext true", "destroy window", "clear close request", "icons 2"), calls());

        assertTrue(b.createWindow(null, null));
        assertEquals(List.of("glContext false", "B requests 5", "window 2", "B takes 2"), calls(), "A is disarmed");
    }

    @Test
    void bothFailAndTheGlWindowIsLeftAlone() {
        final WindowTakeover a = backend("A", fails("A"));
        final WindowTakeover b = backend("B", fails("B"));
        assertFalse(a.createWindow(null, null));
        a.fallBack(() -> {});
        assertFalse(b.createWindow(null, null));
        b.fallBack(() -> {});
        calls();

        Display.create(null, null, 0L);
        assertEquals(List.of("window 3"), calls());
    }

    @Test
    void aFailedWindowCreationReachesTheCaller() {
        final WindowTakeover a = backend("A", takes("A"));
        final RuntimeException failure = new RuntimeException("no window");
        Display.createFailure = failure;
        assertSame(failure, assertThrows(RuntimeException.class, () -> a.createWindow(null, null)));
        calls();

        a.fallBack(() -> {});
        assertEquals(List.of("grabbed false", "glContext true", "clear close request"), calls(), "there is no window to destroy and there are no icons");
    }

    @Test
    void aSecondAttemptAfterAFallbackListensOnce() {
        final boolean[] fail = {true};
        final WindowTakeover a = backend("A", window -> {
            if (fail[0]) throw new IllegalStateException("first");
            Display.calls.add("A takes " + window);
        });
        assertFalse(a.createWindow(null, null));
        a.fallBack(() -> {});
        calls();
        fail[0] = false;
        assertTrue(a.createWindow(null, null));
        assertEquals(List.of("glContext false", "A requests 5", "window 2", "A takes 2"), calls());
    }

    @Test
    void aBackendMayRequestNothing() {
        assertTrue(new WindowTakeover("test", "A", null, takes("A")).createWindow(null, null));
        assertEquals(List.of("glContext false", "window 1", "A takes 1"), calls());
    }
}
