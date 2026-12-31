package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.spirv.prewarm.StorePayloads;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class PipelineLog {

    private static final String LAYER = "vk-pipeline-log";
    private static final int PACKS_KEPT = 16;
    private static final int MAX_ROWS = 4096;
    private static final int HEADER_BYTES = 2 * Long.BYTES + 1;

    private static final class Book {
        final String pack;
        final ObjectLinkedOpenHashSet<ByteBuffer> rows = new ObjectLinkedOpenHashSet<>();
        boolean loaded;
        boolean dirty;

        Book(String pack) {
            this.pack = pack;
        }

        void add(ByteBuffer row) {
            if (rows.add(row)) dirty = true;
            if (rows.size() > MAX_ROWS) rows.removeFirst();
        }
    }

    private final VkCaps caps;
    private final Map<String, Book> books = new HashMap<>();
    private final Object writing = new Object();
    private Book current = book("");

    PipelineLog(VkCaps caps) {
        this.caps = caps;
    }

    synchronized void record(PipelineState state) {
        current.add(ByteBuffer.wrap(encode(state.stages, state)));
    }

    synchronized void recordCompute(ProgramStages stages) {
        current.add(ByteBuffer.wrap(encode(stages, null)));
    }

    synchronized void open(String pack) {
        current = book(pack);
    }

    private synchronized Book book(String pack) {
        return books.computeIfAbsent(pack, Book::new);
    }

    List<byte[]> rowsFor(String pack, LongSet programs) {
        final Book book = book(pack);
        load(book);
        final List<byte[]> found = new ArrayList<>();
        synchronized (this) {
            for (ByteBuffer row : book.rows) {
                if (programs.contains(row.getLong(0))) found.add(row.array());
            }
            for (byte[] row : found) {
                book.rows.addAndMoveToLast(ByteBuffer.wrap(row));
            }
        }
        return found;
    }

    synchronized boolean isDirty() {
        for (Book book : books.values()) {
            if (book.dirty) return true;
        }
        return false;
    }

    void save() {
        synchronized (writing) {
            final List<Book> changed = dirtyBooks();
            if (changed.isEmpty() || !ShaderDiskCache.isEnabled()) return;
            for (Book book : changed) {
                load(book);
                final ObjectLinkedOpenHashSet<ByteBuffer> rows;
                synchronized (this) {
                    rows = book.rows.clone();
                    book.dirty = false;
                }
                if (ShaderDiskCache.put(diskKey(book.pack), payload(rows))) continue;
                synchronized (this) {
                    book.dirty = true;
                }
            }
            ShaderDiskCache.keepNewestSubLayers(LAYER, PACKS_KEPT);
        }
    }

    private synchronized List<Book> dirtyBooks() {
        return books.values().stream().filter(book -> book.dirty).toList();
    }

    private static byte[] payload(ObjectLinkedOpenHashSet<ByteBuffer> rows) {
        return StorePayloads.encode(rows.size() * 256, out -> {
            out.writeInt(rows.size());
            for (ByteBuffer row : rows) {
                ShaderCacheIO.writeBytes(out, row.array());
            }
        });
    }

    private String layer(String pack) {
        final DeviceCandidate device = caps.device();
        final ShaderDiskCache.Key key = ShaderDiskCache.key(LAYER).str(pack).i(device.vendorId()).i(device.deviceId()).i(device.driverId());
        for (DeviceFeature feature : DeviceFeature.values()) {
            if (caps.has(feature)) key.str(feature.name());
        }
        return LAYER + '/' + key.hex();
    }

    private ShaderDiskCache.Key diskKey(String pack) {
        return ShaderDiskCache.key(layer(pack));
    }

    private void load(Book book) {
        synchronized (writing) {
            if (book.loaded || !ShaderDiskCache.isEnabled()) return;
            final byte[] payload = ShaderDiskCache.get(diskKey(book.pack));
            if (payload != null) ShaderDiskCache.touchLayer(layer(book.pack));
            synchronized (this) {
                book.loaded = true;
                if (payload != null) read(ByteBuffer.wrap(payload), book);
            }
        }
    }

    private static void read(ByteBuffer in, Book book) {
        final List<ByteBuffer> recorded = List.copyOf(book.rows);
        book.rows.clear();
        for (int left = ShaderCacheIO.readCount(in); left > 0; left--) {
            book.rows.add(ByteBuffer.wrap(ShaderCacheIO.readBytes(in)));
        }
        for (ByteBuffer row : recorded) {
            book.add(row);
        }
    }

    private static byte[] encode(ProgramStages stages, @Nullable PipelineState s) {
        return StorePayloads.encode(256, out -> {
            out.writeLong(stages.contentHash);
            out.writeLong(stages.logicOpKey());
            out.writeBoolean(s == null);
            if (s != null) write(out, s);
        });
    }

    static PipelineState copy(PipelineState s) {
        final ByteBuffer row = ByteBuffer.wrap(encode(s.stages, s));
        row.position(HEADER_BYTES);
        final PipelineState copy = read(row);
        copy.stages = s.stages;
        return copy;
    }

    private static void write(DataOutputStream out, PipelineState s) throws IOException {
        out.writeBoolean(s.vertexInput != null);
        if (s.vertexInput != null) s.vertexInput.write(out);
        s.formats.write(out);
        out.writeInt(s.topologyClass);
        out.writeInt(s.polygonMode);
        out.writeInt(s.lineMode);
        out.writeBoolean(s.depthClamp);
        out.writeBoolean(s.provokingLast);
        out.writeBoolean(s.negativeOneToOne);
        out.writeFloat(s.pointSize);
        out.writeInt(s.disabledClipPlanes);
        for (int i = 0; i < s.formats.colorCount(); i++) {
            out.writeInt(s.blend[i]);
            out.writeInt(s.writeMask[i]);
        }
        out.writeBoolean(s.logicOpEnable);
        out.writeInt(s.logicOp);
    }

    static @Nullable PipelineState decode(byte[] row, ProgramStages program) {
        final ByteBuffer in = ByteBuffer.wrap(row);
        in.getLong();
        final long logicOpKey = in.getLong();
        final boolean compute = in.get() != 0;
        if (compute) return null;
        final PipelineState s = read(in);
        s.stages = program.fragmentVariant(logicOpKey);
        return s;
    }

    private static PipelineState read(ByteBuffer in) {
        final PipelineState s = new PipelineState();
        if (in.get() != 0) s.vertexInput = VertexInputLayout.read(in);
        s.formats = Formats.read(in);
        s.topologyClass = in.getInt();
        s.polygonMode = in.getInt();
        s.lineMode = in.getInt();
        s.depthClamp = in.get() != 0;
        s.provokingLast = in.get() != 0;
        s.negativeOneToOne = in.get() != 0;
        s.pointSize = in.getFloat();
        s.disabledClipPlanes = in.getInt();
        for (int i = 0; i < s.formats.colorCount(); i++) {
            s.blend[i] = in.getInt();
            s.writeMask[i] = in.getInt();
        }
        s.logicOpEnable = in.get() != 0;
        s.logicOp = in.getInt();
        return s;
    }
}
