package com.gtnewhorizons.angelica.vulkan.gl;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NameTableTest {

    private final NameTable<int[]> table = new NameTable<>();

    @Test
    void theFirstStoredObjectStays() {
        final int name = table.gen();
        final int[] first = {1};
        assertSame(first, table.putIfAbsent(name, first));
        assertSame(first, table.putIfAbsent(name, new int[] {2}));
    }

    @Test
    void namesThatWereNeverGeneratedHoldNothing() {
        assertNull(table.putIfAbsent(7, new int[1]));
        assertNull(table.putIfAbsent(0, new int[1]));
        assertNull(table.get(7));
        assertNull(table.get(-1));
        assertNull(table.get(Integer.MAX_VALUE));
    }

    @Test
    void deleteReturnsTheObjectAndFreesTheName() {
        final int name = table.gen();
        final int[] object = {1};
        table.putIfAbsent(name, object);
        assertSame(object, table.delete(name));
        assertNull(table.get(name));
        assertNull(table.putIfAbsent(name, object));
        assertEquals(name, table.gen());
    }

    @Test
    void deletingTwiceDoesNotHandTheNameOutTwice() {
        final int name = table.gen();
        table.delete(name);
        table.delete(name);
        table.delete(0);
        table.delete(999);
        assertNotEquals(table.gen(), table.gen());
    }

    @Test
    void theTableGrowsAndKeepsItsObjects() {
        final int count = 5000;
        for (int i = 0; i < count; i++) {
            table.putIfAbsent(table.gen(), new int[] {i});
        }
        for (int i = 0; i < count; i++) {
            assertEquals(i, table.get(i + 1)[0]);
        }
        final List<int[]> all = new ArrayList<>();
        table.forEach(all::add);
        assertEquals(count, all.size());
    }

    @Test
    void readersSeeOnlyTheObjectStoredUnderTheName() throws InterruptedException {
        final AtomicBoolean done = new AtomicBoolean();
        final AtomicReference<Throwable> wrong = new AtomicReference<>();
        final Thread reader = new Thread(() -> {
            try {
                while (!done.get()) {
                    for (int name = 1; name < 2000; name++) {
                        final int[] object = table.get(name);
                        if (object != null) assertEquals(name, object[0]);
                    }
                }
            } catch (Throwable t) {
                wrong.set(t);
            }
        });
        reader.start();
        final int[] names = new int[1500];
        for (int round = 0; round < 20; round++) {
            for (int i = 0; i < names.length; i++) {
                names[i] = table.gen();
                table.putIfAbsent(names[i], new int[] {names[i]});
            }
            for (int name : names) {
                table.delete(name);
            }
        }
        done.set(true);
        reader.join();
        assertNull(wrong.get());
    }

    @Test
    void aFreedNameIsNotHandedOutWhileItIsLiveAgain() {
        for (int i = 0; i < 10; i++) {
            table.gen();
        }
        for (int name = 1; name <= 10; name += 2) {
            table.delete(name);
        }
        final Set<Integer> live = new HashSet<>(List.of(2, 4, 6, 8, 10));
        for (int i = 0; i < 20; i++) {
            assertTrue(live.add(table.gen()), "a live name was generated again");
        }
    }

    @Test
    void clearForgetsNamesAndObjects() {
        final int name = table.gen();
        table.putIfAbsent(name, new int[1]);
        table.delete(table.gen());
        table.clear();
        assertNull(table.get(name));
        assertEquals(1, table.gen());
        assertEquals(2, table.gen());
    }

    @Test
    void threadsGenerateDistinctNames() throws InterruptedException {
        final int[][] names = new int[4][2000];
        final Thread[] threads = new Thread[names.length];
        for (int t = 0; t < threads.length; t++) {
            final int[] mine = names[t];
            threads[t] = new Thread(() -> {
                for (int i = 0; i < mine.length; i++) {
                    mine[i] = table.gen();
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        final Set<Integer> all = new HashSet<>();
        for (int[] mine : names) {
            for (int name : mine) {
                all.add(name);
            }
        }
        assertEquals(8000, all.size());
    }
}
