package com.gtnewhorizons.angelica.vulkan.resource;

import org.lwjgl.vulkan.VK10;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class VkFormatNames {

    private static final Pattern COMPONENT = Pattern.compile("([RGBAEXDS])(\\d+)");
    private static final Map<Integer, String> NAMES = new HashMap<>();

    static {
        for (Field field : VK10.class.getFields()) {
            final String name = field.getName();
            if (!name.startsWith("VK_FORMAT_") || name.startsWith("VK_FORMAT_FEATURE_")) continue;
            try {
                NAMES.put(field.getInt(null), name.substring("VK_FORMAT_".length()));
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
    }

    record Component(char letter, int bits) {}

    private VkFormatNames() {}

    static String of(int vkFormat) {
        return NAMES.get(vkFormat);
    }

    static List<Component> components(int vkFormat) {
        final List<Component> components = new ArrayList<>();
        final Matcher matcher = COMPONENT.matcher(of(vkFormat).replaceAll("_(UNORM|SNORM|UINT|SINT|SFLOAT|UFLOAT|SRGB|USCALED|SSCALED|PACK\\d+)", ""));
        while (matcher.find()) {
            components.add(new Component(matcher.group(1).charAt(0), Integer.parseInt(matcher.group(2))));
        }
        return components;
    }

    static int bytes(int vkFormat) {
        return components(vkFormat).stream().mapToInt(Component::bits).sum() / 8;
    }

    static String numericSuffix(int vkFormat) {
        final Matcher matcher = Pattern.compile("_(UNORM|SNORM|UINT|SINT|SFLOAT|UFLOAT|SRGB|USCALED|SSCALED)").matcher(of(vkFormat));
        String last = null;
        while (matcher.find()) {
            last = matcher.group(1);
        }
        return last;
    }
}
