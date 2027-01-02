package com.gtnewhorizons.angelica.api.options;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class BooleanOption extends ModOption {

    private BooleanSupplier getter;
    private Consumer<Boolean> setter;

    private BooleanOption(String modId, String nameKey) {
        super(modId, nameKey);
    }

    public boolean getValue() {
        return this.getter.getAsBoolean();
    }

    public void setValue(boolean value) {
        this.setter.accept(value);
    }

    public static final class Builder {

        private final BooleanOption option;

        Builder(String modId, String nameKey) {
            this.option = new BooleanOption(modId, nameKey);
        }

        /** Shows the option on the mod's own page with this title. For mods with enough options to fill a page. */
        public Builder page(String titleKey) {
            this.option.pageKey = Objects.requireNonNull(titleKey, "titleKey");
            return this;
        }

        /** Shows the option under this header. On the Mods page, the header replaces the mod's name. */
        public Builder section(String titleKey) {
            this.option.sectionKey = Objects.requireNonNull(titleKey, "titleKey");
            return this;
        }

        public Builder tooltip(String tooltipKey) {
            this.option.tooltipKey = Objects.requireNonNull(tooltipKey, "tooltipKey");
            return this;
        }

        public Builder binding(BooleanSupplier getter, Consumer<Boolean> setter) {
            this.option.getter = Objects.requireNonNull(getter, "getter");
            this.option.setter = Objects.requireNonNull(setter, "setter");
            return this;
        }

        public Builder onSave(Runnable save) {
            this.option.save = Objects.requireNonNull(save, "save");
            return this;
        }

        public BooleanOption register() {
            Objects.requireNonNull(this.option.getter, "binding must be set before register()");
            VideoSettings.register(this.option);
            return this.option;
        }
    }
}
