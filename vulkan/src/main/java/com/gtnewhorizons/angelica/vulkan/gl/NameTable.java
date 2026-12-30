package com.gtnewhorizons.angelica.vulkan.gl;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.function.Consumer;

public final class NameTable<T> {

    private static final int INITIAL_CAPACITY = 256;

    private volatile Object[] objects = new Object[INITIAL_CAPACITY];
    private boolean[] generated = new boolean[INITIAL_CAPACITY];
    private int[] freed = new int[16];
    private int freedCount;
    private int next = 1;

    public synchronized int gen() {
        final int name = freedCount > 0 ? freed[--freedCount] : next++;
        if (name >= generated.length) {
            generated = Arrays.copyOf(generated, generated.length * 2);
            objects = Arrays.copyOf(objects, generated.length);
        }
        generated[name] = true;
        return name;
    }

    private boolean isName(int name) {
        return name > 0 && name < generated.length && generated[name];
    }

    @SuppressWarnings("unchecked")
    public @Nullable T get(int name) {
        final Object[] table = objects;
        return name > 0 && name < table.length ? (T) table[name] : null;
    }

    public synchronized @Nullable T putIfAbsent(int name, T object) {
        if (!isName(name)) return null;
        final T existing = get(name);
        if (existing != null) return existing;
        final Object[] table = objects;
        table[name] = object;
        objects = table;
        return object;
    }

    public synchronized @Nullable T delete(int name) {
        if (!isName(name)) return null;
        final T old = get(name);
        final Object[] table = objects;
        table[name] = null;
        objects = table;
        generated[name] = false;
        if (freedCount == freed.length) freed = Arrays.copyOf(freed, freedCount * 2);
        freed[freedCount++] = name;
        return old;
    }

    @SuppressWarnings("unchecked")
    public synchronized void forEach(Consumer<? super T> action) {
        for (Object object : objects) {
            if (object != null) action.accept((T) object);
        }
    }

    public synchronized void clear() {
        objects = new Object[INITIAL_CAPACITY];
        generated = new boolean[INITIAL_CAPACITY];
        freedCount = 0;
        next = 1;
    }
}
