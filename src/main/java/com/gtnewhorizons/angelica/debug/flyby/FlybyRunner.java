package com.gtnewhorizons.angelica.debug.flyby;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.config.SystemProperties.FlybyPacing;
import com.gtnewhorizons.angelica.debug.profiling.AsprofRecorder;
import com.gtnewhorizons.angelica.debug.profiling.AsprofRecorder.StopResult;
import com.gtnewhorizons.angelica.debug.profiling.AsprofRecorder.StopStatus;
import com.gtnewhorizons.angelica.debug.screen.DebugScreenOverlay;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.profiling.DebugCounters;
import com.gtnewhorizons.angelica.rendering.FpsReducer;
import com.gtnewhorizons.angelica.rendering.FramePacer;
import com.gtnewhorizons.angelica.rendering.IsbrhTestRenderer;
import com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer;
import com.prupe.mcpatcher.mal.biome.BiomeAPI;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiSelectWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.MinecraftException;
import net.minecraft.world.Teleporter;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.biome.WorldChunkManager;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.ThreadedFileIOBase;
import net.minecraftforge.common.DimensionManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.Display;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Flies a deterministic camera path */
public final class FlybyRunner {
    private static final Logger LOGGER = LogManager.getLogger("Angelica/Flyby");
    private static final long[] NO_FRAMES = new long[0];
    private static final double[] NO_PATH = new double[0];
    private static final float[] NO_YAW = new float[0];
    private static final byte[] NO_PHASE = new byte[0];
    private static final String[] NO_COMMANDS = new String[0];
    private static final int MAX_RECORDED_FRAMES = 200_000;

    public static final FlybyRunner INSTANCE = new FlybyRunner();

    private enum State { IDLE, WAITING, PREPARING, WARMUP, RUNNING, SETTLE, EXITING, MENU, TITLE_SHOTS, DONE }

    private static final int BIOME_WINDOW = 11;
    private static final int BIOME_SEARCH_CELLS = 512;
    private static final int EXIT_TICKS = 20;
    private static final int SETTLE_TICKS = 40;
    private static final int MENU_SETTLE_TICKS = 20;

    private final FlybyHeapCheck heapCheck = new FlybyHeapCheck();
    private State state = State.IDLE;
    private int visit;
    private String rejoinFolder;
    private String rejoinName;
    private FlybyRoute route;
    private int warmupTicks;
    private int runLength;
    private double speed;
    private int runTicks;
    private int tick;
    private boolean waitForTracy;
    private boolean waitForFocus;
    private boolean exitWhenDone;
    private boolean startedFromProperties;
    private boolean armed;
    private int waitTicks;
    private boolean jfr;
    private long recordingId;
    private final AtomicReference<FlybyRequest> pendingRequest = new AtomicReference<>();
    private final AtomicReference<String> pendingDimensionPlayer = new AtomicReference<>();
    private boolean dimensionRequested;
    private volatile boolean dimensionAbandoned;
    private final AtomicReference<String> pendingBiomePlayer = new AtomicReference<>();
    private boolean biomeRequested;
    private volatile boolean biomeAbandoned;
    private volatile FlybyOrigin biomeOrigin;
    private BiomeGenBase[] biomeScratch;
    private volatile boolean survivalRestoreRequested;
    private boolean survivalApplied;
    private String survivalPlayerName;
    private String survivalWorld;
    private WorldSettings.GameType survivalRestoreType;
    private FlybyRequest activeRequest;
    private String[] sceneCommands = NO_COMMANDS;
    private volatile boolean sceneClearRequested;
    private int sceneSpawnTotal;
    private final List<FlybyScene.Deferred> sceneDeferred = new ArrayList<>();
    private FlybyCommandSender sceneSender;
    private int sceneTick;
    private boolean pauseOnLostFocusSaved;
    private boolean pauseOnLostFocusOverridden;
    private boolean vsyncOverridden;
    private final FlybyDebugOverrides debugOverrides = new FlybyDebugOverrides();
    private int cameraSaved;
    private boolean cameraOverridden;
    private int shotEvery;
    private int nextShot;
    private int shot;

    private static volatile boolean sceneGuarded;
    private static volatile boolean worldChangesDiscarded;

    private double parkedX, parkedY, parkedZ;
    private float parkedYaw, parkedPitch;
    private float flightPitch;
    private double originX, originZ;
    private float originYaw;
    private FlybyOrigin fixedOrigin;
    private float eyeOffset;
    private double flightY;

    private double[] pathX = NO_PATH;
    private double[] pathZ = NO_PATH;
    private float[] pathYaw = NO_YAW;
    private byte[] pathLeg = NO_PHASE;
    private byte[] pathTurning = NO_PHASE;

    private long plotLeg;
    private long plotTurning;
    private int lastPhase = -1;

    private long warmupSection;
    private long runSection;
    private long legSection;

    private long[] frameTimesNs = NO_FRAMES;
    private long[] frameAllocBytes = NO_FRAMES;
    private long lastAllocBytes;
    private long gcCountStart;
    private long gcTimeStart;
    private long cpuClientStartNs;
    private long cpuProcessStartNs;
    private long fenceWaitStartNs;
    private long transferWaitStartNs;
    private long presentsStart;
    private long emptyAcquiresStart;
    private long pbrAnimUpdatesStart;
    private long pbrAnimDryRunsStart;
    private long allocClientStart;
    private long allocProcessStart;
    private int frameCount;
    private final int[] phaseStartFrame = new int[64];
    private final int[] phaseKey = new int[64];
    private int phaseCount;
    private int framesSeen;
    private long lastFrameNs;
    private long runStartNs;

    private FlybyRunner() {}

    public static boolean sceneGuarded() {
        return sceneGuarded;
    }

    public static boolean worldChangesDiscarded() {
        return worldChangesDiscarded;
    }

