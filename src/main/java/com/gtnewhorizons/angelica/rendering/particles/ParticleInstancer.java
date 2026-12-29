package com.gtnewhorizons.angelica.rendering.particles;

import com.gtnewhorizons.angelica.api.particles.ParticleRendering;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleQuadMesh;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.mixins.interfaces.ParticleExtension;
import com.gtnewhorizons.angelica.profiling.BailClassCounts;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import com.gtnewhorizons.angelica.rendering.tesr.InstanceRing;
import com.gtnewhorizons.angelica.rendering.tesr.MeshBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.renderer.Tessellator;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;

public final class ParticleInstancer {

    private static final int STRIDE = ParticleInstancedAttribs.STRIDE;
    private static final int INITIAL_BYTES = 256 * STRIDE;

    private static final ParticleCaptureTessellator CAPTURE = new ParticleCaptureTessellator();
    private static final ParticleParams SCRATCH = new ParticleParams();
    private static final ParticleRenderState STATE = new ParticleRenderState();
    private static int restoreDepth = -1;
    private static final Matrix4f LAYER_MV = new Matrix4f();

    private static final ObjectArrayList<Group> GROUP_POOL = new ObjectArrayList<>();
    private static int groupCount;

    private static final class Group {
        final ParticleRenderState state = new ParticleRenderState();
        ByteBuffer list;
        boolean translucent;
    }

    private static boolean layerActive;
    private static boolean layerStarted;
    private static DeferredWorldRenderingPipeline unavailableFor;
    private static DeferredWorldRenderingPipeline deferred;
    private static Tessellator run;
    private static boolean packActive;
    private static int boundIds;

    private static float rotX;
    private static float rotXZ;
    private static float rotZ;
    private static float rotYZ;
    private static float rotXY;

    private static long direct;
    private static long captured;
    private static long spilled;
    private static long undecodable;
    private static long draws;

    private ParticleInstancer() {}

    public static long getDirect() {
        return direct;
    }

    public static long getCaptured() {
        return captured;
    }

    public static long getDraws() {
        return draws;
    }

    public static long getSpilled() {
        return spilled;
    }

    public static long getUndecodable() {
        return undecodable;
    }

    private static void beginLayer() {
        layerActive = false;
        layerStarted = true;
        final DeferredWorldRenderingPipeline pack = pipeline();
        packActive = pack != null;
        if (packActive) ParticleIds.bind(boundIds = 0);
        final SodiumGameOptions options = ClientProxy.options();
        if (options == null || !options.advanced.enableDeferredBatching) return;

        deferred = pack;
        if (available()) {
            layerActive = true;
            groupCount = 0;
            LAYER_MV.set(GLSMMatrices.getModelViewMatrix());
        } else {
            deferred = null;
            DeferredDrawBatcher.enter();
        }
    }

    public static boolean renderParticle(EntityFX fx, Tessellator runTessellator, float partialTicks, float rotationX, float rotationXZ, float rotationZ, float rotationYZ, float rotationXY) {
        if (!layerStarted) beginLayer();
        if (!layerActive) {
            if (packActive) bindIds(((ParticleExtension) fx).angelica$getParticleIds(), runTessellator);
            return renderScaled(fx, runTessellator, partialTicks, rotationX, rotationXZ, rotationZ, rotationYZ, rotationXY);
        }
        renderActive(fx, runTessellator, partialTicks, rotationX, rotationXZ, rotationZ, rotationYZ, rotationXY);
        return true;
    }

    private static void bindIds(int packedIds, Tessellator tessellator) {
        if (packedIds == boundIds) return;
        final boolean pending = tessellator.vertexCount > 0 || DeferredDrawBatcher.isActive();
        final int brightness = tessellator.brightness;
        final boolean batcherWasActive = pending && ParticleRunSplitter.endRun(tessellator);
        ParticleIds.bind(boundIds = packedIds);
        if (pending) ParticleRunSplitter.startRun(tessellator, brightness, batcherWasActive);
    }

