package com.gtnewhorizons.angelica.vulkan.shader;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

@Accessors(fluent = true)
final class OnDemand<T> {

    @Getter(AccessLevel.PACKAGE) private volatile @Nullable T value;
    private boolean ended;

    synchronized T build(Supplier<T> builder) {
        if (ended) throw ProgramStages.relinkedOrDeleted();
        T built = value;
        if (built == null) value = built = builder.get();
        return built;
    }

    synchronized @Nullable T end() {
        ended = true;
        final T last = value;
        value = null;
        return last;
    }
}