    public void startFromProperties() {
        final String id = SystemProperties.FLYBY_ROUTE;
        if (id == null || id.isEmpty()) return;

        final FlybyRoute configured = FlybyRoute.byId(id);
        if (configured == null) {
            LOGGER.error("Unknown flyby route '{}', expected one of {}", id, FlybyRoute.ids());
            return;
        }

        final FlybyOrigin origin;
        try {
            origin = configured.needsWorld() ? FlybyOrigin.parse(SystemProperties.FLYBY_ORIGIN) : null;
        } catch (IllegalArgumentException e) {
            LOGGER.error("Invalid flyby origin '{}', expected x,z[,yaw]", SystemProperties.FLYBY_ORIGIN);
            return;
        }

        this.startedFromProperties = true;
        this.start(configured, SystemProperties.FLYBY_LENGTH, SystemProperties.FLYBY_WARMUP_TICKS, SystemProperties.FLYBY_SPEED);
        this.fixedOrigin = origin;
        this.waitForTracy = SystemProperties.FLYBY_WAIT_FOR_TRACY;
        if (this.waitForTracy && !Tracy.ENABLED) {
            LOGGER.error("Flyby: a Tracy capture was requested but Tracy is not available (native library missing or init failed, see the Tracy log lines above); exiting instead of running unprofiled");
            FMLCommonHandler.instance().exitJava(1, false);
        }
        this.waitForFocus = SystemProperties.FLYBY_WAIT_FOR_FOCUS;
        this.exitWhenDone = SystemProperties.FLYBY_EXIT_WHEN_DONE;
        if (!configured.needsWorld()) {
            if (SystemProperties.FLYBY_JFR) LOGGER.warn("Flyby: angelica.flyby.jfr records flights only, not the {} route", configured.id());
            LOGGER.info("Flyby started from properties: route={} ({} ticks) screenshots={} waitForTracy={} waitForFocus={} exitWhenDone={}", configured.id(), this.runTicks, SystemProperties.FLYBY_SCREENSHOTS, this.waitForTracy, this.waitForFocus, this.exitWhenDone);
            return;
        }
        this.jfr = SystemProperties.FLYBY_JFR;
        if (this.jfr && SystemProperties.FLYBY_VISITS > 1) {
            LOGGER.error("Flyby: angelica.flyby.jfr records one file per run and cannot cover {} visits; exiting instead of profiling only the first", SystemProperties.FLYBY_VISITS);
            FMLCommonHandler.instance().exitJava(1, false);
        }
        if (!this.exitWhenDone && (SystemProperties.FLYBY_VISITS > 1 || SystemProperties.FLYBY_HEAP_CHECK)) {
            LOGGER.error("Flyby: angelica.flyby.visits and angelica.flyby.heapCheck leave and rejoin the world, which needs angelica.flyby.exitWhenDone=true; exiting instead of ignoring them");
            FMLCommonHandler.instance().exitJava(1, false);
        }
        if (!SystemProperties.FLYBY_COMMANDS.isEmpty()) {
            this.sceneCommands = FlybyScene.load(SystemProperties.FLYBY_COMMANDS);
            LOGGER.info("Flyby scene '{}': {} commands", SystemProperties.FLYBY_COMMANDS, this.sceneCommands.length);
        }
        LOGGER.info("Flyby started from properties: route={} warmup={} length={} {} ({} ticks) waitForTracy={} waitForFocus={} exitWhenDone={} jfr={}",
            configured.id(), this.warmupTicks, this.runLength, configured.lengthUnit(), this.runTicks,
            this.waitForTracy, this.waitForFocus, this.exitWhenDone, this.jfr);
    }

    public void start(FlybyRoute route, int length, int warmupTicks, double speed) {
        this.route = route;
        this.speed = speed;
        this.runLength = length > 0 ? length : route.defaultLength();
        this.runTicks = route.toTicks(this.runLength, speed);
        this.warmupTicks = Math.max(0, warmupTicks);
        this.tick = 0;
        this.waitTicks = 0;
        this.shot = 0;
        this.frameCount = 0;
        this.framesSeen = 0;
        this.waitForTracy = false;
        this.waitForFocus = false;
        this.exitWhenDone = false;
        this.dimensionRequested = false;
        this.dimensionAbandoned = false;
        this.biomeRequested = false;
        this.biomeAbandoned = false;
        this.biomeOrigin = null;
        if (SystemProperties.FLYBY_SURVIVAL) this.survivalRestoreRequested = true;
        this.jfr = false;
        this.armed = false;
        this.fixedOrigin = null;
        sceneGuarded = false;
        this.state = State.WAITING;
    }

    public boolean isActive() {
        return this.state != State.IDLE && this.state != State.DONE;
    }

    public String describe() {
        if (this.route == null) return "idle";
        return this.route.id() + " " + this.state + " tick " + this.tick + "/" + this.runTicks;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        final Minecraft mc = Minecraft.getMinecraft();
        if (worldChangesDiscarded && mc.getIntegratedServer() == null) {
            worldChangesDiscarded = false;
        }
        if (mc.isGamePaused()) this.advanceScene(null);
        if (this.state == State.IDLE || this.state == State.DONE) return;

        if (mc.theWorld == null && (this.state == State.PREPARING || this.state == State.WARMUP || this.state == State.RUNNING || this.state == State.SETTLE)) {
            this.cancel();
            return;
        }

        if (mc.theWorld == null && this.armed) {
            this.restorePauseOnLostFocus(mc);
            this.armed = false;
        }

        if (this.state == State.EXITING) {
            if (++this.tick >= EXIT_TICKS) {
                this.state = State.DONE;
                if (this.route.needsWorld()) {
                    this.leave(mc);
                } else {
                    LOGGER.info("Flyby complete, shutting down.");
                    mc.shutdown();
                }
            }
            return;
        }

        if (this.state == State.MENU) {
            if (++this.tick >= MENU_SETTLE_TICKS) {
                this.state = State.DONE;
                this.checkHeapAtMenu();
                this.afterMenu(mc);
            }
            return;
        }

        if (!this.route.needsWorld()) {
            if (this.state == State.WAITING) this.waitAtTitle(mc);
            return;
        }

        final EntityClientPlayerMP player = mc.thePlayer;
        if (player == null || mc.theWorld == null) return;

        if (SystemProperties.FLYBY_FREEZE || this.state == State.WAITING || this.state == State.PREPARING) pinClientWeather(mc.theWorld);

        switch (this.state) {
            case WAITING -> {
                if (!this.armed) {
                    this.armed = true;
                    this.waitTicks = 0;
                    this.overridePauseOnLostFocus(mc);
                }
                if (mc.currentScreen != null) mc.displayGuiScreen(null);

                if (this.waitForTracy && !Tracy.isConnected()) {
                    if (this.waitTicks++ % 100 == 0) LOGGER.info("Flyby waiting for Tracy connection");
                    return;
                }
                if (this.waitForFocus && !Display.isActive()) {
                    if (this.waitTicks++ % 100 == 0) LOGGER.info("Flyby waiting for window focus");
                    return;
                }
                if (this.awaitingDimension(mc, player)) return;
                if (this.awaitingBiome(mc, player)) return;
                this.begin(mc, player);
            }
            case PREPARING -> {
                final Double feetY = this.activeRequest.feetY().getNow(null);
                if (feetY == null) return;
                this.flightY = feetY + this.eyeOffset;
                this.startRun(mc);
            }
            case WARMUP -> {
                this.applyPosition(player, 0);
                if (this.jfr && this.tick == Math.max(0, this.warmupTicks - 40)) {
                    final String error;
                    synchronized (AsprofRecorder.class) {
                        error = AsprofRecorder.start(this.route.id(), SystemProperties.PROFILE_OPTS);
                        if (error == null) this.recordingId = AsprofRecorder.recordingId();
                    }
                    if (error != null) {
                        LOGGER.warn("Flyby: failed to start async-profiler: {}", error);
                        player.addChatMessage(new ChatComponentText(EnumChatFormatting.RED + "[Angelica] Flyby: failed to start async-profiler: " + error));
                    }
                }
                if (++this.tick >= this.warmupTicks) {
                    this.tick = 0;
                    this.beginMeasuring(mc);
                }
            }
            case RUNNING -> {
                this.applyPosition(player, this.tick);
                this.emitPhase(this.tick);
                if (++this.tick > this.runTicks) {
                    this.finish(mc, player);
                }
            }
            case SETTLE -> {
                this.holdPosition(player);
                if (++this.tick >= SETTLE_TICKS) {
                    this.teardown(mc, player);
                }
            }
            default -> { }
        }
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (this.state == State.TITLE_SHOTS) this.shootTitle(Minecraft.getMinecraft());
        if (this.state != State.RUNNING) return;

        final long now = System.nanoTime();
        final long alloc = AllocBean.allocatedBytes();
        if (this.lastFrameNs != 0L) {
            if (this.frameCount < this.frameTimesNs.length) {
                this.frameAllocBytes[this.frameCount] = alloc >= 0L && this.lastAllocBytes >= 0L ? alloc - this.lastAllocBytes : -1L;
                this.frameTimesNs[this.frameCount++] = now - this.lastFrameNs;
            }
            this.framesSeen++;
        }
        this.lastFrameNs = now;
        this.lastAllocBytes = alloc;

        if (this.shot < SystemProperties.FLYBY_SCREENSHOTS && this.tick >= this.nextShot) {
            this.saveShot(Minecraft.getMinecraft());
            if (SystemProperties.FLYBY_DEBUG_DUMP) DebugScreenOverlay.INSTANCE.describe(LOGGER, this.shot);
            this.shot++;
            this.nextShot += this.shotEvery;
        }
    }

