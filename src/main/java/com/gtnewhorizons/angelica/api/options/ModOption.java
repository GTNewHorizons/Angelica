package com.gtnewhorizons.angelica.api.options;

import lombok.Getter;

import java.util.Objects;

@Getter
public abstract sealed class ModOption permits BooleanOption, IntOption {

    private final String modId;
    private final String nameKey;
    String tooltipKey;
    Runnable save = () -> {};

    ModOption(String modId, String nameKey) {
        this.modId = Objects.requireNonNull(modId, "modId");
        this.nameKey = Objects.requireNonNull(nameKey, "nameKey");
    }
}
