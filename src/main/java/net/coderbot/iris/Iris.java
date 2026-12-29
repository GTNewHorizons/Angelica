package net.coderbot.iris;

import com.google.common.base.Throwables;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.Tags;
import com.gtnewhorizons.angelica.client.StartupShaderProgress;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.debug.screen.DebugScreen;
import com.gtnewhorizons.angelica.glsm.GLSMTextureLifetime;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.iris.ImmediateExtendedAttribs;
import com.gtnewhorizons.angelica.iris.IrisGLSMBridge;
import com.gtnewhorizons.angelica.profiling.SlowDraws;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.StateAwareTessellator;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import com.gtnewhorizons.angelica.utils.AngelicaJar;
import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import lombok.Getter;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.IrisCeleritasShaderProvider;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.ProgramRequests;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.shader.StandardMacros;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.FixedFunctionWorldRenderingPipeline;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.ShaderTransformer;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.shaderpack.OptionalBoolean;
import net.coderbot.iris.shaderpack.IdMap;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.discovery.ShaderpackDirectoryManager;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.Profile;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.shaderpack.option.values.MutableOptionValues;
import net.coderbot.iris.shaderpack.option.values.OptionValues;
import net.coderbot.iris.texture.pbr.PBRTextureManager;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.PerFrameUniformBlockHarvester;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.block.Block;
import net.minecraft.client.LoadingScreenRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.input.Keyboard;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.ref.SoftReference;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemLoopException;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.ZipException;

public class Iris {
    public final boolean isDevelopmentEnvironment;

    /**
     * The user-facing name of the mod. Moved into a constant to facilitate easy branding changes (for forks). You'll still need to change this separately in
     * mixin plugin classes & the language files.
     */
    public static final String MODNAME = "AngelicaShaders";

    public static final IrisLogging logger = new IrisLogging(MODNAME);

    // Cached at class load - config must be loaded before Iris. Do not change at runtime.
    public static final boolean enabled = AngelicaConfig.enableIris;
    public static final boolean hardcodedCustomUniforms = AngelicaConfig.enableHardcodedCustomUniforms;

    private static Path shaderpacksDirectory;
    private static ShaderpackDirectoryManager shaderpacksDirectoryManager;

    private static ShaderPack currentPack;
    private static CompletableFuture<Void> programSetWarmup;
    @Getter
    private static String currentPackName;
    private static String currentPackSettings;
    private static String currentPackState;
    @Getter
    private static boolean initialized;
    @Getter
    private static int shaderPackLoadId = 0;

    private static PipelineManager pipelineManager;
    @Getter
    private static IrisConfig irisConfig;
    private static FileSystem zipFileSystem;

    @Getter
    private static final Map<String, String> shaderPackOptionQueue = new HashMap<>();
    // Flag variable used when reloading
    // Used in favor of queueDefaultShaderPackOptionValues() for resetting as the
    // behavior is more concrete and therefore is more likely to repair a user's issues
    private static boolean resetShaderPackOptions = false;

    private static String IRIS_VERSION;
    @Getter
    private static boolean fallback;
    private static Exception terrainFailure;
    private static boolean everyFolderCompiledDuringSplash;

    public static final class ShaderTransformExecutor {
        static {
            AngelicaWorkers.onIdleShutdown(() -> {
                TransformPatcher.clearCache();
                ShaderTransformer.clearCache();
                GlslVulkanPreprocess.clearCache();
                if (RenderSystem.isGLES() || RenderSystem.requiresSpirvShaders()) SpirvCompiler.clearCache();
                RenderSystem.clearShaderPrewarmCache();
            });
        }

        private ShaderTransformExecutor() {}

        public static boolean isOnWorker() {
            return AngelicaWorkers.isWorkerThread();
        }

        public static void prepare() {
            AngelicaWorkers.prestart();
        }

        public static void warmup() {
            final String vertexShader = "#version 120\nvoid main() { gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex; }";
            final String fragmentShader = "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }";
            submitTracked(() -> {
                TransformPatcher.patchComposite(vertexShader, null, fragmentShader);
                TransformPatcher.patchAttributes(vertexShader, null, fragmentShader, InputAvailability.of(true, true));
            }).exceptionally(e -> {
                logger.warn("Warmup failed", e);
                return null;
            });
        }

        public static <T> CompletableFuture<T> submitTracked(Supplier<T> supplier) {
            return AngelicaWorkers.submit(supplier);
        }

        public static CompletableFuture<Void> submitTracked(Runnable runnable) {
            return AngelicaWorkers.run(runnable);
        }
    }

    private static KeyBinding reloadKeybind;
    private static KeyBinding toggleShadersKeybind;
    private static KeyBinding shaderpackScreenKeybind;

    public static Iris INSTANCE = new Iris();

    private Iris() {
        // Guard against null blackboard in test environments
        final Object deobfEnv = Launch.blackboard != null ? Launch.blackboard.get("fml.deobfuscatedEnvironment") : null;
        isDevelopmentEnvironment = deobfEnv != null && (boolean) deobfEnv;
    }