    private static boolean atTitle(Minecraft mc) {
        return mc.theWorld == null && mc.currentScreen != null;
    }

    private void waitAtTitle(Minecraft mc) {
        final String awaited = !atTitle(mc) ? "the main menu"
            : this.waitForTracy && !Tracy.isConnected() ? "Tracy connection"
            : this.waitForFocus && !Display.isActive() ? "window focus" : null;
        if (awaited != null) {
            this.tick = 0;
            if (this.waitTicks++ % 100 == 0) LOGGER.info("Flyby waiting for {}", awaited);
            return;
        }
        if (++this.tick >= this.runTicks) this.state = State.TITLE_SHOTS;
    }

    private void shootTitle(Minecraft mc) {
        if (this.shot < SystemProperties.FLYBY_SCREENSHOTS) {
            this.saveShot(mc);
            this.shot++;
            return;
        }
        this.tick = 0;
        this.state = this.exitWhenDone ? State.EXITING : State.DONE;
    }

    private void saveShot(Minecraft mc) {
        final IChatComponent result = ScreenShotHelper.saveScreenshot(mc.mcDataDir, "flyby-shot-" + this.shot + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOGGER.info("Flyby screenshot {}", result.getUnformattedText());
    }

    private boolean awaitingDimension(Minecraft mc, EntityClientPlayerMP player) {
        final Integer dimension = SystemProperties.FLYBY_DIMENSION;
        if (!this.startedFromProperties || dimension == null || player.dimension == dimension || this.dimensionAbandoned) return false;
        if (mc.getIntegratedServer() == null || !DimensionManager.isDimensionRegistered(dimension)) {
            LOGGER.warn("Flyby: {}, staying in dimension {}", mc.getIntegratedServer() == null ? "not singleplayer" : "dimension " + dimension + " is not registered", player.dimension);
            this.dimensionAbandoned = true;
            return false;
        }
        if (!this.dimensionRequested) {
            this.dimensionRequested = true;
            LOGGER.info("Flyby: moving from dimension {} to {}", player.dimension, dimension);
            this.pendingDimensionPlayer.set(player.getCommandSenderName());
        }
        return true;
    }

    private boolean awaitingBiome(Minecraft mc, EntityClientPlayerMP player) {
        final String biome = SystemProperties.FLYBY_BIOME;
        if (!this.startedFromProperties || biome.isEmpty() || this.biomeAbandoned) return false;
        final FlybyOrigin found = this.biomeOrigin;
        if (found != null) {
            this.fixedOrigin = this.fixedOrigin == null ? found : new FlybyOrigin(found.x(), found.z(), this.fixedOrigin.yaw());
            return false;
        }
        if (mc.getIntegratedServer() == null) {
            LOGGER.warn("Flyby: not singleplayer, ignoring biome '{}'", biome);
            this.biomeAbandoned = true;
            return false;
        }
        if (!this.biomeRequested) {
            this.biomeRequested = true;
            this.pendingBiomePlayer.set(player.getCommandSenderName());
        }
        return true;
    }

    private void overridePauseOnLostFocus(Minecraft mc) {
        if (this.pauseOnLostFocusOverridden) return;
        this.pauseOnLostFocusSaved = mc.gameSettings.pauseOnLostFocus;
        this.pauseOnLostFocusOverridden = true;
        mc.gameSettings.pauseOnLostFocus = false;
    }

    private void begin(Minecraft mc, EntityClientPlayerMP player) {
        if (mc.currentScreen != null) {
            mc.displayGuiScreen(null);
        }
        this.overridePauseOnLostFocus(mc);

        this.parkedX = player.posX;
        this.parkedY = player.posY;
        this.parkedZ = player.posZ;
        this.parkedYaw = player.rotationYaw;
        this.parkedPitch = player.rotationPitch;
        this.flightPitch = Float.isNaN(SystemProperties.FLYBY_PITCH) ? this.parkedPitch : SystemProperties.FLYBY_PITCH;
        this.eyeOffset = player.yOffset;

        final boolean creative = player.capabilities.isCreativeMode;
        if (!creative) {
            LOGGER.warn("Flyby: player is not in creative mode, flying at the player height{}", this.fixedOrigin != null ? " and ignoring the pinned origin" : "");
        }

        if (creative && this.fixedOrigin != null) {
            this.originX = this.fixedOrigin.x();
            this.originZ = this.fixedOrigin.z();
            this.originYaw = this.fixedOrigin.yaw();
        } else {
            this.originX = player.posX;
            this.originZ = player.posZ;
            this.originYaw = Math.round(player.rotationYaw / 90.0F) * 90.0F;
            if (this.originYaw != player.rotationYaw) {
                LOGGER.info("Flyby snapped heading {} -> {}", player.rotationYaw, this.originYaw);
            }
        }

        this.buildPath();
        this.suppressPacing();
        this.debugOverrides.apply(mc);
        if (!this.cameraOverridden) {
            this.cameraSaved = mc.gameSettings.thirdPersonView;
            this.cameraOverridden = true;
            mc.gameSettings.thirdPersonView = SystemProperties.FLYBY_CAMERA.ordinal();
        }
        if ("isbrh".equals(SystemProperties.FLYBY_CRASH_TEST)) {
            IsbrhTestRenderer.armCrashTest();
        }

        this.tick = 0;
        if (mc.getIntegratedServer() != null) {
            final FlybyRequest request = new FlybyRequest(this.pathX, this.pathZ, this.originX, this.originZ, player.posY - this.eyeOffset, player.getCommandSenderName(), creative, this.sceneCommands.length > 0, new CompletableFuture<>());
            this.activeRequest = request;
            sceneGuarded = true;
            this.pendingRequest.set(request);
            this.state = State.PREPARING;
        } else {
            LOGGER.warn("Flyby: not singleplayer, cannot freeze time/weather or sample terrain - flying at the player height, results may not be comparable");
            this.flightY = player.posY;
            this.startRun(mc);
        }
    }

    private void startRun(Minecraft mc) {
        this.tick = 0;
        if (this.warmupTicks > 0) {
            this.state = State.WARMUP;
            this.warmupSection = Tracy.sectionEnter(Tracy.SECTION_BENCHMARK, "flyby warmup");
        } else {
            this.beginMeasuring(mc);
        }

        LOGGER.info("Flyby {} starting at {} {} {} yaw {}", this.route.id(), this.originX, this.flightY, this.originZ, this.originYaw);
    }

    private void suppressPacing() {
        FpsReducer.beginBenchmark();
        if (SystemProperties.FLYBY_PACING == FlybyPacing.UNCAPPED && GLStateManager.getEffectiveVSyncMode().tearFree()) {
            GLStateManager.setVSyncMode(VSyncMode.OFF);
            this.vsyncOverridden = true;
        }
    }

    private void restorePacing(Minecraft mc) {
        FpsReducer.endBenchmark();
        if (!this.vsyncOverridden) return;
        GLStateManager.setVSyncEnabled(mc.gameSettings.enableVsync);
        this.vsyncOverridden = false;
    }

    private void buildPath() {
        final int n = this.runTicks + 1;
        this.pathX = new double[n];
        this.pathZ = new double[n];
        this.pathYaw = new float[n];
        this.pathLeg = new byte[n];
        this.pathTurning = new byte[n];

        double x = this.originX;
        double z = this.originZ;
        double yaw = this.originYaw;

        final double effectiveSpeed = this.route.speedOr(this.speed);
        final int legTicks = this.route.kind() == FlybyRoute.Kind.SQUARE ? this.route.legTicks(this.runLength, this.speed) : 0;
        final int turnTicks = this.route.kind() == FlybyRoute.Kind.SQUARE ? this.route.turnTicks() : 0;
        final int segment = legTicks + turnTicks;

        final double cornerStep = turnTicks > 0 ? FlybyRoute.CIRCUIT_TURN_DEGREES / turnTicks : 0.0D;
        final double sweepStep = this.runTicks > 0 ? (double) this.runLength / this.runTicks : 0.0D;

        for (int i = 0; i < n; i++) {
            this.pathX[i] = x;
            this.pathZ[i] = z;
            this.pathYaw[i] = (float) yaw;

            double advance = 0.0D;
            double turn = 0.0D;

            switch (this.route.kind()) {
                case STRAIGHT -> advance = effectiveSpeed;
                case ROTATE -> turn = sweepStep;
                case SQUARE -> {
                    if (segment > 0 && (i % segment) < legTicks) {
                        advance = effectiveSpeed;
                    } else {
                        turn = cornerStep;
                        this.pathTurning[i] = 1;
                    }
                    this.pathLeg[i] = (byte) Math.min(FlybyRoute.CIRCUIT_LEGS - 1, segment > 0 ? i / segment : 0);
                }
                case STILL -> { }
            }
            if (this.route.kind() == FlybyRoute.Kind.ROTATE) this.pathTurning[i] = 1;

            if (advance != 0.0D) {
                final double yawRad = Math.toRadians(yaw);
                x += -Math.sin(yawRad) * advance;
                z += Math.cos(yawRad) * advance;
            }
            yaw += turn;
        }
    }

    private void emitPhase(int index) {
        if (index >= this.pathLeg.length) return;

        final int leg = this.pathLeg[index];
        final int turning = this.pathTurning[index];
        if (Tracy.ENABLED) {
            Tracy.plotInt(this.plotLeg, leg);
            Tracy.plotInt(this.plotTurning, turning);
        }

        final int phase = (leg << 1) | turning;
        if (phase != this.lastPhase) {
            this.lastPhase = phase;
            if (this.phaseCount < this.phaseStartFrame.length) {
                this.phaseStartFrame[this.phaseCount] = this.frameCount;
                this.phaseKey[this.phaseCount] = phase;
                this.phaseCount++;
            }
            if (Tracy.ENABLED) {
                final String label = phaseLabel(phase);
                Tracy.message(label);
                Tracy.sectionLeave(this.legSection);
                this.legSection = Tracy.sectionEnter(Tracy.SECTION_BENCHMARK, label);
            }
        }
    }

    private static String phaseLabel(int phase) {
        return "flyby " + ((phase & 1) != 0 ? "turn" : "leg") + " " + (phase >> 1);
    }

    private void beginMeasuring(Minecraft mc) {
        this.state = State.RUNNING;
        Tracy.sectionLeave(this.warmupSection);
        this.warmupSection = 0L;
        if (Tracy.ENABLED) this.runSection = Tracy.sectionEnter(Tracy.SECTION_BENCHMARK, "flyby " + this.route.id());
        this.plotLeg = Tracy.plotHandle("flyby.leg");
        this.plotTurning = Tracy.plotHandle("flyby.turning");
        this.lastPhase = -1;
        this.frameTimesNs = new long[Math.min(MAX_RECORDED_FRAMES, Math.max(1024, this.runTicks * 50))];
        this.frameAllocBytes = new long[this.frameTimesNs.length];
        this.lastAllocBytes = -1L;
        this.gcCountStart = gcCount();
        this.gcTimeStart = gcTimeMs();
        this.cpuClientStartNs = clientCpuNs();
        this.cpuProcessStartNs = processCpuNs();
        this.fenceWaitStartNs = DebugCounters.FENCE_WAIT_NANOS.sum();
        this.transferWaitStartNs = DebugCounters.TRANSFER_WAIT_NANOS.sum();
        this.presentsStart = DebugCounters.PRESENTS.sum();
        this.emptyAcquiresStart = DebugCounters.EMPTY_ACQUIRES.sum();
        this.pbrAnimUpdatesStart = DebugCounters.PBR_ANIM_UPDATES.sum();
        this.pbrAnimDryRunsStart = DebugCounters.PBR_ANIM_DRY_RUNS.sum();
        this.allocClientStart = AllocBean.allocatedBytes();
        this.allocProcessStart = AllocBean.totalAllocatedBytes();
        this.frameCount = 0;
        this.framesSeen = 0;
        this.phaseCount = 0;
        this.lastFrameNs = 0L;
        this.runStartNs = System.nanoTime();
        this.shot = 0;
        this.shotEvery = SystemProperties.FLYBY_SCREENSHOTS > 0 ? this.runTicks / SystemProperties.FLYBY_SCREENSHOTS : 0;
        this.nextShot = this.shotEvery / 2;
        FramePacer.beginStats();

        final String config = "backend=" + GLStateManager.getRenderBackendName() + " pacing=" + SystemProperties.FLYBY_PACING + " vsync=" + GLStateManager.getEffectiveVSyncMode() + " discard=" + (mc.getIntegratedServer() != null) + " camera=" + SystemProperties.FLYBY_CAMERA;
        if (Tracy.ENABLED) {
            Tracy.message("flyby start route=" + this.route.id() + " length=" + this.runLength + this.route.lengthUnit() + " speed=" + this.route.speedOr(this.speed) + "b/t ticks=" + this.runTicks + " " + config);
        }
        LOGGER.info("Flyby measuring: {}", config);
    }

    private void holdPosition(EntityClientPlayerMP player) {
        final int last = this.pathX.length - 1;
        if (last < 0 || player.ridingEntity != null) return;

        player.motionX = 0.0D;
        player.motionY = 0.0D;
        player.motionZ = 0.0D;
        player.ySize = 0.0F;

        player.prevPosX = player.lastTickPosX = this.pathX[last];
        player.prevPosY = player.lastTickPosY = this.flightY;
        player.prevPosZ = player.lastTickPosZ = this.pathZ[last];
        player.prevRotationYaw = player.rotationYaw = this.pathYaw[last];
        player.prevRotationYawHead = player.rotationYawHead = this.pathYaw[last];
        player.prevRotationPitch = player.rotationPitch = this.flightPitch;
        player.setPosition(this.pathX[last], this.flightY, this.pathZ[last]);
    }

    private void applyPosition(EntityClientPlayerMP player, int index) {
        if (player.ridingEntity != null) return;
        final int i = Math.min(index, this.pathX.length - 1);
        final int prev = Math.max(0, i - 1);

        final double x = this.pathX[i];
        final double z = this.pathZ[i];
        final double prevX = this.pathX[prev];
        final double prevZ = this.pathZ[prev];
        final float yaw = this.pathYaw[i];
        final float prevYaw = this.pathYaw[prev];

        player.motionX = 0.0D;
        player.motionY = 0.0D;
        player.motionZ = 0.0D;
        player.ySize = 0.0F;

        player.prevPosX = player.lastTickPosX = prevX;
        player.prevPosY = player.lastTickPosY = this.flightY;
        player.prevPosZ = player.lastTickPosZ = prevZ;

        player.prevRotationYaw = prevYaw;
        player.rotationYaw = yaw;
        player.prevRotationYawHead = prevYaw;
        player.rotationYawHead = yaw;
        player.prevRotationPitch = player.rotationPitch = this.flightPitch;

        player.setPosition(x, this.flightY, z);
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        final boolean clear = this.sceneClearRequested;
        if (!clear && this.pendingRequest.get() == null && this.pendingDimensionPlayer.get() == null && this.pendingBiomePlayer.get() == null && !this.survivalRestoreRequested && this.sceneDeferred.isEmpty()) return;

        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;

        final String traveller = this.pendingDimensionPlayer.getAndSet(null);
        if (traveller != null) {
            this.discardWorldChanges(server);
            final EntityPlayerMP player = server.getConfigurationManager().func_152612_a(traveller);
            if (player == null) {
                LOGGER.warn("Flyby: no server player named '{}', staying in the current dimension", traveller);
                this.dimensionAbandoned = true;
            } else {
                final int dimension = SystemProperties.FLYBY_DIMENSION;
                final WorldServer target = server.worldServerForDimension(dimension);
                server.getConfigurationManager().transferPlayerToDimension(player, dimension,
                    target.provider.hasNoSky ? target.getDefaultTeleporter() : new SurfaceTeleporter(target));
            }
        }

        final String seeker = this.pendingBiomePlayer.getAndSet(null);
        if (seeker != null) {
            this.findBiome(server, seeker);
        }

        if (this.survivalRestoreRequested) {
            this.survivalRestoreRequested = false;
            this.restoreGameType(server);
        }

        if (clear) {
            this.sceneClearRequested = false;
            this.clearScene(server);
        }

        this.advanceScene(server);

        final FlybyRequest request = this.pendingRequest.getAndSet(null);
        if (request == null) return;

        this.discardWorldChanges(server);
        final double feetY = this.flightFeetY(server, request);
        request.feetY().complete(feetY);
        this.applyFreeze(server);
        if (SystemProperties.FLYBY_SURVIVAL) {
            if (this.survivalApplied) {
                LOGGER.warn("Flyby: game mode restore pending for world '{}', flying without survival", this.survivalWorld);
            } else {
                this.applySurvival(server, request.playerName());
            }
        }
        if (request.scene()) {
            this.runScene(server, request, feetY);
        }
    }

    private void applySurvival(MinecraftServer server, String playerName) {
        final EntityPlayerMP player = server.getConfigurationManager().func_152612_a(playerName);
        if (player == null) {
            LOGGER.warn("Flyby: no server player named '{}', staying in the current game mode", playerName);
            return;
        }
        this.survivalRestoreType = player.theItemInWorldManager.getGameType();
        player.setGameType(WorldSettings.GameType.SURVIVAL);
        player.capabilities.allowFlying = player.capabilities.isFlying = player.capabilities.disableDamage = true;
        player.sendPlayerAbilities();
        this.survivalApplied = true;
        this.survivalPlayerName = playerName;
        this.survivalWorld = server.getFolderName();
    }

    private void restoreGameType(MinecraftServer server) {
        if (!this.survivalApplied) return;
        final EntityPlayerMP player = server.getFolderName().equals(this.survivalWorld)
            ? server.getConfigurationManager().func_152612_a(this.survivalPlayerName) : null;
        if (player == null) {
            this.survivalRestoreRequested = true;
            return;
        }
        player.setGameType(this.survivalRestoreType);
        this.survivalApplied = false;
    }

    private void findBiome(MinecraftServer server, String playerName) {
        final String name = SystemProperties.FLYBY_BIOME;
        final EntityPlayerMP player = server.getConfigurationManager().func_152612_a(playerName);
        if (player == null) {
            LOGGER.warn("Flyby: no server player named '{}', ignoring biome '{}'", playerName, name);
            this.biomeAbandoned = true;
            return;
        }
        final BiomeGenBase target = BiomeAPI.findBiomeByName(name);
        if (target == null) {
            LOGGER.error("Flyby: unknown biome '{}'", name);
            this.biomeAbandoned = true;
            return;
        }
        final FlybyOrigin found = this.scanForBiome(player.worldObj.getWorldChunkManager(), target);
        this.biomeScratch = null;
        if (found == null) {
            LOGGER.error("Flyby: biome '{}' not found within {} blocks", name, BIOME_SEARCH_CELLS * 4);
            this.biomeAbandoned = true;
            return;
        }
        LOGGER.info("Flyby: biome '{}' found at {} {}", name, found.x(), found.z());
        this.biomeOrigin = found;
    }

    private FlybyOrigin scanForBiome(WorldChunkManager manager, BiomeGenBase target) {
        FlybyOrigin found = this.scanStrip(manager, target, 0, 0, 0, 0);
        for (int r = 1; found == null && r <= BIOME_SEARCH_CELLS; r++) {
            found = this.scanStrip(manager, target, -r, -r, r, -r);
            if (found == null) found = this.scanStrip(manager, target, -r, r, r, r);
            if (found == null) found = this.scanStrip(manager, target, -r, 1 - r, -r, r - 1);
            if (found == null) found = this.scanStrip(manager, target, r, 1 - r, r, r - 1);
        }
        return found;
    }

    private FlybyOrigin scanStrip(WorldChunkManager manager, BiomeGenBase target, int minX, int minZ, int maxX, int maxZ) {
        final int half = BIOME_WINDOW / 2;
        final int width = maxX - minX + BIOME_WINDOW;
        this.biomeScratch = manager.getBiomesForGeneration(this.biomeScratch, minX - half, minZ - half, width, maxZ - minZ + BIOME_WINDOW);
        for (int cz = minZ; cz <= maxZ; cz++) {
            for (int cx = minX; cx <= maxX; cx++) {
                if (this.windowMatches(target, width, minX - half, minZ - half, cx, cz)) return new FlybyOrigin(cx * 4 + 2, cz * 4 + 2, 0.0F);
            }
        }
        return null;
    }

    private boolean windowMatches(BiomeGenBase target, int width, int originX, int originZ, int cx, int cz) {
        final int half = BIOME_WINDOW / 2;
        for (int dz = -half; dz <= half; dz++) {
            final int row = (cz + dz - originZ) * width - originX + cx;
            for (int dx = -half; dx <= half; dx++) {
                if (this.biomeScratch[row + dx] != target) return false;
            }
        }
        return true;
    }

    private void discardWorldChanges(MinecraftServer server) {
        if (worldChangesDiscarded) return;

        for (WorldServer world : server.worldServers) {
            if (world == null) continue;
            try {
                world.saveAllChunks(true, null);
            } catch (MinecraftException e) {
                LOGGER.error("Flyby: failed to save the world before discarding changes", e);
            }
        }
        server.getConfigurationManager().saveAllPlayerData();
        // Queued chunk NBT aliases the live block arrays: without this drain the scene placed this tick reaches disk.
        try {
            ThreadedFileIOBase.threadedIOInstance.waitForFinish();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.error("Flyby: interrupted while draining chunk IO before discarding changes", e);
        }

        worldChangesDiscarded = true;
        LOGGER.warn("Flyby: world saving is off until you leave this world");
        server.getConfigurationManager().sendChatMsg(new ChatComponentText(EnumChatFormatting.AQUA + "[Angelica] " + EnumChatFormatting.WHITE + "Flyby: world saving is off until you leave this world"));
    }


    private static void pinClientWeather(World world) {
        final SystemProperties.FlybyWeather weather = SystemProperties.FLYBY_WEATHER;
        world.rainingStrength = world.prevRainingStrength = weather.isRaining() ? 1.0f : 0.0f;
        world.thunderingStrength = world.prevThunderingStrength = weather.isThundering() ? 1.0f : 0.0f;
    }

    private void applyFreeze(MinecraftServer server) {
        for (WorldServer world : server.worldServers) {
            if (world == null) continue;

            if (world.getGameRules().getGameRuleBooleanValue("doDaylightCycle") == SystemProperties.FLYBY_FREEZE) {
                world.getGameRules().setOrCreateGameRule("doDaylightCycle", Boolean.toString(!SystemProperties.FLYBY_FREEZE));
                LOGGER.warn("Flyby: turned doDaylightCycle {}", SystemProperties.FLYBY_FREEZE ? "off" : "on");
            }
            final SystemProperties.FlybyWeather weather = SystemProperties.FLYBY_WEATHER;
            if (world.getWorldInfo().isRaining() != weather.isRaining()
                || world.getWorldInfo().isThundering() != weather.isThundering()) {
                LOGGER.warn("Flyby: forcing weather to {}", weather);
                world.getWorldInfo().setRaining(weather.isRaining());
                world.getWorldInfo().setThundering(weather.isThundering());
            }
            world.getWorldInfo().setRainTime(Integer.MAX_VALUE);
            world.getWorldInfo().setThunderTime(Integer.MAX_VALUE);
            world.rainingStrength = world.prevRainingStrength = weather.isRaining() ? 1.0f : 0.0f;
            world.thunderingStrength = world.prevThunderingStrength = weather.isThundering() ? 1.0f : 0.0f;

            if (world.getWorldTime() % 24000L != SystemProperties.FLYBY_TIME_OF_DAY) {
                LOGGER.info("Flyby: {} time at {}", SystemProperties.FLYBY_FREEZE ? "freezing" : "starting", SystemProperties.FLYBY_TIME_OF_DAY);
                world.setWorldTime(SystemProperties.FLYBY_TIME_OF_DAY);
            }
        }
    }

    private double flightFeetY(MinecraftServer server, FlybyRequest request) {
        if (!request.sampleTerrain()) return request.parkedFeetY();

        final EntityPlayerMP player = server.getConfigurationManager().func_152612_a(request.playerName());
        if (player == null) {
            LOGGER.warn("Flyby terrain: no server player named '{}', flying at the parked feet Y {}", request.playerName(), request.parkedFeetY());
            return request.parkedFeetY();
        }

        final WorldServer world = player.getServerForPlayer();
        if (world.provider.hasNoSky) {
            LOGGER.info("Flyby terrain: dimension has a ceiling, flying at the parked feet Y {}", request.parkedFeetY());
            return request.parkedFeetY();
        }

        final IChunkProvider chunks = world.getChunkProvider();
        final int floor = FlybyTerrain.routeFloor(request.pathX(), request.pathZ(), FlybyTerrain.CORRIDOR_RADIUS, (x, z) -> precipitationHeight(chunks, x, z));
        if (floor < 1) {
            LOGGER.info("Flyby terrain: no ground within {} blocks of the path, flying at the parked feet Y {}", FlybyTerrain.CORRIDOR_RADIUS, request.parkedFeetY());
            return request.parkedFeetY();
        }

        final double feetY = floor + SystemProperties.FLYBY_HOVER;
        LOGGER.info("Flyby terrain: route floor {} within {} blocks of the path, flight feet Y {}", floor, FlybyTerrain.CORRIDOR_RADIUS, feetY);
        if (Tracy.ENABLED) Tracy.message("flyby terrain floor=" + floor + " radius=" + FlybyTerrain.CORRIDOR_RADIUS + " feetY=" + feetY);
        return feetY;
    }

    private static int precipitationHeight(IChunkProvider chunks, int x, int z) {
        final int chunkX = x >> 4;
        final int chunkZ = z >> 4;
        Chunk chunk = chunks.loadChunk(chunkX, chunkZ);
        if (chunk == null) chunk = chunks.provideChunk(chunkX, chunkZ);
        return chunk == null ? Integer.MIN_VALUE : chunk.getPrecipitationHeight(x & 15, z & 15);
    }

    private void runScene(MinecraftServer server, FlybyRequest request, double feetY) {
        final EntityPlayerMP player = server.getConfigurationManager().func_152612_a(request.playerName());
        if (player == null) {
            LOGGER.warn("Flyby scene: no server player named '{}', skipping scene", request.playerName());
            return;
        }

        this.clearScene(server);

        final ChunkCoordinates anchor = new ChunkCoordinates(MathHelper.floor_double(request.originX()), MathHelper.floor_double(feetY + 0.5D), MathHelper.floor_double(request.originZ()));
        this.sceneSender = new FlybyCommandSender(player, anchor);
        synchronized (this.sceneDeferred) {
            this.sceneTick = 0;
            for (String raw : this.sceneCommands) {
                final String line = FlybyScene.expand(raw, anchor.posX, anchor.posY, anchor.posZ);
                if (!line.startsWith("after ")) {
                    this.runSceneLine(server, line);
                    continue;
                }
                final FlybyScene.Deferred deferred = FlybyScene.deferred(line);
                if (deferred == null) {
                    LOGGER.warn("flyby scene command did not execute: {}", line);
                } else {
                    this.sceneDeferred.add(deferred);
                }
            }
            LOGGER.info("Flyby scene: ran {} commands, {} deferred", this.sceneCommands.length - this.sceneDeferred.size(), this.sceneDeferred.size());
        }
        if (Tracy.ENABLED) Tracy.message("flyby scene " + this.sceneCommands.length + " commands");
        int total = 0;
        for (WorldServer world : server.worldServers) {
            if (world != null) total += FlybyScene.count(world);
        }
        this.sceneSpawnTotal = total;
    }

    private void runSceneLine(MinecraftServer server, String line) {
        if (!FlybyScene.run(server, this.sceneSender, line)) {
            LOGGER.warn("flyby scene command did not execute: {}", line);
        }
    }

    /** A paused game stops server ticks, so the client tick advances the scene then and runs only client-side lines. */
    private void advanceScene(@Nullable MinecraftServer server) {
        synchronized (this.sceneDeferred) {
            if (this.sceneDeferred.isEmpty()) return;

            this.sceneTick++;
            int i = 0;
            while (i < this.sceneDeferred.size()) {
                final FlybyScene.Deferred deferred = this.sceneDeferred.get(i);
                if (deferred.ticks() > this.sceneTick || (server == null && !FlybyScene.runsOnClient(deferred.line()))) {
                    i++;
                    continue;
                }
                this.sceneDeferred.remove(i);
                LOGGER.info("Flyby scene: tick {} {}", this.sceneTick, deferred.line().length() > 80 ? deferred.line().substring(0, 80) : deferred.line());
                this.runSceneLine(server, deferred.line());
            }
        }
    }

    private void clearScene(MinecraftServer server) {
        synchronized (this.sceneDeferred) {
            this.sceneDeferred.clear();
        }
        this.sceneSender = null;
        int remaining = 0;
        int cleared = 0;
        for (WorldServer world : server.worldServers) {
            if (world == null) continue;
            remaining += FlybyScene.count(world);
            cleared += FlybyScene.clear(world);
        }
        if (cleared > 0) LOGGER.info("Flyby scene: cleared {} entities and blocks", cleared);
        if (worldChangesDiscarded && remaining < this.sceneSpawnTotal) {
            LOGGER.warn("Flyby scene: {} of {} spawned entities and blocks were lost before the clear", this.sceneSpawnTotal - remaining, this.sceneSpawnTotal);
        }
        this.sceneSpawnTotal = 0;
    }

    private void finish(Minecraft mc, EntityClientPlayerMP player) {
        this.state = State.SETTLE;
        if (SystemProperties.FLYBY_SURVIVAL) this.survivalRestoreRequested = true;
        this.tick = 0;
        final long elapsedNs = System.nanoTime() - this.runStartNs;
        Tracy.sectionLeave(this.legSection);
        this.legSection = 0L;
        Tracy.sectionLeave(this.runSection);
        this.runSection = 0L;
        if (Tracy.ENABLED) Tracy.message("flyby end route=" + this.route.id() + " frames=" + this.framesSeen);

        final String summary = this.summarise(elapsedNs, player);
        LOGGER.info(summary);
        LOGGER.info(FramePacer.endStats());
        if (mc.gameSettings.thirdPersonView != SystemProperties.FLYBY_CAMERA.ordinal()) {
            LOGGER.warn("Flyby: camera left {} during the run (thirdPersonView={}), screenshots are not comparable", SystemProperties.FLYBY_CAMERA, mc.gameSettings.thirdPersonView);
        }
        if (mc.thePlayer != null) {
            mc.thePlayer.addChatMessage(new ChatComponentText(EnumChatFormatting.AQUA + "[Angelica] " + EnumChatFormatting.WHITE + summary));
        }

        this.stopRecording(mc);
    }

    private void stopRecording(Minecraft mc) {
        final long ownedId = this.recordingId;
        this.recordingId = 0;
        final StopResult result = AsprofRecorder.stopIfRecording(ownedId);
        if (result.status() == StopStatus.NO_MATCH) return;
        final boolean failed = result.status() == StopStatus.FAILED;
        final String message = failed ? "Flyby: failed to stop async-profiler: " + result.error()
            : "Flyby: profile written to " + result.path();
        if (failed) LOGGER.warn(message);
        else LOGGER.info(message);
        if (mc.thePlayer != null) {
            mc.thePlayer.addChatMessage(new ChatComponentText((failed ? EnumChatFormatting.RED : EnumChatFormatting.AQUA)
                + "[Angelica] " + message));
        }
        if (Tracy.ENABLED) Tracy.message(message);
    }

    private void teardown(Minecraft mc, EntityClientPlayerMP player) {
        Tracy.message("flyby teardown");

        this.returnToOrigin(player);
        this.restorePauseOnLostFocus(mc);
        this.debugOverrides.restore(mc);
        this.restoreCamera(mc);
        this.armed = false;
        sceneGuarded = false;
        this.sceneClearRequested = this.sceneCommands.length > 0;
        this.restorePacing(mc);

        this.tick = 0;
        this.state = this.exitWhenDone ? State.EXITING : State.DONE;
    }

    private void leave(Minecraft mc) {
        this.stopRecording(mc);
        this.rejoinFolder = null;
        this.rejoinName = null;
        if (++this.visit < SystemProperties.FLYBY_VISITS) {
            final IntegratedServer server = mc.getIntegratedServer();
            if (server != null) {
                this.rejoinFolder = server.getFolderName();
                this.rejoinName = server.getWorldName();
                LOGGER.info("Flyby: visit {} of {} done, rejoining '{}'", this.visit, SystemProperties.FLYBY_VISITS, this.rejoinFolder);
            } else {
                LOGGER.error("Flyby: no singleplayer world to revisit, shutting down");
            }
        }
        if (this.rejoinFolder == null) LOGGER.info("Flyby complete, shutting down.");
        if (mc.theWorld != null) {
            mc.theWorld.sendQuittingDisconnectingPacket();
            mc.loadWorld(null);
            worldChangesDiscarded = false;
            mc.displayGuiScreen(new GuiMainMenu());
        }
        if (SystemProperties.FLYBY_HEAP_CHECK) {
            this.state = State.MENU;
            this.tick = 0;
        } else {
            this.afterMenu(mc);
        }
    }

    private void checkHeapAtMenu() {
        final CeleritasWorldRenderer renderer = CeleritasWorldRenderer.getInstanceOrNull();
        if (renderer != null && renderer.isActive()) this.heapCheck.skip("renderer still loaded: no unload hook");
        else this.heapCheck.report("after visit " + this.visit);
    }

    private void afterMenu(Minecraft mc) {
        if (this.rejoinFolder != null) {
            FMLClientHandler.instance().tryLoadExistingWorld(new GuiSelectWorld(new GuiMainMenu()), this.rejoinFolder, this.rejoinName);
            if (mc.getIntegratedServer() != null) {
                this.startFromProperties();
                return;
            }
            LOGGER.error("Flyby: could not rejoin '{}', shutting down", this.rejoinFolder);
        }
        if (SystemProperties.FLYBY_HEAP_CHECK) this.heapCheck.finish();
        mc.shutdown();
    }

    private void restorePauseOnLostFocus(Minecraft mc) {
        if (!this.pauseOnLostFocusOverridden) return;
        mc.gameSettings.pauseOnLostFocus = this.pauseOnLostFocusSaved;
        this.pauseOnLostFocusOverridden = false;
    }

    private void restoreCamera(Minecraft mc) {
        if (!this.cameraOverridden) return;
        mc.gameSettings.thirdPersonView = this.cameraSaved;
        this.cameraOverridden = false;
    }

    private void returnToOrigin(EntityClientPlayerMP player) {
        player.motionX = 0.0D;
        player.motionY = 0.0D;
        player.motionZ = 0.0D;
        player.ySize = 0.0F;
        player.setPositionAndRotation(this.parkedX, this.parkedY, this.parkedZ, this.parkedYaw, this.parkedPitch);
        player.lastTickPosX = this.parkedX;
        player.lastTickPosY = this.parkedY;
        player.lastTickPosZ = this.parkedZ;
        LOGGER.info("Flyby returned to {} {} {}", this.parkedX, this.parkedY, this.parkedZ);
    }

    private String summarise(long elapsedNs, EntityClientPlayerMP player) {
        final long allocClientEnd = AllocBean.allocatedBytes();
        final long allocProcessEnd = AllocBean.totalAllocatedBytes();
        final StringBuilder sb = new StringBuilder(192);
        sb.append("Flyby ").append(this.route.id())
          .append(": ").append(this.framesSeen).append(" frames in ")
          .append(String.format("%.2fs", elapsedNs / 1_000_000_000.0D));

        if (this.frameCount > 0) {
            appendFrameStats(sb, 0, this.frameCount);
            appendAllocStats(sb, allocClientEnd, allocProcessEnd);
        }
        sb.append(", gc ").append(gcCount() - this.gcCountStart).append(" collections ").append(gcTimeMs() - this.gcTimeStart).append("ms");
        appendCpuStats(sb);
        if (this.framesSeen > 0) {
            sb.append(String.format(", wait fence %.4fms/frame, transfer %.4fms/frame",
                (DebugCounters.FENCE_WAIT_NANOS.sum() - this.fenceWaitStartNs) / (double) this.framesSeen / 1e6D,
                (DebugCounters.TRANSFER_WAIT_NANOS.sum() - this.transferWaitStartNs) / (double) this.framesSeen / 1e6D));
            sb.append(String.format(", presents %d, empty acquires %d",
                DebugCounters.PRESENTS.sum() - this.presentsStart,
                DebugCounters.EMPTY_ACQUIRES.sum() - this.emptyAcquiresStart));
            sb.append(String.format(", pbr anim updates %d, dry runs %d",
                DebugCounters.PBR_ANIM_UPDATES.sum() - this.pbrAnimUpdatesStart,
                DebugCounters.PBR_ANIM_DRY_RUNS.sum() - this.pbrAnimDryRunsStart));
        }
        if (this.framesSeen > this.frameCount) sb.append(" (frame samples truncated)");
        for (int i = 0; i < this.phaseCount; i++) {
            final int from = this.phaseStartFrame[i];
            final int to = i + 1 < this.phaseCount ? this.phaseStartFrame[i + 1] : this.frameCount;
            if (to <= from) continue;
            sb.append("; ").append(phaseLabel(this.phaseKey[i]).substring(6)).append(": ").append(to - from).append(" frames");
            appendFrameStats(sb, from, to);
        }

        sb.append(String.format(", end position %.6f %.6f %.6f", player.posX, player.posY, player.posZ));
        return sb.toString();
    }

    private void appendFrameStats(StringBuilder sb, int from, int to) {
        final int n = to - from;
        final long[] sorted = Arrays.copyOfRange(this.frameTimesNs, from, to);
        Arrays.sort(sorted);
        long total = 0L;
        for (long ns : sorted) total += ns;
        sb.append(String.format(", avg %.2fms, p50 %.2fms, p99 %.2fms, max %.2fms",
            total / (double) n / 1e6D,
            sorted[n / 2] / 1e6D,
            sorted[Math.min(n - 1, (int) (n * 0.99D))] / 1e6D,
            sorted[n - 1] / 1e6D));
    }

    private void appendAllocStats(StringBuilder sb, long clientEnd, long processEnd) {
        if (this.allocClientStart < 0L || clientEnd < 0L) {
            sb.append(", alloc unavailable");
            return;
        }
        final long total = clientEnd - this.allocClientStart;
        sb.append(String.format(", alloc client avg %.0fB/frame, total %.1fMB", total / (double) this.framesSeen, total / 1048576.0D));
        final long[] sorted = Arrays.copyOf(this.frameAllocBytes, this.frameCount);
        Arrays.sort(sorted);
        int first = 0;
        while (first < sorted.length && sorted[first] < 0L) first++;
        final int n = sorted.length - first;
        if (n > 0) sb.append(String.format(", p50 %dB, p99 %dB", sorted[first + n / 2], sorted[first + Math.min(n - 1, (int) (n * 0.99D))]));
        if (this.allocProcessStart >= 0L && processEnd >= 0L) {
            sb.append(String.format(", alloc process %.0fB/frame", (processEnd - this.allocProcessStart) / (double) this.framesSeen));
        }
    }

    private void appendCpuStats(StringBuilder sb) {
        final long client = clientCpuNs();
        final long process = processCpuNs();
        if (this.framesSeen == 0 || this.cpuClientStartNs < 0L || this.cpuProcessStartNs < 0L || client < 0L || process < 0L) {
            sb.append(", cpu unavailable");
            return;
        }
        sb.append(String.format(", cpu client %.3fms/frame, process %.3fms/frame",
            (client - this.cpuClientStartNs) / (double) this.framesSeen / 1e6D,
            (process - this.cpuProcessStartNs) / (double) this.framesSeen / 1e6D));
    }

    private static long clientCpuNs() {
        final var bean = ManagementFactory.getThreadMXBean();
        return bean.isCurrentThreadCpuTimeSupported() ? bean.getCurrentThreadCpuTime() : -1L;
    }

    private static long processCpuNs() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean os ? os.getProcessCpuTime() : -1L;
    }

