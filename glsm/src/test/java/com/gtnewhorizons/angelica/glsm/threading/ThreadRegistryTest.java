package com.gtnewhorizons.angelica.glsm.threading;

import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThreadRegistryTest {

    private static final class Entry extends ThreadRegistry.Owned {}

    private static ThreadRegistry<Entry> registry() {
        return new ThreadRegistry<>(new Entry[0]);
    }

    private static Entry mine() {
        return new Entry();
    }

    private static Entry registerOnOtherThread(ThreadRegistry<Entry> r) throws InterruptedException {
        final Entry[] out = new Entry[1];
        TestThreads.run("ThreadRegistry-other", () -> out[0] = r.register(mine()));
        return out[0];
    }

    private static Entry ownedByOtherThread() throws InterruptedException {
        final Entry[] out = new Entry[1];
        TestThreads.run("ThreadRegistry-owner", () -> out[0] = mine());
        return out[0];
    }

    @Test
    void currentReturnsTheCallersSoleEntry() {
        final ThreadRegistry<Entry> r = registry();
        assertNull(r.current(), "empty registry has no current entry");
        final Entry a = r.register(mine());
        assertSame(a, r.current());
        assertEquals(1, r.size());
    }

    @Test
    void currentIsPerThread() throws InterruptedException {
        final ThreadRegistry<Entry> r = registry();
        registerOnOtherThread(r);
        assertNull(r.current(), "another thread's sole entry must not be current here");
        final Entry a = r.register(mine());
        assertSame(a, r.current(), "with several entries the caller still finds its own");
    }

    @Test
    void releaseRemovesOnlyTheCallersEntry() throws InterruptedException {
        final ThreadRegistry<Entry> r = registry();
        final Entry b = registerOnOtherThread(r);
        final Entry a = r.register(mine());
        assertSame(a, r.release());
        assertNull(r.current());
        assertArrayEquals(new Entry[]{b}, r.snapshot());
    }

    @Test
    void releaseWithoutAnEntryLeavesTheRegistryAlone() throws InterruptedException {
        final ThreadRegistry<Entry> r = registry();
        registerOnOtherThread(r);
        final Entry[] before = r.snapshot();
        assertNull(r.release());
        assertSame(before, r.snapshot(), "a no-op release must not republish");
    }

    @Test
    void removeDropsAnEndedThreadsEntryOnce() throws InterruptedException {
        final ThreadRegistry<Entry> r = registry();
        final Entry ended = registerOnOtherThread(r);
        final Entry a = r.register(mine());
        assertTrue(r.remove(ended));
        assertArrayEquals(new Entry[]{a}, r.snapshot());
        assertFalse(r.remove(ended));
        assertSame(a, r.current());
    }

    @Test
    void clearForgetsEntriesRegisteredBeforeIt() {
        final ThreadRegistry<Entry> r = registry();
        r.register(mine());
        r.clear();
        assertNull(r.current(), "a cleared entry must not come back through the per-thread lookup");
        final Entry again = mine();
        assertSame(again, r.register(again), "a cleared thread registers afresh");
    }

    @Test
    void registerRejectsForeignAndDuplicateEntries() throws InterruptedException {
        final ThreadRegistry<Entry> r = registry();
        final Entry foreign = ownedByOtherThread();
        assertThrows(IllegalStateException.class, () -> r.register(foreign));
        r.register(mine());
        assertThrows(IllegalStateException.class, () -> r.register(mine()));
        assertEquals(1, r.size());
    }
}
