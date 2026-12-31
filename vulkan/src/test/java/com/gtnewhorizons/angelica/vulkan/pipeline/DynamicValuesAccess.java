package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicValues.Group;

import java.util.ArrayList;
import java.util.List;

public final class DynamicValuesAccess {

    private DynamicValuesAccess() {}

    public static List<Integer> ints(DynamicValues v, String group) {
        final Group g = Group.valueOf(group);
        final List<Integer> values = new ArrayList<>();
        for (int i = 0; i < g.length; i++) {
            values.add(v.value(g, i));
        }
        return values;
    }

    public static List<Float> floats(DynamicValues v, String group) {
        return ints(v, group).stream().map(Float::intBitsToFloat).toList();
    }
}
