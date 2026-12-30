package com.gtnewhorizons.angelica.vulkan.device;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

public record DisabledPaths(Set<DeviceExt> extensions, Set<DeviceFeature> features, boolean rebar, boolean allOptional) {

    public static DisabledPaths parse(String property, Consumer<String> warn) {
        final Set<DeviceExt> extensions = EnumSet.noneOf(DeviceExt.class);
        final Set<DeviceFeature> features = EnumSet.noneOf(DeviceFeature.class);
        boolean rebar = false;
        boolean allOptional = false;
        for (String raw : property.split(",")) {
            final String token = raw.trim();
            switch (token.toLowerCase(Locale.ROOT)) {
                case "" -> {}
                case "rebar" -> rebar = true;
                case "all" -> allOptional = true;
                default -> {
                    final DeviceExt extension = DeviceExt.byToken(token);
                    final DeviceFeature feature = DeviceFeature.byToken(token);
                    if (extension == null && feature == null) {
                        warn.accept("angelica.vulkan.disableExtension: unknown name '" + token + "'; expected a device extension, a device feature, rebar or all");
                    } else if (extension != null && isOptional(extension)) {
                        extensions.add(extension);
                    } else if (feature != null && !feature.mandatory()) {
                        features.add(feature);
                    } else {
                        warn.accept("angelica.vulkan.disableExtension: " + token + " is required and stays on");
                    }
                }
            }
        }
        return new DisabledPaths(extensions, features, rebar, allOptional);
    }

    private static boolean isOptional(DeviceExt extension) {
        return switch (extension.use()) {
            case OPTIONAL, WINDOW_OPTIONAL -> true;
            case WINDOW_REQUIRED, ENABLE_IF_LISTED -> false;
        };
    }

    boolean disables(DeviceExt extension) {
        return allOptional || extensions.contains(extension);
    }

    boolean disables(DeviceFeature feature) {
        return features.contains(feature) || feature.tier() == DeviceFeature.Tier.OPTIONAL && (allOptional || feature.extension() != null && extensions.contains(feature.extension()));
    }
}
