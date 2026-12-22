package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.Hashing;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.StorageBufferBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDL_GPUStorageBufferReadWriteBinding;
import org.lwjgl.sdl.SDL_GPUStorageTextureReadWriteBinding;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLGPU.*;

public final class ComputeBinder implements ComputeDispatchSink {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");
    private static final Tracy.ZoneId Z_SDL_COMPUTE_PASS = Tracy.zoneId("sdlComputePass", Tracy.COLOR_TERRAIN);
    private final IntOpenHashSet loggedRoWithoutReadUsage = new IntOpenHashSet();
    private final LongOpenHashSet loggedMissingBindings = new LongOpenHashSet();

    private void warnRoWithoutReadUsage(ContextState st, int glId, int unit, int usage) {
        if (!loggedRoWithoutReadUsage.add(glId)) return;
        LOG.warn("[ComputeBinder] program {} binds texture {} at image unit {} as a readonly storage image, but its usage 0x{} lacks COMPUTE_STORAGE_READ; skipping the dispatch", st.boundProgram, glId, unit, Integer.toHexString(usage));
    }

    private void warnMissingBinding(ContextState st, int kindId, String kind, int slotOrUnit, boolean dropped) {
        final long key = ((long) st.boundProgram << 32) | ((long) kindId << 9) | ((long) (dropped ? 1 : 0) << 8) | (slotOrUnit & 0xFFL);
        if (!loggedMissingBindings.add(key)) return;
        LOG.warn("[ComputeBinder] program " + st.boundProgram + " has nothing bound at " + kind + " " + slotOrUnit + (dropped ? "; skipping the dispatch" : "; substituting a zeroed stand-in"), new Throwable("binding site"));
    }

    private final Device device;
    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final ShaderManager shaderManager;
    private final SamplerBinder samplerBinder;
    private final FBOClearTracker fboClearTracker;
    private boolean droppedDispatchWarned;
    private ShaderManager.ProgramObject lastUniformProgram;
    private long lastUniformCb;
    private long[] samplerOverrides;
    private long[] rwBufferOverrides;
    private ByteBuffer[] uniformBlockOverrides;

    public void setSamplerOverrides(long[] byUnit) {
        samplerOverrides = byUnit;
    }

    public void setReadWriteStorageBufferOverrides(long[] byGlSlot) {
        rwBufferOverrides = byGlSlot;
    }

    public void setUniformBlockOverrides(ByteBuffer[] byIndex) {
        uniformBlockOverrides = byIndex;
    }

    public long samplerHandle(int samplerObject, int glTexId) {
        return samplerBinder.getSampler(samplerObject, glTexId);
    }

    public ComputeBinder(Device device, FrameManager frameManager, ResourceManager resourceManager, ShaderManager shaderManager, SamplerBinder samplerBinder, FBOClearTracker fboClearTracker) {
        this.device = device;
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.shaderManager = shaderManager;
        this.samplerBinder = samplerBinder;
        this.fboClearTracker = fboClearTracker;
    }

    public void executeComputeDispatch(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect) {
        executeComputeDispatch(st, gx, gy, gz, indirectHandle, indirect, 0);
    }

    public void executeComputeDispatch(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect, int indirectOffset) {
        Tracy.beginZone(Z_SDL_COMPUTE_PASS);
        try {
            if (st.computeBatchRequested) {
                executeInBatchScope(st, gx, gy, gz, indirectHandle, indirect, indirectOffset);
                return;
            }
            final long pass = beginBatchedComputeDispatch(st, false);
            if (pass == 0) return;
            if (indirect) SDL_DispatchGPUComputeIndirect(pass, indirectHandle, indirectOffset);
            else SDL_DispatchGPUCompute(pass, gx, gy, gz);
            SDL_EndGPUComputePass(pass);
            frameManager.noteComputePassEnded();
        } finally {
            Tracy.endZone();
        }
    }

