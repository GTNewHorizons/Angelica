package com.gtnewhorizons.angelica.vulkan.descriptor;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.Arrays;

@Accessors(fluent = true)
final class SetCache {

    private static final int INITIAL_ENTRIES = 64;
    private static final int NONE = -1;

    private final Long2IntOpenHashMap heads = new Long2IntOpenHashMap();
    private long[] serials = new long[INITIAL_ENTRIES];
    private long[] sets = new long[INITIAL_ENTRIES];
    private int[] starts = new int[INITIAL_ENTRIES];
    private int[] lengths = new int[INITIAL_ENTRIES];
    private int[] chain = new int[INITIAL_ENTRIES];
    private int[] foundNext = new int[INITIAL_ENTRIES];
    private long[] arena = new long[INITIAL_ENTRIES * 8];
    private int arenaUsed;
    @Getter(AccessLevel.PACKAGE) private int size;
    private int last;

    SetCache() {
        heads.defaultReturnValue(NONE);
    }

    long get(long serial, long[] words, int length) {
        if (size == 0) return 0L;
        int found = foundNext[last];
        if (!holds(found, serial, words, length)) {
            found = heads.get(hash(serial, words, length));
            while (found != NONE && !holds(found, serial, words, length)) {
                found = chain[found];
            }
            if (found == NONE) return 0L;
            foundNext[last] = found;
        }
        last = found;
        return sets[found];
    }

    private boolean holds(int i, long serial, long[] words, int length) {
        return serials[i] == serial && Arrays.equals(arena, starts[i], starts[i] + lengths[i], words, 0, length);
    }

    void put(long serial, long[] words, int length, long set) {
        if (size == sets.length) {
            serials = Arrays.copyOf(serials, size * 2);
            sets = Arrays.copyOf(sets, size * 2);
            starts = Arrays.copyOf(starts, size * 2);
            lengths = Arrays.copyOf(lengths, size * 2);
            chain = Arrays.copyOf(chain, size * 2);
            foundNext = Arrays.copyOf(foundNext, size * 2);
        }
        if (arenaUsed + length > arena.length) arena = Arrays.copyOf(arena, Math.max(arena.length * 2, arenaUsed + length));
        System.arraycopy(words, 0, arena, arenaUsed, length);
        serials[size] = serial;
        sets[size] = set;
        starts[size] = arenaUsed;
        lengths[size] = length;
        chain[size] = heads.put(hash(serial, words, length), size);
        foundNext[last] = size;
        foundNext[size] = 0;
        last = size;
        arenaUsed += length;
        size++;
    }

    void clear() {
        heads.clear();
        arenaUsed = 0;
        size = 0;
        last = 0;
    }

    private static long hash(long serial, long[] words, int length) {
        long h = HashCommon.mix(serial);
        for (int i = 0; i < length; i++) {
            h = HashCommon.mix(h ^ words[i]);
        }
        return h;
    }
}
