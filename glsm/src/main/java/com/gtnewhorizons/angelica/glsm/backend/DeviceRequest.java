package com.gtnewhorizons.angelica.glsm.backend;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class DeviceRequest {

    public static final int MAX_STRUCT_BYTES = 512;
    private static final int FIRST_FIELD = 16;

    public record Feature(int structType, int structSize, int offset) {}

    public final String mod;
    public final List<String> extensions = new ArrayList<>();
    public final List<Feature> features = new ArrayList<>();
    public final IntList shaderCapabilities = new IntArrayList();

    public volatile @Nullable NativeAccess access;
    public volatile @Nullable String problem = "Angelica does not run on Vulkan";

    public DeviceRequest(String mod) {
        this.mod = mod;
    }

    public @Nullable String mistake() {
        for (Feature f : features) {
            final boolean sized = f.structSize > FIRST_FIELD && f.structSize <= MAX_STRUCT_BYTES;
            if (!sized || f.offset < FIRST_FIELD || f.offset > f.structSize - Integer.BYTES || f.offset % Integer.BYTES != 0) return f + " does not name a field of a Vulkan feature struct";
        }
        return null;
    }
}