    private void executeInBatchScope(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect, int indirectOffset) {
        final ShaderManager.ProgramObject prog = computeProgram(st);
        final ShaderManager.ComputeAliasVariant variant = prog != null ? aliasVariant(st, prog) : null;
        if (st.computeBatchPass != 0 && variant == st.computeBatchVariant && canJoinBatch(st, prog)) {
            final ShaderManager.ComputeBindingMap map = variant != null ? variant.bindingMap : prog.computeBindingMap;
            if (!needsSamplerPromotion(st, prog, map) && (!FBOClearTracker.hasPendingClears(st) || !fboClearTracker.hasPendingClear(st, st.computeFlushGlIds, collectComputeTextures(st, prog, map)))) {
                frameManager.noteComputeBatchJoin();
                final long pass = st.computeBatchPass;
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    final boolean ok = bindComputeSamplers(st, prog, pass, map.samplerGlSlots(), map.samplerNames(), stack)
                        && bindRoStorageTextures(st, prog, pass, map, stack)
                        && bindRoStorageBuffers(st, pass, map.roSsboGlSlots(), stack);
                    if (!ok) return;
                }
                pushComputeUboData(st, frameManager.getCommandBuffer(), prog, map.uboGlSlots());
                if (indirect) SDL_DispatchGPUComputeIndirect(pass, indirectHandle, indirectOffset);
                else SDL_DispatchGPUCompute(pass, gx, gy, gz);
                return;
            }
        }