    /// Mod size factor without instancing, for the particles the instanced path would scale. Their quad is centre plus
    /// the rotation vectors times the half size, so scaling the vectors scales the quad. False if there's nothing to
    /// scale.
    private static boolean renderScaled(EntityFX fx, Tessellator runTessellator, float partialTicks, float rotationX, float rotationXZ, float rotationZ, float rotationYZ, float rotationXY) {
        if (!ParticleRendering.hasRenderScales()) return false;
        if (ParticleDescriptorRegistry.forClass(fx.getClass()) == ParticleDescriptorRegistry.CAPTURE) return false;
        final float scale = ParticleRendering.renderScale(fx);
        if (scale == 1) return false;
        fx.renderParticle(runTessellator, partialTicks, rotationX * scale, rotationXZ * scale, rotationZ * scale, rotationYZ * scale, rotationXY * scale);
        return true;
    }

    private static void renderActive(EntityFX fx, Tessellator runTessellator, float partialTicks, float rotationX, float rotationXZ, float rotationZ, float rotationYZ, float rotationXY) {

        run = runTessellator;
        rotX = rotationX;
        rotXZ = rotationXZ;
        rotZ = rotationZ;
        rotYZ = rotationYZ;
        rotXY = rotationXY;
        SCRATCH.packedIds = packActive ? ((ParticleExtension) fx).angelica$getParticleIds() : 0;

        final ParticleDescriptor descriptor = ParticleDescriptorRegistry.forClass(fx.getClass());
        if (descriptor != ParticleDescriptorRegistry.CAPTURE) {
            STATE.sample();
            SCRATCH.brightness = runTessellator.brightness;
            if (!descriptor.describe(fx, partialTicks, SCRATCH, STATE)) return;
            // Mod size factor, capture path particles below scale in their own renderParticle
            SCRATCH.half *= ParticleRendering.renderScale(fx);

            runTessellator.color = SCRATCH.colorABGR;
            runTessellator.hasColor = true;
            emit(groupFor(STATE, deferred != null && ParticleRunSplitter.currentRunTranslucent()));
            direct++;
            return;
        }

        if (packActive) bindIds(SCRATCH.packedIds, runTessellator);
        CAPTURE.begin(runTessellator.brightness, runTessellator, LAYER_MV);
        fx.renderParticle(CAPTURE, partialTicks, rotationX, rotationXZ, rotationZ, rotationYZ, rotationXY);
        CAPTURE.propagateColor();

        if (CAPTURE.spilled()) {
            spilled++;
            if (Tracy.ENABLED) BailClassCounts.PARTICLE_SPILL.add(fx.getClass());
            return;
        }
        if (CAPTURE.captured() == 0) return;

        if (!ParticleQuadDecoder.decode(CAPTURE.vertices(), CAPTURE.captured(), rotationX, rotationXZ, rotationZ, rotationYZ, rotationXY, SCRATCH)) {
            CAPTURE.replayInto(runTessellator);
            undecodable++;
            return;
        }

        SCRATCH.colorABGR = CAPTURE.capturedColor();
        SCRATCH.brightness = CAPTURE.capturedBrightness();
        emit(groupFor(CAPTURE.state(), deferred != null && ParticleRunSplitter.currentRunTranslucent()));
        captured++;
    }

    private static void emit(Group group) {
        final ByteBuffer list = MeshBuffer.ensureCapacity(group.list, STRIDE, true);
        group.list = list;
        ParticleInstancedAttribs.writeInstance(memAddress0(list) + list.position(), SCRATCH.centerX, SCRATCH.centerY, SCRATCH.centerZ, SCRATCH.half, SCRATCH.u0, SCRATCH.v0, SCRATCH.u1, SCRATCH.v1, SCRATCH.colorABGR, SCRATCH.brightness, SCRATCH.packedIds);
        list.position(list.position() + STRIDE);
    }

