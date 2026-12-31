package com.gtnewhorizons.angelica.vulkan.sync;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.ArrayList;
import java.util.Arrays;

@Accessors(fluent = true)
public final class CommandBufferLayouts {

    private static final long NO_SCOPE = ResourceAccessTracker.NO_SCOPE;
    private static final long MIXED = -2L;

    @Accessors(fluent = true)
    public static final class Entry {
        @Getter private TrackedImage image;
        private ImageUse[] first = new ImageUse[1];
        private ImageUse[] last = new ImageUse[1];
        private ImageUse[] visible = new ImageUse[1];
        private long[] scope = new long[1];
        private boolean[] onlyFirstUse = new boolean[1];

        private void reset(TrackedImage image) {
            this.image = image;
            final int n = image.subresources();
            if (n > first.length) {
                first = new ImageUse[n];
                last = new ImageUse[n];
                visible = new ImageUse[n];
                scope = new long[n];
                onlyFirstUse = new boolean[n];
            } else {
                Arrays.fill(first, null);
                Arrays.fill(last, null);
                Arrays.fill(visible, null);
                Arrays.fill(onlyFirstUse, false);
            }
        }

        public ImageUse firstUse(int subresource) {
            return first[subresource];
        }

        public ImageUse last(int subresource) {
            return last[subresource];
        }

        boolean touched(int subresource) {
            return first[subresource] != null;
        }

        boolean discarded(int subresource) {
            return first[subresource].layout() == ImageUse.UNDEFINED.layout();
        }

        boolean onlyFirstUse(int subresource) {
            return onlyFirstUse[subresource];
        }

        private void firstUse(int i, ImageUse use) {
            first[i] = use;
            last[i] = use;
            onlyFirstUse[i] = true;
            scope[i] = NO_SCOPE;
        }

        private boolean isVisible(int i, ImageUse use) {
            return onlyFirstUse[i] || visible[i].covers(use);
        }

        private boolean needsBarrier(int i, ImageUse use) {
            final ImageUse before = last[i];
            return before.layout() != use.layout() || before.writes() || use.writes() || !isVisible(i, use);
        }

        private void accumulate(int i, ImageUse use) {
            last[i] = last[i].plus(use);
            if (onlyFirstUse[i]) first[i] = last[i];
            if (scope[i] == NO_SCOPE) scope[i] = MIXED;
        }

        private void barrier(int i, ImageUse use, ImageUse destination) {
            last[i] = use;
            visible[i] = destination;
            onlyFirstUse[i] = false;
            scope[i] = NO_SCOPE;
        }

        public boolean wouldBarrier(SubresourceRange range, ImageUse use) {
            image.check(range);
            for (int level = range.baseLevel(); level < range.endLevel(); level++) {
                for (int layer = range.baseLayer(); layer < range.endLayer(); layer++) {
                    final int i = image.index(level, layer);
                    if (last[i] != null && needsBarrier(i, use)) return true;
                }
            }
            return false;
        }

        public boolean mergeable(SubresourceRange range, ImageUse use, long openScope) {
            image.check(range);
            for (int level = range.baseLevel(); level < range.endLevel(); level++) {
                for (int layer = range.baseLayer(); layer < range.endLayer(); layer++) {
                    final int i = image.index(level, layer);
                    if (last[i] == null || !needsBarrier(i, use)) continue;
                    if (openScope < 0L || scope[i] != openScope || last[i].layout() != use.layout() || !isVisible(i, use)) return false;
                }
            }
            return true;
        }

        public void usedInScope(SubresourceRange range, long openScope) {
            for (int level = range.baseLevel(); level < range.endLevel(); level++) {
                for (int layer = range.baseLayer(); layer < range.endLayer(); layer++) {
                    final int i = image.index(level, layer);
                    scope[i] = scope[i] == NO_SCOPE || scope[i] == openScope ? openScope : MIXED;
                }
            }
        }

