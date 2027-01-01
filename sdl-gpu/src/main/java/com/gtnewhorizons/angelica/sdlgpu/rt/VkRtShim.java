package com.gtnewhorizons.angelica.sdlgpu.rt;

import org.lwjgl.system.APIUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.SharedLibrary;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

final class VkRtShim {
    static final int STATUS_ON = 1;

    private static final int ABI_VERSION = 1;
    private static final boolean WINDOWS = Platform.get() == Platform.WINDOWS;
    private static final String LIB_NAME = WINDOWS ? "angelica_vkrt.dll" : "libangelica_vkrt.so";
    private static final String RESOURCE = "/natives/vkrt/" + (WINDOWS ? "windows-x64/" : "linux-x64/") + LIB_NAME;
    private static final String DIR = System.getProperty("angelica.vkrt.dir", "angelica" + File.separator + "natives" + File.separator + "vkrt");

    private static SharedLibrary library; // never unloaded: SDL keeps calling into it
    private static long fnEnable;
    private static long fnInfo;
    private static long fnLock;
    private static long fnUnlock;

    record Info(long devicesSeen, int status, long instance, long physicalDevice, long device, int queueFamily, int queueCount) {}

    private VkRtShim() {}

    static boolean supported() {
        return (WINDOWS || Platform.get() == Platform.LINUX) && Platform.getArchitecture() == Platform.Architecture.X64;
    }

    static String load(long realGetInstanceProcAddr) throws IOException {
        if (realGetInstanceProcAddr == 0) throw new IllegalStateException("the Vulkan loader has no vkGetInstanceProcAddr");
        final String path = extract().getAbsolutePath();
        final SharedLibrary lib = APIUtil.apiCreateLibrary(path);
        final long init = lib.getFunctionAddress("angelica_vkrt_init");
        fnEnable = lib.getFunctionAddress("angelica_vkrt_enable");
        fnInfo = lib.getFunctionAddress("angelica_vkrt_info");
        fnLock = lib.getFunctionAddress("angelica_vkrt_lock");
        fnUnlock = lib.getFunctionAddress("angelica_vkrt_unlock");
        if (init == 0 || fnEnable == 0 || fnInfo == 0 || fnLock == 0 || fnUnlock == 0) throw new IllegalStateException(path + " is not the Angelica Vulkan shim");
        library = lib;
        final long abi = read(0);
        if (abi != ABI_VERSION) throw new IllegalStateException(path + " has ABI " + abi + ", expected " + ABI_VERSION);
        JNI.invokePV(realGetInstanceProcAddr, init);
        return path;
    }

    private static File extract() throws IOException {
        final byte[] lib;
        try (InputStream in = VkRtShim.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IOException("this jar was built without the Vulkan shim (no C compiler during the build?)");
            final ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 15);
            final byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            lib = out.toByteArray();
        }
        final File dir = new File(DIR);
        final File target = new File(dir, LIB_NAME);
        if (!target.isFile() || target.length() != lib.length || !Arrays.equals(Files.readAllBytes(target.toPath()), lib)) {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
            final File tmp = File.createTempFile("angelica_vkrt", null, dir);
            Files.write(tmp.toPath(), lib);
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    static void setEnabled(boolean enabled) {
        JNI.invokeV(enabled ? 1 : 0, fnEnable);
    }

    static long devicesSeen() {
        return read(1);
    }

    static Info info() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.callocLong(8);
            JNI.invokePV(MemoryUtil.memAddress(out), fnInfo);
            return new Info(out.get(1), (int) out.get(2), out.get(3), out.get(4), out.get(5), (int) out.get(6), (int) out.get(7));
        }
    }

    private static long read(int slot) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.callocLong(8);
            JNI.invokePV(MemoryUtil.memAddress(out), fnInfo);
            return out.get(slot);
        }
    }

    static void lock() {
        JNI.invokeV(fnLock);
    }

    static void unlock() {
        JNI.invokeV(fnUnlock);
    }

    static String describe(int status) {
        return switch (status) {
            case 0 -> "no device went through the shim";
            case STATUS_ON -> "ray queries enabled";
            case 2 -> "switched off";
            case 3 -> "the Vulkan instance is older than 1.1";
            case 4 -> "the GPU lacks VK_KHR_acceleration_structure, VK_KHR_ray_query or VK_KHR_deferred_host_operations";
            case 5 -> "the device was not created with bufferDeviceAddress";
            case 6 -> "the GPU does not support the accelerationStructure and rayQuery features";
            case 7 -> "the driver refused the device with the ray query extensions";
            default -> "shim status " + status;
        };
    }
}