    public static void endLayer() {
        if (!layerActive) {
            layerStarted = false;
            if (DeferredDrawBatcher.isActive()) DeferredDrawBatcher.exitAndFlush();
            return;
        }
        layerActive = false;
        Throwable failure = null;
        try {
            if (groupCount > 0) {
                restoreDepth = GLSMAttribStack.pushState(StateSet.BATCH);
                for (int i = 0; i < groupCount; i++) {
                    final Group group = GROUP_POOL.get(i);
                    if (!group.translucent) flush(group);
                }
                for (int i = 0; i < groupCount; i++) {
                    final Group group = GROUP_POOL.get(i);
                    if (group.translucent) flush(group);
                }
            }
        } catch (Throwable t) {
            failure = t;
        } finally {
            if (restoreDepth >= 0) {
                try {
                    GLSMAttribStack.popStateTo(restoreDepth);
                } catch (Throwable t) {
                    failure = RenderFailures.suppress(failure, t);
                } finally {
                    restoreDepth = -1;
                }
                if (deferred != null) {
                    try {
                        GbufferPrograms.setTranslucencyDeclaration(ParticleRunSplitter.currentRunTranslucent());
                    } catch (Throwable t) {
                        failure = RenderFailures.suppress(failure, t);
                    }
                }
            }
            for (int i = 0; i < groupCount; i++) {
                final ByteBuffer list = GROUP_POOL.get(i).list;
                if (list != null) list.clear();
            }
            groupCount = 0;
            deferred = null;
            run = null;
            layerStarted = false;
        }
        RenderFailures.rethrowWrapped(failure);
    }

    private static Group groupFor(ParticleRenderState state, boolean translucent) {
        for (int i = 0; i < groupCount; i++) {
            final Group g = GROUP_POOL.get(i);
            if (g.translucent == translucent && g.state.matches(state)) return g;
        }
        if (groupCount == GROUP_POOL.size()) GROUP_POOL.add(new Group());
        final Group g = GROUP_POOL.get(groupCount++);
        g.state.set(state);
        g.translucent = translucent;
        if (g.list != null) g.list.clear();
        g.list = MeshBuffer.ensureCapacity(g.list, INITIAL_BYTES, true);
        return g;
    }

    public static void clear() {
        layerActive = false;
        layerStarted = false;
        deferred = null;
        run = null;
        unavailableFor = null;
        groupCount = 0;
        for (int i = 0; i < GROUP_POOL.size(); i++) {
            GROUP_POOL.get(i).list = null;
        }
        GROUP_POOL.clear();
        CAPTURE.release();
        ParticleQuadMesh.delete();
        ParticleDescriptorRegistry.clearCache();
    }

    private static boolean available() {
        if (deferred != null && deferred == unavailableFor) return false;
        if (!ShaderManager.getInstance().isEnabled()) return false;
        return deferred == null || deferred.supportsInstancing(Instancing.PARTICLE);
    }

    private static DeferredWorldRenderingPipeline pipeline() {
        if (!Iris.enabled) return null;
        return Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline ? pipeline : null;
    }

    private static InstanceRing ring() {
        return TesrBatchRenderer.INSTANCE.instanceRing();
    }

    private static void flush(Group group) {
        final ByteBuffer list = group.list;
        final boolean listTranslucent = group.translucent;
        final int count = list.position() / STRIDE;
        if (count == 0) return;
        group.state.apply();
        list.flip();

        if (deferred != null) {
            GbufferPrograms.setTranslucencyDeclaration(listTranslucent);
            deferred.rebindCurrentPass();
            if (!deferred.hasInstancedVariant(Instancing.PARTICLE)) {
                unavailableFor = deferred;
                drawInstancesCpu(group.state, list, count, listTranslucent);
                list.clear();
                return;
            }
        }

        final long base = ring().upload(list, STRIDE);
        list.clear();

        if (deferred != null) {
            deferred.bindInstancedVariant(Instancing.PARTICLE);
            issueDraw(base, count, false);
            ParticleIds.bind(boundIds);
            deferred.rebindCurrentPass();
        } else {
            issueDraw(base, count, true);
        }
    }

