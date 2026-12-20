package com.gtnewhorizons.angelica.spirv.reflect;

import java.util.List;

public record BlockReflection(int size, int binding, List<UboMember> members, boolean readOnly) {
    public static final BlockReflection EMPTY = new BlockReflection(0, -1, List.of(), false);

    public static BlockReflection[] emptyBlocks() {
        return new BlockReflection[] { EMPTY, EMPTY };
    }
}
