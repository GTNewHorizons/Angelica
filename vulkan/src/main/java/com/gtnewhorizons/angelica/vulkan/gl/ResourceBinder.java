package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.gl.FallbackTextures.Fallback;
import com.gtnewhorizons.angelica.vulkan.gl.FallbackTextures.Sampled;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineBinder;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineBinder.Descriptors;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderingScope;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable.BlockBinding;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable.OpaqueBinding;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.ResourceAccessTracker;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

import java.util.Arrays;

final class ResourceBinder implements RecorderLayer {

    private static final int TEXTURE = 1 << GLContextState.GEN_TEXTURE;
    private static final int BUFFER = 1 << GLContextState.GEN_BUFFER;
    private static final int DEPTH_BITS = RenderingScope.DEPTH_READ_ONLY | RenderingScope.DEPTH_FEEDBACK;
    static final int RECORDING_ENDED = -1;
    private static final long NO_SCOPE = ResourceAccessTracker.NO_SCOPE;

    private static final int RECENT = 256;
    private static final int RECENT_WAYS = 4;
    private static final int EMPTY_BUFFER_BYTES = 1 << 16;
    private static final int MIN_BLOCK_BYTES = 16;
    private static final int ZERO_VIEW_BYTES = 4096;

    private static final class Sampling {
        final TextureObject texture;
        final int samplerName;
        final boolean shadow;
        final Samplers.Binding binding = new Samplers.Binding();
        ImageVersion image;
        int lastLevel;
        SubresourceRange range;
        long view;

        Sampling(TextureObject texture, int samplerName, boolean shadow) {
            this.texture = texture;
            this.samplerName = samplerName;
            this.shadow = shadow;
        }
    }

    private final VulkanSession session;
    private final RecorderState r;
    private final int textureUnits;
    private final int storageAlignment;
    private final long maxStorageRange;

    private long preparedIn;
    private @Nullable GLContextState context;
    private int textureGeneration;
    private int bufferGeneration;
    private int samplerChanges;
    private @Nullable ProgramExecutable executable;
    private @Nullable RenderTargets targets;
    private int depthStencilWrites;
    private int unitsGeneration;
    private int blockBindingGeneration;
    private long uploads;

    private boolean hasTexels;
    private boolean hasStorageImages;
    private boolean loadsEmptyImage;
    private boolean hasBoundBlocks;
    private final ShaderType[] defaultBlocks = new ShaderType[ShaderType.values().length];
    private final StreamingRing.Slice[] slices = new StreamingRing.Slice[defaultBlocks.length];
    private int defaultBlockCount;

    private final Descriptors set0;
    private final Descriptors set1;
    private final BoundBuffers buffers0 = new BoundBuffers();
    private final BoundBuffers buffers1 = new BoundBuffers();
    private final BoundBuffers fetched = new BoundBuffers();
    private boolean fetchedIsStale;
    private TexelBuffers.Selection[] texels = new TexelBuffers.Selection[0];
    private int texelCount;
    private int texelsHeld;

    private TextureObject[] watched = new TextureObject[16];
    private int[] stamps = new int[16];
    private int[] parameterStamps = new int[16];
    private int watchedCount;

    private final Sampling[] recent = new Sampling[RECENT];
    private int nextReplaced;
    private final Long2ObjectOpenHashMap<SubresourceRange> ranges = new Long2ObjectOpenHashMap<>();
    private final ImageUses images = new ImageUses();
    private final StorageImages storageImages;
    private long[] storageSerials = new long[8];
    private long[] storageViews = new long[8];
    private int feedback;
    private int scopeBits;
    private long imagesRecordedIn;

    private @Nullable BufferObject zeros;
    private @Nullable BufferObject discarded;

    ResourceBinder(VulkanSession session, RecorderState r, PipelineBinder binder) {
        this.session = session;
        this.r = r;
        set0 = binder.set0();
        set1 = binder.set1();
        textureUnits = (int) session.limits.get(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, 0);
        storageAlignment = session.caps.limits().minStorageBufferOffsetAlignment();
        maxStorageRange = session.caps.limits().maxStorageBufferRange();
        storageImages = new StorageImages(session);
        r.recorder.addLayer(this);
    }

    void fetches(BufferVersion v, long stages, long access) {
        if (fetchedIsStale) {
            fetched.begin();
            fetchedIsStale = false;
        }
        fetched.use(v, stages, access);
    }

