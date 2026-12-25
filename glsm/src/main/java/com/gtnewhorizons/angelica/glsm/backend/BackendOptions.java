package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.config.SystemProperties;

public final class BackendOptions {

    private static boolean configSdlGpu;
    private static String configDriver = "";
    private static int configGlVersion;
    private static boolean configPrecisePosition = true;
    private static MacVulkanDriver.Driver configMacVulkanDriver;
    private static int configMetalVersion = 23;

    private BackendOptions() {}

    public static void latch(boolean sdlGpu, String driver, MacVulkanDriver.Driver macVulkanDriver, int metalVersion, int glVersion, boolean precisePosition) {
        configSdlGpu = sdlGpu;
        configDriver = driver;
        configMacVulkanDriver = macVulkanDriver;
        configMetalVersion = metalVersion;
        configGlVersion = glVersion;
        configPrecisePosition = precisePosition;
    }

    public static boolean sdlGpuRequested() {
        return SystemProperties.SDL_GPU_OVERRIDE != null ? SystemProperties.SDL_GPU_OVERRIDE : configSdlGpu;
    }

    public static String sdlGpuDriver() {
        return sdlGpuDriver(configDriver);
    }

    public static String sdlGpuDriver(String driver) {
        return SystemProperties.SDL_GPU_DRIVER_OVERRIDE != null ? SystemProperties.SDL_GPU_DRIVER_OVERRIDE : driver;
    }

    public static boolean configSdlGpu() {
        return configSdlGpu;
    }

    public static String configDriver() {
        return configDriver;
    }

    public static int configGlVersion() {
        return configGlVersion;
    }

    public static MacVulkanDriver.Driver configMacVulkanDriver() {
        return configMacVulkanDriver;
    }

    public static int metalVersion() {
        return configMetalVersion;
    }

    public static boolean precisePosition() {
        return configPrecisePosition;
    }
}
