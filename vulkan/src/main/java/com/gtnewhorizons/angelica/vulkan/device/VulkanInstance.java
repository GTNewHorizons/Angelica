package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.config.SystemProperties;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLVulkan;
import org.lwjgl.system.Configuration;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.EXTDebugUtils;
import org.lwjgl.vulkan.EXTLayerSettings;
import org.lwjgl.vulkan.EXTSurfaceMaintenance1;
import org.lwjgl.vulkan.KHRGetSurfaceCapabilities2;
import org.lwjgl.vulkan.KHRPortabilityEnumeration;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkLayerSettingEXT;
import org.lwjgl.vulkan.VkLayerSettingsCreateInfoEXT;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Accessors(fluent = true)
public final class VulkanInstance {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final String KHRONOS_VALIDATION = "VK_LAYER_KHRONOS_validation";
    private static final String VALIDATE_SYNC = "validate_sync";
    private static final String SYNC_SHADER_ACCESSES = "syncval_shader_accesses_heuristic";
    private static final String GET_INSTANCE_PROC_ADDR = "vkGetInstanceProcAddr";
    private static final String MOLTENVK_LAYER = "MoltenVK";
    private static final String MOLTENVK_SYNCHRONOUS_SUBMITS = "MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS";

    public enum Loader {
        SDL,
        SYSTEM
    }

    record Extensions(Set<String> names, int createFlags) {}

    private final Loader loader;
    @Getter private final VkInstance handle;
    private final DebugMessenger messenger;
    private final Set<String> extensions;
    private final boolean validation;

    private VulkanInstance(Loader loader, VkInstance handle, DebugMessenger messenger, Set<String> extensions, boolean validation) {
        this.loader = loader;
        this.handle = handle;
        this.messenger = messenger;
        this.extensions = extensions;
        this.validation = validation;
    }

    public boolean hasSurface() {
        return extensions.contains(KHRSurface.VK_KHR_SURFACE_EXTENSION_NAME);
    }

    public boolean hasSurfaceMaintenance1() {
        return extensions.contains(EXTSurfaceMaintenance1.VK_EXT_SURFACE_MAINTENANCE_1_EXTENSION_NAME);
    }