    int prepare(Recorder r, GLContextState c, ProgramExecutable e, @Nullable RenderTargets t, int depthStencilWrites) {
        final long epoch = r.epochs().begin();
        final boolean all = epoch != preparedIn || c != context || e != executable;
        final int changed = moved(c);
        final int samplerChange = session.samplers.changeCount();
        boolean fill0 = all || t != targets || depthStencilWrites != this.depthStencilWrites || (changed & TEXTURE) != 0 || e.unitsGeneration != unitsGeneration || samplerChange != samplerChanges || texturesMoved() || loadsEmptyImage && canClear(t);
        boolean fill1 = all || e.blockBindingGeneration != blockBindingGeneration;
        preparedIn = 0L;
        if (fetchedIsStale) fetched.begin();
        fetched.end();
        fetchedIsStale = true;

        if (all) describe(e);
        if (fill0) collectTexels(c, e);
        if (fill1 || hasBoundBlocks && (changed & BUFFER) != 0) fill1 |= collectBlocks(c, e);
        fill0 |= buffers0.mark(r);
        fill1 |= buffers1.mark(r);
        fetched.track(r);
        if (fill0 || fill1) makeEmptyBuffers();
        if (r.epochs().openEpoch() != epoch) return RECORDING_ENDED;

        for (int i = 0; i < defaultBlockCount; i++) {
            slices[i] = e.uniforms.upload(defaultBlocks[i], r.uniforms(), r.epochs());
        }
        fill1 |= e.uniforms.uploads != uploads;
        if (fill1) fillBuffers(e);
        if (fill0) fillTextures(r, c, e, t, depthStencilWrites);

        executable = e;
        targets = t;
        this.depthStencilWrites = depthStencilWrites;
        unitsGeneration = e.unitsGeneration;
        blockBindingGeneration = e.blockBindingGeneration;
        samplerChanges = samplerChange;
        uploads = e.uniforms.uploads;
        preparedIn = epoch;
        if (t != null) return orderDraw(r, t);
        orderDispatch(r);
        return 0;
    }

    private int moved(GLContextState c) {
        final int[] now = c.generations;
        int moved = 0;
        if (now[GLContextState.GEN_TEXTURE] != textureGeneration) moved |= TEXTURE;
        if (now[GLContextState.GEN_BUFFER] != bufferGeneration) moved |= BUFFER;
        context = c;
        textureGeneration = now[GLContextState.GEN_TEXTURE];
        bufferGeneration = now[GLContextState.GEN_BUFFER];
        return moved;
    }

    private boolean canClear(@Nullable RenderTargets t) {
        return t == null || !r.scope.isOpen();
    }

    private boolean texturesMoved() {
        for (int i = 0; i < watchedCount; i++) {
            final TextureObject t = watched[i];
            if (t.levelStamp != stamps[i] || t.parameterStamp != parameterStamps[i]) return true;
        }
        return false;
    }

    private void watch(TextureObject t, int stamp, int parameterStamp) {
        if (watchedCount == watched.length) {
            watched = Arrays.copyOf(watched, watchedCount * 2);
            stamps = Arrays.copyOf(stamps, watchedCount * 2);
            parameterStamps = Arrays.copyOf(parameterStamps, watchedCount * 2);
        }
        watched[watchedCount] = t;
        stamps[watchedCount] = stamp;
        parameterStamps[watchedCount++] = parameterStamp;
    }

    private void describe(ProgramExecutable e) {
        hasBoundBlocks = false;
        hasTexels = false;
        hasStorageImages = false;
        for (int i = 0; i < e.resources.size(); i++) {
            final Kind kind = e.resources.get(i).layout().kind();
            hasBoundBlocks |= kind.isStorageBuffer();
            hasTexels |= kind == Kind.BUFFER_TEXTURE || kind == Kind.BUFFER_IMAGE;
            hasStorageImages |= kind == Kind.STORAGE_IMAGE;
        }
        defaultBlockCount = 0;
        for (int i = 0; i < e.blockBindings.size(); i++) {
            final Binding layout = e.blockBindings.get(i).layout();
            if (layout.kind() == Kind.DEFAULT_BLOCK) defaultBlocks[defaultBlockCount++] = layout.owner();
            else hasBoundBlocks = true;
        }
    }

