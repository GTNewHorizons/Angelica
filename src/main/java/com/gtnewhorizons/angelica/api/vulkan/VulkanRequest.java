package com.gtnewhorizons.angelica.api.vulkan;

import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequests;
import com.gtnewhorizons.angelica.glsm.backend.NativeAccess;
import org.jetbrains.annotations.Nullable;

/** Asks for Vulkan extensions and features. Create and submit it in the injectData method of a coremod. */
public final class VulkanRequest {

    private final DeviceRequest request;
    private boolean submitted;
    private VulkanAccess access;

    public VulkanRequest(String mod) {
        this.request = new DeviceRequest(mod);
    }

    public VulkanRequest extension(String name) {
        open().extensions.add(name);
        return this;
    }

    /**
     * Asks for one field of a feature struct, with the constants of LWJGL's struct class. A class that uses them needs Lwjgl3Aware
     * and must only be loaded if LWJGL's Vulkan bindings are present. Features of Vulkan 1.1 to 1.3 need the structs of these versions.
     */
    public VulkanRequest feature(int structType, int structSize, int offset) {
        open().features.add(new DeviceRequest.Feature(structType, structSize, offset));
        return this;
    }

    /** Lets shader packs and GL programs use a SPIR-V capability. */
    public VulkanRequest shaderCapability(int spirvCapability) {
        open().shaderCapabilities.add(spirvCapability);
        return this;
    }

    public VulkanRequest submit() {
        DeviceRequests.submit(open());
        submitted = true;
        return this;
    }

    /** Returns null until the renderer has started, after its shutdown, and if the request was refused. */
    public synchronized @Nullable VulkanAccess access() {
        final NativeAccess granted = request.access;
        if (granted != null && access == null) access = new VulkanAccess(granted);
        return granted == null ? null : access;
    }

    /** Returns why the request was refused, or null if it was granted. */
    public @Nullable String problem() {
        return request.problem;
    }

    private DeviceRequest open() {
        if (submitted) throw new IllegalStateException(request.mod + " changed its Vulkan request after submit()");
        return request;
    }
}
