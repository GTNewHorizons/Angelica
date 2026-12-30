package com.gtnewhorizons.angelica.vulkan.debug;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

public final class RepeatLimit {

    public static final int REPEATS = 10;
    private static final int KINDS = 256;

    private final Int2IntOpenHashMap errors = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap others = new Int2IntOpenHashMap();

    public synchronized int count(boolean error, int id, String text) {
        final Int2IntOpenHashMap seen = error ? errors : others;
        int kind = id != 0 ? id : text.hashCode();
        if (seen.size() >= KINDS && !seen.containsKey(kind)) kind = 0;
        final int count = seen.addTo(kind, 1) + 1;
        if (count <= REPEATS) return count;
        seen.put(kind, REPEATS);
        return 0;
    }

    public static String suffix(int count) {
        return count == REPEATS ? " (further ones are not logged)" : "";
    }
}
