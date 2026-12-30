package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;

@Accessors(fluent = true)
final class WaitingClears {

    static final int MAX_GROUPS = 32;

    static final class Group {
        RenderTargets targets;
        int clears;
        final int[] colors = new int[PipelineState.MAX_SLOTS * 4];
        float depth;
        int stencil;

        void color(int slot, int[] from, int fromSlot) {
            System.arraycopy(from, fromSlot * 4, colors, slot * 4, 4);
        }

        boolean covers(TrackedImage image) {
            for (int left = clears & ~ClearPlan.DEPTH_STENCIL; left != 0; left &= left - 1) {
                if (targets.color(Integer.numberOfTrailingZeros(left)).image() == image) return true;
            }
            return (clears & ClearPlan.DEPTH_STENCIL) != 0 && targets.depthStencil().image() == image;
        }

        private TrackedImage image() {
            return ((clears & ~ClearPlan.DEPTH_STENCIL) != 0 ? targets.color(Integer.numberOfTrailingZeros(clears)) : targets.depthStencil()).image();
        }

        private @Nullable TrackedImage imageToClearBefore(RenderTargets t, int required) {
            final boolean sameArea = t.width == targets.width && t.height == targets.height;
            for (int left = clears & ~ClearPlan.DEPTH_STENCIL; left != 0; left &= left - 1) {
                final Attachment waiting = targets.color(Integer.numberOfTrailingZeros(left));
                for (int i = 0, n = t.formats.colorCount(); i < n; i++) {
                    final Attachment a = t.color(i);
                    if (a != null && a.view() == waiting.view() && (!sameArea || (required & RenderingScope.COLOR_FEEDBACK << i) != 0)) return a.image();
                }
            }
            final int aspects = clears & ClearPlan.DEPTH_STENCIL;
            final Attachment a = t.depthStencil();
            if (aspects == 0 || a == null || a.view() != targets.depthStencil().view()) return null;
            final int attached = (t.depth != null ? ClearPlan.DEPTH : 0) | (t.stencil != null ? ClearPlan.STENCIL : 0);
            final boolean fits = sameArea && (aspects & ~attached) == 0 && (required & (RenderingScope.DEPTH_READ_ONLY | RenderingScope.DEPTH_FEEDBACK)) == 0;
            return fits ? null : a.image();
        }

        private void moveTo(RenderTargets t, Group to) {
            for (int left = clears & ~ClearPlan.DEPTH_STENCIL; left != 0; left &= left - 1) {
                final int slot = Integer.numberOfTrailingZeros(left);
                final long view = targets.color(slot).view();
                for (int i = 0, n = t.formats.colorCount(); i < n; i++) {
                    final Attachment a = t.color(i);
                    if (a == null || a.view() != view) continue;
                    to.color(i, colors, slot);
                    to.clears |= 1 << i;
                    clears &= ~(1 << slot);
                }
            }
            final int aspects = clears & ClearPlan.DEPTH_STENCIL;
            final Attachment a = t.depthStencil();
            if (aspects == 0 || a == null || a.view() != targets.depthStencil().view()) return;
            if ((aspects & ClearPlan.DEPTH) != 0) to.depth = depth;
            if ((aspects & ClearPlan.STENCIL) != 0) to.stencil = stencil;
            to.clears |= aspects;
            clears &= ~aspects;
        }

        void keepLast(RenderTargets t, int cleared) {
            dropRepeats(t, cleared);
            dropRepeats(t, clears);
        }

        private void dropRepeats(RenderTargets t, int kept) {
            for (int left = kept & ~ClearPlan.DEPTH_STENCIL; left != 0; left &= left - 1) {
                final int slot = Integer.numberOfTrailingZeros(left);
                if ((clears & 1 << slot) == 0) continue;
                final long view = t.color(slot).view();
                for (int i = 0, n = t.formats.colorCount(); i < n; i++) {
                    if (i != slot && t.color(i) != null && t.color(i).view() == view) clears &= ~(1 << i);
                }
            }
        }
    }

    private final Group[] groups = new Group[MAX_GROUPS];
    @Getter(AccessLevel.PACKAGE) private int size;

    boolean isEmpty() {
        return size == 0;
    }

    Group get(int i) {
        return groups[i];
    }

    void clear() {
        while (size != 0) {
            groups[--size].targets = null;
        }
    }

    boolean covers(TrackedImage image) {
        for (int i = 0; i < size; i++) {
            if (groups[i].covers(image)) return true;
        }
        return false;
    }

    @Nullable TrackedImage imageToClearBefore(RenderTargets t, int required) {
        for (int i = 0; i < size; i++) {
            final TrackedImage image = groups[i].imageToClearBefore(t, required);
            if (image != null) return image;
        }
        return null;
    }

    void take(RenderTargets t, Group into) {
        into.clears = 0;
        for (int i = 0; i < size; ) {
            groups[i].moveTo(t, into);
            if (groups[i].clears == 0) remove(i);
            else i++;
        }
    }

    boolean isFull() {
        return size == MAX_GROUPS;
    }

    TrackedImage oldest() {
        return groups[0].image();
    }

    void add(RenderTargets t, Group from) {
        if (groups[size] == null) groups[size] = new Group();
        final Group g = groups[size++];
        g.targets = t;
        g.clears = from.clears;
        System.arraycopy(from.colors, 0, g.colors, 0, g.colors.length);
        g.depth = from.depth;
        g.stencil = from.stencil;
    }

    void remove(int i) {
        final Group g = groups[i];
        g.targets = null;
        System.arraycopy(groups, i + 1, groups, i, --size - i);
        groups[size] = g;
    }
}
