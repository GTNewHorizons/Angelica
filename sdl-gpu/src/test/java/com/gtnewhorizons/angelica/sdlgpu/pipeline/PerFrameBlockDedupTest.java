package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.spvc.Spvc;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerFrameBlockDedupTest {

    private static final int BLOCK_SIZE = 64;

    private static ProgramObject programWithBlockMemberAt(int offset, int blockIdx) {
        final ProgramObject prog = new ProgramObject();
        prog.blockSize[blockIdx] = BLOCK_SIZE;
        prog.nextUniformLocation = 1;
        prog.blockMemberInfo[blockIdx].put(0, new UniformMemberInfo(offset, 4, 0, 1, 1, Spvc.SPVC_BASETYPE_FP32, 1));
        prog.buildUniformSlotArrays();
        return prog;
    }

    private final PipelineApplier applier = new PipelineApplier(null, null, null, null, null, null, null, null, null, null);
    private final ContextState st = new ContextState();

    @Test
    void identicalValueFromASecondProgramDoesNotDirtyTheBlock() {
        for (int b = 0; b < PerFrameBlockInjector.BLOCK_COUNT; b++) {
            final ProgramObject a = programWithBlockMemberAt(16, b);
            final ProgramObject c = programWithBlockMemberAt(16, b);

            st.boundProgramObj = a;
            applier.putUniform(st, 0, new float[]{0.75f});
            assertTrue(st.uniformBlocks[b].dirty, "first write must dirty block " + b);

            st.uniformBlocks[b].dirty = false;
            st.boundProgramObj = c;
            applier.putUniform(st, 0, new float[]{0.75f});
            assertFalse(st.uniformBlocks[b].dirty, "a second program writing the same value must not dirty block " + b + " - that is what breaks a render pass");
        }
    }

    @Test
    void changedValueFromASecondProgramStillDirties() {
        final ProgramObject a = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_FRAME);
        final ProgramObject b = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_FRAME);

        st.boundProgramObj = a;
        applier.putUniform(st, 0, new float[]{0.75f});
        assertEquals(0.75f, st.uniformBlocks[0].staging(BLOCK_SIZE).get(16 >> 2));
        st.uniformBlocks[0].dirty = false;

        st.boundProgramObj = b;
        applier.putUniform(st, 0, new float[]{0.25f});
        assertTrue(st.uniformBlocks[0].dirty, "a genuinely new value must still reach the buffer");
        assertEquals(0.25f, st.uniformBlocks[0].staging(BLOCK_SIZE).get(16 >> 2), "the new value must be in the staging buffer");
    }

    @Test
    void shaderDefaultOfABlockMemberIsIgnored() {
        final ProgramObject prog = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_FRAME);
        prog.nameToLocation.put("member", 0);
        prog.uniformDefaults = Map.of("member", new int[] {Float.floatToRawIntBits(0.75f)});
        st.boundProgramObj = prog;
        assertNull(st.uniformStaging(prog).uniformDataBySlot[0]);

        applier.putUniform(st, 0, new float[]{0.75f});
        assertEquals(0.75f, st.uniformBlocks[0].staging(BLOCK_SIZE).get(16 >> 2), "setting the default value must reach the block");
    }

    @Test
    void distinctOffsetsAreTrackedSeparately() {
        st.boundProgramObj = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_FRAME);
        applier.putUniform(st, 0, new float[]{0.75f});
        st.uniformBlocks[0].dirty = false;

        st.boundProgramObj = programWithBlockMemberAt(32, PerFrameBlockInjector.BLOCK_PER_FRAME);
        applier.putUniform(st, 0, new float[]{0.75f});
        assertTrue(st.uniformBlocks[0].dirty, "same value at a different offset is a different member");
    }

    @Test
    void blocksTrackHashesIndependently() {
        st.boundProgramObj = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_FRAME);
        applier.putUniform(st, 0, new float[]{0.75f});
        st.uniformBlocks[0].dirty = false;

        st.boundProgramObj = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_PASS);
        applier.putUniform(st, 0, new float[]{0.75f});
        assertTrue(st.uniformBlocks[1].dirty, "per-pass block has its own hash slots");
        assertFalse(st.uniformBlocks[0].dirty, "per-frame block untouched");
    }

    @Test
    @Tag("sdl-gpu-device")
    void flushUniformBlocksEndsTheCopyPassOnceForTwoDirtyBlocks() throws Exception {
        final SdlTestRig rig = SdlTestRig.acquireRealDevice();
        try {
            rig.frameManager.beginFrame();
            rig.frameManager.frame().swapchainUnavailable = true;

            final int[] endCount = { 0 };
            rig.frameManager.setBeforeEndCopyPassCallback(() -> endCount[0]++);

            final PipelineApplier realApplier = new PipelineApplier(rig.frameManager, rig.resourceManager, null, null, null, null, null, null, null, null);
            final ContextState cs = new ContextState();
            cs.boundProgramObj = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_FRAME);
            realApplier.putUniform(cs, 0, new float[]{0.5f});
            cs.boundProgramObj = programWithBlockMemberAt(16, PerFrameBlockInjector.BLOCK_PER_PASS);
            realApplier.putUniform(cs, 0, new float[]{0.5f});
            assertTrue(cs.uniformBlocks[PerFrameBlockInjector.BLOCK_PER_FRAME].dirty, "setup: per-frame block must be dirty");
            assertTrue(cs.uniformBlocks[PerFrameBlockInjector.BLOCK_PER_PASS].dirty, "setup: per-pass block must be dirty");

            realApplier.flushUniformBlocks(cs);

            assertEquals(1, endCount[0], "two dirty blocks must share one copy-pass transition, not one each");
        } finally {
            rig.frameManager.endFrame();
            SdlTestRig.releaseRealDevice();
        }
    }
}