        endBatchPassIfOpen(st);
        if (prog == null) return;
        final long pass = beginComputePass(st, prog, variant, true, true);
        if (pass == 0) return;
        st.computeBatchPass = pass;
        st.computeBatchProgram = st.boundProgram;
        st.computeBatchVariant = variant;
        snapshotRwBindings(st, prog);
        if (indirect) SDL_DispatchGPUComputeIndirect(pass, indirectHandle, indirectOffset);
        else SDL_DispatchGPUCompute(pass, gx, gy, gz);
    }

    public void endBatchPassIfOpen(ContextState st) {
        if (st.computeBatchPass != 0) {
            SDL_EndGPUComputePass(st.computeBatchPass);
            frameManager.noteComputePassEnded();
            st.computeBatchPass = 0;
            st.computeBatchProgram = 0;
            st.computeBatchRwBufCount = -1;
            st.computeBatchRwTexCount = -1;
            st.computeBatchVariant = null;
        }
    }

    private void snapshotRwBindings(ContextState st, ShaderManager.ProgramObject prog) {
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int[] bufSlots = map.rwSsboGlSlots();
        for (int i = 0; i < bufSlots.length; i++) {
            st.computeBatchRwBufs[i] = resolveStorageBufHandle(st, bufSlots[i]);
        }
        st.computeBatchRwBufCount = bufSlots.length;
        final int[] texSlots = map.rwStorageTextureGlSlots();
        for (int i = 0; i < texSlots.length; i++) {
            final int unit = imageUnit(prog, map.rwStorageTextureNames(), i, texSlots[i]);
            final long real = resolveStorageTexHandle(st, unit);
            st.computeBatchRwTexs[i] = real != 0 ? real : standInStorageTex(st, map, i, unit, true);
            st.computeBatchRwTexLevels[i] = real != 0 ? st.boundStorageTextureLevel[unit] : 0;
        }
        st.computeBatchRwTexCount = texSlots.length;
    }

    private boolean canJoinBatch(ContextState st, ShaderManager.ProgramObject prog) {
        if (prog == null || !prog.linked || prog.sdlComputePipeline == 0) return false;
        if (st.boundProgram != st.computeBatchProgram) return false;
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int[] bufSlots = map.rwSsboGlSlots();
        if (st.computeBatchRwBufCount != bufSlots.length) return false;
        for (int i = 0; i < bufSlots.length; i++) {
            if (resolveStorageBufHandle(st, bufSlots[i]) != st.computeBatchRwBufs[i]) return false;
        }
        final int[] texSlots = map.rwStorageTextureGlSlots();
        if (st.computeBatchRwTexCount != texSlots.length) return false;
        for (int i = 0; i < texSlots.length; i++) {
            final int unit = imageUnit(prog, map.rwStorageTextureNames(), i, texSlots[i]);
            final long real = resolveStorageTexHandle(st, unit);
            if ((real != 0 ? real : standInStorageTex(st, map, i, unit, true)) != st.computeBatchRwTexs[i]) return false;
            if ((real != 0 ? st.boundStorageTextureLevel[unit] : 0) != st.computeBatchRwTexLevels[i]) return false;
        }
        return true;
    }

    @Override
    public long beginBatchedComputeDispatch(ContextState st, boolean cycleRwBuffers) {
        final ShaderManager.ProgramObject prog = computeProgram(st);
        return prog != null ? beginComputePass(st, prog, aliasVariant(st, prog), cycleRwBuffers, true) : 0;
    }

    public long beginComputePassWithoutStorageBuffers(ContextState st, ShaderManager.ComputeAliasVariant variant) {
        final ShaderManager.ProgramObject prog = computeProgram(st);
        return prog != null ? beginComputePass(st, prog, variant, false, false) : 0;
    }

    public ShaderManager.ComputeAliasVariant aliasVariant(ContextState st) {
        final ShaderManager.ProgramObject prog = computeProgram(st);
        return prog != null ? aliasVariant(st, prog) : null;
    }

    private ShaderManager.ProgramObject computeProgram(ContextState st) {
        if (st.boundProgram == 0) return null;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        return prog != null && prog.linked && prog.sdlComputePipeline != 0 ? prog : null;
    }

    public boolean bindRoStorageBufferHandles(long pass, ContextState st, long[] handlesByGlSlot) {
        if (pass == 0) return false;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (prog == null || !prog.linked) return false;
        final int[] slots = prog.computeBindingMap.roSsboGlSlots();
        if (slots.length == 0) return true;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final PointerBuffer ptrs = stack.mallocPointer(slots.length);
            for (int i = 0; i < slots.length; i++) {
                long handle = slots[i] < handlesByGlSlot.length ? handlesByGlSlot[slots[i]] : 0;
                if (handle == 0) handle = resourceManager.getOrCreateFallbackStorageBuffer();
                if (handle == 0) return false;
                ptrs.put(i, handle);
            }
            SDL_BindGPUComputeStorageBuffers(pass, 0, ptrs);
        }
        return true;
    }

    public boolean rebindSamplers(long pass, ContextState st, ShaderManager.ComputeAliasVariant variant) {
        if (pass == 0) return false;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (prog == null || !prog.linked) return false;
        final ShaderManager.ComputeBindingMap map = variant != null ? variant.bindingMap : prog.computeBindingMap;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return bindComputeSamplers(st, prog, pass, map.samplerGlSlots(), map.samplerNames(), stack);
        }
    }

    public void promoteToSamplers(ContextState st, int[] glTextures) {
        if (samplerBinder.promoteTextures(glTextures)) st.samplerBindGen++;
    }

    private static int samplerTexture(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeBindingMap map, int i) {
        return st.boundTextures[samplerUnit(st, prog, map.samplerNames(), i, map.samplerGlSlots()[i])];
    }

    private boolean needsSamplerPromotion(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeBindingMap map) {
        for (int i = 0; i < map.samplerGlSlots().length; i++) {
            if (samplerBinder.needsSamplerUsage(samplerTexture(st, prog, map, i))) return true;
        }
        return false;
    }

    private void promoteSamplers(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeBindingMap map) {
        boolean promoted = false;
        for (int i = 0; i < map.samplerGlSlots().length; i++) promoted |= samplerBinder.promoteToSampler(samplerTexture(st, prog, map, i));
        if (promoted) st.samplerBindGen++;
    }

    private int collectComputeTextures(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeBindingMap map) {
        final int[] ids = st.computeFlushGlIds;
        int n = 0;
        final int[] samplerSlots = map.samplerGlSlots();
        for (int i = 0; i < samplerSlots.length; i++) {
            ids[n++] = samplerTexture(st, prog, map, i);
        }
        final int[] roSlots = map.roStorageTextureGlSlots();
        for (int i = 0; i < roSlots.length; i++) {
            ids[n++] = st.boundStorageTextureByUnit[imageUnit(prog, map.roStorageTextureNames(), i, roSlots[i])];
        }
        final int[] rwSlots = map.rwStorageTextureGlSlots();
        for (int i = 0; i < rwSlots.length; i++) {
            ids[n++] = st.boundStorageTextureByUnit[imageUnit(prog, map.rwStorageTextureNames(), i, rwSlots[i])];
        }
        return n;
    }

    private ShaderManager.ComputeAliasVariant aliasVariant(ContextState st, ShaderManager.ProgramObject prog) {
        if (!device.isVulkan()) return null;
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        if (st.computeAliasMap != map || st.computeAliasSamplerGen != st.samplerBindGen || st.computeAliasImageGen != st.imageBindGen || !aliasFormatsCurrent(st, st.computeAliasVariant)) {
            st.computeAliasVariant = scanAliases(st, prog, map);
            st.computeAliasSamplerGen = st.samplerBindGen;
            st.computeAliasImageGen = st.imageBindGen;
        }
        final ShaderManager.ComputeAliasVariant v = st.computeAliasVariant;
        return v != null && v.pipeline != 0 ? v : null;
    }

    private boolean aliasFormatsCurrent(ContextState st, ShaderManager.ComputeAliasVariant v) {
        if (v == null) return true;
        for (int j = 0; j < v.formatByImage.length; j++) {
            if (v.formatByImage[j] == 0) continue;
            final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(st.boundStorageTextureByUnit[st.computeAliasImageUnits[j]]);
            if (meta == null || meta.glFormat() != v.formatByImage[j]) return false;
        }
        return true;
    }

    private ShaderManager.ComputeAliasVariant scanAliases(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeBindingMap map) {
        st.computeAliasMap = map;
        final int[] samplerSlots = map.samplerGlSlots();
        final int[] imageSlots = map.rwStorageTextureGlSlots();
        final int[] imageBySampler = st.computeAliasImageBySampler;
        final int[] formatByImage = st.computeAliasFormatByImage;
        final int[] imageUnits = st.computeAliasImageUnits;
        if (samplerSlots.length == 0 || imageSlots.length == 0) return null;
        for (int j = 0; j < imageSlots.length; j++) {
            imageUnits[j] = imageUnit(prog, map.rwStorageTextureNames(), j, imageSlots[j]);
            formatByImage[j] = 0;
        }
        boolean any = false;
        for (int i = 0; i < samplerSlots.length; i++) {
            imageBySampler[i] = -1;
            final int texGlId = samplerTexture(st, prog, map, i);
            if (texGlId == 0) continue;
            for (int j = 0; j < imageSlots.length; j++) {
                final int unit = imageUnits[j];
                if (st.boundStorageTextureByUnit[unit] != texGlId) continue;
                final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texGlId);
                if (meta == null) {
                    st.computeAliasMap = null;
                    break;
                }
                if (st.boundStorageTextureLevel[unit] != 0) {
                    shaderManager.warnComputeAlias(st.boundProgram, map, i, "it binds the image at mip level " + st.boundStorageTextureLevel[unit]);
                    break;
                }
                imageBySampler[i] = j;
                formatByImage[j] = meta.glFormat();
                any = true;
                break;
            }
        }
        return any ? shaderManager.getOrBuildComputeAliasVariant(st.boundProgram, prog, imageBySampler, samplerSlots.length, formatByImage, imageSlots.length) : null;
    }

    private long beginComputePass(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeAliasVariant variant, boolean cycleRwBuffers, boolean bindRoBuffers) {
        final ShaderManager.ComputeBindingMap map = variant != null ? variant.bindingMap : prog.computeBindingMap;
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        promoteSamplers(st, prog, map);
        if (FBOClearTracker.hasPendingClears(st)) fboClearTracker.flushPendingClearsForTextures(st, st.computeFlushGlIds, collectComputeTextures(st, prog, map));

        frameManager.endCopyPassIfActive();
        final long cb = frameManager.getCommandBuffer();
        if (cb == 0) {
            FrameManager.warnDroppedOutsideFrame(droppedDispatchWarned, "compute dispatch");
            droppedDispatchWarned = true;
            return 0;
        }

        final int[] samplerSlots = map.samplerGlSlots();
        final int[] rwTexSlots = map.rwStorageTextureGlSlots();
        final int[] roBufSlots = map.roSsboGlSlots();
        final int[] rwBufSlots = map.rwSsboGlSlots();
        final int[] uboSlots = map.uboGlSlots();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_GPUStorageTextureReadWriteBinding.Buffer rwTex;
            if (rwTexSlots.length == 0) {
                rwTex = null;
            } else {
                rwTex = buildRwTextureBindings(st, prog, map, stack);
                if (rwTex == null) return 0;
            }
            final SDL_GPUStorageBufferReadWriteBinding.Buffer rwBuf;
            if (rwBufSlots.length == 0) {
                rwBuf = null;
            } else {
                rwBuf = buildRwBufferBindings(st, rwBufSlots, stack, cycleRwBuffers);
                if (rwBuf == null) return 0;
            }

            final long pass = SDL_BeginGPUComputePass(cb, rwTex, rwBuf);
            if (pass == 0) return 0;
            frameManager.noteComputePassBegun();
            if (rwTex != null) {
                for (int i = 0; i < rwTex.limit(); i++) {
                    final long handle = MemoryAccess.getAddress(rwTex.address(i) + SDL_GPUStorageTextureReadWriteBinding.TEXTURE);
                    resourceManager.markTextureWritten(handle);
                    resourceManager.markTextureContentDefined(handle);
                }
            }

            final boolean ok = bindComputeSamplers(st, prog, pass, samplerSlots, map.samplerNames(), stack)
                && bindRoStorageTextures(st, prog, pass, map, stack)
                && (!bindRoBuffers || bindRoStorageBuffers(st, pass, roBufSlots, stack));
            if (!ok) {
                SDL_EndGPUComputePass(pass);
                frameManager.noteComputePassEnded();
                return 0;
            }
            pushComputeUboData(st, cb, prog, uboSlots);

            SDL_BindGPUComputePipeline(pass, variant != null ? variant.pipeline : prog.sdlComputePipeline);
            return pass;
        }
    }

    @Override
    public void dispatchInBatch(long pass, int gx, int gy, int gz) {
        if (pass == 0) return;
        SDL_DispatchGPUCompute(pass, gx, gy, gz);
    }

    @Override
    public void rebindRoStorageBuffers(ContextState st, long pass) {
        if (pass == 0) return;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (prog == null || !prog.linked) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            bindRoStorageBuffers(st, pass, prog.computeBindingMap.roSsboGlSlots(), stack);
        }
    }

    @Override
    public void endBatchedComputeDispatch(long pass) {
        if (pass == 0) return;
        SDL_EndGPUComputePass(pass);
        frameManager.noteComputePassEnded();
    }

    @Override
    public void pushPendingComputeUniforms(ContextState st) {
        final int programId = st.boundProgram;
        if (programId == 0) return;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(programId);
        if (prog == null || !prog.linked) return;
        final long cb = frameManager.getCommandBuffer();
        if (cb == 0) return;
        final int[] uboSlots = prog.computeBindingMap.uboGlSlots();
        if (uboSlots.length == 0) return;
        pushComputeUboData(st, cb, prog, uboSlots);
    }

    private long resolveStorageTexHandle(ContextState st, int unit) {
        final int glId = st.boundStorageTextureByUnit[unit];
        return glId != 0 ? resourceManager.getTextureHandle(glId) : 0;
    }

    private long standInStorageTex(ContextState st, ShaderManager.ComputeBindingMap map, int i, int unit, boolean readWrite) {
        final int[] formats = readWrite ? map.rwStorageTextureFormats() : map.roStorageTextureFormats();
        final int[] targets = readWrite ? map.rwStorageTextureTargets() : map.roStorageTextureTargets();
        if (i >= formats.length || i >= targets.length) return 0;

        final int glFormat = formats[i] != 0 ? formats[i] : st.boundStorageTextureFormat[unit];
        if (glFormat == 0) return 0;
        return resourceManager.getOrCreateComputeStandInTexture(glFormat, targets[i], readWrite);
    }

    private static int samplerUnit(ContextState st, ShaderManager.ProgramObject prog, String[] names, int i, int binding) {
        return resolveUnit(prog.samplerTextureUnits, names, i, binding, st.boundTextures.length);
    }

    private static int imageUnit(ShaderManager.ProgramObject prog, String[] names, int i, int binding) {
        return resolveUnit(prog.imageTextureUnits, names, i, binding, ContextState.MAX_IMAGE_UNITS);
    }

    /** Compiler bindings are numbered across all resources, so an unassigned one may lie past the last unit; it then reads GL's initial unit 0. */
    private static int resolveUnit(Object2IntOpenHashMap<String> unitsByName, String[] names, int i, int binding, int unitCount) {
        int unit = binding;
        if (names != null && i < names.length) {
            final String name = names[i];
            if (name != null && unitsByName.containsKey(name)) unit = unitsByName.getInt(name);
        }
        return unit >= 0 && unit < unitCount ? unit : 0;
    }

    private long resolveStorageBufHandle(ContextState st, int slot) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        final int glId = StorageBufferBinder.glBufferForSlot(resourceManager, st, prog != null ? prog.compute.bufferTextureUnits : ShaderManager.ProgramObject.EMPTY_UNITS, slot);
        return resourceManager.getTextureStoreHandle(glId);
    }

    private SDL_GPUStorageTextureReadWriteBinding.Buffer buildRwTextureBindings(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeBindingMap map, MemoryStack stack) {
        final int[] units = map.rwStorageTextureGlSlots();
        final SDL_GPUStorageTextureReadWriteBinding.Buffer buf = SDL_GPUStorageTextureReadWriteBinding.calloc(units.length, stack);
        for (int i = 0; i < units.length; i++) {
            final int unit = imageUnit(prog, map.rwStorageTextureNames(), i, units[i]);
            long handle = resolveStorageTexHandle(st, unit);
            int level = st.boundStorageTextureLevel[unit];
            if (handle == 0) {
                handle = standInStorageTex(st, map, i, unit, true);
                level = 0;
                if (handle == 0) {
                    warnMissingBinding(st, 0, "RW storage image unit", unit, true);
                    return null;
                }
                warnMissingBinding(st, 0, "RW storage image unit", unit, false);
            }
            buf.get(i).texture(handle).mip_level(level).layer(0).cycle(false);
        }
        buf.position(0);
        return buf;
    }

    private SDL_GPUStorageBufferReadWriteBinding.Buffer buildRwBufferBindings(ContextState st, int[] slots, MemoryStack stack, boolean cycle) {
        final SDL_GPUStorageBufferReadWriteBinding.Buffer buf = SDL_GPUStorageBufferReadWriteBinding.calloc(slots.length, stack);
        for (int i = 0; i < slots.length; i++) {
            final long handle = rwBufferOverrides != null && slots[i] < rwBufferOverrides.length ? rwBufferOverrides[slots[i]] : resolveStorageBufHandle(st, slots[i]);

            if (handle == 0) { warnMissingBinding(st, 1, "RW storage buffer slot", slots[i], true); return null; }
            buf.get(i).buffer(handle).cycle(cycle);
            st.frameUses.add(handle);
        }
        buf.position(0);
        return buf;
    }

    private boolean bindComputeSamplers(ContextState st, ShaderManager.ProgramObject prog, long pass, int[] units, String[] names, MemoryStack stack) {
        if (units.length == 0) return true;
        final SDL_GPUTextureSamplerBinding.Buffer buf = SDL_GPUTextureSamplerBinding.calloc(units.length, stack);
        for (int i = 0; i < units.length; i++) {
            final int unit = samplerUnit(st, prog, names, i, units[i]);
            final int texGlId = st.boundTextures[unit];
            long texHandle = texGlId != 0 ? resourceManager.getTextureHandle(texGlId) : 0;
            if (texHandle == 0) {
                texHandle = resourceManager.getOrCreateFallbackTexture();
                if (texHandle == 0) { warnMissingBinding(st, 2, "sampler texture unit", unit, true); return false; }
                warnMissingBinding(st, 2, "sampler texture unit", unit, false);
            }
            final long override = samplerOverrides != null && unit >= 0 && unit < samplerOverrides.length ? samplerOverrides[unit] : 0;
            long sampHandle = override != 0 ? override : samplerBinder.getSamplerForUnit(st, unit, texGlId);
            if (sampHandle == 0) {
                sampHandle = resourceManager.getOrCreateDefaultSampler();
                if (sampHandle == 0) { warnMissingBinding(st, 3, "sampler unit", unit, true); return false; }
                warnMissingBinding(st, 3, "sampler unit", unit, false);
            }
            buf.get(i).texture(texHandle).sampler(sampHandle);
        }
        buf.position(0);
        SDL_BindGPUComputeSamplers(pass, 0, buf);
        return true;
    }

    private boolean bindRoStorageTextures(ContextState st, ShaderManager.ProgramObject prog, long pass, ShaderManager.ComputeBindingMap map, MemoryStack stack) {
        final int[] units = map.roStorageTextureGlSlots();
        if (units.length == 0) return true;
        final PointerBuffer ptrs = stack.mallocPointer(units.length);
        for (int i = 0; i < units.length; i++) {
            final int unit = imageUnit(prog, map.roStorageTextureNames(), i, units[i]);
            long handle = resolveStorageTexHandle(st, unit);
            if (handle == 0) {
                handle = standInStorageTex(st, map, i, unit, false);
                if (handle == 0) { warnMissingBinding(st, 4, "RO storage image unit", unit, true); return false; }
                warnMissingBinding(st, 4, "RO storage image unit", unit, false);
                ptrs.put(i, handle);
                continue;
            }
            final int glId = st.boundStorageTextureByUnit[unit];
            final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
            if (meta != null && (meta.usage() & SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ) == 0) {
                warnRoWithoutReadUsage(st, glId, unit, meta.usage());
                return false;
            }
            ptrs.put(i, handle);
        }
        SDL_BindGPUComputeStorageTextures(pass, 0, ptrs);
        return true;
    }

    private boolean bindRoStorageBuffers(ContextState st, long pass, int[] slots, MemoryStack stack) {
        if (slots.length == 0) return true;
        final PointerBuffer ptrs = stack.mallocPointer(slots.length);
        for (int i = 0; i < slots.length; i++) {
            long handle = resolveStorageBufHandle(st, slots[i]);
            if (handle == 0) {
                handle = resourceManager.getOrCreateFallbackStorageBuffer();
                if (handle == 0) { warnMissingBinding(st, 5, "RO storage buffer slot", slots[i], true); return false; }
                warnMissingBinding(st, 5, "RO storage buffer slot", slots[i], false);
            }
            ptrs.put(i, handle);
            st.frameUses.add(handle);
        }
        SDL_BindGPUComputeStorageBuffers(pass, 0, ptrs);
        return true;
    }

    public ByteBuffer uniformBlockView(ContextState st, ShaderManager.ProgramObject prog, int i) {
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int[] uboSlots = map.uboGlSlots();
        final int[] declaredSizes = map.uboSizes();
        if (i >= uboSlots.length) return null;
        final int slot = uboSlots[i];
        final int bufGlId = st.boundUboByIndex[slot];
        if (bufGlId == 0) return null;
        final ByteBuffer shadow = resourceManager.getUboShadow(bufGlId);
        if (shadow == null) return null;
        final int offset = st.uboRangeOffset[slot];
        if (offset < 0 || offset >= shadow.capacity()) return null;
        int size = (i < declaredSizes.length && declaredSizes[i] > 0) ? declaredSizes[i] : shadow.capacity() - offset;
        final int rangeSize = st.uboRangeSize[slot];
        if (rangeSize > 0) size = Math.min(size, rangeSize);
        size = Math.min(size, shadow.capacity() - offset);
        if (size <= 0) return null;
        final ByteBuffer view = frameManager.getUboPushView(bufGlId, shadow);
        view.position(offset).limit(offset + size);
        return view;
    }

    private void pushComputeUboData(ContextState st, long cb, ShaderManager.ProgramObject prog, int[] uboSlots) {
        if (prog.lastComputeUboHash == null || prog.lastComputeUboHash.length != uboSlots.length) {
            prog.lastComputeUboHash = new long[uboSlots.length];
            prog.lastComputeCb = 0;
            prog.lastComputeFrame = 0;
        }
        final long curFrame = frameManager.getFrameNumber();
        final boolean cacheValid = cb == prog.lastComputeCb && curFrame == prog.lastComputeFrame
            && lastUniformProgram == prog && lastUniformCb == cb;
        final long[] cache = prog.lastComputeUboHash;
        if (!cacheValid) {
            for (int i = 0; i < cache.length; i++) cache[i] = 0L;
            prog.lastComputeCb = cb;
            prog.lastComputeFrame = curFrame;
        }
        lastUniformProgram = prog;
        lastUniformCb = cb;
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final boolean[] isDefault = map.uboIsDefaultBlock();
        final UniformStaging us = st.uniformStaging(prog);
        for (int i = 0; i < uboSlots.length; i++) {
            final ByteBuffer view;
            if (i < isDefault.length && isDefault[i]) {
                view = us.uniformBuf[ShaderType.COMPUTE.ordinal()];
                if (view == null || prog.compute.uboSize <= 0) continue;
                view.position(0).limit(prog.compute.uboSize);
            } else if (uniformBlockOverrides != null && i < uniformBlockOverrides.length && uniformBlockOverrides[i] != null) {
                view = uniformBlockOverrides[i];
                view.position(0);
                if (!view.hasRemaining()) continue;
            } else {
                view = uniformBlockView(st, prog, i);
                if (view == null) continue;
            }
            final int pos = view.position();
            final int len = view.remaining();
            final long hash = Hashing.hashBytes(view, pos, len);
            if (cache[i] == hash && hash != 0L) {
                continue;
            }
            SDL_PushGPUComputeUniformData(cb, i, view);
            cache[i] = hash;
        }
    }
}
