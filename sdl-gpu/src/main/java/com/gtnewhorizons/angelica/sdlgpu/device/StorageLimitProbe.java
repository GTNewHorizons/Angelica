package com.gtnewhorizons.angelica.sdlgpu.device;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDLVulkan;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.macosx.MacOSXLibrary;
import org.lwjgl.system.macosx.ObjCRuntime;

import java.nio.IntBuffer;

final class StorageLimitProbe {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    static final long FALLBACK_BYTES = 1L << 27;

    private static final long D3D12_MAX_BUFFER_BYTES = 1L << 29;

    private static final int VK_SUCCESS = 0;
    private static final int VK_INCOMPLETE = 5;
    private static final int VK_ERROR_EXTENSION_NOT_PRESENT = -7;
    private static final int VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO = 1;
    private static final int VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR = 0x1;
    private static final int INSTANCE_CREATE_INFO_SIZE = 64;
    private static final int INSTANCE_CREATE_INFO_FLAGS = 16;
    private static final int INSTANCE_CREATE_INFO_EXTENSION_COUNT = 48;
    private static final int INSTANCE_CREATE_INFO_EXTENSION_NAMES = 56;
    private static final int PROPERTIES_SIZE = 824;
    private static final int PROPERTIES_DEVICE_NAME = 20;
    private static final int PROPERTIES_MAX_STORAGE_BUFFER_RANGE = 324;

    private StorageLimitProbe() {}

    static long probe(String driverName, String deviceName) {
        final long start = System.nanoTime();
        long limit = FALLBACK_BYTES;
        final long found = query(driverName, deviceName);
        if (found == 0) {
            LOG.warn("Storage buffer limit: no {} device named '{}'; using {} bytes", driverName, deviceName, FALLBACK_BYTES);
        } else if (found < FALLBACK_BYTES) {
            LOG.warn("Storage buffer limit: {} reports {} bytes, below Vulkan's minimum; using {}", deviceName, found, FALLBACK_BYTES);
        } else {
            limit = Math.min(found, Integer.MAX_VALUE);
        }
        LOG.info("Storage buffer limit: {} bytes (driver {}, probed in {} us)", limit, driverName, (System.nanoTime() - start) / 1000);
        return limit;
    }

    private static long query(String driverName, String deviceName) {
        if (Device.isVulkan(driverName)) return vulkan(deviceName);
        if (Device.isMetal(driverName)) return metal(deviceName);
        if (Device.isD3D12(driverName)) return D3D12_MAX_BUFFER_BYTES;
        return 0;
    }

