package com.gtnewhorizons.angelica.vulkan.resource;

import java.util.Arrays;

final class ImageViewCache {

    private static final Table EMPTY = new Table(new long[0], new long[0]);
    private static final Table DESTROYED = new Table(new long[0], new long[0]);

    private record Table(long[] keys, long[] views) {
        long find(long k0, long k1) {
            for (int i = 0; i < views.length; i++) {
                if (keys[i * 2] == k0 && keys[i * 2 + 1] == k1) return views[i];
            }
            return 0L;
        }
    }

    private volatile Table table = EMPTY;

    long get(ImageAllocator allocator, ImageVersion image, int viewType, int format, int aspectMask, int baseLevel, int levelCount, int baseLayer, int layerCount, int swizzle) {
        final long k0 = Integer.toUnsignedLong(format) | (long) baseLayer << 32 | (long) layerCount << 48;
        final long k1 = Swizzle.component(swizzle, 0) | Swizzle.component(swizzle, 1) << 3 | Swizzle.component(swizzle, 2) << 6
            | Swizzle.component(swizzle, 3) << 9 | viewType << 12 | (long) aspectMask << 16 | (long) baseLevel << 24 | (long) levelCount << 32;
        final long hit = table.find(k0, k1);
        if (hit != 0L) return hit;
        synchronized (this) {
            final Table current = table;
            if (current == DESTROYED) throw new IllegalStateException("views of a destroyed image: " + image);
            long view = current.find(k0, k1);
            if (view != 0L) return view;
            view = allocator.createView(image, viewType, format, aspectMask, baseLevel, levelCount, baseLayer, layerCount, swizzle);
            final int n = current.views.length;
            final long[] keys = Arrays.copyOf(current.keys, n * 2 + 2);
            final long[] views = Arrays.copyOf(current.views, n + 1);
            keys[n * 2] = k0;
            keys[n * 2 + 1] = k1;
            views[n] = view;
            table = new Table(keys, views);
            return view;
        }
    }

    synchronized void destroy(ImageAllocator allocator) {
        final long[] views = table.views;
        table = DESTROYED;
        for (long view : views) {
            allocator.destroyView(view);
        }
    }
}