        public void merge(SubresourceRange range, ImageUse use) {
            image.check(range);
            for (int level = range.baseLevel(); level < range.endLevel(); level++) {
                for (int layer = range.baseLayer(); layer < range.endLayer(); layer++) {
                    final int i = image.index(level, layer);
                    if (last[i] == null) {
                        firstUse(i, use);
                        continue;
                    }
                    if (last[i].layout() != use.layout()) throw new IllegalStateException("merging " + use + " into " + image + " in layout " + last[i].layout());
                    if (!isVisible(i, use)) throw new IllegalStateException("merging " + use + " into " + image + ", last made visible to " + visible[i]);
                    accumulate(i, use);
                }
            }
        }
    }

    private final Reference2ObjectOpenHashMap<TrackedImage, Entry> byImage = new Reference2ObjectOpenHashMap<>();
    private final ArrayList<Entry> entries = new ArrayList<>();
    @Getter private int size;
    private ImageUse[] from = new ImageUse[1];
    private ImageUse[] to = new ImageUse[1];

    public boolean contains(TrackedImage image) {
        return byImage.containsKey(image);
    }

    public Entry entry(TrackedImage image) {
        Entry e = byImage.get(image);
        if (e == null) {
            if (size == entries.size()) entries.add(new Entry());
            e = entries.get(size++);
            e.reset(image);
            byImage.put(image, e);
            if (image.subresources() > from.length) {
                from = new ImageUse[image.subresources()];
                to = new ImageUse[image.subresources()];
            }
        }
        return e;
    }

    public void require(TrackedImage image, SubresourceRange range, ImageUse use, BarrierBatch batch) {
        require(entry(image), range, use, batch);
    }

    public void require(Entry e, SubresourceRange range, ImageUse use, BarrierBatch batch) {
        final TrackedImage image = e.image;
        image.check(range);
        boolean any = false;
        for (int level = range.baseLevel(); level < range.endLevel(); level++) {
            for (int layer = range.baseLayer(); layer < range.endLayer(); layer++) {
                final int i = image.index(level, layer);
                if (e.last[i] == null) {
                    e.firstUse(i, use);
                } else if (e.needsBarrier(i, use)) {
                    addBarrier(e, i, use);
                    any = true;
                } else {
                    e.accumulate(i, use);
                }
            }
        }
        if (any) Coalescer.emit(image, range, from, to, null, batch);
    }

    private void addBarrier(Entry e, int i, ImageUse use) {
        final ImageUse before = e.last[i];
        final ImageUse destination = before.layout() == use.layout() ? before.plus(use) : use;
        from[i] = before;
        to[i] = destination;
        e.barrier(i, before.writes() || use.writes() ? use : destination, destination);
    }

    public void discard(TrackedImage image, SubresourceRange range, ImageUse use, BarrierBatch batch) {
        image.check(range);
        final Entry e = entry(image);
        final ImageUse unused = use.undefined().unaccessed();
        for (int level = range.baseLevel(); level < range.endLevel(); level++) {
            for (int layer = range.baseLayer(); layer < range.endLayer(); layer++) {
                final int i = image.index(level, layer);
                final ImageUse last = e.last[i];
                if (last == null) e.first[i] = unused;
                from[i] = last == null ? unused : last.undefined();
                e.barrier(i, use, use);
            }
        }
        Coalescer.emit(image, range, from, use, batch);
    }

    public void settle(ImageUse use, BarrierBatch batch) {
        for (int n = 0; n < size; n++) {
            final Entry e = entries.get(n);
            final TrackedImage image = e.image;
            boolean any = false;
            for (int i = 0; i < image.subresources(); i++) {
                if (e.last[i] == null || !e.needsBarrier(i, use)) continue;
                addBarrier(e, i, use);
                any = true;
            }
            if (any) Coalescer.emit(image, image.whole(), from, to, null, batch);
        }
    }

    public Entry get(int i) {
        return entries.get(i);
    }

    public void clear() {
        for (int i = 0; i < size; i++) {
            entries.get(i).image = null;
        }
        byImage.clear();
        size = 0;
    }
}
