package me.jellysquid.mods.sodium.client.gui;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.streaming.StreamingUploader;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import me.jellysquid.mods.sodium.client.gui.options.named.BiomeBlendMode;
import me.jellysquid.mods.sodium.client.gui.options.named.GraphicsQuality;
import me.jellysquid.mods.sodium.client.gui.options.named.MipmapGeneration;
import me.jellysquid.mods.sodium.client.gui.options.named.MultiDrawMode;
import me.jellysquid.mods.sodium.client.gui.options.named.TexelSampling;
import me.jellysquid.mods.sodium.client.gui.options.named.TextureFilterMode;
import me.jellysquid.mods.sodium.client.gui.options.named.TranslucencyMode;
import net.coderbot.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.MathHelper;
import org.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import org.lwjgl.opengl.GL11;

import java.io.FileReader;
import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

public class SodiumGameOptions {
    private static final Pattern MESA_VERSION = Pattern.compile("\\bMesa \\d");
    private static final int MIN_ANISOTROPY = 2;
    private static final int MIN_ANISOTROPY_LEVEL = 1;
    private static final int MAX_ANISOTROPY_LEVEL = 4;
    private static final Gson GSON = new GsonBuilder()
        .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
        .setPrettyPrinting()
        .excludeFieldsWithModifiers(Modifier.PRIVATE)
        .create();
    private static int resourcePackMipmapCeiling = Integer.MAX_VALUE;
    private static int atlasMipmapLevels = -1;
    public final QualitySettings quality = new QualitySettings();
    public final AdvancedSettings advanced = new AdvancedSettings();
    public final PerformanceSettings performance = new PerformanceSettings();
    public final ReducerSettings reducer = new ReducerSettings();
    private Path configPath;
    private boolean fresh;

    public static void recordAtlasMipmapClamp(int requestedMipmapLevels, int actualMipmapLevels) {
        resourcePackMipmapCeiling = actualMipmapLevels < requestedMipmapLevels ? actualMipmapLevels : Integer.MAX_VALUE;
    }

    public static void recordAtlasMipmapLevels(int mipmapLevels) {
        atlasMipmapLevels = mipmapLevels;
    }

    public static int terrainMipmapLevels() {
        return atlasMipmapLevels >= 0 ? atlasMipmapLevels : effectiveMipmapLevelsEstimate();
    }

    public static void applyAtlasSettings() {
        final Minecraft mc = Minecraft.getMinecraft();
        final TextureMap atlas = mc.getTextureMapBlocks();

        atlas.setMipmapLevels(mc.gameSettings.mipmapLevels);
        // Drivers may ignore NEAREST when anisotropy is enabled
        atlas.setAnisotropicFiltering(1);
    }

    public static int resolvedAnisotropicFiltering() {
        final Minecraft mc = Minecraft.getMinecraft();

        return effectiveTextureFilterMode().usesAnisotropy()
            ? MathHelper.clamp_int(mc.gameSettings.anisotropicFiltering, MIN_ANISOTROPY, 1 << maxAnisotropyLevel())
            : 1;
    }

    public static int effectiveMipmapLevelsEstimate() {
        return Math.min(Minecraft.getMinecraft().gameSettings.mipmapLevels, resourcePackMipmapCeiling);
    }


    public static TextureFilterMode effectiveTextureFilterMode() {
        return resolveFilterMode(ClientProxy.options().quality.textureFilterMode);
    }

    public static boolean usesTerrainTexelSnap() {
        return effectiveTextureFilterMode() != TextureFilterMode.NONE
            || !ClientProxy.options().quality.texelSampling.isNearest();
    }

    public static TextureFilterMode resolveFilterMode(TextureFilterMode mode) {
        if (mode == null) {
            mode = TextureFilterMode.RGSS_ANISOTROPIC;
        }
        if (mode.usesAnisotropy() && !anisotropySupported()) {
            return mode.usesRgss() ? TextureFilterMode.RGSS : TextureFilterMode.NONE;
        }
        return mode;
    }

