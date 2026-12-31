package com.gtnewhorizons.angelica.vulkan.device;

import lombok.Getter;
import lombok.experimental.Accessors;

@Accessors(fluent = true)
@Getter
public final class VulkanException extends RuntimeException {

    private final int result;

    public VulkanException(String what, int result) {
        super(what + " failed: " + Vk.describe(result));
        this.result = result;
    }
}
