package com.gtnewhorizons.angelica.spirv.link;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

public record BindingAssignment<M>(Int2IntOpenHashMap newSet, Int2IntOpenHashMap newBinding, M map) {}