    public static int maxAnisotropyLevel() {
        final int driverMax = OpenGlHelper.anisotropicFilteringMax;
        if (driverMax < 1 << MIN_ANISOTROPY_LEVEL) {
            return 0;
        }
        return Math.min(31 - Integer.numberOfLeadingZeros(driverMax), MAX_ANISOTROPY_LEVEL);
    }

    public static boolean anisotropySupported() {
        return maxAnisotropyLevel() > 0;
    }

    public static boolean hasAnisotropyRange() {
        return maxAnisotropyLevel() > MIN_ANISOTROPY_LEVEL;
    }

    public static int minAnisotropyLevel() {
        return MIN_ANISOTROPY_LEVEL;
    }

    public static SodiumGameOptions load(Path path) {
        final boolean fresh = !Files.exists(path);
        SodiumGameOptions config;
        boolean resaveConfig = true;

        if (Files.exists(path)) {
            try (FileReader reader = new FileReader(path.toFile())) {
                config = read(reader);
            } catch (IOException e) {
                throw new RuntimeException("Could not parse config", e);
            } catch (JsonSyntaxException e) {
                AngelicaMod.LOGGER.error("Could not parse config, will fallback to default settings", e);
                config = new SodiumGameOptions();
                resaveConfig = false;
            }
        } else {
            config = new SodiumGameOptions();
            // Lwjgl2 doesn't expose multidraw and actually does individual, so try indirect if available
            if (isLwjgl2() && !isMacOS()) {
                config.advanced.multiDrawMode = MultiDrawMode.INDIRECT;
            }
        }

        config.configPath = path;
        config.fresh = fresh;

        try {
            if (resaveConfig)
                config.writeChanges();
        } catch (IOException e) {
            throw new RuntimeException("Couldn't update config file", e);
        }

        return config;
    }

    public void applyDriverDefaults() {
        final int cpuRenderAheadLimit = this.performance.cpuRenderAheadLimit;
        final MultiDrawMode multiDrawMode = this.advanced.multiDrawMode;

        if (!GLStateManager.capabilities.OpenGL32) {
            this.performance.cpuRenderAheadLimit = 0;
        }
        if (this.fresh && GLStateManager.vendorIsAMD()) {
            final String version = GLSMQueries.glGetString(GL11.GL_VERSION);
            if (version != null && MESA_VERSION.matcher(version).find()) {
                this.advanced.multiDrawMode = MultiDrawMode.INDIRECT;
            }
        }
        if (this.advanced.multiDrawMode == MultiDrawMode.INDIRECT
            && !GLStateManager.capabilities.OpenGL43 && !GLStateManager.capabilities.GL_ARB_multi_draw_indirect) {
            this.advanced.multiDrawMode = MultiDrawMode.DIRECT;
        }

        if (this.performance.cpuRenderAheadLimit != cpuRenderAheadLimit || this.advanced.multiDrawMode != multiDrawMode) {
            try {
                this.writeChanges();
            } catch (IOException e) {
                throw new RuntimeException("Couldn't update config file", e);
            }
        }
    }

    static SodiumGameOptions read(Reader reader) {
        final SodiumGameOptions config = GSON.fromJson(reader, SodiumGameOptions.class);
        config.normalize();
        return config;
    }

    private void normalize() {
        if (this.advanced.streamingUploadStrategy == null) {
            this.advanced.streamingUploadStrategy = StreamingUploader.UploadStrategy.MAP_BUFFER_RANGE;
        }

        if (this.quality.textureFilterMode == null) {
            this.quality.textureFilterMode = TextureFilterMode.RGSS_ANISOTROPIC;
        }

        if (this.quality.texelSampling == null) {
            this.quality.texelSampling = TexelSampling.LINEAR;
        }
        this.quality.guiBlockSupersampling = Integer.highestOneBit(MathHelper.clamp_int(this.quality.guiBlockSupersampling, 1, 16));

        if (this.quality.mipmapGeneration == null) {
            this.quality.mipmapGeneration = MipmapGeneration.MODERN_VANILLA;
        }

        if (this.performance.translucencySorting != null) {
            this.performance.translucencyMode = this.performance.translucencySorting ? TranslucencyMode.FAST : TranslucencyMode.OFF;
            this.performance.translucencySorting = null;
        }
        if (this.performance.translucencyMode == null) {
            this.performance.translucencyMode = TranslucencyMode.FAST;
        }
    }

