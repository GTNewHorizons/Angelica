package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.config.SystemProperties;

public final class BackendOptions {

    public enum Choice {
        OPENGL,
        SDL_GPU,
        VULKAN
    }

    private static Choice configBackend = Choice.OPENGL;
    private static String configDriver = "";
    private static int configGlVersion;
    private static boolean configPrecisePosition = true;
    private static MacVulkanDriver.Driver configMacVulkanDriver;
    private static int configMetalVersion = 23;
    private static boolean configMetalPresenter;

    private BackendOptions() {}

    public static void latch(Choice backend, String driver, MacVulkanDriver.Driver macVulkanDriver, int metalVersion, int glVersion, boolean precisePosition, boolean metalPresenter) {
        configBackend = backend;
        configDriver = driver;
        configMacVulkanDriver = macVulkanDriver;
        configMetalVersion = metalVersion;
        configGlVersion = glVersion;
        configPrecisePosition = precisePosition;
        configMetalPresenter = metalPresenter;
    }

    public static boolean sdlGpuRequested() {
        return sdlGpuRequested(SystemProperties.SDL_GPU_OVERRIDE, SystemProperties.VULKAN_OVERRIDE, configBackend);
    }

    public static boolean sdlGpuRequested(Boolean sdlGpuFlag, Boolean vulkanFlag, Choice config) {
        return sdlGpuFlag != null ? sdlGpuFlag : config != Choice.OPENGL || vulkanRequested(vulkanFlag, config);
    }

    public static boolean vulkanRequested() {
        return vulkanRequested(SystemProperties.VULKAN_OVERRIDE, configBackend);
    }

    public static boolean vulkanRequested(Boolean vulkanFlag, Choice config) {
        return vulkanFlag != null ? vulkanFlag : config == Choice.VULKAN;
    }

    public static String sdlGpuDriver() {
        return sdlGpuDriver(configDriver);
    }

    public static String sdlGpuDriver(String driver) {
        return SystemProperties.SDL_GPU_DRIVER_OVERRIDE != null ? SystemProperties.SDL_GPU_DRIVER_OVERRIDE : driver;
    }

    public static Choice configBackend() {
        return configBackend;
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

    public static boolean metalPresenter() {
        return configMetalPresenter;
    }

    public static int metalVersion() {
        return configMetalVersion;
    }

    public static boolean precisePosition() {
        return configPrecisePosition;
    }
}
