package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferRecorder;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

@Accessors(fluent = true)
final class Buffers {

    private final VulkanSession session;
    final BufferMapping mapping;
    private final NameTable<BufferObject> names = new NameTable<>();
    private final Reference2IntOpenHashMap<BufferObject> attachments = new Reference2IntOpenHashMap<>();
    private final ReferenceOpenHashSet<BufferObject> deletedWhileAttached = new ReferenceOpenHashSet<>();
    @Getter(AccessLevel.PACKAGE) private volatile int deletions;

    Buffers(VulkanSession session) {
        this.session = session;
        mapping = new BufferMapping(session, this);
    }

    int gen() {
        return names.gen();
    }

    int create() {
        final int name = names.gen();
        objectOf(name);
        return name;
    }

    @Nullable BufferObject get(int name) {
        return names.get(name);
    }

    private @Nullable BufferObject objectOf(int name) {
        final BufferObject b = names.get(name);
        return b != null ? b : names.putIfAbsent(name, new BufferObject(session.allocations));
    }

    void bind(int name) {
        if (name == 0) return;
        session.requireContext();
        if (objectOf(name) == null) GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
    }

    @Nullable BufferObject bound(int target) {
        return bound(target, GL11.GL_INVALID_OPERATION);
    }

    private @Nullable BufferObject bound(int target, int unboundError) {
        session.requireContext();
        final int name = IssuedState.boundBuffer(GLStateManager.ctx(), target);
        final BufferObject b = name == 0 ? null : objectOf(name);
        if (b == null) GLStateManager.recordError(unboundError);
        return b;
    }

    private @Nullable BufferObject named(int name) {
        final BufferObject b = objectOf(name);
        if (b == null) GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
        return b;
    }

    void delete(int name) {
        final BufferRecorder r = session.operation().buffers;
        final BufferObject unused = remove(r, name);
        if (unused != null) unused.delete(r);
        session.releaseWithoutContext();
    }

    private @Nullable BufferObject remove(BufferRecorder r, int name) {
        final BufferObject named = names.get(name);
        if (named != null && named.isMapped()) GlErrors.record(named.unmap(r));
        final BufferObject b = names.delete(name);
        if (b == null) return null;
        synchronized (attachments) {
            deletions++;
            if (!attachments.containsKey(b)) return b;
            deletedWhileAttached.add(b);
            return null;
        }
    }

    void attach(BufferObject b) {
        synchronized (attachments) {
            attachments.addTo(b, 1);
        }
    }

    void detach(BufferObject b) {
        synchronized (attachments) {
            final int count = attachments.getInt(b);
            if (count == 0) throw new IllegalStateException("a buffer was detached more often than attached");
            if (count > 1) {
                attachments.put(b, count - 1);
                return;
            }
            attachments.removeInt(b);
            if (!deletedWhileAttached.remove(b)) return;
        }
        b.delete(session.recorder().buffers);
    }

    void data(int target, long bytes, long source, int usage) {
        final BufferRecorder r = session.contextOperation().buffers;
        data(r, bound(target), bytes, source, usage);
    }

    void namedData(int name, long bytes, long source, int usage) {
        final BufferRecorder r = session.operation().buffers;
        data(r, named(name), bytes, source, usage);
        session.releaseWithoutContext();
    }

    private static void data(BufferRecorder r, @Nullable BufferObject b, long bytes, long source, int usage) {
        if (b != null) GlErrors.record(b.data(r, bytes, source, usage));
    }

    void storage(int target, long bytes, long source, int flags) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = bound(target);
        if (b != null) GlErrors.record(b.storage(r, bytes, source, flags));
    }

    void subData(int target, long offset, long source, long bytes) {
        final BufferRecorder r = session.contextOperation().buffers;
        subData(r, bound(target), offset, source, bytes);
    }

    void namedSubData(int name, long offset, long source, long bytes) {
        final BufferRecorder r = session.operation().buffers;
        subData(r, named(name), offset, source, bytes);
        session.releaseWithoutContext();
    }

    private static void subData(BufferRecorder r, @Nullable BufferObject b, long offset, long source, long bytes) {
        if (b != null) GlErrors.record(b.subData(r, offset, source, bytes));
    }

    void copy(int readTarget, int writeTarget, long readOffset, long writeOffset, long bytes) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject from = bound(readTarget);
        if (from == null) return;
        final BufferObject to = bound(writeTarget);
        if (to != null) GlErrors.record(BufferObject.copy(r, from, to, readOffset, writeOffset, bytes));
    }

    void clear(int target, int internalFormat, long offset, long bytes, int format, int type, @Nullable ByteBuffer data) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = bound(target, GL11.GL_INVALID_VALUE);
        if (b != null) GlErrors.record(b.clear(r, internalFormat, offset, bytes, format, type, data));
    }

    void clearData(int target, int internalFormat, int format, int type, @Nullable ByteBuffer data) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = bound(target, GL11.GL_INVALID_VALUE);
        if (b != null) GlErrors.record(b.clear(r, internalFormat, 0L, b.size(), format, type, data));
    }

    boolean isWrittenElsewhere(int target) {
        final BufferObject b = bound(target);
        final BufferVersion v = b == null ? null : b.current();
        return v != null && session.recorder().recorder.uses().writtenElsewhere(v);
    }

    void getSubData(int target, long offset, long destination, long bytes) {
        final BufferRecorder r = session.contextOperation().buffers;
        final BufferObject b = bound(target);
        if (b != null) GlErrors.record(b.getSubData(r, offset, destination, bytes));
    }

    void destroy() {
        names.forEach(BufferObject::destroy);
        names.clear();
        synchronized (attachments) {
            deletedWhileAttached.forEach(BufferObject::destroy);
            deletedWhileAttached.clear();
            attachments.clear();
        }
    }
}
