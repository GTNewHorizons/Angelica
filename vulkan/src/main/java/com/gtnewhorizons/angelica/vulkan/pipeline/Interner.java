package com.gtnewhorizons.angelica.vulkan.pipeline;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

final class Interner<K, V> {

    private final Map<K, V> values = new HashMap<>();

    synchronized V intern(K key, IntFunction<V> create) {
        V value = values.get(key);
        if (value == null) {
            value = create.apply(values.size() + 1);
            values.put(key, value);
        }
        return value;
    }
}
