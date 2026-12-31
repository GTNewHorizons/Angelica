package com.gtnewhorizons.angelica.vulkan.sync;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import java.util.Arrays;

public final class GlobalImageState {

    private final Reference2ObjectOpenHashMap<TrackedImage, ImageUse[]> states = new Reference2ObjectOpenHashMap<>();
    private ImageUse[] from = new ImageUse[1];
    private ImageUse[] to = new ImageUse[1];

    public void forget(TrackedImage image) {
        states.remove(image);
    }

    public void reconcile(CommandBufferLayouts commands, BarrierBatch out) {
        for (int n = 0; n < commands.size(); n++) {
            reconcile(commands.get(n), out);
        }
    }

    public void use(TrackedImage image, ImageUse use, BarrierBatch out) {
        final ImageUse[] global = states(image);
        if (!ImageUse.needsBarrier(global[0], use)) return;
        out.add(image, image.whole(), global[0], use);
        global[0] = use;
    }

    private void reconcile(CommandBufferLayouts.Entry e, BarrierBatch out) {
        final TrackedImage image = e.image();
        final int count = image.subresources();
        if (count > from.length) {
            from = new ImageUse[count];
            to = new ImageUse[count];
        }
        ImageUse[] global = null;
        boolean any = false;
        for (int i = 0; i < count; i++) {
            if (!e.touched(i)) continue;
            if (global == null) global = states(image);
            final ImageUse before = global[i];
            final ImageUse first = e.firstUse(i);
            if (needsBarrier(before, first, e, i)) {
                from[i] = before;
                any = true;
                if (e.discarded(i)) {
                    to[i] = first.withLayout(before.layout());
                    global[i] = e.last(i);
                } else if (before.layout() == first.layout() && !before.writes() && !first.writes()) {
                    to[i] = before.plus(first);
                    global[i] = e.onlyFirstUse(i) ? before.plus(e.last(i)) : e.last(i);
                } else {
                    to[i] = first;
                    global[i] = e.last(i);
                }
            } else {
                global[i] = e.onlyFirstUse(i) ? before.plus(e.last(i)) : e.last(i);
            }
        }
        if (any) Coalescer.emit(image, image.whole(), from, to, null, out);
    }

    private static boolean needsBarrier(ImageUse before, ImageUse first, CommandBufferLayouts.Entry e, int subresource) {
        if (e.discarded(subresource)) return before.stages() != 0L;
        if (ImageUse.needsBarrier(before, first)) return true;
        return !e.onlyFirstUse(subresource) && !first.coversStages(before);
    }

    private ImageUse[] states(TrackedImage image) {
        ImageUse[] s = states.get(image);
        if (s == null) {
            s = new ImageUse[image.subresources()];
            Arrays.fill(s, ImageUse.UNDEFINED);
            states.put(image, s);
        }
        return s;
    }
}
