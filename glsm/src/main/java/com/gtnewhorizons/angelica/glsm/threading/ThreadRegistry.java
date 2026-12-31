package com.gtnewhorizons.angelica.glsm.threading;

import java.util.Arrays;

public final class ThreadRegistry<T extends ThreadRegistry.Owned> {

    public abstract static class Owned {
        private final long ownerId = Thread.currentThread().threadId();
        private final String ownerName = Thread.currentThread().getName();

        public final boolean ownedByCurrentThread() {
            return ownerId == Thread.currentThread().threadId();
        }
    }

    private final T[] empty;
    private final Object lock = new Object();

    // Copy-on-write: replace the array under lock and never write into a published one, or lock-free readers see a torn update.
    private volatile T[] entries;
    // clear() swaps this before entries, or a reader could still get a stale per-thread entry.
    private volatile ThreadLocal<T> local = new ThreadLocal<>();

    public ThreadRegistry(T[] empty) {
        this.empty = empty;
        this.entries = empty;
    }

    public T current() {
        final T[] e = entries;
        if (e.length == 1 && e[0].ownedByCurrentThread()) return e[0];
        return local.get();
    }

    public T register(T entry) {
        final Thread thread = Thread.currentThread();
        if (!entry.ownedByCurrentThread()) {
            throw new IllegalStateException("Entry owned by " + ((Owned) entry).ownerName + " registered from " + thread.getName());
        }
        synchronized (lock) {
            final ThreadLocal<T> l = local;
            if (l.get() != null) throw new IllegalStateException("Thread " + thread.getName() + " already has a registered entry");
            l.set(entry);
            add(entry);
        }
        return entry;
    }

    public T release() {
        synchronized (lock) {
            final ThreadLocal<T> l = local;
            final T entry = l.get();
            if (entry == null) return null;
            l.remove();
            remove(entry);
            return entry;
        }
    }

    public boolean remove(T entry) {
        synchronized (lock) {
            final T[] prev = entries;
            int idx = 0;
            while (idx < prev.length && prev[idx] != entry) idx++;
            if (idx == prev.length) return false;
            final T[] next = Arrays.copyOf(prev, prev.length - 1);
            System.arraycopy(prev, idx + 1, next, idx, prev.length - idx - 1);
            entries = next;
            return true;
        }
    }

    public T[] snapshot() {
        return entries;
    }

    public int size() {
        return entries.length;
    }

    // Shutdown only: threads that registered keep their entry in their own ThreadLocal map until it is expunged.
    public void clear() {
        synchronized (lock) {
            local = new ThreadLocal<>();
            entries = empty;
        }
    }

    private void add(T entry) {
        final T[] prev = entries;
        final T[] next = Arrays.copyOf(prev, prev.length + 1);
        next[prev.length] = entry;
        entries = next;
    }
}