    private static void issueDraw(long base, int count, boolean ffp) {
        ParticleQuadMesh.update(rotX, rotXZ, rotZ, rotYZ, rotXY);
        final ImmediateExtendedAttribHandler extHandler = GLSMHooks.immediateExtendedHandler;
        if (extHandler != null && extHandler.wantsExtended()) {
            FfpExtendedAttribs.setNeutralCurrentValues();
        }
        GLSMVertexInput.glBindVertexArray(ParticleQuadMesh.vao());
        VAOManager.setCurrentVertexFlags(ParticleQuadMesh.VERTEX_FLAGS);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, ring().bufferId());
        ParticleInstancedAttribs.pointInstanceAttribs(base);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        try {
            if (ffp) GLSMPrograms.setFfpInstancing(Instancing.PARTICLE);
            GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, ParticleQuadMesh.VERTEX_COUNT, count);
            draws++;
        } finally {
            GLSMPrograms.setFfpInstancing(Instancing.NONE);
            GLSMVertexInput.glBindVertexArray(0);
        }
    }

    private static void drawInstancesCpu(ParticleRenderState state, ByteBuffer list, int count, boolean listTranslucent) {
        final Tessellator t = run;
        GLSMAttribStack.popStateTo(restoreDepth);
        GbufferPrograms.setTranslucencyDeclaration(ParticleRunSplitter.currentRunTranslucent());
        t.draw();
        t.startDrawingQuads();
        restoreDepth = GLSMAttribStack.pushState(StateSet.BATCH);
        GbufferPrograms.setTranslucencyDeclaration(listTranslucent);
        state.apply();
        for (int i = 0; i < count; i++) {
            final int base = i * STRIDE;
            final float cx = list.getFloat(base);
            final float cy = list.getFloat(base + 4);
            final float cz = list.getFloat(base + 8);
            final float half = list.getFloat(base + 12);
            final float u0 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV);
            final float v0 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV + 4);
            final float u1 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV + 8);
            final float v1 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV + 12);
            final int color = list.getInt(base + ParticleInstancedAttribs.OFFSET_COLOR);
            final int light = ((int) list.getFloat(base + ParticleInstancedAttribs.OFFSET_LIGHTMAP) & 0xFFFF) | ((int) list.getFloat(base + ParticleInstancedAttribs.OFFSET_LIGHTMAP + 4) << 16);

            bindIds(list.getInt(base + ParticleInstancedAttribs.OFFSET_IDS), t);
            t.setBrightness(light);
            t.setColorRGBA(color & 255, (color >> 8) & 255, (color >> 16) & 255, (color >>> 24) & 255);
            for (int c = 0; c < ParticleQuadMesh.VERTEX_COUNT; c++) {
                final float a = ParticleQuadMesh.cornerA(c);
                final float b = ParticleQuadMesh.cornerB(c);
                emitCorner(t, cx, cy, cz, half, a, b, a < 0.0f ? u0 : u1, b < 0.0f ? v0 : v1);
            }
        }
        t.draw();
        t.startDrawingQuads();
    }

    private static void emitCorner(Tessellator t, float cx, float cy, float cz, float half, float a, float b, float u, float v) {
        final float ah = a * half;
        final float bh = b * half;
        t.addVertexWithUV(cx + ParticleQuadMesh.offsetX(ah, bh, rotX, rotYZ), cy + ParticleQuadMesh.offsetY(bh, rotXZ), cz + ParticleQuadMesh.offsetZ(ah, bh, rotZ, rotXY), u, v);
    }
}
