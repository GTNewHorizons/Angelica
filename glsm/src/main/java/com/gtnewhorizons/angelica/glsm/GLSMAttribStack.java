package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredDepthColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.stacks.BlendStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.CowDepths;
import com.gtnewhorizons.angelica.glsm.stacks.CowDispatch;
import com.gtnewhorizons.angelica.glsm.stacks.CowStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.RetainedState;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import com.gtnewhorizons.angelica.glsm.states.BooleanState;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.glsm.states.SamplerUnitArray;
import com.gtnewhorizons.angelica.glsm.states.TextureBinding;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_ATTRIB_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.RETAINED_SLOT;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.primaryContext;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.warnOnce;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMAttribStack {

    private GLSMAttribStack() {}

    public static long attribPushes;
    public static long attribSlotsSaved;
    public static long attribValueRestores;
    public static long attribBackendCalls;
    public static long attribDiscards;

    /** Register a state stack id as modified at the current depth (called from beforeModify). */
    public static void registerModifiedState(GLContextState c, int id) {
        if (c.attribDepth > 0) {
            final int depth = c.attribDepth - 1;
            c.modifiedIds[depth][c.modifiedCount[depth]++] = id;
            if (!c.poppingAttributes) {
                attribSlotsSaved++;
            }
        }
    }

    static final int CLIENT_ATTRIB_STACK_DEPTH = 16;
    private static final int SAVED_RESTART = 1;
    private static final int SAVED_RESTART_FIXED = 2;
    public static void glPushClientAttrib(int mask) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final int sp = glCtx.clientAttribStackPointer;
        if (sp < CLIENT_ATTRIB_STACK_DEPTH) {
            glCtx.clientAttribSavedMask[sp] = mask;
            if ((mask & GL11.GL_CLIENT_PIXEL_STORE_BIT) != 0) {
                glCtx.clientAttribSavedPixelPack[sp] = glCtx.pixelPackState;
                glCtx.clientAttribSavedPixelUnpack[sp] = glCtx.pixelUnpackState;
                glCtx.clientAttribSavedPackBuffer[sp] = glCtx.boundPixelPackBuffer;
                glCtx.clientAttribSavedUnpackBuffer[sp] = glCtx.boundPixelUnpackBuffer;
            }
            if ((mask & GL11.GL_CLIENT_VERTEX_ARRAY_BIT) != 0) {
                VAOManager.ClientArrays saved = glCtx.clientAttribSavedArrays[sp];
                if (saved == null) glCtx.clientAttribSavedArrays[sp] = saved = new VAOManager.ClientArrays();
                saved.boundVAO = glCtx.boundVAO;
                saved.boundVBO = glCtx.boundVBO;
                saved.boundEBO = glCtx.vaos.boundEBO;
                saved.clientActiveTextureUnit = glCtx.clientActiveTextureUnit;
                glCtx.vaos.saveClientArrays(saved);
                glCtx.clientAttribSavedRestart[sp] = (glCtx.primitiveRestartState.isEnabled() ? SAVED_RESTART : 0)
                    | (glCtx.primitiveRestartFixedIndexState.isEnabled() ? SAVED_RESTART_FIXED : 0);
                glCtx.clientAttribSavedRestartIndex[sp] = glCtx.primitiveRestartIndex;
            }
            glCtx.clientAttribStackPointer = sp + 1;
        } else {
            recordError(GL11.GL_STACK_OVERFLOW);
        }
    }

    public static void glPopClientAttrib() {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (glCtx.clientAttribStackPointer > 0) {
            final int sp = --glCtx.clientAttribStackPointer;
            final int mask = glCtx.clientAttribSavedMask[sp];
            if ((mask & GL11.GL_CLIENT_PIXEL_STORE_BIT) != 0) {
                final PixelStoreState pack = glCtx.clientAttribSavedPixelPack[sp];
                final PixelStoreState unpack = glCtx.clientAttribSavedPixelUnpack[sp];
                glCtx.clientAttribSavedPixelPack[sp] = null;
                glCtx.clientAttribSavedPixelUnpack[sp] = null;
                PixelStoreState.applyDiff(glCtx.pixelPackState, pack, true);
                glCtx.pixelPackState = pack;
                PixelStoreState.applyDiff(glCtx.pixelUnpackState, unpack, false);
                glCtx.pixelUnpackState = unpack;
                final int packBuffer = glCtx.clientAttribSavedPackBuffer[sp];
                if (glCtx.boundPixelPackBuffer != packBuffer) GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
                final int unpackBuffer = glCtx.clientAttribSavedUnpackBuffer[sp];
                if (glCtx.boundPixelUnpackBuffer != unpackBuffer) GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            }
            if ((mask & GL11.GL_CLIENT_VERTEX_ARRAY_BIT) != 0) {
                if (!restoreClientArrays(glCtx, glCtx.clientAttribSavedArrays[sp])) return;
                final int restart = glCtx.clientAttribSavedRestart[sp];
                glCtx.primitiveRestartState.setEnabled((restart & SAVED_RESTART) != 0);
                glCtx.primitiveRestartFixedIndexState.setEnabled((restart & SAVED_RESTART_FIXED) != 0);
                GLSMDraws.restorePrimitiveRestartIndex(glCtx, glCtx.clientAttribSavedRestartIndex[sp]);
            }
        } else {
            recordError(GL11.GL_STACK_UNDERFLOW);
        }
    }

    private static boolean restoreClientArrays(GLContextState glCtx, VAOManager.ClientArrays saved) {
        final VAOManager vaos = glCtx.vaos;
        if (!vaos.vaoMap.containsKey(saved.boundVAO)) return false;
        GLSMVertexInput.bindVertexArrayInternal(glCtx, saved.boundVAO);
        glCtx.clientActiveTextureUnit = saved.clientActiveTextureUnit;
        if (vaos.isSavedVboLive(saved)) {
            final int changed = vaos.restoreClientArrays(saved);
            for (int pointers = changed & 0xFFFF; pointers != 0; pointers &= pointers - 1) {
                GLSMVertexInput.pointAttrib(glCtx, Integer.numberOfTrailingZeros(pointers));
            }
            for (int enables = changed >>> 16; enables != 0; enables &= enables - 1) {
                GLSMVertexInput.syncAttribEnable(glCtx, Integer.numberOfTrailingZeros(enables));
            }
            if (glCtx.boundVBO != saved.boundVBO) GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, saved.boundVBO);
        }
        if (vaos.boundEBO != saved.boundEBO && vaos.isSavedEboLive(saved)) GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, saved.boundEBO);
        return true;
    }

    public static void pushState(int mask) {
        pushStateLive(StateSet.forMask(mask));
    }

    public static int pushState(StateSet set) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            final int token = ctx().attribDepth + DisplayListManager.virtualStateDepth(mode);
            if (token >= MAX_ATTRIB_STACK_DEPTH) {
                throw new IllegalStateException("Attrib stack overflow: max depth " + MAX_ATTRIB_STACK_DEPTH + " reached");
            }
            DisplayListManager.recordPushState(set);
            if (mode == RecordMode.COMPILE) {
                return token;
            }
        }
        return pushStateLive(set);
    }

    static int pushStateLive(StateSet set) {
        attribPushes++;
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.pushAttrib();
        if (glCtx.attribDepth >= MAX_ATTRIB_STACK_DEPTH) {
            throw new IllegalStateException("Attrib stack overflow: max depth " + MAX_ATTRIB_STACK_DEPTH + " reached");
        }
        final int depthBefore = glCtx.attribDepth;
        glCtx.attribSets[depthBefore] = set;
        glCtx.savedBatchStateGen[depthBefore] = glCtx.batchStateGeneration;
        glCtx.saveGenerations(depthBefore);

        snapshotGenerations(glCtx, set.bump);

        glCtx.modifiedCount[depthBefore] = 0;

        if ((set.restore & StateSet.R_PROGRAM) != 0) {
            glCtx.programStack.setValue(glCtx.activeProgram);
            glCtx.programStack.push();
            attribSlotsSaved++;
        }

        glCtx.attribDepth++;
        return depthBefore;
    }

    private static void snapshotGenerations(GLContextState glCtx, int bump) {
        final int depth = glCtx.attribDepth;
        if ((bump & StateSet.B_LIGHTING) != 0) {
            glCtx.savedLightingGen[depth] = glCtx.lightingGeneration;
        }
        if ((bump & (StateSet.B_FRAG_COLORBUF | StateSet.B_FRAG_TEXTURE | StateSet.B_FRAG_FOG)) != 0) {
            glCtx.savedFragmentGen[depth] = glCtx.fragmentGeneration;
        }
        if ((bump & StateSet.B_TRANSFORM) != 0) {
            glCtx.savedMvGen[depth] = glCtx.mvGeneration;
            glCtx.savedMvLinearGen[depth] = glCtx.mvLinearGeneration;
            glCtx.savedProjGen[depth] = glCtx.projGeneration;
            glCtx.savedTexMatGen[depth] = glCtx.texMatrixGeneration;
        }
        if ((bump & StateSet.B_CURRENT) != 0) {
            glCtx.savedColorGen[depth] = glCtx.colorGeneration;
            glCtx.savedNormalGen[depth] = glCtx.ffp.normalGeneration;
            glCtx.savedTexCoordGen[depth] = glCtx.ffp.texCoordGeneration;
        }
    }

    public static void popStateTo(int depth) {
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        while (glCtx.attribDepth + DisplayListManager.virtualStateDepth(mode) > depth) {
            if (mode == RecordMode.COMPILE && DisplayListManager.recordPopStateIfPending()) continue;
            if (mode == RecordMode.COMPILE_AND_EXECUTE) DisplayListManager.recordPopStateIfPending();
            popState();
        }
    }

    public static void popState() {
        final GLContextState glCtx = ctx();
        if (glCtx.attribDepth > 0 && glCtx.savedBatchStateGen[glCtx.attribDepth - 1] != glCtx.batchStateGeneration) {
            beforeUncapturedStateChange();
        }
        final int poppedDepth = glCtx.attribDepth;
        final StateSet set = glCtx.attribSets[poppedDepth - 1];
        glCtx.exitCapture.popAttrib(set);
        final boolean inspectAlpha = GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()
            && ((glCtx.alphaState.cowDepths().claimedAt(poppedDepth) && set.contains(glCtx.alphaState.stackId()))
                || (glCtx.alphaTest.cowDepths().claimedAt(poppedDepth) && set.contains(glCtx.alphaTest.stackId())));
        final AlphaState effectiveAlpha = inspectAlpha ? glCtx.alphaState.readEffective(glCtx.restoredAlphaScratch) : null;
        final boolean effectiveEnabled = inspectAlpha && glCtx.alphaTest.isEffectivelyEnabled();
        final int effectiveFunction = inspectAlpha ? effectiveAlpha.getFunction() : 0;
        final float effectiveReference = inspectAlpha ? effectiveAlpha.getReference() : 0.0f;
        final boolean liveEnabled = inspectAlpha && glCtx.alphaTest.isEnabled();
        final int liveFunction = inspectAlpha ? glCtx.alphaState.getFunction() : 0;
        final float liveReference = inspectAlpha ? glCtx.alphaState.getReference() : 0.0f;
        final boolean prevPoppingAttributes = glCtx.poppingAttributes;
        glCtx.poppingAttributes = true;
        try {
            glCtx.attribDepth--;
            final int restore = set.restore;

            final boolean blendSnapshotted = set.blendSnapshot
                && (glCtx.blendState.cowDepths().claimedAt(poppedDepth) || glCtx.blendMode.cowDepths().claimedAt(poppedDepth))
                && GLSMBlend.snapshotVanillaBlendFunc();

            int changed = 0;
            long unitsChanged = 0L;
            final boolean blendBefore = glCtx.blendMode.isEnabled();
            final boolean blendTouched = glCtx.blendMode.cowDepths().claimedAt(poppedDepth);
            final boolean scissorBefore = glCtx.scissorTest.isEnabled();

            if ((restore & StateSet.R_PROGRAM) != 0) {
                glCtx.programStack.setValue(glCtx.activeProgram);
                if (glCtx.programStack.topSlotChanged()) changed |= StateSet.R_PROGRAM;
                glCtx.programStack.pop();
            }

            final int depth = glCtx.attribDepth;
            final int count = glCtx.modifiedCount[depth];
            final int[] ids = glCtx.modifiedIds[depth];
            final CowStateStack<?>[] stackById = glCtx.stackById;
            final CowDepths[] depthsById = glCtx.depthsById;
            final int[] restoreBitById = glCtx.restoreBitById;
            final int[] restoreUnitById = glCtx.restoreUnitById;
            final byte[] kindById = glCtx.kindById;

            for (int i = 0; i < count; i++) {
                final int id = ids[i];
                final CowStateStack<?> cow = stackById[id];
                final byte kind = kindById[id];
                if (set.contains(id) && !(kind == CowDispatch.ARRAY && isHeldByOverride(glCtx, cow))) {
                    final int bit = restoreBitById[id];
                    if (bit != 0 && CowDispatch.topSlotChanged(kind, cow)) {
                        changed |= bit;
                        final int unit = restoreUnitById[id];
                        if (unit >= 0) unitsChanged |= 1L << Math.min(unit, 63);
                    }
                    final int slot = depthsById[id].pop();
                    if (slot >= 0) CowDispatch.restoreSlot(kind, cow, slot);
                    if (bit == 0
                        && (kind == CowDispatch.BOOLEAN
                            || kind == CowDispatch.CLIP_PLANE_BOOLEAN
                            || kind == CowDispatch.TEXTURE_UNIT_BOOLEAN)) attribValueRestores++;
                } else {
                    if (depthsById[id].discard(poppedDepth) >= 0) registerModifiedState(glCtx, id);
                    attribDiscards++;
                }
            }
            glCtx.modifiedCount[depth] = 0;

            glCtx.restoreChangedMask = changed;
            glCtx.restoreUnitChangedMask = unitsChanged;

            applyRestoredState(set, blendSnapshotted,
                capabilityClobbers(blendBefore, glCtx.blendMode.isEnabled(), blendTouched, scissorBefore, glCtx.scissorTest.isEnabled()));
        } finally {
            glCtx.poppingAttributes = prevPoppingAttributes;
        }
        if (inspectAlpha) {
            glCtx.alphaState.readEffective(glCtx.restoredAlphaScratch);
            if (effectiveEnabled != glCtx.alphaTest.isEffectivelyEnabled()
                || effectiveFunction != effectiveAlpha.getFunction()
                || Float.compare(effectiveReference, effectiveAlpha.getReference()) != 0
                || liveEnabled != glCtx.alphaTest.isEnabled()
                || liveFunction != glCtx.alphaState.getFunction()
                || Float.compare(liveReference, glCtx.alphaState.getReference()) != 0) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
        }
    }

    public static void retainModifiedState(int depth, RetainedState out) {
        final GLContextState glCtx = ctx();
        if (depth < 0 || depth != glCtx.attribDepth - 1) {
            throw new IllegalStateException("retainModifiedState: depth " + depth + " is not the open push (attrib depth " + glCtx.attribDepth + ")");
        }
        glCtx.retainedOwner = out;
        final int count = glCtx.modifiedCount[depth];
        final int[] ids = glCtx.modifiedIds[depth];
        final CowStateStack<?>[] stackById = glCtx.stackById;
        out.ensureCapacity(count);
        for (int i = 0; i < count; i++) {
            final int id = ids[i];
            stackById[id].captureSlot(RETAINED_SLOT);
            out.ids[i] = id;
        }
        out.count = count;
        out.program = glCtx.activeProgram;
        out.programGen = GLSMPrograms.programLifetimeGeneration;
    }

    public static void applyRetainedState(RetainedState in) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (glCtx.retainedOwner != in) return;
        final CowStateStack<?>[] stackById = glCtx.stackById;
        final byte[] kindById = glCtx.kindById;
        final int[] ids = in.ids;
        final int count = in.count;
        int first = 0;
        while (first < count && !CowDispatch.slotChanged(kindById[ids[first]], stackById[ids[first]], RETAINED_SLOT)) first++;
        if (first < count) applyRetainedChanges(glCtx, in, first);
        if (in.program != glCtx.activeProgram && (in.program == 0 || in.programGen == GLSMPrograms.programLifetimeGeneration)) GLSMPrograms.glUseProgram(in.program);
    }

    private static void applyRetainedChanges(GLContextState glCtx, RetainedState in, int first) {
        beforeUncapturedStateChange();
        final boolean blendSnapshotted = GLSMBlend.snapshotVanillaBlendFunc();
        final int alphaFuncId = glCtx.alphaState.stackId();
        final int alphaTestId = glCtx.alphaTest.stackId();
        boolean alphaChanged = false;
        final boolean prevPoppingAttributes = glCtx.poppingAttributes;
        glCtx.poppingAttributes = true;
        try {
            final CowStateStack<?>[] stackById = glCtx.stackById;
            final int[] restoreBitById = glCtx.restoreBitById;
            final int[] restoreUnitById = glCtx.restoreUnitById;
            final byte[] kindById = glCtx.kindById;
            final int[] genMaskById = glCtx.genMaskById;
            int changed = 0;
            int gens = 0;
            long unitsChanged = 0L;
            final boolean blendBefore = glCtx.blendMode.isEnabled();
            final boolean scissorBefore = glCtx.scissorTest.isEnabled();
            for (int i = first; i < in.count; i++) {
                final int id = in.ids[i];
                final CowStateStack<?> cow = stackById[id];
                final byte kind = kindById[id];
                if (!CowDispatch.slotChanged(kind, cow, RETAINED_SLOT)) continue;
                if (kind == CowDispatch.ARRAY && isHeldByOverride(glCtx, cow)) continue;
                cow.beforeModify();
                final int bit = restoreBitById[id];
                if (bit != 0) {
                    changed |= bit;
                    final int unit = restoreUnitById[id];
                    if (unit >= 0) unitsChanged |= 1L << Math.min(unit, 63);
                }
                CowDispatch.restoreSlot(kind, cow, RETAINED_SLOT);
                gens |= genMaskById[id];
                if (id == alphaFuncId || id == alphaTestId) alphaChanged = true;
            }
            glCtx.bumpGenerations(gens);
            glCtx.restoreChangedMask = changed;
            glCtx.restoreUnitChangedMask = unitsChanged;
            issueRestoredBackendState(glCtx, -1, capabilityClobbers(blendBefore, glCtx.blendMode.isEnabled(), false, scissorBefore, glCtx.scissorTest.isEnabled()));
            glCtx.lightingGeneration++;
            glCtx.fragmentGeneration++;
            glCtx.colorGeneration++;
            glCtx.ffp.normalGeneration++;
            glCtx.ffp.texCoordGeneration++;
            glCtx.dirtyColorAttrib = true;
            glCtx.dirtyNormalAttrib = true;
            glCtx.dirtyTexCoordAttrib = true;
            GLSMBlend.postVanillaBlendChangeIfMoved(blendSnapshotted);
        } finally {
            glCtx.poppingAttributes = prevPoppingAttributes;
        }
        if (alphaChanged && GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
            GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
        }
    }

    private static boolean isDepthColorOverridden() {
        final DeferredDepthColorHandler dch = GLSMHooks.depthColorHandler;
        return dch != null && dch.isOverrideHeld();
    }

    public static void replayStateToBackend() {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (RENDER_BACKEND == null) return;

        final List<BooleanStateStack> booleanStates = glCtx.allBooleanStates;
        for (int i = 0; i < booleanStates.size(); i++) {
            booleanStates.get(i).applyToBackend();
        }

        RENDER_BACKEND.depthFunc(glCtx.depthState.getFunc());
        RENDER_BACKEND.depthMask(glCtx.depthState.isEnabled());
        RENDER_BACKEND.clearDepth(glCtx.depthState.getClearValue());

        GLSMBlend.issueBlendFunc(glCtx.blendState);
        glCtx.blendState.clearFuncUnknownState();
        RENDER_BACKEND.blendEquationSeparate(glCtx.blendState.getEquationRgb(), glCtx.blendState.getEquationAlpha());
        RENDER_BACKEND.blendColor(glCtx.blendState.getBlendColorR(), glCtx.blendState.getBlendColorG(), glCtx.blendState.getBlendColorB(), glCtx.blendState.getBlendColorA());
        RENDER_BACKEND.colorMask(glCtx.colorMask.red, glCtx.colorMask.green, glCtx.colorMask.blue, glCtx.colorMask.alpha);
        RENDER_BACKEND.clearColor(glCtx.clearColor.getRed(), glCtx.clearColor.getGreen(), glCtx.clearColor.getBlue(), glCtx.clearColor.getAlpha());
        RENDER_BACKEND.logicOp(glCtx.logicOpMode.getValue());

        RENDER_BACKEND.stencilFuncSeparate(GL11.GL_FRONT, glCtx.stencilState.getFuncFront(), glCtx.stencilState.getRefFront(), glCtx.stencilState.getValueMaskFront());
        RENDER_BACKEND.stencilFuncSeparate(GL11.GL_BACK, glCtx.stencilState.getFuncBack(), glCtx.stencilState.getRefBack(), glCtx.stencilState.getValueMaskBack());
        RENDER_BACKEND.stencilOpSeparate(GL11.GL_FRONT, glCtx.stencilState.getFailOpFront(), glCtx.stencilState.getZFailOpFront(), glCtx.stencilState.getZPassOpFront());
        RENDER_BACKEND.stencilOpSeparate(GL11.GL_BACK, glCtx.stencilState.getFailOpBack(), glCtx.stencilState.getZFailOpBack(), glCtx.stencilState.getZPassOpBack());
        RENDER_BACKEND.stencilMaskSeparate(GL11.GL_FRONT, glCtx.stencilState.getWriteMaskFront());
        RENDER_BACKEND.stencilMaskSeparate(GL11.GL_BACK, glCtx.stencilState.getWriteMaskBack());
        RENDER_BACKEND.clearStencil(glCtx.stencilState.getClearValue());

        RENDER_BACKEND.viewport(glCtx.viewportState.x, glCtx.viewportState.y, glCtx.viewportState.width, glCtx.viewportState.height);
        RENDER_BACKEND.depthRange(glCtx.viewportState.depthRangeNear, glCtx.viewportState.depthRangeFar);
        RENDER_BACKEND.scissor(glCtx.scissorState.x, glCtx.scissorState.y, glCtx.scissorState.width, glCtx.scissorState.height);
        RENDER_BACKEND.lineWidth(Math.clamp(glCtx.lineState.getWidth(), GLSMRasterizer.lineWidthMin, GLSMRasterizer.lineWidthMax));
        GLSMRasterizer.applyPointState(glCtx);
        GLSMRasterizer.applyHintState(glCtx);

        RENDER_BACKEND.polygonMode(GL11.GL_FRONT_AND_BACK, glCtx.polygonState.getFrontMode());
        applyPolygonOffset(glCtx);
        RENDER_BACKEND.cullFace(glCtx.polygonState.getCullFaceMode());
        RENDER_BACKEND.frontFace(glCtx.polygonState.getFrontFace());

        issueBufferBlendState(glCtx, 0);
        issueViewportArrays(glCtx);
        issueScissorArrays(glCtx);
        if (glCtx.clipControl.getInt(0) != GL20.GL_LOWER_LEFT || glCtx.clipControl.getInt(1) != GL45.GL_NEGATIVE_ONE_TO_ONE) issueClipControl(glCtx);
        issueSampleCoverage(glCtx);
        GLSMCurrentAttribs.replayGenericCurrent(glCtx);
        if (glCtx.clampReadColor.getValue() != GL30.GL_FIXED_ONLY) RENDER_BACKEND.clampColor(GL30.GL_CLAMP_READ_COLOR, glCtx.clampReadColor.getValue());
        GLSMDraws.issueProvokingVertex(glCtx);
        if (glCtx.primitiveRestartIndex != 0 && !RenderSystem.isGLES()) RENDER_BACKEND.primitiveRestartIndex(glCtx.primitiveRestartIndex);
        replayEnabled(glCtx.primitiveRestartState);
        replayEnabled(glCtx.primitiveRestartFixedIndexState);
        replayEnabled(glCtx.cubeMapSeamlessState);
        replayEnabled(glCtx.sampleShadingState);
        replayEnabled(glCtx.sampleMaskState);
        if (glCtx.sampleMaskValue != GLContextState.ALL_SAMPLES_MASK) RENDER_BACKEND.sampleMaski(0, glCtx.sampleMaskValue);
        if (glCtx.minSampleShadingValue != 0.0f) RENDER_BACKEND.minSampleShading(glCtx.minSampleShadingValue);
        GLSMDraws.replayPatchParameters(glCtx);
        if (glCtx.boundRenderbuffer != 0) RENDER_BACKEND.bindRenderbuffer(GL30.GL_RENDERBUFFER, glCtx.boundRenderbuffer);

        final SamplerUnitArray samplerUnits = glCtx.samplerUnits;
        for (int i = 0; i <= samplerUnits.getHighestBoundUnit(); i++) {
            final int sampler = samplerUnits.get(i);
            if (sampler != 0) RENDER_BACKEND.bindSampler(i, sampler);
        }

        for (int i = 0; i <= glCtx.maxBoundTextureUnit; i++) {
            RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + i);
            issueUnitBindings(glCtx.textures.getTextureUnitBindings(i), true);
        }
        RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + GLSMTextures.getActiveTextureUnit());
        if (glCtx.defaultVAO == 0 && primaryContext().defaultVAO != 0) glCtx.defaultVAO = RENDER_BACKEND.genVertexArrays();
        if (!glCtx.vaos.isInitialized()) glCtx.vaos.init(glCtx.defaultVAO);
        RENDER_BACKEND.bindVertexArray(glCtx.boundVAO != 0 ? glCtx.boundVAO : glCtx.defaultVAO);
        RENDER_BACKEND.useProgram(glCtx.activeProgram);
        glCtx.setEffectiveProgram(glCtx.activeProgram);
        glCtx.ffp.invalidateProgram();
        RENDER_BACKEND.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, glCtx.drawFramebuffer);
        RENDER_BACKEND.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, glCtx.readFramebuffer);
        GLSMFramebuffer.issueDrawBuffers(glCtx);
        RENDER_BACKEND.readBuffer(glCtx.readBuffer.getValue());
        glCtx.dirtyColorAttrib = true;
        glCtx.dirtyNormalAttrib = true;
        glCtx.dirtyTexCoordAttrib = true;
        glCtx.dirtyLightmapAttrib = true;
        glCtx.dirtyEntityIdsAttrib = true;
    }

    private static int issueUnitBindings(TextureBinding b, boolean everyTarget) {
        final int last = b.lastTargetIndex();
        final int supported = RenderSystem.textureTargets();
        int calls = 0;
        for (int t = 0; t < TextureTargets.TARGET_COUNT; t++) {
            if (t != last && (supported & (1 << t)) != 0 && issueTargetBinding(b, t, everyTarget)) calls++;
        }
        if (issueTargetBinding(b, last, everyTarget)) calls++;
        b.markBackendMatches();
        return calls;
    }

    private static boolean issueTargetBinding(TextureBinding b, int index, boolean force) {
        final int binding = b.getBindingAt(index);
        if (!force && binding == 0 && !b.backendMayHold(index)) return false;
        RENDER_BACKEND.bindTexture(TextureTargets.target(index), binding);
        return true;
    }

    private static void applyPolygonOffset(GLContextState glCtx) {
        final float clamp = glCtx.polygonState.getOffsetClamp();
        if (clamp == 0.0f) {
            RENDER_BACKEND.polygonOffset(glCtx.polygonState.getOffsetFactor(), glCtx.polygonState.getOffsetUnits());
        } else {
            RENDER_BACKEND.polygonOffsetClamp(glCtx.polygonState.getOffsetFactor(), glCtx.polygonState.getOffsetUnits(), clamp);
        }
    }

    private static void replayEnabled(BooleanState state) {
        if (state.isEnabled()) state.applyToBackend();
    }

    private static final int CLOBBER_FUNC = 1;
    private static final int CLOBBER_EQUATION = 1 << 1;
    private static final int CLOBBER_MASK = 1 << 2;
    private static final int CLOBBER_BLEND_ENABLE = 1 << 3;
    private static final int CLOBBER_VIEWPORT = 1 << 4;
    private static final int CLOBBER_SCISSOR = 1 << 5;
    private static final int CLOBBER_SCISSOR_ENABLE = 1 << 6;
    private static final int CLOBBER_ALL = -1;

    private static boolean isBlendOverridden() {
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        return bh != null && bh.isOverrideHeld();
    }

    private static boolean isHeldByOverride(GLContextState glCtx, CowStateStack<?> stack) {
        return (stack == glCtx.bufferBlendFuncs || stack == glCtx.bufferBlendEnables) && isBlendOverridden();
    }

    private static void issueBufferBlendState(GLContextState glCtx, int issued) {
        final BlendStateStack blend = glCtx.blendState;
        if ((issued & CLOBBER_FUNC) == 0 && !isBlendOverridden()) {
            GLSMBlend.issueBlendFunc(blend);
            blend.clearFuncUnknownState();
            attribBackendCalls++;
        }
        if ((issued & CLOBBER_EQUATION) == 0) {
            RENDER_BACKEND.blendEquationSeparate(blend.getEquationRgb(), blend.getEquationAlpha());
            attribBackendCalls++;
        }
        if ((issued & CLOBBER_MASK) == 0 && !isDepthColorOverridden()) {
            RENDER_BACKEND.colorMask(glCtx.colorMask.red, glCtx.colorMask.green, glCtx.colorMask.blue, glCtx.colorMask.alpha);
            attribBackendCalls++;
        }
        if ((issued & CLOBBER_BLEND_ENABLE) == 0) {
            glCtx.blendMode.applyToBackend();
            attribBackendCalls++;
        }
        issueSplitBuffers(glCtx, CLOBBER_ALL);
    }

    private static void issueSplitBuffers(GLContextState glCtx, int clobbered) {
        final boolean funcs = (clobbered & CLOBBER_FUNC) != 0 && glCtx.bufferBlendFuncs.isSplit() && !isBlendOverridden();
        final boolean equations = (clobbered & CLOBBER_EQUATION) != 0 && glCtx.bufferBlendEquations.isSplit();
        final boolean masks = (clobbered & CLOBBER_MASK) != 0 && glCtx.bufferColorMasks.isSplit() && !isDepthColorOverridden();
        final boolean enables = (clobbered & CLOBBER_BLEND_ENABLE) != 0 && glCtx.bufferBlendEnables.isSplit();
        if (!funcs && !equations && !masks && !enables) return;
        for (int i = 1; i < GLStateManager.MAX_DRAW_BUFFERS; i++) {
            if (funcs) {
                GLSMBlend.issueBufferBlendFunc(glCtx, i);
                attribBackendCalls++;
            }
            if (equations) {
                RENDER_BACKEND.blendEquationSeparatei(i, GLSMBlend.bufferBlendEquation(glCtx, i, false), GLSMBlend.bufferBlendEquation(glCtx, i, true));
                attribBackendCalls++;
            }
            if (masks) {
                final int bits = GLSMBlend.bufferColorMask(glCtx, i);
                RENDER_BACKEND.colorMaski(i, (bits & GLSMBlend.MASK_RED) != 0, (bits & GLSMBlend.MASK_GREEN) != 0, (bits & GLSMBlend.MASK_BLUE) != 0, (bits & GLSMBlend.MASK_ALPHA) != 0);
                attribBackendCalls++;
            }
            if (enables) {
                if (glCtx.bufferBlendEnables.getInt(i) != 0) {
                    RENDER_BACKEND.enablei(GL11.GL_BLEND, i);
                } else {
                    RENDER_BACKEND.disablei(GL11.GL_BLEND, i);
                }
                attribBackendCalls++;
            }
        }
    }

    private static void issueViewportArrays(GLContextState glCtx) {
        RENDER_BACKEND.viewport(glCtx.viewportState.x, glCtx.viewportState.y, glCtx.viewportState.width, glCtx.viewportState.height);
        RENDER_BACKEND.depthRange(glCtx.viewportState.depthRangeNear, glCtx.viewportState.depthRangeFar);
        attribBackendCalls += 2;
        issueSplitViewports(glCtx);
    }

    private static void issueSplitViewports(GLContextState glCtx) {
        if (!GLSMRasterizer.viewportFloatsIntegral(glCtx)) {
            RENDER_BACKEND.viewportIndexed(0, GLSMRasterizer.viewportValue(glCtx, 0, 0), GLSMRasterizer.viewportValue(glCtx, 0, 1),
                GLSMRasterizer.viewportValue(glCtx, 0, 2), GLSMRasterizer.viewportValue(glCtx, 0, 3));
            attribBackendCalls++;
        }
        final boolean rects = glCtx.viewportRects.isSplit();
        final boolean ranges = glCtx.depthRanges.isSplit();
        if (!rects && !ranges) return;
        for (int i = 1; i < GLStateManager.MAX_VIEWPORTS; i++) {
            if (rects) {
                RENDER_BACKEND.viewportIndexed(i, GLSMRasterizer.viewportValue(glCtx, i, 0), GLSMRasterizer.viewportValue(glCtx, i, 1),
                    GLSMRasterizer.viewportValue(glCtx, i, 2), GLSMRasterizer.viewportValue(glCtx, i, 3));
                attribBackendCalls++;
            }
            if (ranges) {
                RENDER_BACKEND.depthRangeIndexed(i, GLSMDepthStencilAlpha.depthRangeValue(glCtx, i, false), GLSMDepthStencilAlpha.depthRangeValue(glCtx, i, true));
                attribBackendCalls++;
            }
        }
    }

    private static void issueScissorArrays(GLContextState glCtx) {
        RENDER_BACKEND.scissor(glCtx.scissorState.x, glCtx.scissorState.y, glCtx.scissorState.width, glCtx.scissorState.height);
        glCtx.scissorTest.applyToBackend();
        attribBackendCalls += 2;
        issueSplitScissors(glCtx, CLOBBER_ALL);
    }

    private static void issueSplitScissors(GLContextState glCtx, int clobbered) {
        final boolean rects = (clobbered & CLOBBER_SCISSOR) != 0 && glCtx.scissorRects.isSplit();
        final boolean enables = (clobbered & CLOBBER_SCISSOR_ENABLE) != 0 && glCtx.scissorEnables.isSplit();
        if (!rects && !enables) return;
        for (int i = 1; i < GLStateManager.MAX_VIEWPORTS; i++) {
            if (rects) {
                RENDER_BACKEND.scissorIndexed(i, GLSMRasterizer.scissorValue(glCtx, i, 0), GLSMRasterizer.scissorValue(glCtx, i, 1),
                    GLSMRasterizer.scissorValue(glCtx, i, 2), GLSMRasterizer.scissorValue(glCtx, i, 3));
                attribBackendCalls++;
            }
            if (enables) {
                if (glCtx.scissorEnables.getInt(i) != 0) {
                    RENDER_BACKEND.enablei(GL11.GL_SCISSOR_TEST, i);
                } else {
                    RENDER_BACKEND.disablei(GL11.GL_SCISSOR_TEST, i);
                }
                attribBackendCalls++;
            }
        }
    }

    private static int capabilityClobbers(boolean blendBefore, boolean blendAfter, boolean blendTouched, boolean scissorBefore, boolean scissorAfter) {
        int clobbered = 0;
        if (blendBefore != blendAfter || (blendTouched && GLStateManager.vendorIsAMD())) clobbered |= CLOBBER_BLEND_ENABLE;
        if (scissorBefore != scissorAfter) clobbered |= CLOBBER_SCISSOR_ENABLE;
        return clobbered;
    }

    private static void issueClipControl(GLContextState glCtx) {
        RENDER_BACKEND.clipControl(glCtx.clipControl.getInt(0), glCtx.clipControl.getInt(1));
    }

    private static void issueSampleCoverage(GLContextState glCtx) {
        RENDER_BACKEND.sampleCoverage(glCtx.sampleCoverage.getFloat(0), glCtx.sampleCoverage.getInt(1) != 0);
    }

    private static void issueRestoredBackendState(GLContextState glCtx, int restore, int capabilityClobbers) {
        final int changed = glCtx.restoreChangedMask;
        int clobbered = capabilityClobbers;
        if ((restore & StateSet.R_DEPTH) != 0 && (changed & StateSet.R_DEPTH) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.depthFunc(glCtx.depthState.getFunc());
            attribBackendCalls++;
            if (!isDepthColorOverridden()) {
                RENDER_BACKEND.depthMask(glCtx.depthState.isEnabled());
                attribBackendCalls++;
            }
            RENDER_BACKEND.clearDepth(glCtx.depthState.getClearValue());
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_BLEND) != 0) {
            final BlendStateStack blend = glCtx.blendState;
            if ((changed & StateSet.R_BLEND) != 0 || blend.isFuncUnknown()) {
                attribValueRestores++;
                if (!isBlendOverridden()) {
                    GLSMBlend.issueBlendFunc(blend);
                    attribBackendCalls++;
                    blend.clearFuncUnknownState();
                    clobbered |= CLOBBER_FUNC;
                }
                if ((changed & StateSet.R_BLEND) != 0) {
                    clobbered |= CLOBBER_EQUATION;
                    RENDER_BACKEND.blendEquationSeparate(blend.getEquationRgb(), blend.getEquationAlpha());
                    attribBackendCalls++;
                    RENDER_BACKEND.blendColor(
                        blend.getBlendColorR(), blend.getBlendColorG(), blend.getBlendColorB(), blend.getBlendColorA());
                    attribBackendCalls++;
                }
            }
        }
        if ((restore & StateSet.R_COLOR_MASK) != 0 && (changed & StateSet.R_COLOR_MASK) != 0 && !isDepthColorOverridden()) {
            attribValueRestores++;
            RENDER_BACKEND.colorMask(glCtx.colorMask.red, glCtx.colorMask.green, glCtx.colorMask.blue, glCtx.colorMask.alpha);
            attribBackendCalls++;
            clobbered |= CLOBBER_MASK;
        }
        if ((restore & StateSet.R_CLEAR_COLOR) != 0 && (changed & StateSet.R_CLEAR_COLOR) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.clearColor(glCtx.clearColor.getRed(), glCtx.clearColor.getGreen(), glCtx.clearColor.getBlue(), glCtx.clearColor.getAlpha());
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_DRAW_BUFFER) != 0 && (changed & StateSet.R_DRAW_BUFFER) != 0) {
            attribValueRestores++;
            GLSMFramebuffer.applyRestoredDrawBuffers(glCtx, glCtx.drawBuffer.restored());
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_READ_BUFFER) != 0 && (changed & StateSet.R_READ_BUFFER) != 0) {
            attribValueRestores++;
            GLSMFramebuffer.applyRestoredReadBuffer(glCtx, glCtx.readBuffer.restored());
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_CLAMP_COLOR) != 0 && (changed & StateSet.R_CLAMP_COLOR) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.clampColor(GL30.GL_CLAMP_READ_COLOR, glCtx.clampReadColor.getValue());
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_CLIP_CONTROL) != 0 && (changed & StateSet.R_CLIP_CONTROL) != 0) {
            attribValueRestores++;
            issueClipControl(glCtx);
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_SAMPLE_COVERAGE) != 0 && (changed & StateSet.R_SAMPLE_COVERAGE) != 0) {
            attribValueRestores++;
            issueSampleCoverage(glCtx);
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_GENERIC_CURRENT) != 0 && (changed & StateSet.R_GENERIC_CURRENT) != 0) {
            attribValueRestores++;
            attribBackendCalls += GLSMCurrentAttribs.issueRestoredGenericCurrent(glCtx);
        }
        if ((restore & StateSet.R_LOGIC_OP) != 0 && (changed & StateSet.R_LOGIC_OP) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.logicOp(glCtx.logicOpMode.getValue());
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_STENCIL) != 0 && (changed & StateSet.R_STENCIL) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.stencilFuncSeparate(GL11.GL_FRONT, glCtx.stencilState.getFuncFront(), glCtx.stencilState.getRefFront(), glCtx.stencilState.getValueMaskFront());
            RENDER_BACKEND.stencilFuncSeparate(GL11.GL_BACK, glCtx.stencilState.getFuncBack(), glCtx.stencilState.getRefBack(), glCtx.stencilState.getValueMaskBack());
            RENDER_BACKEND.stencilOpSeparate(GL11.GL_FRONT, glCtx.stencilState.getFailOpFront(), glCtx.stencilState.getZFailOpFront(), glCtx.stencilState.getZPassOpFront());
            RENDER_BACKEND.stencilOpSeparate(GL11.GL_BACK, glCtx.stencilState.getFailOpBack(), glCtx.stencilState.getZFailOpBack(), glCtx.stencilState.getZPassOpBack());
            RENDER_BACKEND.stencilMaskSeparate(GL11.GL_FRONT, glCtx.stencilState.getWriteMaskFront());
            RENDER_BACKEND.stencilMaskSeparate(GL11.GL_BACK, glCtx.stencilState.getWriteMaskBack());
            RENDER_BACKEND.clearStencil(glCtx.stencilState.getClearValue());
            attribBackendCalls += 7;
        }
        if ((restore & StateSet.R_VIEWPORT) != 0 && (changed & StateSet.R_VIEWPORT) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.viewport(glCtx.viewportState.x, glCtx.viewportState.y, glCtx.viewportState.width, glCtx.viewportState.height);
            RENDER_BACKEND.depthRange(glCtx.viewportState.depthRangeNear, glCtx.viewportState.depthRangeFar);
            attribBackendCalls += 2;
            clobbered |= CLOBBER_VIEWPORT;
        }
        if ((restore & StateSet.R_SCISSOR) != 0 && (changed & StateSet.R_SCISSOR) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.scissor(glCtx.scissorState.x, glCtx.scissorState.y, glCtx.scissorState.width, glCtx.scissorState.height);
            attribBackendCalls++;
            clobbered |= CLOBBER_SCISSOR;
        }
        if ((restore & StateSet.R_LINE) != 0 && (changed & StateSet.R_LINE) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.lineWidth(Math.clamp(glCtx.lineState.getWidth(), GLSMRasterizer.lineWidthMin, GLSMRasterizer.lineWidthMax));
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_POINT) != 0 && (changed & StateSet.R_POINT) != 0) {
            attribValueRestores++;
            GLSMRasterizer.applyPointState(glCtx);
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_HINT) != 0 && (changed & StateSet.R_HINT) != 0) {
            attribValueRestores++;
            GLSMRasterizer.applyHintState(glCtx);
            attribBackendCalls++;
        }
        if ((restore & StateSet.R_POLYGON) != 0 && (changed & StateSet.R_POLYGON) != 0) {
            attribValueRestores++;
            RENDER_BACKEND.polygonMode(GL11.GL_FRONT_AND_BACK, glCtx.polygonState.getFrontMode());
            applyPolygonOffset(glCtx);
            RENDER_BACKEND.cullFace(glCtx.polygonState.getCullFaceMode());
            RENDER_BACKEND.frontFace(glCtx.polygonState.getFrontFace());
            attribBackendCalls += 4;
        }
        if ((restore & StateSet.R_BUFFER_BLEND) != 0 && (changed & StateSet.R_BUFFER_BLEND) != 0) {
            attribValueRestores++;
            issueBufferBlendState(glCtx, clobbered);
        } else {
            issueSplitBuffers(glCtx, clobbered);
        }
        if ((restore & StateSet.R_VIEWPORT_ARRAY) != 0 && (changed & StateSet.R_VIEWPORT_ARRAY) != 0) {
            attribValueRestores++;
            issueViewportArrays(glCtx);
        } else if ((clobbered & CLOBBER_VIEWPORT) != 0) {
            issueSplitViewports(glCtx);
        }
        if ((restore & StateSet.R_SCISSOR_ARRAY) != 0 && (changed & StateSet.R_SCISSOR_ARRAY) != 0) {
            attribValueRestores++;
            issueScissorArrays(glCtx);
        } else {
            issueSplitScissors(glCtx, clobbered);
        }
        final boolean textureBitSet = (restore & StateSet.R_TEXTURE) != 0 && (changed & StateSet.R_TEXTURE) != 0;
        final boolean activeUnitBitSet = (restore & StateSet.R_ACTIVE_UNIT) != 0;
        if (textureBitSet || activeUnitBitSet) {
            boolean unitTouched = false;
            if (textureBitSet) {
                final long unitsChanged = glCtx.restoreUnitChangedMask;
                for (int i = 0; i <= glCtx.maxBoundTextureUnit; i++) {
                    if ((unitsChanged & (1L << Math.min(i, 63))) != 0) {
                        RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + i);
                        attribBackendCalls += 1 + issueUnitBindings(glCtx.textures.getTextureUnitBindings(i), false);
                        attribValueRestores++;
                        unitTouched = true;
                    }
                }
            }
            if (unitTouched || (activeUnitBitSet && (changed & StateSet.R_ACTIVE_UNIT) != 0)) {
                RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + glCtx.activeTextureUnit.getValue());
                attribValueRestores++;
                attribBackendCalls++;
            }
        }
    }

    /**
     * After popping GLSM stacks, apply restored state to the GL driver.
     */
    private static void applyRestoredState(StateSet set, boolean blendSnapshotted, int capabilityClobbers) {
        final GLContextState glCtx = ctx();
        final int restore = set.restore;
        final int changed = glCtx.restoreChangedMask;
        issueRestoredBackendState(glCtx, restore, capabilityClobbers);

        final int bump = set.bump;
        final int depth = glCtx.attribDepth;
        if ((bump & StateSet.B_LIGHTING) != 0 && glCtx.lightingGeneration != glCtx.savedLightingGen[depth]) glCtx.lightingGeneration++;
        if ((bump & StateSet.B_FRAG_FOG) != 0 && glCtx.fragmentGeneration != glCtx.savedFragmentGen[depth]) glCtx.fragmentGeneration++;
        if ((bump & StateSet.B_FRAG_COLORBUF) != 0 && glCtx.fragmentGeneration != glCtx.savedFragmentGen[depth]) glCtx.fragmentGeneration++;
        if ((bump & StateSet.B_FRAG_TEXTURE) != 0 && glCtx.fragmentGeneration != glCtx.savedFragmentGen[depth]) glCtx.fragmentGeneration++;
        if ((bump & StateSet.B_TRANSFORM) != 0) {
            if (glCtx.mvGeneration != glCtx.savedMvGen[depth]) glCtx.mvGeneration++;
            if (glCtx.mvLinearGeneration != glCtx.savedMvLinearGen[depth]) glCtx.mvLinearGeneration++;
            if (glCtx.projGeneration != glCtx.savedProjGen[depth]) glCtx.projGeneration++;
            if (glCtx.texMatrixGeneration != glCtx.savedTexMatGen[depth]) glCtx.texMatrixGeneration++;
        }
        if ((bump & StateSet.B_CURRENT) != 0) {
            if (glCtx.colorGeneration != glCtx.savedColorGen[depth]) {
                glCtx.colorGeneration++;
                glCtx.dirtyColorAttrib = true;
            }
            if (glCtx.ffp.normalGeneration != glCtx.savedNormalGen[depth]) {
                glCtx.ffp.normalGeneration++;
                glCtx.dirtyNormalAttrib = true;
            }
            if (glCtx.ffp.texCoordGeneration != glCtx.savedTexCoordGen[depth]) {
                glCtx.ffp.texCoordGeneration++;
                glCtx.dirtyTexCoordAttrib = true;
            }
            if ((restore & StateSet.R_SECONDARY_COLOR) != 0 && (changed & StateSet.R_SECONDARY_COLOR) != 0) glCtx.fragmentGeneration++;
        }

        GLSMBlend.postVanillaBlendChangeIfMoved(blendSnapshotted);

        if ((restore & StateSet.R_PROGRAM) != 0 && (changed & StateSet.R_PROGRAM) != 0) {
            GLSMPrograms.glUseProgram(glCtx.programStack.getValue());
            attribValueRestores++;
            attribBackendCalls++;
        }
        glCtx.bumpMovedGenerations(depth, set.genMask);
    }

    public static void glPushAttrib(int mask) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPushAttrib(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (ctx().attribDepth >= MAX_ATTRIB_STACK_DEPTH) {
            rejectExitCapture();
            recordError(GL11.GL_STACK_OVERFLOW);
            warnOnce("pushattrib-overflow", "glPushAttrib called with a full attrib stack (max depth {}); ignoring", MAX_ATTRIB_STACK_DEPTH);
            return;
        }
        GLDebug.pushGroup("pushState");
        pushState(mask);
    }

    public static void glPopAttrib() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPopAttrib();
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (ctx().attribDepth == 0) {
            rejectExitCapture();
            recordError(GL11.GL_STACK_UNDERFLOW);
            warnOnce("popattrib-underflow", "glPopAttrib called with an empty attrib stack; ignoring");
            return;
        }
        GLDebug.popGroup();
        GLDebug.pushGroup("popState");
        try {
            popState();
        } finally {
            GLDebug.popGroup();
        }
    }

    public static boolean isPoppingAttributes() {
        return ctx().poppingAttributes;
    }

    public static int getAttribDepth() {
        return ctx().attribDepth;
    }
}