    private static long pipelineStages(int shaderStages) {
        long stages = 0L;
        if ((shaderStages & VK10.VK_SHADER_STAGE_VERTEX_BIT) != 0) stages |= VK13.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT;
        if ((shaderStages & VK10.VK_SHADER_STAGE_GEOMETRY_BIT) != 0) stages |= VK13.VK_PIPELINE_STAGE_2_GEOMETRY_SHADER_BIT;
        if ((shaderStages & VK10.VK_SHADER_STAGE_FRAGMENT_BIT) != 0) stages |= VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;
        if ((shaderStages & VK10.VK_SHADER_STAGE_COMPUTE_BIT) != 0) stages |= VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT;
        return stages;
    }

    private static long storageAccess(boolean read, boolean write) {
        return (read || !write ? VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT : 0L) | (write ? VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT : 0L);
    }

    private void collectTexels(GLContextState c, ProgramExecutable e) {
        buffers0.begin();
        texelCount = 0;
        for (int i = 0; i < e.resources.size() && hasTexels; i++) {
            final OpaqueBinding b = e.resources.get(i);
            final Binding layout = b.layout();
            if (layout.kind() != Kind.BUFFER_TEXTURE && layout.kind() != Kind.BUFFER_IMAGE) continue;
            final boolean write = layout.active() && layout.writable();
            final long access = layout.kind() == Kind.BUFFER_TEXTURE ? VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT : storageAccess(layout.readable(), write);
            for (int element = 0; element < layout.count(); element++) {
                final TexelBuffers.Selection s = selectTexels(c, b, element);
                buffers0.bind(s.buffer, s.buffer == null ? 0L : s.offset + s.texelBytes - 1, 0L, 0, pipelineStages(layout.stages()), access, write);
            }
        }
        for (int i = texelCount; i < texelsHeld; i++) {
            texels[i].release();
        }
        texelsHeld = texelCount;
        buffers0.end();
    }

    private TexelBuffers.Selection selectTexels(GLContextState c, OpaqueBinding b, int element) {
        if (texelCount == texels.length) {
            texels = Arrays.copyOf(texels, texelCount + 1);
            texels[texelCount] = new TexelBuffers.Selection();
        }
        final TexelBuffers.Selection s = texels[texelCount++];
        final Binding layout = b.layout();
        final int unit = b.units()[element];
        final ImageUnitBinding image = layout.active() && layout.kind() == Kind.BUFFER_IMAGE ? c.imageUnits.get(unit) : null;
        TextureObject t = null;
        if (layout.active() && layout.kind() == Kind.BUFFER_TEXTURE) {
            if (unit < textureUnits) t = session.textures.bound(c, unit, GL31.GL_TEXTURE_BUFFER);
        } else if (image != null) {
            t = session.textures.get(image.getTexture());
            if (t != null && t.target != GL31.GL_TEXTURE_BUFFER) t = null;
        }
        session.texelBuffers.select(s, t, image, layout);
        return s;
    }

    private boolean collectBlocks(GLContextState c, ProgramExecutable e) {
        buffers1.begin();
        for (int i = 0; i < e.blockBindings.size(); i++) {
            final BlockBinding b = e.blockBindings.get(i);
            final Binding layout = b.layout();
            if (layout.kind() == Kind.DEFAULT_BLOCK) continue;
            for (int element = 0; element < layout.count(); element++) {
                addBlock(layout, c.uniformBufferBindings, c.uniformBufferRanges, e.uniformBlocks.get(b.firstBlock() + element).bindingPoint(), VK13.VK_ACCESS_2_UNIFORM_READ_BIT, false);
            }
        }
        for (int i = 0; i < e.resources.size(); i++) {
            final OpaqueBinding b = e.resources.get(i);
            final Binding layout = b.layout();
            if (!layout.kind().isStorageBuffer()) continue;
            final boolean write = layout.active() && layout.writable();
            for (int element = 0; element < layout.count(); element++) {
                if (layout.kind() == Kind.ATOMIC_COUNTER) addCounters(c, layout, b.units()[element], storageAccess(true, write), write);
                else addBlock(layout, c.storageBufferBindings, c.storageBufferRanges, b.units()[element], storageAccess(layout.readable(), write), write);
            }
        }
        return buffers1.end();
    }