    private static long vulkan(String deviceName) {
        final long getInstanceProcAddr = SDLVulkan.SDL_Vulkan_GetVkGetInstanceProcAddr();
        if (getInstanceProcAddr == 0) throw new IllegalStateException("SDL has no vkGetInstanceProcAddr");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long createInstance = proc(stack, getInstanceProcAddr, 0, "vkCreateInstance");
            final long createInfo = MemoryUtil.memAddress(stack.calloc(8, INSTANCE_CREATE_INFO_SIZE));
            MemoryUtil.memPutInt(createInfo, VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO);
            if (Platform.get() == Platform.MACOSX) {
                MemoryUtil.memPutInt(createInfo + INSTANCE_CREATE_INFO_FLAGS, VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR);
                MemoryUtil.memPutInt(createInfo + INSTANCE_CREATE_INFO_EXTENSION_COUNT, 1);
                MemoryUtil.memPutAddress(createInfo + INSTANCE_CREATE_INFO_EXTENSION_NAMES, MemoryUtil.memAddress(stack.pointers(stack.ASCII("VK_KHR_portability_enumeration"))));
            }
            final PointerBuffer pInstance = stack.mallocPointer(1);
            int created = JNI.invokePPPI(createInfo, 0, MemoryUtil.memAddress(pInstance), createInstance);

            if (created == VK_ERROR_EXTENSION_NOT_PRESENT) {
                MemoryUtil.memPutInt(createInfo + INSTANCE_CREATE_INFO_FLAGS, 0);
                MemoryUtil.memPutInt(createInfo + INSTANCE_CREATE_INFO_EXTENSION_COUNT, 0);
                created = JNI.invokePPPI(createInfo, 0, MemoryUtil.memAddress(pInstance), createInstance);
            }
            if (created != VK_SUCCESS) throw new IllegalStateException("vkCreateInstance returned " + created);
            final long instance = pInstance.get(0);
            final long destroyInstance = proc(stack, getInstanceProcAddr, instance, "vkDestroyInstance");
            try {
                return vulkanLimit(stack, getInstanceProcAddr, instance, deviceName);
            } finally {
                JNI.invokePPV(instance, 0, destroyInstance);
            }
        }
    }

    private static long vulkanLimit(MemoryStack stack, long getInstanceProcAddr, long instance, String deviceName) {
        final long enumerate = proc(stack, getInstanceProcAddr, instance, "vkEnumeratePhysicalDevices");
        final long getProperties = proc(stack, getInstanceProcAddr, instance, "vkGetPhysicalDeviceProperties");
        final IntBuffer pCount = stack.ints(16);
        final PointerBuffer devices = stack.mallocPointer(16);
        final int result = JNI.invokePPPI(instance, MemoryUtil.memAddress(pCount), MemoryUtil.memAddress(devices), enumerate);
        if (result != VK_SUCCESS && result != VK_INCOMPLETE) throw new IllegalStateException("vkEnumeratePhysicalDevices returned " + result);
        final long properties = MemoryUtil.memAddress(stack.calloc(8, PROPERTIES_SIZE));
        for (int i = 0; i < pCount.get(0); i++) {
            JNI.invokePPV(devices.get(i), properties, getProperties);
            if (MemoryUtil.memUTF8(properties + PROPERTIES_DEVICE_NAME).equals(deviceName)) return Integer.toUnsignedLong(MemoryUtil.memGetInt(properties + PROPERTIES_MAX_STORAGE_BUFFER_RANGE));
        }
        return 0;
    }

    private static long proc(MemoryStack stack, long getInstanceProcAddr, long instance, String name) {
        final long address = JNI.invokePPP(instance, MemoryUtil.memAddress(stack.ASCII(name)), getInstanceProcAddr);
        if (address == 0) throw new IllegalStateException(name + " not found");
        return address;
    }

    private static long metal(String deviceName) {
        final long msgSend = ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend");
        final long poolPush = ObjCRuntime.getLibrary().getFunctionAddress("objc_autoreleasePoolPush");
        final long poolPop = ObjCRuntime.getLibrary().getFunctionAddress("objc_autoreleasePoolPop");
        final long createDevice = MacOSXLibrary.getWithIdentifier("com.apple.Metal").getFunctionAddress("MTLCreateSystemDefaultDevice");
        if (msgSend == 0 || poolPush == 0 || poolPop == 0 || createDevice == 0) throw new IllegalStateException("Metal runtime functions not found");
        final long pool = JNI.invokeP(poolPush);
        try {
            final long device = JNI.invokeP(createDevice);
            if (device == 0) throw new IllegalStateException("MTLCreateSystemDefaultDevice returned nil");
            try {
                final long name = JNI.invokePPP(device, ObjCRuntime.sel_getUid("name"), msgSend);
                final long utf8 = JNI.invokePPP(name, ObjCRuntime.sel_getUid("UTF8String"), msgSend);
                return MemoryUtil.memUTF8(utf8).equals(deviceName) ? JNI.invokePPP(device, ObjCRuntime.sel_getUid("maxBufferLength"), msgSend) : 0;
            } finally {
                JNI.invokePPV(device, ObjCRuntime.sel_getUid("release"), msgSend);
            }
        } finally {
            JNI.invokePV(pool, poolPop);
        }
    }
}
