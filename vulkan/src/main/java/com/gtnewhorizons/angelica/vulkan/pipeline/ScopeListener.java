package com.gtnewhorizons.angelica.vulkan.pipeline;

public interface ScopeListener {

    void scopeBegun();

    void scopeEnding();

    void clearPassRecorded();

    void scopeEnded();
}
