package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;

@Accessors(fluent = true)
public final class ProgramStages {

    public enum RasterPrimitive { POINTS, LINES, TRIANGLES }

    public record Traits(long vertexInputs, @Nullable ShaderType lastPreRaster, @Nullable RasterPrimitive rasterPrimitive, boolean writesPointSize, boolean unwrittenPointSizeIsOne, int clipDistances, int fragmentOutputMask, boolean readsPointCoord) {

        public static final int INPUT_TYPE_SHIFT = ProgramExecutable.MAX_VERTEX_ATTRIBS;
        public static final int FLOAT = 0;
        public static final int SINT = 1;
        public static final int UINT = 2;
    }

    private static final AtomicLong SERIALS = new AtomicLong();

    public final long serial = SERIALS.incrementAndGet();
    public final long contentHash;
    @Getter private long logicOpKey;
    public final PipelineLayout layout;
    public final Traits traits;
    private final StageVariants variants;
    private final long[] modules;
    private final @Nullable ProgramStages plain;
    private final List<OnDemand<Long>> lastStageModules;
    private volatile @Nullable Long2ObjectOpenHashMap<OnDemand<ProgramStages>> fragmentVariants;

    ProgramStages(PipelineLayout layout, Traits traits, StageVariants variants, long[] modules, long contentHash) {
        this.contentHash = contentHash;
        this.layout = layout;
        this.traits = traits;
        this.variants = variants;
        this.modules = modules;
        this.plain = null;
        this.lastStageModules = List.of(new OnDemand<>(), new OnDemand<>(), new OnDemand<>());
        this.fragmentVariants = new Long2ObjectOpenHashMap<>();
    }

    ProgramStages(ProgramStages plain, PipelineLayout layout, long fragmentModule) {
        this.contentHash = plain.contentHash;
        this.layout = layout;
        this.traits = plain.traits;
        this.variants = plain.variants;
        this.modules = plain.modules.clone();
        this.modules[ShaderType.FRAGMENT.ordinal()] = fragmentModule;
        this.plain = plain;
        this.lastStageModules = List.of();
    }

    static long contentHash(StageProgram[] stages, LayoutSpec layout, Traits traits) {
        final ShaderDiskCache.Key key = ShaderDiskCache.key("vk-program").str(layout.toString()).str(traits.toString());
        for (StageProgram stage : stages) {
            if (stage.spirv != null) key.i(stage.type.id).bytes(ShaderCacheIO.toHeap(stage.spirv));
        }
        return Long.parseUnsignedLong(key.hex().substring(0, 2 * Long.BYTES), 16);
    }

    public boolean isCompute() {
        return traits.lastPreRaster() == null;
    }

    public int clipDistanceMask() {
        return (1 << traits.clipDistances()) - 1;
    }

    public long module(ShaderType stage) {
        return modules[stage.ordinal()];
    }

    public ProgramStages fragmentVariant(long logicOpKey) {
        if (logicOpKey == 0L) return this;
        final Long2ObjectOpenHashMap<OnDemand<ProgramStages>> known = fragmentVariants;
        final OnDemand<ProgramStages> slot = known == null ? null : known.get(logicOpKey);
        final ProgramStages built = slot == null ? null : slot.value();
        return built != null ? built : buildFragmentVariant(logicOpKey);
    }

    private ProgramStages buildFragmentVariant(long logicOpKey) {
        if (plain != null || isCompute()) throw new IllegalStateException("Only the plain stages of a graphics program have fragment variants");
        if (modules[ShaderType.FRAGMENT.ordinal()] == 0L) return this;
        return variantSlot(logicOpKey).build(() -> {
            final ProgramStages variant = variants.createFragment(this, logicOpKey);
            if (variant != this) variant.logicOpKey = logicOpKey;
            return variant;
        });
    }

    private synchronized OnDemand<ProgramStages> variantSlot(long logicOpKey) {
        final Long2ObjectOpenHashMap<OnDemand<ProgramStages>> known = fragmentVariants;
        if (known == null) throw relinkedOrDeleted();
        OnDemand<ProgramStages> slot = known.get(logicOpKey);
        if (slot == null) {
            slot = new OnDemand<>();
            final Long2ObjectOpenHashMap<OnDemand<ProgramStages>> next = new Long2ObjectOpenHashMap<>(known);
            next.put(logicOpKey, slot);
            fragmentVariants = next;
        }
        return slot;
    }

    List<ProgramStages> endVariants() {
        final Long2ObjectOpenHashMap<OnDemand<ProgramStages>> last;
        synchronized (this) {
            last = fragmentVariants;
            fragmentVariants = null;
        }
        if (last == null) throw relinkedOrDeleted();
        final List<ProgramStages> ended = new ArrayList<>(last.size());
        for (OnDemand<ProgramStages> slot : last.values()) {
            final ProgramStages variant = slot.end();
            if (variant != null && variant != this) ended.add(variant);
        }
        return ended;
    }

    public float pointSize(boolean programPointSize, float size) {
        if (programPointSize && traits.writesPointSize()) return 0f;
        if (size == 1f && !traits.writesPointSize() && traits.unwrittenPointSizeIsOne()) return 0f;
        return size;
    }

    public long lastStageModule(boolean pointSize, boolean clipPlanes) {
        if (plain != null) return plain.lastStageModule(pointSize, clipPlanes);
        if (isCompute()) throw new IllegalStateException("A compute program has no stage before a rasterizer");
        final int clipDistances = clipPlanes ? traits.clipDistances() : 0;
        final int edits = (pointSize ? 1 : 0) | (clipDistances != 0 ? 2 : 0);
        if (edits == 0) return module(traits.lastPreRaster());
        final OnDemand<Long> slot = lastStageModules.get(edits - 1);
        Long built = slot.value();
        if (built == null) built = slot.build(() -> variants.createLast(pointSize, clipDistances));
        return built != 0L ? built : module(traits.lastPreRaster());
    }

    void close(LongConsumer destroyModule) {
        if (plain != null) {
            destroyModule.accept(modules[ShaderType.FRAGMENT.ordinal()]);
            return;
        }
        for (long module : modules) {
            destroyModule.accept(module);
        }
        for (OnDemand<Long> slot : lastStageModules) {
            destroyBuilt(slot, destroyModule);
        }
    }

    private static void destroyBuilt(OnDemand<Long> slot, LongConsumer destroyModule) {
        final Long module = slot.end();
        if (module != null) destroyModule.accept(module);
    }

    static IllegalStateException relinkedOrDeleted() {
        return new IllegalStateException("The program was relinked or deleted");
    }
}