    private static boolean hasPoint(Binding layout, int point) {
        return layout.active() && point < GLStateManager.INDEXED_BUFFER_SLOTS;
    }

    private void addBlock(Binding layout, int[] names, long[] bounds, int point, long access, boolean write) {
        final BufferObject buffer = hasPoint(layout, point) ? session.buffers.get(names[point]) : null;
        final long stages = pipelineStages(layout.stages());
        if (buffer == null) buffers1.bind(null, 0L, 0L, layout.size(), stages, access, write);
        else buffers1.bind(buffer, bounds[point * 2], bounds[point * 2 + 1], layout.size(), stages, access, write);
    }

    private void addCounters(GLContextState c, Binding layout, int point, long access, boolean write) {
        final long[] bounds = c.atomicCounterBufferRanges;
        if (hasPoint(layout, point) && bounds[point * 2] % storageAlignment != 0L) {
            throw new UnsupportedOperationException("glBindBufferRange(GL_ATOMIC_COUNTER_BUFFER, " + point + ") at offset " + bounds[point * 2] + ": this device needs a multiple of " + storageAlignment);
        }
        addBlock(layout, c.atomicCounterBufferBindings, bounds, point, access, write);
    }

    private void define(BufferObject buffer, long bytes, long source) {
        if (buffer.data(r.buffers, bytes, source, GL15.GL_DYNAMIC_COPY) != GL11.GL_NO_ERROR) {
            throw new VulkanException("a buffer of " + bytes + " bytes for the backend itself", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        }
    }

    private void makeEmptyBuffers() {
        final int read = Math.max(buffers0.missing(false), buffers1.missing(false));
        final int written = Math.max(buffers0.missing(true), buffers1.missing(true));
        if (read != 0) zeros = emptyBuffer(zeros, read);
        if (written != 0) discarded = emptyBuffer(discarded, written);
    }

    private BufferObject emptyBuffer(@Nullable BufferObject known, int bytes) {
        final BufferObject buffer = known != null ? known : new BufferObject(session.allocations);
        if (buffer.size() < bytes) {
            final long size = Math.max(EMPTY_BUFFER_BYTES, bytes);
            final long source = MemoryUtil.nmemCallocChecked(1L, size);
            try {
                define(buffer, size, source);
            } finally {
                MemoryUtil.nmemFree(source);
            }
        }
        buffer.read(r.recorder);
        return buffer;
    }

    private void fillBuffers(ProgramExecutable e) {
        set1.begin();
        int slice = 0;
        int buffer = 0;
        for (int i = 0; i < e.blockBindings.size(); i++) {
            final Binding layout = e.blockBindings.get(i).layout();
            if (layout.kind() == Kind.DEFAULT_BLOCK) {
                final StreamingRing.Slice s = slices[slice++];
                set1.buffer(layout.binding(), 0, layout.descriptorType(), s.serial(), s.buffer().handle(), s.offset(), layout.size());
                continue;
            }
            for (int element = 0; element < layout.count(); element++) {
                writeBlock(buffer++, layout, element, layout.size());
            }
        }
        for (int i = 0; i < e.resources.size(); i++) {
            final Binding layout = e.resources.get(i).layout();
            if (!layout.kind().isStorageBuffer()) continue;
            for (int element = 0; element < layout.count(); element++) {
                writeBlock(buffer++, layout, element, maxStorageRange);
            }
        }
    }

    private void writeBlock(int index, Binding layout, int element, long limit) {
        final BufferVersion v = buffers1.version(index);
        if (v != null) {
            set1.buffer(layout.binding(), element, layout.descriptorType(), v.serial, v.handle(), buffers1.offset(index), buffers1.range(index, limit));
            return;
        }
        final BufferVersion empty = (buffers1.isWritable(index) ? discarded : zeros).current();
        set1.buffer(layout.binding(), element, layout.descriptorType(), empty.serial, empty.handle(), 0L, Math.max(MIN_BLOCK_BYTES, buffers1.size(index)));
    }

    private void fillTextures(Recorder r, GLContextState c, ProgramExecutable e, @Nullable RenderTargets t, int depthStencilWrites) {
        set0.begin();
        images.clear();
        Arrays.fill(watched, 0, watchedCount, null);
        watchedCount = 0;
        feedback = 0;
        loadsEmptyImage = false;
        imagesRecordedIn = NO_SCOPE;
        if (hasStorageImages) resolveStorageImages(r, c, e, t);
        int image = 0;
        int texel = 0;
        for (int i = 0; i < e.resources.size(); i++) {
            final OpaqueBinding b = e.resources.get(i);
            final Binding layout = b.layout();
            for (int element = 0; element < layout.count(); element++) {
                switch (layout.kind()) {
                    case SAMPLER, TEXTURE -> sampled(r, c, t, depthStencilWrites, b, element);
                    case BUFFER_TEXTURE, BUFFER_IMAGE -> {
                        texels(layout, element, texel, texels[texel]);
                        texel++;
                    }
                    case STORAGE_IMAGE -> {
                        set0.image(layout.binding(), element, layout.descriptorType(), storageSerials[image], storageViews[image], 0L, VK10.VK_IMAGE_LAYOUT_GENERAL);
                        image++;
                    }
                    case STORAGE_BUFFER, ATOMIC_COUNTER -> {}
                    default -> throw new IllegalStateException(layout + " in set 0");
                }
            }
        }
    }

    private void resolveStorageImages(Recorder r, GLContextState c, ProgramExecutable e, @Nullable RenderTargets t) {
        int n = 0;
        for (int i = 0; i < e.resources.size(); i++) {
            final OpaqueBinding b = e.resources.get(i);
            if (b.layout().kind() != Kind.STORAGE_IMAGE) continue;
            for (int element = 0; element < b.layout().count(); element++) {
                if (n == storageViews.length) {
                    storageSerials = Arrays.copyOf(storageSerials, n * 2);
                    storageViews = Arrays.copyOf(storageViews, n * 2);
                }
                storageImage(r, c, t, b, element);
                storageSerials[n] = storageImages.image().serial;
                storageViews[n++] = storageImages.view();
            }
        }
        images.storageImagesEnd();
    }

    private void storageImage(Recorder r, GLContextState c, @Nullable RenderTargets t, OpaqueBinding b, int element) {
        final Binding layout = b.layout();
        final ImageUnitBinding unit = layout.active() ? c.imageUnits.get(b.units()[element]) : null;
        final TextureObject texture = unit == null ? null : session.textures.get(unit.getTexture());
        if (texture != null) watch(texture, texture.levelStamp, texture.parameterStamp);
        boolean read;
        boolean write;
        do {
            read = layout.readable();
            write = layout.active() && layout.writable();
            if (texture != null && storageImages.select(texture, unit, layout.image())) {
                read &= unit.getAccess() != GL15.GL_WRITE_ONLY;
                write &= unit.getAccess() != GL15.GL_READ_ONLY;
            } else {
                final boolean loads = read && write;
                loadsEmptyImage |= loads;
                storageImages.selectEmpty(r, layout.image(), write, loads && canClear(t));
            }
        } while (!(write ? r.uses().write(storageImages.image()) : r.uses().read(storageImages.image())));

        final TrackedImage image = storageImages.image().image();
        final int attached = t == null ? 0 : colorSlots(t, image, storageImages.range());
        if (attached != 0 && write) Approximation.IMAGE_FEEDBACK.report();
        feedback |= attached;
        images.add(image, storageImages.range(), ImageUse.storage(pipelineStages(layout.stages()), read, write, false));
    }

    private void sampled(Recorder r, GLContextState c, @Nullable RenderTargets t, int depthStencilWrites, OpaqueBinding b, int element) {
        final Binding layout = b.layout();
        if (!layout.active()) {
            fallback(layout, element, GL11.GL_TEXTURE_2D, Sampled.FLOAT);
            return;
        }
        final Sampled kind = Sampled.of(layout.image().sampledType(), layout.image().depth());
        final int unit = b.units()[element];
        final Sampling s = unit < textureUnits ? sampling(r, c, t, session.textures.bound(c, unit, b.glTarget()), c.samplerUnits.get(unit), kind) : null;
        if (s == null) {
            fallback(layout, element, b.glTarget(), kind);
            return;
        }
        final TrackedImage image = s.image.image();
        final int attached = t == null ? 0 : colorSlots(t, image, s.range) | depthBit(t, image, s.range, depthStencilWrites);
        feedback |= attached;
        final ImageUse use;
        if (attached == RenderingScope.DEPTH_READ_ONLY) {
            use = sampledIn(VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL, layout);
        } else if (attached != 0 || images.isStorageImage(image, s.range)) {
            use = sampledIn(VK10.VK_IMAGE_LAYOUT_GENERAL, layout);
        } else {
            use = sampledIn(VK13.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL, layout);
        }
        images.add(image, s.range, use);
        set0.image(layout.binding(), element, layout.descriptorType(), s.image.serial, s.view, s.binding.sampler(), use.layout());
    }

    private static ImageUse sampledIn(int vkLayout, Binding layout) {
        return ImageUse.of(vkLayout, pipelineStages(layout.stages()), VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
    }

    private void fallback(Binding layout, int element, int glTarget, Sampled kind) {
        final Fallback f = session.fallbacks.get(glTarget, kind);
        set0.image(layout.binding(), element, layout.descriptorType(), f.image().serial, f.view(), f.sampler(), ImageUse.SAMPLED.layout());
    }

    private @Nullable Sampling sampling(Recorder r, GLContextState c, @Nullable RenderTargets t, TextureObject texture, int samplerName, Sampled kind) {
        while (true) {
            final Sampling s = recentSampling(texture, samplerName, kind == Sampled.SHADOW);
            final Samplers.Binding b = s.binding;
            if (session.samplers.update(b, this.r, texture, samplerName, s.shadow, c.cubeMapSeamlessState.isEnabled())) s.image = null;
            final ImageVersion image = texture.chainImage();
            final boolean usable = b.usable(kind);
            if (usable && (image == null || texture.levelStamp != b.textureStamp() || !r.uses().read(image))) continue;
            if (usable && s.image != image && !isImageOf(b, texture, image)) continue;
            watch(texture, b.textureStamp(), b.parameterStamp());
            if (!usable) return null;
            final int last = b.lastLevel(t != null && b.lastLevel() != b.baseLevel() && isOtherLevelAttached(t, image.image(), b));
            if (s.image != image || s.lastLevel != last) {
                s.view = image.view(GlToVk.imageViewType(texture.target, true), image.format().vkFormat(), b.aspect(), b.baseLevel(), last - b.baseLevel() + 1, 0, image.layers(), b.swizzle());
                s.range = levels(image, b.baseLevel(), last);
                s.lastLevel = last;
                s.image = image;
            }
            return s;
        }
    }

    private static boolean isImageOf(Samplers.Binding b, TextureObject t, ImageVersion image) {
        synchronized (t) {
            return t.chainImage() == image && t.levelStamp == b.textureStamp();
        }
    }

    private Sampling recentSampling(TextureObject t, int samplerName, boolean shadow) {
        final int first = HashCommon.mix(t.name * 31 + t.target ^ samplerName << 16 ^ (shadow ? 1 << 30 : 0)) & RECENT - RECENT_WAYS;
        for (int i = first; i < first + RECENT_WAYS; i++) {
            final Sampling s = recent[i];
            if (s == null) return recent[i] = new Sampling(t, samplerName, shadow);
            if (s.texture == t && s.samplerName == samplerName && s.shadow == shadow) return s;
        }
        return recent[first + (nextReplaced++ & RECENT_WAYS - 1)] = new Sampling(t, samplerName, shadow);
    }

    private SubresourceRange levels(ImageVersion image, int first, int last) {
        if (first == last) return image.levelRange(first);
        if (first == 0 && last == image.levels() - 1) return image.image().whole();
        final long key = (long) image.layers() << 32 | first << 8 | last;
        SubresourceRange range = ranges.get(key);
        if (range == null) ranges.put(key, range = new SubresourceRange(first, last - first + 1, 0, image.layers()));
        return range;
    }

    private static boolean isOtherLevelAttached(RenderTargets t, TrackedImage image, Samplers.Binding b) {
        for (int slot = 0, n = t.formats.colorCount(); slot < n; slot++) {
            if (isOtherLevel(t.color(slot), image, b)) return true;
        }
        return isOtherLevel(t.depth, image, b) || isOtherLevel(t.stencil, image, b);
    }

    private static boolean isOtherLevel(@Nullable Attachment a, TrackedImage image, Samplers.Binding b) {
        return a != null && a.image() == image && a.range().baseLevel() > b.baseLevel() && a.range().baseLevel() <= b.lastLevel();
    }

    private static boolean isAttached(@Nullable Attachment a, TrackedImage image, SubresourceRange range) {
        return a != null && a.image() == image && a.range().overlaps(range);
    }

    private static int colorSlots(RenderTargets t, TrackedImage image, SubresourceRange range) {
        int slots = 0;
        for (int slot = 0, n = t.formats.colorCount(); slot < n; slot++) {
            if (isAttached(t.color(slot), image, range)) slots |= RenderingScope.COLOR_FEEDBACK << slot;
        }
        return slots;
    }

    private static int depthBit(RenderTargets t, TrackedImage image, SubresourceRange range, int depthStencilWrites) {
        if (!isAttached(t.depth, image, range) && !isAttached(t.stencil, image, range)) return 0;
        return depthStencilWrites == 0 ? RenderingScope.DEPTH_READ_ONLY : RenderingScope.DEPTH_FEEDBACK;
    }

    private void texels(Binding layout, int element, int buffer, TexelBuffers.Selection s) {
        if (s.texture != null) watch(s.texture, s.stamp, s.parameterStamp);
        final BufferVersion v = buffers0.version(buffer);
        final int usage = layout.kind() == Kind.BUFFER_TEXTURE ? VK10.VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT : VK10.VK_BUFFER_USAGE_STORAGE_TEXEL_BUFFER_BIT;
        final BufferVersion viewed;
        final BufferVersion.TexelView view;
        if (v == null) {
            viewed = (buffers0.isWritable(buffer) ? discarded : zeros).current();
            view = viewed.texelView(s.zeroFormat, usage, 0L, ZERO_VIEW_BYTES, session.retireAfterOpenRecordings);
        } else {
            final long range = Math.min(s.maxBytes, v.size() - s.offset) / s.texelBytes * s.texelBytes;
            view = v.texelView(s.format, usage, s.offset, range, session.retireAfterOpenRecordings);
        }
        set0.texels(layout.binding(), element, layout.descriptorType(), view.serial(), view.handle());
    }

    private void orderDispatch(Recorder r) {
        r.commands().outsideRendering();
        access(r);
        images.require(r.commands());
        r.commands().flushBarriers();
    }

    private int orderDraw(Recorder r, RenderTargets t) {
        final CommandRecorder commands = r.commands();
        final RenderingScope scope = this.r.scope;
        final boolean open = scope.isOpen();
        if (open && scope.generation() == imagesRecordedIn && (!images.anyInGeneralLayout() || !commands.storage().hasPendingWrites()) && !buffersWait(commands.storage(), scope.generation())) return scopeBits;

        scopeBits = feedback;
        if (open) {
            if (depthStencilWrites == 0 && (feedback & DEPTH_BITS) == 0 && (t.depth != null || t.stencil != null) && !scope.accepts(t, feedback)
                && scope.accepts(t, feedback | RenderingScope.DEPTH_READ_ONLY)) scopeBits = feedback | RenderingScope.DEPTH_READ_ONLY;
            if (scope.accepts(t, scopeBits)) {
                final long generation = scope.generation();
                if (!buffersWait(commands.storage(), generation) && images.fitScope(commands, generation)) {
                    images.merge();
                    return scopeBits;
                }
            }
            scope.end();
            scopeBits = feedback;
        }
        access(r);
        images.require(commands);
        return scopeBits;
    }

    private boolean buffersWait(ResourceAccessTracker storage, long scope) {
        return buffers0.wouldBarrier(storage, scope) || buffers1.wouldBarrier(storage, scope) || fetched.wouldBarrier(storage, scope);
    }

    private void access(Recorder r) {
        final ResourceAccessTracker storage = r.commands().storage();
        buffers0.access(storage);
        buffers1.access(storage);
        fetched.access(storage);
    }

    void recorded(Recorder r) {
        final CommandRecorder commands = r.commands();
        final ResourceAccessTracker storage = commands.storage();
        final long scope = this.r.scope.isOpen() ? this.r.scope.generation() : NO_SCOPE;
        buffers0.recorded(storage, scope);
        buffers1.recorded(storage, scope);
        fetched.recorded(storage, scope);
        if (scope != imagesRecordedIn) {
            images.recorded(commands, scope);
            imagesRecordedIn = scope;
        }
    }

    @Override
    public void destroy() {
        storageImages.destroy();
        if (zeros != null) zeros.destroy();
        if (discarded != null) discarded.destroy();
    }
}