    String toJson() {
        return GSON.toJson(this);
    }

    private static boolean isLwjgl2() {
        return SodiumGameOptions.class.getClassLoader().getResource("org/lwjgl/Sys.class") != null;
    }

    private static boolean isMacOS() {
        return System.getProperty("os.name", "").toLowerCase().contains("mac");
    }

    public void writeChanges() throws IOException {
        final Path dir = this.configPath.getParent();

        if (!Files.exists(dir)) {
            Files.createDirectories(dir);
        } else if (!Files.isDirectory(dir)) {
            throw new IOException("Not a directory: " + dir);
        }

        Files.writeString(this.configPath, toJson());
        if (Iris.enabled) {
            try {
                if (Iris.getIrisConfig() != null) {
                    Iris.getIrisConfig().save();
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    public static class AdvancedSettings {
        public VSyncMode vsyncMode;
        public boolean useVertexArrayObjects = true;
        public MultiDrawMode multiDrawMode = MultiDrawMode.DIRECT;

        public boolean useParticleCulling = true;
        public boolean allowDirectMemoryAccess = true;
        public boolean ignoreDriverBlacklist = false;
        public StreamingUploader.UploadStrategy streamingUploadStrategy = StreamingUploader.UploadStrategy.MAP_BUFFER_RANGE;
        public boolean enableDeferredBatching = true;
    }

    public static class PerformanceSettings {
        public int chunkBuilderThreads = 0;
        public boolean alwaysDeferChunkUpdates = true;
        public boolean useNoErrorGLContext = true;
        public AsyncOcclusionMode asyncOcclusionMode = AsyncOcclusionMode.EVERYTHING;
        public boolean useOcclusionCulling = true;

        public boolean animateOnlyVisibleTextures = true;
        public boolean useEntityCulling = true;
        public boolean sectionGatedTesrCulling = true;
        public boolean useFogOcclusion = true;
        public boolean useBlockFaceCulling = true;
        public boolean useHiddenFluidCulling = true;
        public boolean useCompactVertexFormat = true;
        public boolean useVertexPulling = true;
        public TranslucencyMode translucencyMode = TranslucencyMode.FAST;
        public Boolean translucencySorting;
        public boolean blockEntitiesBeforeTranslucentTerrain = true;
        public boolean useRenderPassOptimization = true;
        public int cpuRenderAheadLimit = 3;
    }

    public static class EntityRenderDistance {
        public static double entityRenderDistanceMultiplier = 1.0;

        public static double getRenderDistanceMult() {
            return entityRenderDistanceMultiplier;
        }

        public static void setRenderDistanceMult(double value) {
            entityRenderDistanceMultiplier = value;
        }
    }

    public static class QualitySettings {
        public int biomeBlendRadius = 3;
        public BiomeBlendMode biomeBlendMode = BiomeBlendMode.FANCY;
        public GraphicsQuality grassQuality = GraphicsQuality.DEFAULT;
        public boolean useCeleritasSmoothLighting = true;
        public TextureFilterMode textureFilterMode = TextureFilterMode.RGSS_ANISOTROPIC;
        public TexelSampling texelSampling = TexelSampling.LINEAR;
        public MipmapGeneration mipmapGeneration = MipmapGeneration.MODERN_VANILLA;
        public int guiBlockSupersampling = 1;
    }

    public static class ReducerSettings {
        public boolean enabled = false;
        public int unfocusedFpsLimit = 10;
        public int unfocusedVolume = 100;
        public int minimizedVolume = 100;
        public int idleTimeoutMinutes = 5;
        public int idleFpsLimit = 30;
        public int idleVolume = 100;
        public boolean limitMenuFrameRate = true;
    }
}
