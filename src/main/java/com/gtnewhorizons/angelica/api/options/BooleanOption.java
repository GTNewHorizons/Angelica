package com.gtnewhorizons.angelica.api.options;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class BooleanOption {

    private final String modId;
    private final String nameKey;
    private final String tooltipKey;
    private final BooleanSupplier getter;
    private final Consumer<Boolean> setter;
    private final Runnable save;

    private BooleanOption(Builder builder) {
        this.modId = builder.modId;
        this.nameKey = builder.nameKey;
        this.tooltipKey = builder.tooltipKey;
        this.getter = builder.getter;
        this.setter = builder.setter;
        this.save = builder.save;
    }

    public String getModId() {
        return this.modId;
    }

    public String getNameKey() {
        return this.nameKey;
    }

    public String getTooltipKey() {
        return this.tooltipKey;
    }

    public boolean getValue() {
        return this.getter.getAsBoolean();
    }

    public void setValue(boolean value) {
        this.setter.accept(value);
    }

    public Runnable getSave() {
        return this.save;
    }

    public static final class Builder {

        private final String modId;
        private final String nameKey;
        private String tooltipKey;
        private BooleanSupplier getter;
        private Consumer<Boolean> setter;
        private Runnable save = () -> {};

        Builder(String modId, String nameKey) {
            this.modId = modId;
            this.nameKey = nameKey;
        }

        public Builder tooltip(String tooltipKey) {
            this.tooltipKey = Objects.requireNonNull(tooltipKey, "tooltipKey");
            return this;
        }

        public Builder binding(BooleanSupplier getter, Consumer<Boolean> setter) {
            this.getter = Objects.requireNonNull(getter, "getter");
            this.setter = Objects.requireNonNull(setter, "setter");
            return this;
        }

        public Builder onSave(Runnable save) {
            this.save = Objects.requireNonNull(save, "save");
            return this;
        }

        public BooleanOption register() {
            Objects.requireNonNull(this.getter, "binding must be set before register()");
            Objects.requireNonNull(this.tooltipKey, "tooltip must be set before register()");
            BooleanOption option = new BooleanOption(this);
            VideoSettings.register(option);
            return option;
        }
    }
}
