package com.gtnewhorizons.angelica.glsm.shader;

import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Map;

public final class UniformDefaults {

    private UniformDefaults() {}

    public static @Nullable String mergeOrConflict(Map<String, int[]> merged, Map<String, int[]> stage) {
        for (Map.Entry<String, int[]> e : stage.entrySet()) {
            if (e.getValue().length == 0) continue;
            final int[] other = merged.putIfAbsent(e.getKey(), e.getValue());
            if (other != null && !Arrays.equals(other, e.getValue())) return "Initializers for uniform '" + GlslVulkanPreprocess.sourceName(e.getKey()) + "' have differing values";
        }
        return null;
    }

    public static void warnNotEvaluated(Logger log, int shader, Map<String, int[]> defaults) {
        for (Map.Entry<String, int[]> e : defaults.entrySet()) {
            if (e.getValue().length == 0) log.warn("Shader {}: uniform '{}' starts at 0, its initializer cannot be evaluated", shader, GlslVulkanPreprocess.sourceName(e.getKey()));
        }
    }
}
