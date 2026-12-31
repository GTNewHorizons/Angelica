package com.gtnewhorizons.angelica.vulkan.sync;

final class Coalescer {

    private Coalescer() {}

    static void emit(TrackedImage image, SubresourceRange range, ImageUse[] from, ImageUse to, BarrierBatch batch) {
        emit(image, range, from, null, to, batch);
    }

    static void emit(TrackedImage image, SubresourceRange range, ImageUse[] from, ImageUse[] to, ImageUse sameTo, BarrierBatch batch) {
        for (int level = range.baseLevel(); level < range.endLevel(); level++) {
            int layer = range.baseLayer();
            while (layer < range.endLayer()) {
                final int i = image.index(level, layer);
                final ImageUse f = from[i];
                final ImageUse t = to == null ? sameTo : to[i];
                if (f == null || t == null) {
                    layer++;
                    continue;
                }
                int end = layer + 1;
                while (end < range.endLayer() && matches(image.index(level, end), from, to, sameTo, f, t)) {
                    end++;
                }
                if (level == range.baseLevel() || !isRun(image, range, level - 1, layer, end, from, to, sameTo, f, t)) {
                    int levels = 1;
                    while (level + levels < range.endLevel() && isRun(image, range, level + levels, layer, end, from, to, sameTo, f, t)) {
                        levels++;
                    }
                    batch.add(image, level, levels, layer, end - layer, f, t);
                }
                layer = end;
            }
        }
        for (int level = range.baseLevel(); level < range.endLevel(); level++) {
            for (int layer = range.baseLayer(); layer < range.endLayer(); layer++) {
                from[image.index(level, layer)] = null;
            }
        }
    }

    private static boolean matches(int i, ImageUse[] from, ImageUse[] to, ImageUse sameTo, ImageUse f, ImageUse t) {
        return from[i] == f && (to == null ? sameTo : to[i]) == t;
    }

    private static boolean isRun(TrackedImage image, SubresourceRange range, int level, int start, int end, ImageUse[] from, ImageUse[] to, ImageUse sameTo, ImageUse f, ImageUse t) {
        for (int layer = start; layer < end; layer++) {
            if (!matches(image.index(level, layer), from, to, sameTo, f, t)) return false;
        }
        if (start > range.baseLayer() && matches(image.index(level, start - 1), from, to, sameTo, f, t)) return false;
        return end == range.endLayer() || !matches(image.index(level, end), from, to, sameTo, f, t);
    }
}
