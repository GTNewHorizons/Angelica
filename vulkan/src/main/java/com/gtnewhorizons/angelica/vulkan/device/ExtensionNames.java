package com.gtnewhorizons.angelica.vulkan.device;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.NativeResource;
import org.lwjgl.system.Struct;
import org.lwjgl.system.StructBuffer;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkLayerProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;

import java.nio.IntBuffer;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;

final class ExtensionNames {

    private interface Enumeration<B> {
        int enumerate(IntBuffer count, B out);
    }

    private ExtensionNames() {}

    static Set<String> ofInstance() {
        return extensions("vkEnumerateInstanceExtensionProperties", (count, out) -> VK10.vkEnumerateInstanceExtensionProperties((CharSequence) null, count, out));
    }

    static Set<String> ofLayer(String layer) {
        return extensions("vkEnumerateInstanceExtensionProperties", (count, out) -> VK10.vkEnumerateInstanceExtensionProperties(layer, count, out));
    }

    static Set<String> ofDevice(VkPhysicalDevice device) {
        return extensions("vkEnumerateDeviceExtensionProperties", (count, out) -> VK10.vkEnumerateDeviceExtensionProperties(device, (CharSequence) null, count, out));
    }

    static Set<String> layers() {
        final Enumeration<VkLayerProperties.Buffer> layers = VK10::vkEnumerateInstanceLayerProperties;
        return read("vkEnumerateInstanceLayerProperties", layers, VkLayerProperties::malloc, VkLayerProperties::layerNameString);
    }

    static PointerBuffer utf8Array(MemoryStack stack, Collection<String> names) {
        final PointerBuffer out = stack.mallocPointer(names.size());
        for (String name : names) {
            out.put(stack.UTF8(name));
        }
        return out.flip();
    }

    private static Set<String> extensions(String what, Enumeration<VkExtensionProperties.Buffer> enumeration) {
        return read(what, enumeration, VkExtensionProperties::malloc, VkExtensionProperties::extensionNameString);
    }

    private static <T extends Struct<T>, B extends StructBuffer<T, B> & NativeResource> Set<String> read(String what, Enumeration<B> enumeration, IntFunction<B> malloc, Function<T, String> name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer count = stack.mallocInt(1);
            VulkanUnavailableException.checkDriver(enumeration.enumerate(count, null), what);
            final Set<String> out = new LinkedHashSet<>();
            if (count.get(0) == 0) return out;
            // Can be too large for the MemoryStack
            final B props = malloc.apply(count.get(0));
            try {
                VulkanUnavailableException.checkDriver(enumeration.enumerate(count, props), what);
                for (int i = 0; i < count.get(0); i++) {
                    out.add(name.apply(props.get(i)));
                }
            } finally {
                props.free();
            }
            return out;
        }
    }
}
