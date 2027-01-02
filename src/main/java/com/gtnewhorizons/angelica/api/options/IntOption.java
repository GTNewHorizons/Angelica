package com.gtnewhorizons.angelica.api.options;

import lombok.Getter;

import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

public final class IntOption extends ModOption {

    @Getter private int min;
    @Getter private int max;
    private IntFunction<String> valueText = String::valueOf;
    private IntSupplier getter;
    private IntConsumer setter;

    private IntOption(String modId, String nameKey) {
        super(modId, nameKey);
    }

    public String formatValue(int value) {
        return this.valueText.apply(value);
    }

    public int getValue() {
        return this.getter.getAsInt();
    }

    public void setValue(int value) {
        this.setter.accept(value);
    }

    public static final class Builder {

        private final IntOption option;

        Builder(String modId, String nameKey) {
            this.option = new IntOption(modId, nameKey);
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

        public Builder range(int min, int max) {
            this.option.min = min;
            this.option.max = max;
            return this;
        }

        public Builder valueText(IntFunction<String> valueText) {
            this.option.valueText = valueText;
            return this;
        }

        public Builder tooltip(String tooltipKey) {
            this.option.tooltipKey = tooltipKey;
            return this;
        }

        public Builder binding(IntSupplier getter, IntConsumer setter) {
            this.option.getter = getter;
            this.option.setter = setter;
            return this;
        }

        public Builder onSave(Runnable save) {
            this.option.save = save;
            return this;
        }

        public IntOption register() {
            Objects.requireNonNull(this.option.getter, "binding must be set before register()");
            if (this.option.min >= this.option.max) throw new IllegalStateException("range must be set before register()");
            VideoSettings.register(this.option);
            return this.option;
        }
    }
}