    private static long gcCount() {
        long total = 0L;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) total += Math.max(0L, gc.getCollectionCount());
        return total;
    }

    private static long gcTimeMs() {
        long total = 0L;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) total += Math.max(0L, gc.getCollectionTime());
        return total;
    }

    private static final class AllocBean {
        static final ThreadMXBean BEAN;
        static final boolean TOTAL;
        static {
            ThreadMXBean bean = null;
            boolean total = false;
            try {
                if (ManagementFactory.getThreadMXBean() instanceof ThreadMXBean sun && sun.isThreadAllocatedMemorySupported()) {
                    bean = sun;
                    total = sun.getTotalThreadAllocatedBytes() >= 0L;
                }
            } catch (Throwable ignored) {}
            BEAN = bean;
            TOTAL = total;
        }

        static long allocatedBytes() {
            return BEAN == null ? -1L : BEAN.getCurrentThreadAllocatedBytes();
        }

        static long totalAllocatedBytes() {
            return TOTAL ? BEAN.getTotalThreadAllocatedBytes() : -1L;
        }
    }

    public void cancel() {
        if (this.isActive()) {
            LOGGER.info("Flyby cancelled");
            this.state = State.DONE;
            Tracy.sectionLeave(this.warmupSection);
            this.warmupSection = 0L;
            Tracy.sectionLeave(this.legSection);
            this.legSection = 0L;
            Tracy.sectionLeave(this.runSection);
            this.runSection = 0L;
            FramePacer.endStats();
            final Minecraft mc = Minecraft.getMinecraft();
            this.restorePauseOnLostFocus(mc);
            this.debugOverrides.restore(mc);
            this.restoreCamera(mc);
            this.armed = false;
            this.stopRecording(mc);
            this.pendingRequest.set(null);
            this.activeRequest = null;
            sceneGuarded = false;
            this.sceneClearRequested = this.sceneCommands.length > 0;
            this.restorePacing(mc);
        }
        if (SystemProperties.FLYBY_SURVIVAL) this.survivalRestoreRequested = true;
    }

    public boolean startedFromProperties() {
        return this.startedFromProperties;
    }

    private record FlybyRequest(double[] pathX, double[] pathZ, double originX, double originZ, double parkedFeetY, String playerName, boolean sampleTerrain, boolean scene, CompletableFuture<Double> feetY) {}

    private static final class SurfaceTeleporter extends Teleporter {
        private final WorldServer world;

        SurfaceTeleporter(WorldServer world) {
            super(world);
            this.world = world;
        }

        @Override
        public void placeInPortal(Entity entity, double x, double y, double z, float yaw) {
            final int top = this.world.getTopSolidOrLiquidBlock(MathHelper.floor_double(entity.posX), MathHelper.floor_double(entity.posZ));
            entity.setLocationAndAngles(entity.posX, top > 0 ? top : entity.posY, entity.posZ, entity.rotationYaw, entity.rotationPitch);
            entity.motionX = entity.motionY = entity.motionZ = 0.0;
        }
    }
}
