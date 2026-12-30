package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager.Attrib;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager.VAOData;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.Nullable;

final class VertexArrays {

    private static final int LOCATIONS = VAOManager.MAX_ATTRIBS;
    private static final int[] CONVENTIONAL = new int[LOCATIONS];
    private static final int SLOTS;

    static {
        int slots = (1 << LOCATIONS) - 1;
        for (int conv = 0; conv < VAOManager.CONV_COUNT; conv++) {
            final int location = VAOManager.conventionalLocation(conv);
            if (location < 0) continue;
            CONVENTIONAL[location] = conv;
            slots |= 1 << LOCATIONS + location;
        }
        SLOTS = slots;
    }

    static final class Contents {
        private static final int PROGRAMS = 4;

        private final int[] names = new int[2 * LOCATIONS];
        private final int[] pointerVersions = new int[2 * LOCATIONS];
        private final BufferObject[] held = new BufferObject[2 * LOCATIONS];
        final VertexInputs.Reads[] reads = new VertexInputs.Reads[PROGRAMS];
        int nextReads;
        int revision;
        private int attribVersion;
        private int deletions;
        private int unsettled;

        @Nullable BufferObject buffer(Attrib a, int index) {
            return held[a.genericPointer ? index : LOCATIONS + index];
        }
    }

    private static final class PerContext {
        final GLContextState context;
        final Int2ObjectOpenHashMap<Contents> arrays = new Int2ObjectOpenHashMap<>();
        int bound;
        @Nullable Contents contents;

        PerContext(GLContextState context) {
            this.context = context;
        }
    }

    private final Buffers buffers;
    private final ConcurrentHashMap<GLContextState, PerContext> contexts = new ConcurrentHashMap<>();

    VertexArrays(Buffers buffers) {
        this.buffers = buffers;
    }

    private PerContext of(GLContextState c) {
        final PerContext p = contexts.get(c);
        return p != null ? p : contexts.computeIfAbsent(c, PerContext::new);
    }

    void bound(GLContextState c, int vao) {
        final PerContext p = of(c);
        if (p.bound == vao) return;
        final VAOData left = c.vaos.vaoMap.get(p.bound);
        if (left != null) refresh(p, left.attribVersion, left);
        p.bound = vao;
        p.contents = p.arrays.get(vao);
    }

    void deleted(GLContextState c, int vao) {
        final PerContext p = of(c);
        final Contents contents = p.arrays.remove(vao);
        if (contents == p.contents) p.contents = null;
        if (contents != null) release(contents);
    }

    void retired(GLContextState c) {
        final PerContext p = contexts.get(c);
        if (p == null) return;
        for (Contents contents : p.arrays.values()) {
            release(contents);
        }
        p.arrays.clear();
        p.contents = null;
    }

    private void release(Contents contents) {
        for (int slot = 0; slot < contents.held.length; slot++) {
            hold(contents, slot, null);
        }
    }

    boolean isSettled(Contents contents) {
        return contents.unsettled == 0 && contents.deletions == buffers.deletions();
    }

    Contents current(GLContextState c) {
        final PerContext p = of(c);
        refresh(p, c.vaos.attribVersion(), null);
        return p.contents;
    }

    private void refresh(PerContext p, int attribVersion, @Nullable VAOData left) {
        Contents contents = p.contents;
        final boolean changed = contents == null || contents.attribVersion != attribVersion;
        if (contents == null) {
            contents = new Contents();
            p.contents = contents;
            p.arrays.put(p.bound, contents);
        }
        final int deletions = buffers.deletions();
        if (changed || contents.deletions != deletions) {
            contents.attribVersion = attribVersion;
            contents.deletions = deletions;
            settle(contents, p.context.vaos, left, SLOTS);
            if (changed) contents.revision++;
        } else if (contents.unsettled != 0) {
            settle(contents, p.context.vaos, left, contents.unsettled);
        }
    }

    private void settle(Contents contents, VAOManager vaos, @Nullable VAOData left, int slots) {
        int unsettled = 0;
        for (int rest = slots; rest != 0; rest &= rest - 1) {
            final int slot = Integer.numberOfTrailingZeros(rest);
            if (!settle(contents, slot, vaos, attrib(vaos, left, slot))) unsettled |= 1 << slot;
        }
        contents.unsettled = unsettled;
    }

    private static @Nullable Attrib attrib(VAOManager vaos, @Nullable VAOData left, int slot) {
        if (slot < LOCATIONS) {
            if (left == null) return vaos.generic(slot);
            return (left.generic != null ? left.generic : left.attribs)[slot];
        }
        final int conv = CONVENTIONAL[slot - LOCATIONS];
        if (left == null) return vaos.conventional(conv);
        return left.conventional != null ? left.conventional[conv] : null;
    }

    private boolean settle(Contents contents, int slot, VAOManager vaos, @Nullable Attrib a) {
        final int name = a == null ? 0 : a.vboId;
        final BufferObject known = contents.names[slot] == name ? contents.held[slot] : null;
        contents.names[slot] = name;
        if (name == 0) {
            hold(contents, slot, null);
            return true;
        }
        final BufferObject named = buffers.get(name);
        BufferObject next = known;
        if (named != null && named != known && (known == null || contents.pointerVersions[slot] != a.pointerVersion) && vaos.isBufferLive(a)) next = named;
        contents.pointerVersions[slot] = a.pointerVersion;
        hold(contents, slot, next);
        return next != null && next == named;
    }

    private void hold(Contents contents, int slot, @Nullable BufferObject next) {
        final BufferObject old = contents.held[slot];
        if (old == next) return;
        contents.held[slot] = next;
        contents.revision++;
        if (next != null) buffers.attach(next);
        if (old != null) buffers.detach(old);
    }
}
