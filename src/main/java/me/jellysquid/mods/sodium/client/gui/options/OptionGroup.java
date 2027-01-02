package me.jellysquid.mods.sodium.client.gui.options;

import com.google.common.collect.ImmutableList;
import org.apache.commons.lang3.Validate;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

public class OptionGroup {
    private final @Nullable String title;
    private final ImmutableList<Option<?>> options;

    private OptionGroup(@Nullable String title, ImmutableList<Option<?>> options) {
        this.title = title;
        this.options = options;
    }

    public static Builder createBuilder() {
        return new Builder();
    }

    public @Nullable String getTitle() {
        return this.title;
    }

    public ImmutableList<Option<?>> getOptions() {
        return this.options;
    }

    public static class Builder {
        private final List<Option<?>> options = new ArrayList<>();
        private @Nullable String title;

        public Builder setTitle(@Nullable String title) {
            this.title = title;

            return this;
        }

        public Builder add(Option<?> option) {
            this.options.add(option);

            return this;
        }

        public Builder add(Option<?> option, boolean isVisible){
            if (isVisible) return add(option);

            return this;
        }

        public OptionGroup build() {
            Validate.notEmpty(this.options, "At least one option must be specified");

            return new OptionGroup(this.title, ImmutableList.copyOf(this.options));
        }
    }
}