    @SubscribeEvent
    public void onKeypress(InputEvent.KeyInputEvent event) {
        if (reloadKeybind.isPressed()) {
            final Minecraft mc = Minecraft.getMinecraft();
            try {
                reload();
                if (!fallback && mc.thePlayer != null) mc.thePlayer.addChatMessage(new ChatComponentText(I18n.format("iris.shaders.reloaded")));

            } catch (Exception e) {
                logger.error("Error while reloading Shaders for Iris!", e);
                if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new ChatComponentText(I18n.format("iris.shaders.reloaded.failure", Throwables.getRootCause(e).getMessage())));
            }
        } else if (toggleShadersKeybind.isPressed()) {
            final Minecraft mc = Minecraft.getMinecraft();
            try {
                toggleShaders(mc, !irisConfig.areShadersEnabled());
            } catch (Exception e) {
                logger.error("Error while toggling shaders!", e);

                if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new ChatComponentText(I18n.format("iris.shaders.toggled.failure", Throwables.getRootCause(e).getMessage())));
                setShadersDisabled();
                fallback = true;
            }
        } else if (shaderpackScreenKeybind.isPressed()) {
            final Minecraft mc = Minecraft.getMinecraft();
            mc.displayGuiScreen(new ShaderPackScreen(null));
        }

    }

    @SubscribeEvent
    public void keyUp(InputEvent.KeyInputEvent event) {
        final int key = Keyboard.getEventKey();
        final boolean released = !Keyboard.getEventKeyState();
        if (DebugScreen.isOverlayVisible() && GuiScreen.isShiftKeyDown() && GuiScreen.isCtrlKeyDown() && released) {
            if (key == Keyboard.KEY_N) {
                ClientProxy.animationsMode.next();
            }
        }
    }

    /**
     * Called very early on in Minecraft initialization. At this point we *cannot* safely access OpenGL, but we can do some very basic setup, config loading,
     * and environment checks.
     *
     * <p>This is roughly equivalent to Fabric Loader's ClientModInitializer#onInitializeClient entrypoint, except
     * it's entirely cross platform & we get to decide its exact semantics.</p>
     *
     * <p>This is called right before options are loaded, so we can add key bindings here.</p>
     */
    public void onEarlyInitialize() {
        DHCompat.run();
        try {
            if (!Files.exists(getShaderpacksDirectory())) {
                Files.createDirectories(getShaderpacksDirectory());
            }
        } catch (IOException e) {
            logger.warn("Failed to create the shaderpacks directory!");
            logger.warn("", e);
        }

        irisConfig = new IrisConfig(Minecraft.getMinecraft().mcDataDir.toPath().resolve("config").resolve("shaders.properties"));

        try {
            irisConfig.initialize();
        } catch (IOException e) {
            logger.error("Failed to initialize Angelica configuration, default values will be used instead");
            logger.error("", e);
        }


        initialized = true;
    }

    /**
     * Called once RenderSystem#initRenderer has completed. This means that we can safely access OpenGL.
     */
    public static void onRenderSystemInit() {
        if (!initialized) {
            Iris.logger.warn("Iris::onRenderSystemInit was called, but Iris::onEarlyInitialize was not called."
                + " Trying to avoid a crash but this is an odd state.");
            return;
        }

        IrisShaderProviderHolder.setProvider(new IrisCeleritasShaderProvider());

        // The pack loads below, before mod preInit would otherwise set up the cache
        final Path angelicaJar = AngelicaJar.location();
        AngelicaJar.configureShaderDiskCache(angelicaJar != null ? angelicaJar.toFile() : null);

        // Warm up the threadpool so shader transformations are faster when we need them
        ShaderTransformExecutor.warmup();

        // Initialize version hoisting pattern based on GL capabilities
        ShaderTransformer.init();

        PBRTextureManager.INSTANCE.init();

        // When DH is present, defer shaderpack loading until its init callback has run.
        if (!DHCompat.isPresent()) {
            loadShaderpack();
        }
    }

    public static void compileDuringSplash() {
        if (currentPack == null || GLStateManager.ctx() == GLStateManager.primaryContext()) return;

        final long startTime = System.nanoTime();
        StartupShaderProgress.open(currentPackName);
        try {
            compileEveryShaderFolder();
            everyFolderCompiledDuringSplash = true;
            awaitProgramSetWarmup();
            ProgramRequests.resetCounts();
            compileShaderFolder(currentPack.getProgramSet("Overworld"), SlowFrameLog.isActive());
            ProgramRequests.logCounts();
            logger.info("Compiled shaderpack '{}' during the loading screen: {} ms", currentPackName, String.format("%.1f", (System.nanoTime() - startTime) / 1_000_000.0));
        } catch (Exception | LinkageError e) {
            logger.warn("Failed to compile shaders during the loading screen, trying again once it has closed", e);
        } finally {
            StartupShaderProgress.close();
        }
    }

    /**
     * Called once the loading screen has closed and the main context is current again.
     */
    public static void onLoadingComplete() {
        if (!initialized) {
            Iris.logger.warn("Iris::onLoadingComplete was called, but Iris::onEarlyInitialize was not called."
                + " Trying to avoid a crash but this is an odd state.");
            return;
        }

        // Initialize the pipeline now so that we don't increase world loading time. Just going to guess that
        // the player is in the overworld.
        // See: https://github.com/IrisShaders/Iris/issues/323
        lastDimensionName = "Overworld";
        if (DHCompat.isPresent()) {
            try {
                reload();
            } catch (IOException e) {
                logger.error("Error during deferred shader reload", e);
            }
        } else if (!everyFolderCompiledDuringSplash) {
            compileEveryShaderFolder();
        }
        Iris.getPipelineManager().preparePipeline("Overworld");
    }

    public static void toggleShaders(Minecraft minecraft, boolean enabled) throws IOException {
        irisConfig.setShadersEnabled(enabled);
        irisConfig.save();

        reload();
        if (!fallback && minecraft.thePlayer != null) {
            minecraft.thePlayer.addChatMessage(new ChatComponentText(enabled ? I18n.format("iris.shaders.toggled", currentPackName) : I18n.format("iris.shaders.disabled")));
        }
    }

    /**
     * Toggles shader debug mode. When enabled, patched shader sources are dumped to disk (see
     * {@link net.coderbot.iris.pipeline.PatchedShaderPrinter}) and logging is more verbose.
     */
    public static void setDebug(boolean enable) {
        try {
            irisConfig.setDebugEnabled(enable);
            irisConfig.save();
            reload();
        } catch (IOException e) {
            logger.error("Failed to " + (enable ? "enable" : "disable") + " debug mode", e);
        }
        logger.info("Debug functionality is " + (enable ? "enabled, logging will be more verbose!" : "disabled."));
    }

    /**
     * Toggles whether unrecognized shader packs may load, exposing the {@code ALLOWS_UNKNOWN_SHADERS} macro.
     */
    public static void setAllowUnknownShaders(boolean allow) {
        try {
            irisConfig.setUnknown(allow);
            reload();
        } catch (IOException e) {
            logger.error("Failed to " + (allow ? "allow" : "disallow") + " unknown shaders", e);
        }
    }

    public static void loadShaderpack() {
        SlowFrameLog.onSkipFrame();
        ShaderLoadFailure.clear();
        if (irisConfig == null) {
            if (!initialized) {
                throw new IllegalStateException("Iris::loadShaderpack was called, but Iris::onInitializeClient wasn't" + " called yet. How did this happen?");
            } else {
                throw new NullPointerException("Iris.irisConfig was null unexpectedly");
            }
        }

        if (!irisConfig.areShadersEnabled()) {
            logger.info("Shaders are disabled because enableShaders is set to false in shaders.properties");

            setShadersDisabled();

            return;
        }

        // Attempt to load an external shaderpack if it is available
        final Optional<String> externalName = irisConfig.getShaderPackName();

        if (externalName.isEmpty()) {
            logger.info("Shaders are disabled because no valid shaderpack is selected");
            setShadersDisabled();
            return;
        }

        if (!loadExternalShaderpack(externalName.get())) {
            logger.warn("Falling back to normal rendering without shaders because the shaderpack could not be loaded");
            setShadersDisabled();
            fallback = true;
        }
    }

    public static void warmupShaderTransforms() {
        final ShaderPack pack = currentPack;
        if (pack == null) return;
        try {
            if (RenderSystem.requiresSpirvShaders()) {
                IrisGLSMBridge.installPostTransformHook();
            }
            final String dimensionName = lastDimensionName != null ? lastDimensionName : "Overworld";
            final ChunkVertexType terrainVertexType = TerrainVertexFormats.forShaders();
            GLSMHooks.uniformBlockBarrier = Iris::awaitProgramSetWarmup;
            programSetWarmup = ShaderTransformExecutor.submitTracked(() -> {
                final ProgramSet programs = pack.getProgramSet(dimensionName);
                PerFrameUniformBlockHarvester.harvest(programs);
                DeferredWorldRenderingPipeline.warmupTransforms(programs, terrainVertexType);
            });
        } catch (Throwable t) {
            logger.warn("Early shader transform warmup failed; transforms will run at pipeline creation", t);
        }
    }

    private static void awaitProgramSetWarmup() {
        final CompletableFuture<Void> warmup = programSetWarmup;
        if (warmup == null) return;
        programSetWarmup = null;
        try {
            warmup.join();
        } catch (RuntimeException e) {
            logger.warn("Early shader transform warmup failed; transforms will run at pipeline creation", e);
        }
    }

    private static boolean loadFailed(String name, String reason) {
        logger.error("Failed to load the shaderpack \"{}\": {}", name, reason);
        ShaderLoadFailure.report(name, "iris.shaders.loadFailed." + reason);
        return false;
    }

    private static boolean loadFailed(String name, Exception e) {
        logger.error("Failed to load the shaderpack \"{}\"!", name, e);
        ShaderLoadFailure.report(name, e);
        return false;
    }

    private static boolean loadExternalShaderpack(String name) {
        final Path shaderPackRoot;
        final Path shaderPackConfigTxt;

        try {
            shaderPackRoot = getShaderpacksDirectory().resolve(name);
            shaderPackConfigTxt = getShaderpacksDirectory().resolve(name + ".txt");
        } catch (InvalidPathException e) {
            return loadFailed(name, "invalidName");
        }

        final Path shaderPackPath;

        if (shaderPackRoot.toString().endsWith(".zip")) {
            final Optional<Path> optionalPath;

            try {
                optionalPath = loadExternalZipShaderpack(shaderPackRoot);
            } catch (FileSystemNotFoundException | NoSuchFileException e) {
                return loadFailed(name, "missing");
            } catch (ZipException e) {
                return loadFailed(name, "corrupt");
            } catch (IOException e) {
                return loadFailed(name, e);
            }

            if (optionalPath.isEmpty()) {
                return loadFailed(name, "noShadersFolder");
            }
            shaderPackPath = optionalPath.get();
        } else {
            if (!Files.exists(shaderPackRoot)) {
                return loadFailed(name, "missing");
            }

            // If it's a folder-based shaderpack, just use the shaders subdirectory
            shaderPackPath = shaderPackRoot.resolve("shaders");

            if (!Files.exists(shaderPackPath)) {
                return loadFailed(name, "noShadersFolder");
            }
        }

        final Map<String, String> changedConfigs = readChangedConfigs(shaderPackConfigTxt);

        changedConfigs.putAll(shaderPackOptionQueue);
        clearShaderPackOptionQueue();

        if (resetShaderPackOptions) {
            changedConfigs.clear();
        }
        resetShaderPackOptions = false;

        try {
            final Iterable<StringPair> environmentDefines = StandardMacros.createStandardEnvironmentDefines();
            final String packState = describeSettings(name, shaderPackRoot, toProperties(changedConfigs), environmentDefines, false);
            final ShaderPack prepared = takePreparedPack(name, packState);
            currentPack = prepared != null ? prepared : new ShaderPack(shaderPackPath, changedConfigs, environmentDefines);
            currentPackState = packState;
            RetainedPrograms.useConfiguration(packState);
            currentPack.activate();

            final Properties configsToSave = saveShaderPackConfig(currentPack, shaderPackConfigTxt);
            currentPackSettings = irisConfig.shouldSaveCompiledShaders() ? describeSettings(name, shaderPackRoot, currentPack.getShaderPackOptions().getRealtimeSettings().withSourceValues(configsToSave), environmentDefines, true) : null;
        } catch (Exception e) {
            return loadFailed(name, e);
        }

        if (!currentPack.getMissingFeatures().isEmpty()) ShaderLoadFailure.reportMissingFeatures(name, currentPack.getMissingFeatures());
        fallback = false;
        currentPackName = name;
        ProgramBinaryCache.usePack(name);

        logger.info("Using shaderpack: " + name);

        return true;
    }

    public static void saveShaderPackConfig() {
        if (currentPack != null) {
            saveShaderPackConfig(currentPack, getShaderpacksDirectory().resolve(currentPackName + ".txt"));
        }
    }

    private static Properties saveShaderPackConfig(ShaderPack pack, Path configTxt) {
        final MutableOptionValues changedConfigsValues = pack.getShaderPackOptions().getOptionValues().mutableCopy();

        final Properties configsToSave = new Properties();
        changedConfigsValues.getBooleanValues().forEach((k, v) -> configsToSave.setProperty(k, Boolean.toString(v)));
        changedConfigsValues.getStringValues().forEach(configsToSave::setProperty);

        tryUpdateConfigPropertiesFile(configTxt, configsToSave);
        return configsToSave;
    }

    private record PreparedPack(String settings, ShaderPack pack) {}

    private static volatile SoftReference<PreparedPack> preparedPack;

    @Nullable
    public static Runnable prepareSelectedShaderPack() {
        if (irisConfig == null || irisConfig.areShadersEnabled() || currentPack != null) return null;
        final Optional<String> name = irisConfig.getShaderPackName();
        if (name.isEmpty()) return null;
        final List<StringPair> environmentDefines = new ArrayList<>();
        StandardMacros.createStandardEnvironmentDefines().forEach(environmentDefines::add);
        return () -> {
            try {
                final PreparedPack prepared = readPreparedPack(name.get(), environmentDefines);
                if (prepared != null) preparedPack = new SoftReference<>(prepared);
            } catch (Exception e) {
                logger.debug("Could not read shaderpack \"{}\" ahead of time", name.get(), e);
            }
        };
    }

    @Nullable
    private static PreparedPack readPreparedPack(String name, List<StringPair> environmentDefines) throws IOException {
        final Path shaderPackRoot = getShaderpacksDirectory().resolve(name);
        final Map<String, String> changedConfigs = readChangedConfigs(getShaderpacksDirectory().resolve(name + ".txt"));
        final String settings = describeSettings(name, shaderPackRoot, toProperties(changedConfigs), environmentDefines, false);
        if (settings == null) return null;

        if (Files.isDirectory(shaderPackRoot)) {
            return new PreparedPack(settings, parsePack(shaderPackRoot.resolve("shaders"), changedConfigs, environmentDefines));
        }
        try (FileSystem zipSystem = openZip(shaderPackRoot)) {
            final Optional<Path> shadersDirectory = findShadersDirectory(zipSystem);
            if (shadersDirectory.isEmpty()) return null;
            return new PreparedPack(settings, parsePack(shadersDirectory.get(), changedConfigs, environmentDefines));
        }
    }

    private static ShaderPack parsePack(Path shadersDirectory, Map<String, String> changedConfigs, List<StringPair> environmentDefines) throws IOException {
        final ShaderPack pack = new ShaderPack(shadersDirectory, changedConfigs, environmentDefines);
        // Most worlds open in the overworld; other dimensions build their program sets on demand as usual.
        // Considered having tracking of what dim a user is in but with it being so fast now, not sure if
        // it's worth saving the 50-80ms "time waste" on first load, especially when we're already pre-loading at game init.
        pack.getProgramSet("Overworld");
        return pack;
    }

    @Nullable
    private static ShaderPack takePreparedPack(String name, @Nullable String packState) {
        final SoftReference<PreparedPack> reference = preparedPack;
        preparedPack = null;
        final PreparedPack prepared = reference != null ? reference.get() : null;
        if (prepared == null || !prepared.settings().equals(packState)) return null;
        logger.info("Reusing shaderpack \"{}\" read earlier, nothing it was read from has changed", name);
        return prepared.pack();
    }

    private static Map<String, String> readChangedConfigs(Path shaderPackConfigTxt) {
        @SuppressWarnings("unchecked")
        final Map<String, String> changedConfigs = tryReadConfigProperties(shaderPackConfigTxt).map(properties -> (Map<String, String>) (Map<?, ?>) properties)
            .orElse(new HashMap<>());
        return new HashMap<>(changedConfigs);
    }

    private static Properties toProperties(Map<String, String> values) {
        final Properties properties = new Properties();
        properties.putAll(values);
        return properties;
    }

    private static FileSystem openZip(Path zip) throws IOException {
        try {
            return FileSystems.newFileSystem(zip, Iris.class.getClassLoader());
        } catch (InternalError e) {
            throw (ZipException) new ZipException(e.getMessage()).initCause(e);
        }
    }

    private static Optional<Path> loadExternalZipShaderpack(Path shaderpackPath) throws IOException {
        final FileSystem zipSystem = openZip(shaderpackPath);
        zipFileSystem = zipSystem;
        return findShadersDirectory(zipSystem);
    }

    private static Optional<Path> findShadersDirectory(FileSystem zipSystem) throws IOException {
        // Should only be one root directory for a zip shaderpack
        final Path root = zipSystem.getRootDirectories().iterator().next();

        final Path potentialShaderDir = zipSystem.getPath("shaders");

        // If the shaders dir was immediately found return it
        // Otherwise, manually search through each directory path until it ends with "shaders"
        if (Files.exists(potentialShaderDir)) {
            return Optional.of(potentialShaderDir);
        }

        // Sometimes shaderpacks have their shaders directory within another folder in the shaderpack
        // For example Sildurs-Vibrant-Shaders.zip/shaders
        // While other packs have Trippy-Shaderpack-master.zip/Trippy-Shaderpack-master/shaders
        // This makes it hard to determine what is the actual shaders dir
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.filter(Files::isDirectory).filter(path -> path.endsWith("shaders")).findFirst();
        }
    }

    private static void setShadersDisabled() {
        currentPack = null;
        currentPackState = null;
        currentPackSettings = null;
        ProgramBinaryCache.usePack(null);
        fallback = false;
        currentPackName = "(off)";

        logger.info("Shaders are disabled");
    }

    private static Optional<Properties> tryReadConfigProperties(Path path) {
        final Properties properties = new Properties();

        if (Files.exists(path)) {
            try (InputStream is = Files.newInputStream(path)) {
                // NB: config properties are specified to be encoded with ISO-8859-1 by OptiFine,
                //     so we don't need to do the UTF-8 workaround here.
                properties.load(is);
            } catch (IOException e) {
                // TODO: Better error handling
                return Optional.empty();
            }
        }

        return Optional.of(properties);
    }

    private static void tryUpdateConfigPropertiesFile(Path path, Properties properties) {
        try {
            if (properties.isEmpty()) {
                // Delete the file or don't create it if there are no changed configs
                if (Files.exists(path)) {
                    Files.delete(path);
                }

                return;
            }

            try (OutputStream out = Files.newOutputStream(path)) {
                properties.store(out, null);
            }
        } catch (IOException e) {
            // TODO: Better error handling
        }
    }

    public static boolean isValidShaderpack(Path pack) {
        if (Files.isDirectory(pack)) {
            // Sometimes the shaderpack directory itself can be
            // identified as a shader pack due to it containing
            // folders which contain "shaders" folders, this is
            // necessary to check against that
            if (pack.equals(getShaderpacksDirectory())) {
                return false;
            }
            return pack.resolve("shaders").toFile().exists();
        }

        if (pack.toString().endsWith(".zip")) {
            try (FileSystem zipSystem = openZip(pack)) {
                final Path root = zipSystem.getRootDirectories().iterator().next();
                try (Stream<Path> stream = Files.walk(root)) {
                    return stream.filter(Files::isDirectory).anyMatch(path -> path.endsWith("shaders"));
                }
            } catch (ZipException e) {
                Iris.logger.warn("The ZIP at " + pack + " is corrupt");
            } catch (IOException ignored) {
                // ignored, not a valid shader pack.
            }
        }

        return false;
    }

    public static void queueShaderPackOptionsFromProfile(Profile profile) {
        getShaderPackOptionQueue().putAll(profile.optionValues);
    }

    public static void queueShaderPackOptionsFromProperties(Properties properties) {
        queueDefaultShaderPackOptionValues();

        properties.stringPropertyNames().forEach(key -> getShaderPackOptionQueue().put(key, properties.getProperty(key)));
    }

    // Used in favor of resetShaderPackOptions as the aforementioned requires the pack to be reloaded
    public static void queueDefaultShaderPackOptionValues() {
        clearShaderPackOptionQueue();

        getCurrentPack().ifPresent(pack -> {
            final OptionSet options = pack.getShaderPackOptions().getOptionSet();
            final OptionValues values = pack.getShaderPackOptions().getOptionValues();

            options.getStringOptions().forEach((key, mOpt) -> {
                if (values.getStringValue(key).isPresent()) {
                    getShaderPackOptionQueue().put(key, mOpt.getOption().getDefaultValue());
                }
            });
            options.getBooleanOptions().forEach((key, mOpt) -> {
                if (values.getBooleanValue(key) != OptionalBoolean.DEFAULT) {
                    getShaderPackOptionQueue().put(key, Boolean.toString(mOpt.getOption().getDefaultValue()));
                }
            });
        });
    }

    public static void clearShaderPackOptionQueue() {
        getShaderPackOptionQueue().clear();
    }

    public static void resetShaderPackOptionsOnNextReload() {
        resetShaderPackOptions = true;
    }

    public static boolean shouldResetShaderPackOptionsOnNextReload() {
        return resetShaderPackOptions;
    }

    public static RealtimeSettings getRealtimeSettings() {
        return getCurrentPack().map(pack -> pack.getShaderPackOptions().getRealtimeSettings()).orElse(RealtimeSettings.NONE);
    }

    public static boolean setShaderPackOption(String name, String value) {
        if (getRealtimeSettings().applyLive(name, value)) {
            saveShaderPackConfig();
            return true;
        }

        getShaderPackOptionQueue().put(name, value);
        return false;
    }

    public static boolean applySelection(@Nullable String pack, boolean enabled) {
        final String previousPackName = irisConfig.getShaderPackName().orElse(null);
        final boolean previousShadersEnabled = irisConfig.areShadersEnabled();

        // Only reload if the pack would be different from before, or shaders were toggled, or options were changed, or if we're about to reset options.
        if (Objects.equals(pack, previousPackName) && enabled == previousShadersEnabled && shaderPackOptionQueue.isEmpty() && !resetShaderPackOptions) {
            return false;
        }

        irisConfig.setShaderPackName(pack);
        IrisApi.getInstance().getConfig().setShadersEnabledAndApply(enabled);
        return true;
    }

    public static boolean setSaveCompiledShaders(boolean save) {
        try {
            irisConfig.setSaveCompiledShaders(save);
        } catch (IOException e) {
            logger.error("Failed to save the Iris config", e);
        }
        if (!save) {
            ProgramBinaryCache.deleteAll();
            return false;
        }
        if (!irisConfig.areShadersEnabled()) return false;

        try {
            reload();
        } catch (IOException e) {
            logger.error("Failed to reload shaders after turning on Save Compiled Shaders", e);
        }
        return true;
    }

    public static void reload() throws IOException {
        // allows shaderpacks to be changed at runtime
        irisConfig.initialize();

        // Reset the texture reload counter
        CapturedRenderingState.INSTANCE.resetTextureReloadCount();

        // Destroy all allocated resources
        destroyEverything();

        // Load the new shaderpack
        loadShaderpack();

        // Drop the stale program probe and cached item geometry
        ImmediateExtendedAttribs.onShaderPackChanged();

        compileEveryShaderFolder();

        // Very important - we need to re-create the pipeline straight away.
        // https://github.com/IrisShaders/Iris/issues/1330
        if (Minecraft.getMinecraft().theWorld != null) {
            Iris.getPipelineManager().preparePipeline(Iris.getCurrentDimensionName());
        }
    }

    /**
     * Destroys and deallocates all created OpenGL resources. Useful as part of a reload.
     */
    private static void destroyEverything() {
        awaitProgramSetWarmup();
        terrainFailure = null;
        if (currentPack != null && currentPackState != null) {
            preparedPack = new SoftReference<>(new PreparedPack(currentPackState, currentPack));
        }
        currentPack = null;
        currentPackState = null;
        currentPackSettings = null;
        ProgramBinaryCache.usePack(null);

        getPipelineManager().destroyPipeline();
        PBRTextureManager.INSTANCE.clear();

        // Close the zip filesystem that the shaderpack was loaded from
        //
        // This prevents a FileSystemAlreadyExistsException when reloading shaderpacks.
        if (zipFileSystem != null) {
            try {
                zipFileSystem.close();
            } catch (NoSuchFileException e) {
                logger.warn("Failed to close the shaderpack zip when reloading because it was deleted, proceeding anyways.");
            } catch (IOException e) {
                logger.error("Failed to close zip file system?", e);
            }
        }
    }

    public static String lastDimensionName = null;
    public static int lastDimensionId = 0;

    /**
     * Gets the dimension name for the current world.
     * Returns the dimension name from WorldProvider.getDimensionName() if available.
     * Falls back to lastDimensionName when no world is loaded.
     */
    public static String getCurrentDimensionName() {
        final WorldClient level = Minecraft.getMinecraft().theWorld;

        if (level != null && level.provider != null) {
            String dimensionName = level.provider.getDimensionName();
            if (dimensionName == null) {
                dimensionName = "Overworld";
                logger.warn("WorldProvider.getDimensionName() returned null for dimension ID {}, defaulting to 'Overworld'", level.provider.dimensionId);
            }
            lastDimensionName = dimensionName;
            lastDimensionId = level.provider.dimensionId;
            return dimensionName;
        } else {
            // This prevents us from reloading the shaderpack unless we need to. Otherwise, if the player is in
            // another dimension and quits the game, we might end up reloading the shaders on exit and on entry to the level
            // because the code thinks that the dimension changed.
            return lastDimensionName != null ? lastDimensionName : "Overworld";
        }
    }

    /**
     * Gets the current dimension ID.
     */
    public static int getCurrentDimensionId() {
        final WorldClient level = Minecraft.getMinecraft().theWorld;
        if (level != null && level.provider != null) {
            return level.provider.dimensionId;
        }
        return lastDimensionId;
    }


    private static void compileEveryShaderFolder() {
        if (currentPack == null || !irisConfig.shouldSaveCompiledShaders()) return;
        if (currentPackSettings != null && ProgramBinaryCache.wasCompiledFor(currentPackSettings)) return;
        awaitProgramSetWarmup();

        final Map<String, ProgramSet> programSets = currentPack.getEveryProgramSet();
        final LoadingScreenRenderer progress = StartupShaderProgress.isOpen() ? null : Minecraft.getMinecraft().loadingScreen;
        if (progress != null) progress.resetProgressAndMessage(I18n.format("options.iris.saveCompiledShaders.progress"));
        boolean everyFolderCompiled = true;
        boolean loopFinished = false;
        ProgramBinaryCache.beginFullCompile();
        try {
            int i = 0;
            for (Map.Entry<String, ProgramSet> entry : programSets.entrySet()) {
                final String folder = entry.getKey() != null ? entry.getKey() : I18n.format("options.iris.saveCompiledShaders.baseFolder");
                if (progress != null) {
                    progress.resetProgresAndWorkingMessage(I18n.format("options.iris.saveCompiledShaders.progressStep", i + 1, programSets.size(), folder));
                    progress.setLoadingProgress(i * 100 / programSets.size());
                }
                i++;
                try {
                    compileShaderFolder(entry.getValue(), false);
                } catch (Exception e) {
                    everyFolderCompiled = false;
                    logger.error("Failed to compile shader folder '{}' for saving", folder, e);
                }
            }
            loopFinished = true;
        } finally {
            ProgramBinaryCache.finishFullCompile(loopFinished && everyFolderCompiled ? currentPackSettings : null);
            PerFrameUniformBlockHarvester.clear();
        }
    }

    private static void compileShaderFolder(ProgramSet programs, boolean drawKnownStates) {
        GLSMTextureLifetime.captureDeletes();
        try {
            shaderPackLoadId++;
            ShaderTransformExecutor.prepare();
            PerFrameUniformBlockHarvester.harvest(programs);
            final DeferredWorldRenderingPipeline pipeline = new DeferredWorldRenderingPipeline(programs);
            try {
                List<SlowDraws.EarlyDraw> terrainDraws = List.of();
                if (IrisShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider terrain) {
                    terrainDraws = terrain.compileTerrainPrograms(pipeline.getCeleritasTerrainPipeline());
                }
                if (drawKnownStates) SlowDraws.drawAtLoad(pipeline, terrainDraws);
            } finally {
                getPipelineManager().discardPipeline(pipeline);
            }
        } finally {
            GLSMTextureLifetime.releaseCapturedDeletes();
            RetainedPrograms.afterPipelineBuilt();
        }
    }

    private record HashedFile(long size, long modified, String hash) {}

    private static final Map<Path, HashedFile> contentHashes = new ConcurrentHashMap<>();

    private static String contentHash(Path file, BasicFileAttributes attributes) throws IOException {
        final long size = attributes.size();
        final long modified = attributes.lastModifiedTime().toMillis();
        final HashedFile known = contentHashes.get(file);
        if (known != null && known.size() == size && known.modified() == modified) return known.hash();
        final String hash;
        try {
            hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        contentHashes.put(file, new HashedFile(size, modified, hash));
        return hash;
    }

    private record VisitedFolder(Path path, @Nullable Object key) {}

    private static Map<String, String> describeFolder(Path root, VisitedFolder folder, List<VisitedFolder> ancestors, boolean byContent) {
        final Map<String, String> files = new HashMap<>();
        final List<Supplier<Map<String, String>>> subfolders = new ArrayList<>();
        final List<VisitedFolder> lineage = new ArrayList<>(ancestors);
        lineage.add(folder);
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder.path())) {
            for (Path entry : entries) {
                BasicFileAttributes attributes;
                try {
                    attributes = Files.readAttributes(entry, BasicFileAttributes.class);
                } catch (IOException e) {
                    attributes = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                }
                if (attributes.isDirectory()) {
                    final VisitedFolder subfolder = new VisitedFolder(entry, attributes.fileKey());
                    for (VisitedFolder ancestor : lineage) {
                        final boolean same = subfolder.key() != null && ancestor.key() != null
                            ? subfolder.key().equals(ancestor.key())
                            : Files.isSameFile(ancestor.path(), entry);
                        if (same) throw new FileSystemLoopException(entry.toString());
                    }
                    subfolders.add(() -> describeFolder(root, subfolder, lineage, byContent));
                } else if (attributes.isRegularFile()) {
                    files.put(root.relativize(entry).toString(),
                        byContent ? contentHash(entry, attributes) : attributes.size() + "|" + attributes.lastModifiedTime().toMillis());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (Map<String, String> nested : AngelicaWorkers.invokeAll(subfolders)) {
            files.putAll(nested);
        }
        return files;
    }

    @Nullable
    private static String describeSettings(String packName, Path packRoot, Properties options, Iterable<StringPair> environmentDefines, boolean byContent) {
        final StringBuilder settings = new StringBuilder(packName).append('\n');
        if (Files.isRegularFile(packRoot)) {
            try {
                settings.append(Files.size(packRoot)).append('|').append(Files.getLastModifiedTime(packRoot).toMillis());
            } catch (IOException e) {
                return null;
            }
        } else if (Files.isDirectory(packRoot)) {
            final TreeMap<String, String> files = new TreeMap<>();
            try {
                // One stat per file; this runs on the render thread when shaders turn on, so folders are read in parallel
                final Object rootKey = Files.readAttributes(packRoot, BasicFileAttributes.class).fileKey();
                files.putAll(describeFolder(packRoot, new VisitedFolder(packRoot, rootKey), List.of(), byContent));
            } catch (IOException | UncheckedIOException e) {
                return null;
            }
            files.forEach((file, state) -> settings.append(file).append('|').append(state).append('\n'));
        } else {
            return null;
        }
        settings.append('\n');
        new TreeMap<>(options).forEach((key, value) -> settings.append(key).append('=').append(value).append('\n'));
        for (StringPair define : environmentDefines) {
            settings.append('#').append(define.getKey()).append(' ').append(define.getValue()).append('\n');
        }
        settings.append("modernFallbackMcVersion=").append(IdMap.modernFallbackMcVersion()).append('\n');
        return settings.toString();
    }

    /**
     * Creates a pipeline for a dimension using the dimension name from WorldProvider.getDimensionName().
     * Supports dimension.properties mappings with wildcard fallback.
     */
    private static WorldRenderingPipeline createPipeline(String dimensionName) {
        SlowFrameLog.recordDraws(false);
        awaitProgramSetWarmup();
        if (terrainFailure != null) return pipelineFailed(terrainFailure);
        if (currentPack == null) {
            // Completely disables shader-based rendering
            PerFrameUniformBlockHarvester.clear();
            return new FixedFunctionWorldRenderingPipeline();
        }

        try {
            final ProgramSet programs = currentPack.getProgramSet(dimensionName);
            shaderPackLoadId++;
            ShaderTransformExecutor.prepare();
            PerFrameUniformBlockHarvester.harvest(programs);
            long startTime = System.nanoTime();
            ProgramRequests.resetCounts();
            final DeferredWorldRenderingPipeline pipeline = new DeferredWorldRenderingPipeline(programs);
            long endTime = System.nanoTime();
            logger.info("[Load #{}] Total shaderpack load time for '{}' in dimension '{}': {} ms", shaderPackLoadId, currentPackName, dimensionName, String.format("%.1f", (endTime - startTime) / 1_000_000.0));
            ProgramRequests.logCounts();
            if (fallback) {
                fallback = false;
                ShaderLoadFailure.resolved();
            }
            if (SlowFrameLog.isActive()) {
                SlowDraws.drawAtLoad(pipeline, List.of());
                SlowFrameLog.recordDraws(true);
            }
            return pipeline;
        } catch (Exception e) {
            return pipelineFailed(e);
        }
    }

    private static WorldRenderingPipeline pipelineFailed(Exception e) {
        logger.error("Failed to create shader rendering pipeline, disabling shaders!", e);
        terrainFailure = null;
        fallback = true;
        PerFrameUniformBlockHarvester.clear();
        ShaderLoadFailure.report(currentPackName, e);
        return new FixedFunctionWorldRenderingPipeline();
    }

    /** Terrain programs compile while a frame is drawn, when the pipeline can't be replaced; the next client tick does it. */
    public static void terrainFailed(Exception e) {
        terrainFailure = e;
    }

    public static void onClientTick(Minecraft mc) {
        if (terrainFailure != null) {
            getPipelineManager().destroyPipeline();
            getPipelineManager().preparePipeline(getCurrentDimensionName());
        }
        ShaderLoadFailure.onClientTick(mc);
    }

    @NotNull
    public static PipelineManager getPipelineManager() {
        if (pipelineManager == null) {
            pipelineManager = new PipelineManager(Iris::createPipeline);
        }

        return pipelineManager;
    }

    @Nullable
    public static PipelineManager getPipelineManagerNullable() {
        return pipelineManager;
    }

    @NotNull
    public static Optional<ShaderPack> getCurrentPack() {
        return Optional.ofNullable(currentPack);
    }

    public static String getVersion() {
        if (IRIS_VERSION == null) {
            return "Version info unknown!";
        }

        return IRIS_VERSION;
    }

    public static String getFormattedVersion() {
        final EnumChatFormatting color;
        String version = getVersion();

        if (version.endsWith("-development-environment")) {
            color = EnumChatFormatting.GOLD;
            version = version.replace("-development-environment", " (Development Environment)");
        } else if (version.endsWith("-dirty") || version.contains("unknown") || version.endsWith("-nogit")) {
            color = EnumChatFormatting.RED;
        } else if (version.contains("+rev.")) {
            color = EnumChatFormatting.LIGHT_PURPLE;
        } else {
            color = EnumChatFormatting.GREEN;
        }

        return color + version;
    }

    public static Path getShaderpacksDirectory() {
        if (shaderpacksDirectory == null) {
            shaderpacksDirectory = Minecraft.getMinecraft().mcDataDir.toPath().resolve("shaderpacks");
        }

        return shaderpacksDirectory;
    }

    public static ShaderpackDirectoryManager getShaderpacksDirectoryManager() {
        if (shaderpacksDirectoryManager == null) {
            shaderpacksDirectoryManager = new ShaderpackDirectoryManager(getShaderpacksDirectory());
        }

        return shaderpacksDirectoryManager;
    }

    public void fmlInitEvent() {
        IRIS_VERSION = Tags.VERSION;
        reloadKeybind = new KeyBinding("iris.keybind.reload", 0, "key.category.iris.keybinds");
        toggleShadersKeybind = new KeyBinding("iris.keybind.toggleShaders", 0, "key.category.iris.keybinds");
        shaderpackScreenKeybind = new KeyBinding("iris.keybind.shaderPackSelection", 0, "key.category.iris.keybinds");

        ClientRegistry.registerKeyBinding(reloadKeybind);
        ClientRegistry.registerKeyBinding(toggleShadersKeybind);
        ClientRegistry.registerKeyBinding(shaderpackScreenKeybind);
    }

    public static void setShaderMaterialOverride(Block block, int meta) {
        if (!enabled)
            return;

        final Reference2ObjectMap<Block, Int2IntMap> blockMetaMatches = BlockRenderingSettings.INSTANCE.getBlockMetaMatches();
        if (blockMetaMatches == null)
            return;

        final Int2IntMap metaMap = blockMetaMatches.get(block);
        final int blockId = metaMap != null ? BlockMaterialMapping.resolveId(metaMap, meta) : -1;

        if (TessellatorManager.get() instanceof StateAwareTessellator tess)
            tess.angelica$setShaderOverrideBlockId((short) blockId);
    }

    public static void resetShaderMaterialOverride() {
        if (!enabled)
            return;
        if (TessellatorManager.get() instanceof StateAwareTessellator tess)
            tess.angelica$setShaderOverrideBlockId((short) -1);
    }
}