    public boolean debugUtils() {
        return extensions.contains(EXTDebugUtils.VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
    }

    public boolean validationActive() {
        return validation;
    }

    public long errors() {
        return DebugMessenger.errors();
    }

    public static VulkanInstance create(Loader loader) {
        loadLoader(loader);
        try {
            return createInstance(loader);
        } catch (Throwable t) {
            unloadLoader(loader);
            throw t;
        }
    }

    public void destroy() {
        if (messenger != null) messenger.detach();
        VK10.vkDestroyInstance(handle, null);
        if (messenger != null) messenger.free();
        unloadLoader(loader);
    }

    private static void loadLoader(Loader loader) {
        Configuration.VULKAN_EXPLICIT_INIT.set(true);
        MacVulkanLoader.apply(loader);
        if (loader == Loader.SYSTEM) {
            try {
                VK.create();
            } catch (UnsatisfiedLinkError e) {
                throw noLoader(e.getMessage());
            } catch (IllegalArgumentException e) {
                throw unusableLoader(e);
            }
            return;
        }
        if (!SDLVulkan.SDL_Vulkan_LoadLibrary((CharSequence) null)) {
            throw noLoader("SDL_Vulkan_LoadLibrary failed: " + SDLError.SDL_GetError());
        }
        boolean loaded = false;
        try {
            final long getInstanceProcAddr = SDLVulkan.SDL_Vulkan_GetVkGetInstanceProcAddr();
            if (getInstanceProcAddr == MemoryUtil.NULL) {
                throw noLoader("SDL_Vulkan_GetVkGetInstanceProcAddr failed: " + SDLError.SDL_GetError());
            }
            try {
                VK.create(instanceProcAddrProvider(getInstanceProcAddr));
            } catch (IllegalArgumentException e) {
                throw unusableLoader(e);
            }
            VkAllocationCallbacks.createSafe(MemoryUtil.NULL);
            loaded = true;
        } finally {
            if (!loaded) SDLVulkan.SDL_Vulkan_UnloadLibrary();
        }
    }

    private static VulkanUnavailableException unusableLoader(IllegalArgumentException cause) {
        // LWJGL keeps a rejected provider
        VK.destroy();
        return noLoader(cause.getMessage());
    }

    private static VulkanUnavailableException noLoader(String detail) {
        return new VulkanUnavailableException("the Vulkan loader cannot be used: " + detail);
    }

    static FunctionProvider instanceProcAddrProvider(long getInstanceProcAddr) {
        return name -> GET_INSTANCE_PROC_ADDR.equals(MemoryUtil.memASCII(MemoryUtil.memAddress(name))) ? getInstanceProcAddr : MemoryUtil.NULL;
    }

    private static void unloadLoader(Loader loader) {
        VK.destroy();
        if (loader == Loader.SDL) SDLVulkan.SDL_Vulkan_UnloadLibrary();
    }

    static Extensions chooseExtensions(Set<String> available, Collection<String> window) {
        final Set<String> enable = new LinkedHashSet<>(window);
        for (String required : enable) {
            if (!available.contains(required)) throw new VulkanUnavailableException("the Vulkan loader lacks " + required + ", which the window needs");
        }
        addIfAvailable(enable, available, EXTDebugUtils.VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
        if (enable.contains(KHRSurface.VK_KHR_SURFACE_EXTENSION_NAME) && addIfAvailable(enable, available, KHRGetSurfaceCapabilities2.VK_KHR_GET_SURFACE_CAPABILITIES_2_EXTENSION_NAME)) {
            addIfAvailable(enable, available, EXTSurfaceMaintenance1.VK_EXT_SURFACE_MAINTENANCE_1_EXTENSION_NAME);
        }
        addIfAvailable(enable, available, EXTLayerSettings.VK_EXT_LAYER_SETTINGS_EXTENSION_NAME);
        final boolean portability = addIfAvailable(enable, available, KHRPortabilityEnumeration.VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME);
        return new Extensions(enable, portability ? KHRPortabilityEnumeration.VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR : 0);
    }

    private static VkLayerSettingsCreateInfoEXT layerSettings(MemoryStack stack, boolean syncValidation) {
        final VkLayerSettingEXT.Buffer settings = VkLayerSettingEXT.calloc(3, stack);
        // Otherwise a MoltenVK present blit blocks every submitting thread
        setting(stack, settings.get(), MOLTENVK_LAYER, MOLTENVK_SYNCHRONOUS_SUBMITS, false);
        if (syncValidation) {
            setting(stack, settings.get(), KHRONOS_VALIDATION, VALIDATE_SYNC, true);
            setting(stack, settings.get(), KHRONOS_VALIDATION, SYNC_SHADER_ACCESSES, true);
        }
        return VkLayerSettingsCreateInfoEXT.calloc(stack).sType$Default().pSettings(settings.flip());
    }

    private static void setting(MemoryStack stack, VkLayerSettingEXT setting, String layer, String name, boolean value) {
        setting.pLayerName(stack.UTF8(layer)).pSettingName(stack.UTF8(name)).type(EXTLayerSettings.VK_LAYER_SETTING_TYPE_BOOL32_EXT).valueCount(1).pValues(stack.malloc(Integer.BYTES, Integer.BYTES).putInt(0, value ? VK10.VK_TRUE : VK10.VK_FALSE));
    }

    private static boolean addIfAvailable(Set<String> enable, Set<String> available, String name) {
        if (!available.contains(name)) return false;
        enable.add(name);
        return true;
    }

    private static VulkanInstance createInstance(Loader loader) {
        final int loaderVersion = VK.getInstanceVersionSupported();
        if (!ApiVersion.atLeast(loaderVersion, VK12.VK_API_VERSION_1_2)) {
            throw new VulkanUnavailableException("the Vulkan loader supports instance version " + ApiVersion.format(loaderVersion) + "; 1.2 is required");
        }
        final Extensions chosen = chooseExtensions(ExtensionNames.ofInstance(), windowExtensions(loader));
        final Set<String> enable = chosen.names();

        boolean validation = false;
        boolean syncValidation = false;
        if (SystemProperties.VULKAN_DEBUG) {
            validation = ExtensionNames.layers().contains(KHRONOS_VALIDATION);
            if (!validation) {
                LOG.warn("angelica.vulkan.debug is set but {} is not installed; continuing without validation", KHRONOS_VALIDATION);
            } else {
                syncValidation = addIfAvailable(enable, ExtensionNames.ofLayer(KHRONOS_VALIDATION), EXTLayerSettings.VK_EXT_LAYER_SETTINGS_EXTENSION_NAME);
                if (!syncValidation) {
                    LOG.warn("the validation layer has no {}; continuing without synchronization validation", EXTLayerSettings.VK_EXT_LAYER_SETTINGS_EXTENSION_NAME);
                }
            }
        }

        final boolean useMessenger = SystemProperties.VULKAN_DEBUG && enable.contains(EXTDebugUtils.VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
        final DebugMessenger messenger = useMessenger ? new DebugMessenger() : null;
        VkInstance handle = null;
        boolean created = false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkApplicationInfo app = VkApplicationInfo.calloc(stack)
                .sType$Default()
                .pApplicationName(stack.UTF8("Minecraft"))
                .applicationVersion(VK10.VK_MAKE_API_VERSION(0, 1, 7, 10))
                .pEngineName(stack.UTF8("Angelica"))
                .engineVersion(VK10.VK_MAKE_API_VERSION(0, 1, 0, 0))
                .apiVersion(VK13.VK_API_VERSION_1_3);
            final VkInstanceCreateInfo info = VkInstanceCreateInfo.calloc(stack)
                .sType$Default()
                .flags(chosen.createFlags())
                .pApplicationInfo(app)
                .ppEnabledExtensionNames(ExtensionNames.utf8Array(stack, enable))
                .ppEnabledLayerNames(validation ? stack.pointers(stack.UTF8(KHRONOS_VALIDATION)) : null);
            if (messenger != null) info.pNext(messenger.createInfo(stack));
            if (enable.contains(EXTLayerSettings.VK_EXT_LAYER_SETTINGS_EXTENSION_NAME)) info.pNext(layerSettings(stack, syncValidation));

            final PointerBuffer pInstance = stack.mallocPointer(1);
            VulkanUnavailableException.checkDriver(VK10.vkCreateInstance(info, null, pInstance), "vkCreateInstance");
            handle = new VkInstance(pInstance.get(0), info);
            if (messenger != null) messenger.attach(handle);
            created = true;
        } finally {
            if (!created) {
                if (handle != null) VK10.vkDestroyInstance(handle, null);
                if (messenger != null) messenger.free();
            }
        }
        LOG.info("Vulkan instance: loader {} ({}), extensions [{}], validation {}{}", ApiVersion.format(loaderVersion), loader, String.join(", ", enable), validation && useMessenger, syncValidation ? " with synchronization" : "");
        return new VulkanInstance(loader, handle, messenger, enable, validation && useMessenger);
    }

    private static List<String> windowExtensions(Loader loader) {
        if (loader == Loader.SYSTEM) return List.of();
        final PointerBuffer names = SDLVulkan.SDL_Vulkan_GetInstanceExtensions();
        if (names == null) throw noLoader("SDL_Vulkan_GetInstanceExtensions failed: " + SDLError.SDL_GetError());
        final List<String> out = new ArrayList<>(names.remaining());
        for (int i = names.position(); i < names.limit(); i++) {
            out.add(MemoryUtil.memUTF8(names.get(i)));
        }
        return out;
    }
}
