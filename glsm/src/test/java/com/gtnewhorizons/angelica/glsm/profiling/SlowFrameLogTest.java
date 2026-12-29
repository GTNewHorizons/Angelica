package com.gtnewhorizons.angelica.glsm.profiling;

import com.gtnewhorizons.angelica.glsm.DrawState;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlowFrameLogTest {

    private static final int WORLD = 7;

    private long now = 1_000_000_000L;
    private long gc;
    private boolean foreground = true;
    private String program = "gbuffers_entities";
    private StackTraceElement[] trace = trace("org.lwjgl.opengl.GL20C.glDrawElements", "net.minecraft.client.renderer.entity.RenderCreeper.doRender");
    private Runnable duringSample = () -> {};
    private Runnable duringGcRead = () -> {};
    private int stacksTaken;
    private final List<String> lines = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private final List<List<DrawState>> slowDraws = new ArrayList<>();
    private int focusReads;
    private int cpuReads;
    private CpuTimes cpu;
    private long freeVideoMemory = -1;
    private SlowFrameLog log = newLog(false);

    private SlowFrameLog newLog(boolean everyDraw) {
        return new SlowFrameLog(() -> now, () -> {
            duringGcRead.run();
            return gc;
        }, () -> {
            cpuReads++;
            return cpu;
        }, () -> freeVideoMemory, () -> {
            stacksTaken++;
            duringSample.run();
            return trace;
        }, () -> program, () -> {
            focusReads++;
            return foreground;
        }, () -> 3, everyDraw, slowDraws::add, text -> (text.startsWith("[Slow frame log]") ? notes : lines).add(text));
    }

    @AfterEach
    void stopRecording() {
        SlowFrameLog.recordDraws(false);
        Reflect.setStatic(SlowFrameLog.class, "active", null);
    }

    private static StackTraceElement[] trace(String... frames) {
        final StackTraceElement[] trace = new StackTraceElement[frames.length];
        for (int i = 0; i < frames.length; i++) {
            final int dot = frames[i].lastIndexOf('.');
            trace[i] = new StackTraceElement(frames[i].substring(0, dot), frames[i].substring(dot + 1), null, -1);
        }
        return trace;
    }

    private void advance(long millis) {
        now += millis * 1_000_000L;
    }

    private void frame(long millis) {
        advance(millis);
        log.loopStart(WORLD, false);
    }

    private void enterWorld() {
        log.loopStart(WORLD, false);
        quietFrames(60);
    }

    private void quietFrames(int count) {
        for (int i = 0; i < count; i++) frame(16);
    }

    private void samples(int count) {
        for (int i = 0; i < count; i++) {
            advance(50);
            log.sample();
        }
    }

    private static void onOtherThread(Runnable action) throws InterruptedException {
        final Thread thread = new Thread(action);
        thread.start();
        thread.join();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void framesUnderTheMinimumWriteNothing() {
        enterWorld();
        frame(99);
        assertTrue(lines.isEmpty());
        quietFrames(1);
        frame(100);
        assertEquals(List.of("[Slow frame] 100 ms (GC 0 ms): no samples"), lines);
    }

    @Test
    void samplesAreGroupedByWhatTheyShow() {
        enterWorld();
        advance(10);
        samples(3);
        final Object previous = log.textureBegin("thaumcraft:textures/misc/nodes.png");
        samples(2);
        log.textureEnd(previous);
        program = "terrain";
        samples(1);
        frame(0);
        assertEquals(List.of("[Slow frame] 310 ms (GC 0 ms): 3 of 6 samples under RenderCreeper.doRender, in GL20C.glDrawElements (program gbuffers_entities), 2 loading texture thaumcraft:textures/misc/nodes.png, "
            + "1 under RenderCreeper.doRender, in GL20C.glDrawElements (program terrain)"), lines);
    }

    private String describe(String... frames) {
        lines.clear();
        quietFrames(60);
        trace = trace(frames);
        advance(60);
        log.sample();
        frame(100);
        return lines.get(0).substring(lines.get(0).indexOf("samples ") + 8);
    }

    @Test
    void aCallIsNamedAsTheStacksOfEachBackendShowIt() {
        enterWorld();
        assertEquals("under TesrBatchRenderer.flushNow, in GL11C.nglDrawElements (program gbuffers_entities)", describe("org.lwjgl.opengl.GL11C.nglDrawElements", "org.lwjgl.opengl.GL11C.glDrawElements",
            "com.gtnewhorizons.angelica.glsm.GLSMDraws.glDrawElements", "com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer.flushNow"));
        assertEquals("under RenderCreeper.doRender, in GL11.nglDrawElements (program gbuffers_entities)", describe("org.lwjgl.opengl.GL11.nglDrawElements", "org.lwjgl.opengl.GL11.glDrawElements",
            "net.minecraft.client.renderer.entity.RenderCreeper.doRender"));
        assertEquals("under TesrBatchRenderer.flushNow, in SDLGPU.nSDL_CreateGPUGraphicsPipeline (program gbuffers_entities)", describe("org.lwjgl.system.JNI.invokePPP", "org.lwjgl.sdl.SDLGPU.nSDL_CreateGPUGraphicsPipeline",
            "org.lwjgl.sdl.SDLGPU.SDL_CreateGPUGraphicsPipeline", "com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineCache.createPipelineInner", "com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer.flushNow"));
        assertEquals("under Minecraft.func_71411_J, in SDLGPU.nSDL_WaitForGPUFences", describe("org.lwjgl.system.JNI.invokePPZ", "org.lwjgl.sdl.SDLGPU.nSDL_WaitForGPUFences",
            "com.gtnewhorizons.angelica.sdlgpu.device.FenceWait$NativeOps.waitNative", "net.minecraft.client.Minecraft.func_71411_J"));
        assertEquals("under Minecraft.func_147120_f < Minecraft.func_71411_J, in SDLVideo.SDL_GL_SwapWindow", describe("org.lwjgl.system.JNI.invokePZ", "org.lwjgl.sdl.SDLVideo.SDL_GL_SwapWindow",
            "org.lwjglx.opengl.Display.swapBuffers", "net.minecraft.client.Minecraft.func_147120_f", "net.minecraft.client.Minecraft.func_71411_J"));
        assertEquals("under ScreenShotHelper.func_148260_a, in GL11C.nglGetTexImage", describe("org.lwjgl.opengl.GL11C.nglGetTexImage", "org.lwjgl.opengl.GL11C.glGetTexImage",
            "com.gtnewhorizons.angelica.glsm.GLSMTextures.glGetTexImage", "net.minecraft.util.ScreenShotHelper.func_148260_a"));
        assertEquals("under Minecraft.func_147120_f, in Presenter.requestPresent", describe("jdk.internal.misc.Unsafe.park", "java.util.concurrent.locks.LockSupport.park",
            "com.gtnewhorizons.angelica.sdlgpu.frame.Presenter.requestPresent", "net.minecraft.client.Minecraft.func_147120_f"));
        assertEquals("under ScreenShotHelper.mixinextras$bridge$write$6 < ScreenShotHelper.func_148260_a, in IDATOutputStream.deflate", describe("java.util.zip.Deflater.deflate",
            "com.sun.imageio.plugins.png.IDATOutputStream.deflate", "javax.imageio.ImageWriter.write", "javax.imageio.ImageIO.doWrite", "javax.imageio.ImageIO.write", "net.minecraft.util.ScreenShotHelper.mixinextras$bridge$write$6",
            "net.minecraft.util.ScreenShotHelper.func_148260_a"));
    }

    @Test
    void classLoadingIsOneGroupNamedByItsMostCommonCause() {
        enterWorld();
        advance(10);
        for (final String[] inside : new String[][] { { "org.objectweb.asm.ClassReader.readCode", "mod.Effects.spawn" }, { "org.spongepowered.asm.mixin.MixinTargetContext.apply", "mod.Effects.spawn" },
            { "java.lang.ClassLoader.defineClass1", "mod.Other.tick" } }) {
            trace = trace(inside[0], "net.minecraft.launchwrapper.LaunchClassLoader.findClass", "java.lang.ClassLoader.loadClass", inside[1]);
            samples(1);
        }
        frame(0);
        assertEquals(List.of("[Slow frame] 160 ms (GC 0 ms): 3 of 3 samples loading classes mostly for Effects.spawn"), lines);
        assertEquals("under Packs.read, in ClassLoader.getResourceAsStream", describe("java.lang.ClassLoader.getResourceAsStream", "mod.Packs.read"));
    }

    @Test
    void oneSlowOperationIsOneGroup() {
        enterWorld();
        advance(10);
        for (final String helper : List.of("mod.Scan.a", "mod.Scan.b", "mod.Scan.c", "mod.Scan.d")) {
            trace = trace(helper, "mod.Scan.run", "mod.Ticker.tick", "net.minecraft.client.Minecraft.func_71407_l");
            samples(1);
        }
        trace = trace("mod.Elsewhere.draw", "net.minecraft.client.Minecraft.func_71407_l");
        samples(1);
        frame(0);
        assertEquals(List.of("[Slow frame] 260 ms (GC 0 ms): 4 of 5 samples under Scan.run < Ticker.tick < Minecraft.func_71407_l, 1 in Elsewhere.draw < Minecraft.func_71407_l"), lines);
    }

    @Test
    void theFirstCountedFrameAndANewWorldNeedFourHundred() {
        log.loopStart(WORLD, false);
        frame(16);
        frame(399);
        assertTrue(lines.isEmpty());
        quietFrames(60);
        log.loopStart(WORLD + 1, false);
        log.loopStart(WORLD + 1, false);
        advance(399);
        log.loopStart(WORLD + 1, false);
        assertTrue(lines.isEmpty());
    }

    @Test
    void theLogSaysThatItRunsAndWhyItIsQuiet() {
        foreground = false;
        enterWorld();
        frame(300);
        quietFrames(60);
        frame(300);
        assertEquals(List.of("[Slow frame log] watching, window focused: false, render-ahead limit 3, draw states not recorded", "[Slow frame log] a 300 ms frame was not logged: the window is not focused"), notes);
        assertTrue(lines.isEmpty());
    }

    @Test
    void theMostCommonTopOfTheSameCallersIsPrinted() {
        enterWorld();
        final StackTraceElement[] rare = trace("java.util.HashMap.getNode", "java.util.HashMap.get", "mod.IconWriter.write", "a.Caller.run");
        final StackTraceElement[] common = trace("java.lang.String.hashCode", "java.util.HashMap.get", "mod.IconWriter.write", "a.Caller.run");
        advance(10);
        for (final StackTraceElement[] sample : List.of(rare, common, common)) {
            trace = sample;
            samples(1);
        }
        frame(0);
        assertEquals(List.of("[Slow frame] 160 ms (GC 0 ms): 3 of 3 samples under IconWriter.write < Caller.run, mostly in String.hashCode"), lines);
    }

    @Test
    void theLargestGroupComesFirstAndAtMostThreeArePrinted() {
        enterWorld();
        advance(10);
        for (final String texture : List.of("a", "b", "b", "c", "c", "c", "d", "d", "d", "d")) {
            log.textureBegin(texture);
            samples(1);
        }
        log.textureEnd(null);
        frame(0);
        assertEquals(List.of("[Slow frame] 510 ms (GC 0 ms): 4 of 10 samples loading texture d, 3 loading texture c, 2 loading texture b"), lines);
    }

    @Test
    void nestedTextureLoadsRestoreTheOuterName() {
        enterWorld();
        final Object none = log.textureBegin("outer");
        final Object outer = log.textureBegin(Object.class);
        advance(60);
        log.sample();
        log.textureEnd(outer);
        samples(1);
        log.textureEnd(none);
        frame(0);
        assertEquals(List.of("[Slow frame] 110 ms (GC 0 ms): 1 of 2 samples loading texture Object, 1 loading texture outer"), lines);
    }

    @Test
    void theProgramIsPrintedOnlyForCallsThatUseOne() {
        enterWorld();
        program = "shadow";
        assertEquals("under LWJGL3Service.glFenceSync < GLRenderDevice$ImmediateCommandList.createFence < MappedStagingBuffer.flip < RenderRegionManager.update, in GL32C.glFenceSync",
            describe("org.lwjgl.opengl.GL32C.glFenceSync", "com.gtnewhorizons.angelica.glsm.GLStateManager.glFenceSync", "mod.LWJGL3Service.glFenceSync", "mod.GLRenderDevice$ImmediateCommandList.createFence",
                "mod.MappedStagingBuffer.flip", "mod.RenderRegionManager.update"));
        assertEquals("under WorldIconManager.grabIcon, in GL11C.nglGetTexImage", describe("org.lwjgl.opengl.GL11C.nglGetTexImage", "org.lwjgl.opengl.GL11C.glGetTexImage", "mod.WorldIconManager.grabIcon"));
        assertEquals("under TracyClientBackend.nextGpuQuery, in GL15C.nglGenQueries", describe("org.lwjgl.opengl.GL15C.nglGenQueries", "org.lwjgl.opengl.GL15C.glGenQueries", "mod.TracyClientBackend.nextGpuQuery"));
        assertEquals("under TextureUtil.uploadTextureSub, in GL11C.nglTexSubImage2D", describe("org.lwjgl.opengl.GL11C.nglTexSubImage2D", "org.lwjgl.opengl.GL11C.glTexSubImage2D", "mod.TextureUtil.uploadTextureSub"));
        program = "composite7";
        assertEquals("under FullScreenQuadRenderer.uploadCompositeMatrices, in GL20C.nglUniformMatrix4fv (program composite7)",
            describe("org.lwjgl.opengl.GL20C.nglUniformMatrix4fv", "org.lwjgl.opengl.GL20C.glUniformMatrix4fv", "mod.FullScreenQuadRenderer.uploadCompositeMatrices"));
        program = SlowFrameLog.describeProgram(154, false);
        assertEquals("under IndirectMultiDrawBatch.execute, in GL43C.nglMultiDrawElementsIndirect (program 154)",
            describe("org.lwjgl.opengl.GL43C.nglMultiDrawElementsIndirect", "org.lwjgl.opengl.GL43C.glMultiDrawElementsIndirect", "mod.IndirectMultiDrawBatch.execute"));
    }

    @Test
    void theCallsThatUseAProgramAreFoundByPrefix() {
        for (final String name : new String[] { "glDrawArrays", "glDrawArraysInstanced", "nglDrawArraysIndirect", "glDrawElementsBaseVertex", "nglDrawElementsBO", "glDrawRangeElements", "nglMultiDrawArrays", "glDispatchCompute",
            "glDispatchComputeIndirect", "glUniform1", "nglUniform4fv", "nglUniformMatrix4fv" }) {
            assertTrue(SlowFrameLog.usesProgram(name), name);
        }
        for (final String name : new String[] { "SDL_CreateGPUGraphicsPipeline", "nSDL_CreateGPUComputePipeline", "SDL_DrawGPUIndexedPrimitives", "nSDL_DispatchGPUCompute" }) {
            assertTrue(SlowFrameLog.usesProgram(name), name);
        }
        for (final String name : new String[] { "glDrawBuffers", "nglDrawBuffers", "glDrawPixels", "glBindBuffer", "glGetUniformLocation",
            "glUseProgram", "glLinkProgram", "glValidateProgram", "glProgramUniform1i", "glUniformBlockBinding", "SDL_CreateGPUTexture", "SDL_SubmitGPUCommandBuffer" }) {
            assertFalse(SlowFrameLog.usesProgram(name), name);
        }
    }

    private String frameOf(String[]... stacks) {
        lines.clear();
        quietFrames(60);
        advance(10);
        for (final String[] stack : stacks) {
            trace = trace(stack);
            samples(1);
        }
        frame(0);
        return lines.get(0).substring(lines.get(0).indexOf("): ") + 3);
    }

    @Test
    void theCountBelongsToTheSharedCallerAndTheLeafNeedsMoreThanHalf() {
        enterWorld();
        final String[] deflate = { "java.util.zip.Deflater.deflate", "com.sun.imageio.plugins.png.IDATOutputStream.deflate", "mod.ScreenShotHelper.saveScreenshot", "mod.FlybyRunner.onRenderTick" };
        final String[] pixels = { "java.awt.image.BufferedImage.setRGB", "mod.ScreenShotHelper.saveScreenshot", "mod.FlybyRunner.onRenderTick" };
        assertEquals("3 of 3 samples under ScreenShotHelper.saveScreenshot < FlybyRunner.onRenderTick, mostly in IDATOutputStream.deflate", frameOf(deflate, deflate, pixels));
        assertEquals("2 of 2 samples under ScreenShotHelper.saveScreenshot < FlybyRunner.onRenderTick", frameOf(deflate, pixels));
        final String[] section = { "mod.AngelicaRenderSectionManager.isSectionVisuallyEmpty", "mod.EntityRenderer.renderWorld", "mod.EntityRenderer.updateCameraAndRender" };
        final String[] uniform = { "mod.FloatUniform.updateValue", "mod.EntityRenderer.renderWorld", "mod.EntityRenderer.updateCameraAndRender" };
        final String[] sampler = { "mod.SamplerBinding.updateSampler", "mod.EntityRenderer.renderWorld", "mod.EntityRenderer.updateCameraAndRender" };
        assertEquals("3 of 3 samples under EntityRenderer.renderWorld < EntityRenderer.updateCameraAndRender", frameOf(section, uniform, sampler));
        assertEquals("2 of 2 samples in EntityRenderer.renderWorld < EntityRenderer.updateCameraAndRender",
            frameOf(new String[] { "mod.EntityRenderer.renderWorld", "mod.EntityRenderer.updateCameraAndRender" }, new String[] { "mod.EntityRenderer.renderWorld", "mod.EntityRenderer.updateCameraAndRender" }));
    }

    private static final String[] DRAW = { "org.lwjgl.opengl.GL20C.glDrawElements", "mod.RenderCreeper.doRender" };
    private static final String[] FENCE = { "org.lwjgl.opengl.GL32C.nglClientWaitSync", "org.lwjgl.opengl.GL32C.glClientWaitSync", "mod.RenderAheadManager.startFrame" };
    private static final String[] JAVA = { "mod.Scan.run", "mod.Ticker.tick" };

    @Test
    void newDrawStatesArePrintedOnlyWhenTheFrameMostlyDrewOrWaitedForTheGpu() {
        SlowFrameLog.recordDraws(true);
        enterWorld();
        assertEquals("2 of 3 samples under RenderAheadManager.startFrame, in GL32C.nglClientWaitSync, 1 in Scan.run < Ticker.tick | no new draw states in the last 4 frames", frameOf(FENCE, FENCE, JAVA));
        assertFalse(frameOf(FENCE, JAVA).contains(" | "));
        final String[] map = { "org.lwjgl.opengl.GL30C.nglMapBufferRange", "mod.InstanceRing.upload" };
        assertTrue(frameOf(map, map).endsWith(" | no new draw states in the last 4 frames"));
        final String[] upload = { "org.lwjgl.opengl.GL11C.nglTexSubImage2D", "mod.TextureUtil.uploadTextureSub" };
        final Object outer = log.textureBegin("nodes.png");
        assertTrue(frameOf(upload, upload).endsWith(" | no new draw states in the last 4 frames"));
        assertFalse(frameOf(JAVA, JAVA).contains(" | "));
        log.textureEnd(outer);
        SlowFrameLog.recordDraws(false);
        assertFalse(frameOf(FENCE, FENCE).contains(" | "));
    }

    private void firstDraw(String program, boolean replayable) {
        final Class<?>[] signature = { String.class, String.class, DrawState.class, int.class, boolean.class };
        Reflect.invoke(Reflect.get(log, "firstDraws"), "remember", signature, program, "first draw", DrawState.decode("4,1,0,1,0,0,15,0,0 " + program), 0, replayable);
    }

    private List<String> blamed(String[] stack) {
        quietFrames(60);
        firstDraw("too_old", true);
        quietFrames(3);
        firstDraw("older", true);
        quietFrames(2);
        firstDraw("newest", true);
        firstDraw("154", false);
        slowDraws.clear();
        frameOfNow(stack);
        final List<String> programs = new ArrayList<>();
        for (List<DrawState> states : slowDraws) {
            for (DrawState state : states) programs.add(state.program());
        }
        return programs;
    }

    private void frameOfNow(String[] stack) {
        lines.clear();
        trace = trace(stack);
        advance(10);
        samples(2);
        frame(0);
    }

    @Test
    void aSlowDrawCallBlamesOnlyTheStatesOfItsFrame() {
        SlowFrameLog.recordDraws(true);
        enterWorld();
        assertEquals(List.of("newest"), blamed(DRAW));
        final String state = " (first draw; TRIANGLES; blend off; mask rgba; targets window; vertex; depth off, cull off)";
        assertTrue(lines.get(0).endsWith(" | new draw states in this frame: newest" + state + "; 154" + state), lines.get(0));
        quietFrames(1);
        slowDraws.clear();
        frameOfNow(DRAW);
        assertTrue(lines.get(0).endsWith(" | no new draw states in this frame"), lines.get(0));
        assertEquals(List.of(), slowDraws);
    }

    @Test
    void aGpuWaitBlamesTheStatesWithinTheRenderAheadLimit() {
        SlowFrameLog.recordDraws(true);
        enterWorld();
        assertEquals(List.of("older", "newest"), blamed(FENCE));
        final Object outer = log.textureBegin("nodes.png");
        assertEquals(List.of(), blamed(FENCE), "a long upload has its own cause");
        assertTrue(lines.get(0).contains("2 frames ago older (first draw; "), lines.get(0));
        log.textureEnd(outer);
        assertEquals(List.of("older", "newest"), blamed(FENCE));
        assertTrue(lines.get(0).contains(" | new draw states (render-ahead 3): 2 frames ago older (first draw; "), lines.get(0));
        assertEquals(List.of(), blamed(JAVA));
    }

    private static CpuTimes cpuTimes(long processMillis, long jitMillis, long gcCycleMillis, long... threadsAndMillis) {
        final Long2LongOpenHashMap threads = new Long2LongOpenHashMap();
        for (int i = 0; i < threadsAndMillis.length; i += 2) threads.put(threadsAndMillis[i], threadsAndMillis[i + 1] < 0 ? -1 : threadsAndMillis[i + 1] * 1_000_000L);
        return new CpuTimes(processMillis * 1_000_000L, jitMillis, gcCycleMillis, threads);
    }

    @Test
    void theCpuTimeSinceTheFirstSampleIsSplit() {
        final long client = Thread.currentThread().threadId();
        final long worker = client + 1000;
        final long ends = client + 1001;
        final long starts = client + 1002;
        final long unreadable = client + 1003;
        enterWorld();
        frame(120);
        quietFrames(60);
        assertEquals(0, cpuReads, "read in a frame without samples");
        lines.clear();
        freeVideoMemory = 9120L << 20;
        cpu = cpuTimes(1000, 50, 7, client, 400, worker, 300, ends, 900, unreadable, -1);
        advance(10);
        samples(2);
        cpu = cpuTimes(3100, 60, 407, client, 405, worker, 330, starts, 20, unreadable, 70);
        frame(1948);
        assertEquals(List.of("[Slow frame] 2058 ms (GC 0 ms): 2 of 2 samples under RenderCreeper.doRender, in GL20C.glDrawElements (program gbuffers_entities)"
            + " | CPU over 1998 ms: outside Java (driver, GC) 2035 ms, client thread 5 ms, other Java threads 50 ms, JIT 10 ms, concurrent GC running for 400 ms | video memory free 9120 MB"), lines);
        assertEquals(2, cpuReads);
        assertFalse(frameOf(JAVA, JAVA).contains(" | "));
    }

    @Test
    void programsAreNamed() {
        SlowFrameLog.nameProgram(3, "iris:celeritas-chunk-solid");
        assertEquals("iris:celeritas-chunk-solid", SlowFrameLog.describeProgram(3, false));
        assertEquals("fixed function", SlowFrameLog.describeProgram(3, true));
        SlowFrameLog.forgetProgram(3);
        assertEquals("3", SlowFrameLog.describeProgram(3, false));
        assertEquals("none", SlowFrameLog.describeProgram(0, false));
    }

    @Test
    void stacksAreTakenFromHalfTheThresholdOn() {
        enterWorld();
        advance(49);
        log.sample();
        assertEquals(0, stacksTaken);
        advance(1);
        log.sample();
        assertEquals(1, stacksTaken);
    }

    @Test
    void sampleThatArrivesAfterTheFrameEndedIsDropped() throws InterruptedException {
        enterWorld();
        advance(150);
        final CountDownLatch inSample = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        duringSample = () -> {
            inSample.countDown();
            await(release);
        };
        final Thread sampler = new Thread(log::sample);
        sampler.start();
        inSample.await();
        duringGcRead = () -> {
            release.countDown();
            while (sampler.isAlive()) Thread.onSpinWait();
        };
        frame(0);
        assertEquals(List.of("[Slow frame] 150 ms (GC 0 ms): no samples"), lines);
    }

    @Test
    void capSleepAndMessagePumpAreTakenOffAndNotSampled() {
        enterWorld();
        log.excludeBegin();
        advance(500);
        log.sample();
        log.excludeEnd();
        frame(20);
        assertTrue(lines.isEmpty());
        assertEquals(0, stacksTaken);
        log.excludeBegin();
        advance(500);
        log.excludeEnd();
        frame(120);
        assertEquals(List.of("[Slow frame] 120 ms (GC 0 ms): no samples"), lines);
    }

    @Test
    void aSlowFrameIsFourTimesTheAverage() {
        enterWorld();
        for (int i = 0; i < 100; i++) frame(60);
        frame(230);
        assertTrue(lines.isEmpty());
        frame(300);
        assertEquals(1, lines.size());
    }

    @Test
    void aSlowMachineDoesNotLogItsUsualFrames() {
        log.loopStart(WORLD, false);
        for (int i = 0; i < 100; i++) frame(150);
        assertTrue(lines.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void afterSixtyLinesOnlyFramesOverASecondAreLoggedAndAfterTwiceAsManyOnlySavingEveryDrawGoesOn(boolean everyDraw) {
        log = newLog(everyDraw);
        Reflect.setStatic(SlowFrameLog.class, "active", log);
        enterWorld();
        for (int i = 0; i < 65; i++) {
            frame(200);
            quietFrames(60);
        }
        assertEquals(60, lines.size());
        frame(1000);
        assertEquals(60, lines.size());
        for (int i = 0; i < 65; i++) {
            quietFrames(60);
            frame(1001);
        }
        assertEquals(120, lines.size());
        assertEquals(everyDraw, SlowFrameLog.isActive());
    }

    @Test
    void gcIsCountedFromBeforeTheFrame() {
        gc = 500;
        enterWorld();
        log.sample();
        frame(16);
        gc += 80;
        advance(130);
        log.sample();
        frame(0);
        quietFrames(60);
        log.sample();
        advance(30);
        log.sample();
        gc += 40;
        advance(100);
        log.sample();
        frame(0);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).startsWith("[Slow frame] 130 ms (GC 80 ms): "), lines.get(0));
        assertTrue(lines.get(1).startsWith("[Slow frame] 130 ms (GC 40 ms): "), lines.get(1));
    }

    @Test
    void joinPausedLoadingAndOtherWorldsWriteNothing() {
        log.loopStart(0, false);
        frame(5000);
        frame(700);
        advance(500);
        log.loopStart(WORLD, true);
        frame(500);
        assertTrue(lines.isEmpty());
        frame(16);
        advance(500);
        log.loopStart(WORLD + 1, false);
        frame(500);
        advance(500);
        log.loopStart(0, false);
        assertTrue(lines.isEmpty());
    }

    @Test
    void skippingDropsThisFrameAndTheNext() {
        enterWorld();
        log.skipFrame();
        advance(500);
        log.sample();
        frame(0);
        frame(500);
        assertTrue(lines.isEmpty());
        assertEquals(0, stacksTaken);
        frame(500);
        assertEquals(1, lines.size());
    }

    @Test
    void onlyAFrameUnfocusedAtBothEndsIsDropped() {
        enterWorld();
        foreground = false;
        frame(300);
        assertEquals(1, lines.size());
        quietFrames(60);
        frame(400);
        assertEquals(1, lines.size());
        quietFrames(60);
        foreground = true;
        frame(400);
        assertEquals(2, lines.size());
    }

    @Test
    void focusIsNotAskedEveryFrame() {
        enterWorld();
        focusReads = 0;
        quietFrames(700);
        assertEquals(100, focusReads);
    }

    @Test
    void otherThreadsChangeNothing() throws InterruptedException {
        enterWorld();
        onOtherThread(() -> {
            log.textureBegin("other");
            log.excludeBegin();
            log.skipFrame();
        });
        advance(150);
        log.sample();
        frame(0);
        assertEquals(List.of("[Slow frame] 150 ms (GC 0 ms): 1 of 1 samples under RenderCreeper.doRender, in GL20C.glDrawElements (program gbuffers_entities)"), lines);
    }

    @Test
    void debuggerAgentDisablesTheLog() {
        assertTrue(SlowFrameLog.debuggerAttached(List.of("-Xmx4G", "-agentlib:jdwp=transport=dt_socket,server=y")));
        assertFalse(SlowFrameLog.debuggerAttached(List.of("-Xmx4G")));
    }
}
