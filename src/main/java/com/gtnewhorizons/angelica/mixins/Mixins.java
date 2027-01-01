package com.gtnewhorizons.angelica.mixins;

import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.gtnewhorizon.gtnhmixins.builders.MixinBuilder;
import com.gtnewhorizons.angelica.api.BlockLightProvider;
import com.gtnewhorizons.angelica.compat.spark.SparkKnownSources;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.config.CompatConfig;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.CaptureGate;
import com.gtnewhorizons.angelica.glsm.profiling.TracyOptions;
import com.gtnewhorizons.angelica.loading.DisplayBackends;
import jss.notfine.config.MCPatcherForgeConfig;
import jss.notfine.config.NotFineConfig;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Getter
@RequiredArgsConstructor
public enum Mixins implements IMixins {

    ANGELICA_STARTUP(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.startup.MixinInitGLStateManager"
        )
    ),

    ANGELICA_CHAT_CACHE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.chat.MixinChatLine"
            , "angelica.chat.MixinGuiNewChat"
        )
    ),

    ANGELICA(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.MixinActiveRenderInfo"
            , "angelica.MixinEntityRenderer"
            , "angelica.MixinFMLClientHandler"
            , "angelica.MixinForgeHooksClient_CoreProfile"
            , "angelica.MixinGameSettings"
            , "angelica.MixinMinecraft"
            , "angelica.MixinMinecraft_FrameHook"
            , "angelica.MixinMinecraft_IconifyGuard"
            , "angelica.MixinMinecraftServer"
            , "angelica.MixinSimpleReloadableResourceManager"
            , "angelica.bugfixes.MixinItemRenderer_EdgeDepth"
            , "angelica.bugfixes.MixinModelCreeper_AuraBodyInflate"
            , "angelica.bugfixes.MixinModelSkeleton_LegPelvisZFight"
            , "angelica.bugfixes.MixinModelWither_ArmorCentering"
            , "angelica.bugfixes.MixinRenderBlocks_CrossedSquaresNormal"
            , "angelica.bugfixes.MixinRenderCreeper_AuraDepth"
            , "angelica.bugfixes.MixinRenderGlobal_DeferredEntityOverlay"
            , "angelica.bugfixes.MixinRenderGlobal_DestroyBlock"
            , "angelica.bugfixes.MixinRenderMooshroom_MushroomTint"
            , "angelica.bugfixes.MixinRendererLivingEntity_DeferredEntityOverlay"
            , "angelica.bugfixes.MixinRenderWither_ArmorCentering"
            , "angelica.debug.MixinMinecraft_FPSCap"
            , "angelica.ffp.MixinTessellator_CoreProfile"
            , "angelica.glsm.MixinSplashProgressCaching"
            , "angelica.gui.MixinGuiOptions"
            , "angelica.optimizations.MixinRenderBiped_ArmorResource"
            , "angelica.optimizations.MixinRendererLivingEntity"
            , "angelica.rendering.MixinRenderGlobal_SelectionBox"
            , "angelica.textures.MixinForgeHooksClient_GuiSupersampling"
            , "angelica.textures.MixinRenderBlocks_GuiSupersampling"
            , "angelica.textures.MixinRenderItem_GuiSupersampling"
            , "angelica.textures.MixinTileEntityRendererDispatcher_GuiSupersampling"
            , "angelica.gui.MixinGuiIngameForge_ModernF3"
            , "angelica.textures.MixinRenderItem_GuiSampler"
        )
    ),

    ANGELICA_WEATHER(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addExcludedMod(TargetedMod.DYNAMIC_SURROUNDINGS_MIST)
        .addExcludedMod(TargetedMod.DYNAMIC_SURROUNDINGS_ORIGINAL)
        .addClientMixins("angelica.rendering.MixinEntityRenderer_Weather")
    ),

    STARMINER_RENDERER_LIVING_ENTITY_OPTIMIZATION(new MixinBuilder()
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.STARMINER)
        .addClientMixins("client.starminer.MixinTransformClientHelper")
    ),

    RAILCRAFT_LANTERN_CONNECTIONS(new MixinBuilder("Fix Railcraft lanterns rendering with Angelica")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.RAILCRAFT)
        .addClientMixins("client.railcraft.MixinRenderBlockLamp")
    ),

    BOTANIA_DEBUG_SCREEN(new MixinBuilder("Move Botania's F3 text into its own debug screen group")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.BOTANIA)
        .addClientMixins("client.botania.MixinDebugHandler")
    ),

    JOURNEYMAP_DEBUG_SCREEN(new MixinBuilder("Move JourneyMap's F3 text into its own debug screen group")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.JOURNEYMAP)
        .addClientMixins("client.journeymap.MixinMiniMapOverlayHandler")
    ),

    HODGEPODGE_DEBUG_SCREEN(new MixinBuilder("Move Hodgepodge's ChunkGen F3 text into its own debug screen group")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.HODGEPODGE)
        .addClientMixins("client.hodgepodge.MixinChunkGenDebugHandler")
    ),

    ANGELICA_ENTITY_OVERLAYS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.entityOverlayFixes)
        .addExcludedMod(TargetedMod.CUSTOM_PLAYER_MODELS)
        .addClientMixins(
            "angelica.bugfixes.MixinRendererLivingEntity_EyeDepth"
        )
    ),

    ANGELICA_DAMAGE_OVERLAY(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.entityModernDamageOverlay)
        .addExcludedMod(TargetedMod.CUSTOM_PLAYER_MODELS)
        .addClientMixins(
            "angelica.bugfixes.MixinRendererLivingEntity_OverlayTint"
        )
    ),

    ANGELICA_BACKEND_DISPLAY(new MixinBuilder("Vulkan- and SDL-GPU-aware Display.create path")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> DisplayBackends.vulkan() || DisplayBackends.sdlGpu())
        .addClientMixins(
            "angelica.MixinForgeHooksClient_BackendDisplay",
            "angelica.MixinMinecraft_BackendIcons"
        )
    ),

    ANGELICA_VULKAN_SHUTDOWN(new MixinBuilder("Keep the window while the Vulkan driver still uses it at shutdown")
        .setPhase(Phase.EARLY)
        .setApplyIf(DisplayBackends::vulkan)
        .addClientMixins("angelica.MixinMinecraft_BackendShutdown")
    ),

    ANGELICA_VBO_CLOUDS(
        new MixinBuilder()
            .setApplyIf(() -> AngelicaConfig.enableVBOClouds)
            .setPhase(Phase.EARLY)
            .addClientMixins("angelica.vbo.MixinRenderGlobal")
    ),

    ANGELICA_VBO_CLOUDS_FAR_PLANE(
        new MixinBuilder()
            .setApplyIf(() -> AngelicaConfig.enableVBOClouds && !AngelicaConfig.enableNotFineFeatures)
            .setPhase(Phase.EARLY)
            .addClientMixins("notfine.clouds.MixinEntityRenderer")
    ),

    ANGELICA_PANORAMA_BLUR(
        new MixinBuilder("Replace main menu panorama with modern equivalent")
            .setPhase(Phase.EARLY)
            .setApplyIf(() -> AngelicaConfig.enablePanoramaBlurShader)
            .addClientMixins("angelica.gui.MixinGuiMainMenu")
    ),

    ANGELICA_GL_SPLASH_TEXT(
        new MixinBuilder("Rewrite 'OpenGL 1.2!' splash to reflect the actual GL context")
            .setPhase(Phase.EARLY)
            .addClientMixins("angelica.gui.MixinGuiMainMenuSplash")
    ),

    ANGELICA_TEXT_HIGHLIGHT(
        new MixinBuilder("Draw text field selection without color logic op")
            .setPhase(Phase.EARLY)
            .addClientMixins("angelica.gui.MixinGuiTextField")
    ),

    ANGELICA_FONT_RENDERER(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableFontRenderer)
        .addClientMixins(
            "angelica.fontrenderer.MixinGuiIngameForge"
            , "angelica.fontrenderer.MixinFontRenderer"
        )
    ),

    ANGELICA_FONT_INPUT(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableFontRenderer)
        .addClientMixins(
            "angelica.fontrenderer.MixinEnumChatFormattingFontEffects",
            "angelica.fontrenderer.MixinGuiNewChatFontEffects",
            "angelica.fontrenderer.MixinGuiTextFieldFontEffects"
        )
    ),

    ANGELICA_NEI_FONT_INPUT(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableFontRenderer)
        .addRequiredMod(TargetedMod.NOT_ENOUGH_ITEMS)
        .addClientMixins("angelica.fontrenderer.MixinNEIFormattedTextField")
    ),

    ANGELICA_TESR_SIGN_CACHE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableFontRenderer && AngelicaConfig.enableTESRSignCache)
        .addClientMixins(
            "angelica.tesr.MixinTileEntitySignRenderer"
        )
    ),

    ANGELICA_TESR_CHEST_CACHE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableTESRChestCache)
        .addClientMixins(
            "angelica.tesr.MixinTileEntityChestRenderer",
            "angelica.tesr.MixinTileEntityChestRenderer_BindTexture",
            "angelica.tesr.MixinTileEntityEnderChestRenderer"
        )
    ),

    ANGELICA_TESR_SKULL_CACHE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableTESRSkullCache)
        .addClientMixins(
            "angelica.tesr.MixinTileEntitySkullRenderer"
        )
    ),

    ANGELICA_ENTITY_BATCHING(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableEntityBatching)
        .addClientMixins(
            "angelica.entity.MixinItemRenderer_Instanced",
            "angelica.entity.MixinModelRenderer",
            "angelica.entity.MixinRenderGlobal_EntityBatch",
            "angelica.entity.MixinRenderItem_Instanced",
            "angelica.entity.MixinRenderManager_BatchEligibility",
            "angelica.entity.MixinRendererLivingEntity_EquippedDraws",
            "angelica.entity.MixinRendererLivingEntity_GlintClock",
            "angelica.entity.MixinRendererLivingEntity_ModelPassDraws",
            "angelica.entity.MixinRender_BatchEligibility",
            "angelica.entity.MixinRender_EntityFireBatch",
            "angelica.entity.MixinRender_NameTagDraws",
            "angelica.entity.MixinRender_ShadowBatch",
            "angelica.entity.MixinTextureManager",
            "angelica.tesr.MixinTileEntitySpecialRenderer_BatchEligibility"
        )
    ),

    ANGELICA_ENTITY_SHADOW_REPLAY(new MixinBuilder("Replay entity draws recorded in the shader shadow pass in the main view instead of running each entity renderer again")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris && AngelicaConfig.entityShadowReplayEnabled())
        .addClientMixins(
            "angelica.entity.MixinBossStatus_EntityReplay",
            "angelica.entity.MixinRenderGlobal_EntityReplay"
        )
    ),

    ANGELICA_CUBE_INSTANCING(new MixinBuilder("Capture cuboid parameters so model cubes can be drawn from a shared unit cube")
        .setPhase(Phase.EARLY)
        .setApplyIf(AngelicaConfig::cubeInstancingEnabled)
        .addClientMixins(
            "angelica.entity.MixinModelBox_CubeParams"
        )
    ),

    ANGELICA_SKIP_END_FRAME_FLUSH(new MixinBuilder("Skip vanilla's end-of-frame glFlush; the buffer swap flushes")
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.MixinMinecraft_SkipEndFrameFlush"
        )
    ),

    ANGELICA_PARALLEL_ATLAS_LOADING(new MixinBuilder("Decode atlas sprites and generate their mipmaps on worker threads")
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.textures.MixinTextureMap_ParallelLoad"
        )
    ),


    THAUMCRAFT_SCANNER_SCREEN(new MixinBuilder("Render the held Thaumometer screen after world transparency")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.THAUMCRAFT)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins("client.thaumcraft.MixinItemThaumometerRenderer")
    ),

    THAUMCRAFT_PORTALS(new MixinBuilder("Draw Thaumcraft's end portal styled planes in a more optimized way, and make it work with shaderpacks")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.THAUMCRAFT)
        .addClientMixins(
            "client.thaumcraft.MixinTileEldritchObeliskRenderer",
            "client.thaumcraft.MixinTileEldritchNothingRenderer",
            "client.thaumcraft.MixinTileEldritchLockRenderer",
            "client.thaumcraft.MixinTileHoleRenderer",
            "client.thaumcraft.MixinTileMirrorRenderer",
            "client.thaumcraft.MixinTileHole",
            "client.thaumcraft.MixinTileEldritchNothing",
            "client.thaumcraft.MixinBlockHole")
    ),

    THAUMCRAFT_TESR_JAR_CACHE(new MixinBuilder("Batch TC4 jar liquid via the retained TESR mesh cache")
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableTESRJarCache)
        .addRequiredMod(TargetedMod.THAUMCRAFT)
        .addClientMixins(
            "client.thaumcraft.MixinTileJarRenderer"
        )
    ),

    ANGELICA_TESR_BEACON_CACHE(new MixinBuilder("Batch the vanilla beacon beam via the retained TESR mesh cache")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableTESRBeaconCache)
        .addClientMixins(
            "angelica.tesr.MixinTileEntityBeaconRenderer"
        )
    ),

    ANGELICA_GLOW_DEPTH_REPLAY(new MixinBuilder("Drop particles and sounds a block entity renderer starts while Fancy translucency replays it into the glow depth")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins(
            "angelica.tesr.MixinEffectRenderer_GlowDepthReplay",
            "angelica.tesr.MixinSoundHandler_GlowDepthReplay"
        )
    ),

    ANGELICA_TESR_PROVIDER_DISPATCH(new MixinBuilder("Route TesrMeshProvider renderers through the batched mesh cache, and observe renderers that mix model parts with their own draws")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableTESRProviderDispatch || AngelicaConfig.enableEntityBatching)
        .addClientMixins(
            "angelica.tesr.MixinTileEntityRendererDispatcher"
        )
    ),

    ANGELICA_TRACY(new MixinBuilder("Tracy profiler zones from vanilla Profiler sections")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> TracyOptions.enabled() && TracyOptions.backendPresent())
        .addCommonMixins(
            "angelica.tracy.MixinProfiler_Tracy"
            , "angelica.tracy.MixinNetHandlerPlayServer_Tracy"
            , "angelica.tracy.MixinMinecraftServer_Tracy"
        )
        .addClientMixins(
            "angelica.tracy.MixinMinecraft_Tracy"
            , "angelica.tracy.MixinRenderGlobal_Tracy"
        )
    ),

    ANGELICA_ENABLE_DEBUG(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> SystemProperties.LWJGL_DEBUG)
        .addClientMixins(
            "angelica.debug.MixinSplashProgress"
        )
    ),
    ANGELICA_DEBUG_MARKERS(new MixinBuilder("RenderDoc/RGP debug groups + object labels")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> SystemProperties.LWJGL_DEBUG || CaptureGate.enabledAtStartup())
        .addClientMixins(
            "angelica.debug.MixinProfiler"
            , "angelica.debug.MixinTextureManager"
            , "celeritas.debug.MixinGLDebug"
        )
    ),

    ANGELICA_FLYBY(new MixinBuilder("Flyby benchmark scene support: freeze world saving, hold chunks, suppress undead sunlight burn, drive menus")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> SystemProperties.debugTooling())
        .addClientMixins(
              "angelica.debug.MixinSaveHandler_FlybyDiscard"
            , "angelica.debug.MixinAnvilChunkLoader_FlybyDiscard"
            , "angelica.debug.MixinWorldServer_FlybyDiscard"
            , "angelica.debug.MixinEntityUndead_FlybySunlight"
            , "angelica.debug.MixinGuiScreen_FlybyInput"
        )
    ),

    ANGELICA_DYNAMIC_LIGHTS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableDynamicLights)
        .addClientMixins(
            "angelica.dynamiclights.MixinEntityRenderer"
            , "angelica.dynamiclights.MixinEntity"
            , "angelica.dynamiclights.MixinWorld"
            , "angelica.dynamiclights.MixinItemRenderer"
            , "angelica.dynamiclights.MixinEntityCreeper"
            , "angelica.dynamiclights.MixinEntityTNTPrimed"
        )
    ),

    ANGELICA_FIX_BLOCK_CRACK(
            new MixinBuilder("Block corners and edges between chunks might have \"cracks\" in them. This option fixes it")
                    .setPhase(Phase.EARLY)
                    .addClientMixins("angelica.bugfixes.MixinRenderBlocks_CrackFix")
                    .addExcludedMod(TargetedMod.FALSETWEAKS)
                    .setApplyIf(() -> AngelicaConfig.blockCrackFix)),

    ANGELICA_FIX_FLUID_RENDERER_CHECKING_BLOCK_AGAIN(
        new MixinBuilder("Fix RenderBlockFluid reading the block type from the world access multiple times")
            .setPhase(Phase.EARLY)
            .addClientMixins("angelica.bugfixes.MixinRenderBlockFluid")
            .setApplyIf(() -> AngelicaConfig.fixFluidRendererCheckingBlockAgain)),

    ANGELICA_LIMIT_DROPPED_ITEM_ENTITIES(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addClientMixins("angelica.optimizations.MixinRenderGlobal_ItemRenderDist")
        .setApplyIf(() -> AngelicaConfig.dynamicItemRenderDistance)),

    ANGELICA_ITEM_RENDERER_OPTIMIZATION(new MixinBuilder("Optimizes in-world item rendering")
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.itemrenderer.MixinItemRenderer",
            "angelica.itemrenderer.MixinRenderItemFrame",
            "angelica.itemrenderer.MixinRenderBlocks"
        )
        .setApplyIf(() -> AngelicaConfig.optimizeInWorldItemRendering)),

    ANGELICA_OPTIMIZE_GLALLOCATION(new MixinBuilder("Replace HashMap with fastutil Int2IntMap in GLAllocation")
        .setPhase(Phase.EARLY)
        .addClientMixins("angelica.optimizations.MixinGLAllocation")),

    ANGELICA_PARTICLE_BATCH(new MixinBuilder("Particle instancing, with deferred tessellator batching as the fallback")
        .setPhase(Phase.EARLY)
        .addClientMixins("angelica.particles.MixinEffectRenderer_ParticleBatch")),

    // Not compatible with the lwjgl debug callbacks, so disable if that's enabled
    ARCHAIC_SPLASH(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.showSplashMemoryBar && !SystemProperties.LWJGL_DEBUG)
        .addClientMixins(
            "angelica.archaic.MixinSplashProgress$3",
            "angelica.archaic.AccessorSplashProgress"
        )
    ),

    ARCHAIC_CORE(new MixinBuilder()
        .addExcludedMod(TargetedMod.ARCHAICFIX)
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.archaic.MixinBlockFence"
            , "angelica.archaic.MixinFMLClientHandler"
            , "angelica.archaic.MixinGuiIngameForge"
            , "angelica.archaic.MixinNetHandlerPlayClient"
            , "angelica.archaic.MixinThreadDownloadImageData"
        )
    ),

    ANGELICA_DEBUG_KEY(new MixinBuilder()
        .addExcludedMod(TargetedMod.ET_FUTURUM_REQUIEM)
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.debug.MixinMinecraft_DebugKey"
        )
    ),

    IRIS_STARTUP(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins(
            "shaders.startup.MixinGameSettings"
            , "shaders.startup.MixinMinecraft"
            , "shaders.startup.MixinInitRenderer"
            , "shaders.startup.MixinAbstractTexture"
            , "shaders.startup.MixinTextureAtlasSprite"
            , "shaders.startup.MixinTextureMap"
        )
    ),

    RENDERING_INFRASTRUCTURE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "rendering.MixinBlock"
            , "rendering.MixinBlockFluidBase"
            , "rendering.MixinBlockLiquid"
            , "rendering.BlockLiquidFlowInvoker"
            , "rendering.AccessorBiomeColorEvent"
            , "rendering.MixinBiomeGenBase"
            , "rendering.MixinChunk"
            , "rendering.MixinChunkProviderServer"
            , "rendering.MixinClientRegistry"
            , "rendering.MixinEntity_RenderDist"
            , "rendering.MixinEntityItem_RenderDist"
            , "rendering.MixinEntityRenderer"
            , "rendering.MixinFMLClientHandler"
            , "rendering.MixinGameSettings"
            , "rendering.MixinLongHashMap"
            , "rendering.MixinMinecraft"
            , "rendering.MixinPlayerManager"
            , "rendering.MixinRenderBlocks"
            , "rendering.MixinRenderingRegistry"
            , "rendering.MixinTessellator"
            , "rendering.MixinTileEntity"
            , "rendering.MixinTileEntityMobSpawner"
            , "rendering.MixinTileEntityRendererDispatcher"
            , "rendering.MixinRenderBlocksEmissive"
        )
    ),

    CELERITAS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addClientMixins(
              "celeritas.terrain.MixinChunkProviderClient"
            , "celeritas.terrain.MixinMinecraft_ChunkUpdates"
            , "celeritas.terrain.MixinRenderGlobal"
            , "celeritas.terrain.MixinRenderSectionManager"
            , "celeritas.terrain.MixinWorldClient"
            , "celeritas.frustum.MixinClippingHelper"
            , "celeritas.frustum.MixinClippingHelperImpl"
            , "celeritas.frustum.MixinFrustrum"
            , "celeritas.features.culling.MixinEffectRenderer"
            , "celeritas.features.mipmaps.MixinEffectRenderer"
            , "celeritas.features.mipmaps.MixinTextureAtlasSprite"
            , "celeritas.features.mipmaps.MixinTextureMetadataSection"
            , "celeritas.features.mipmaps.MixinTextureMetadataSectionSerializer"
            , "celeritas.features.textures.MixinTextureMap"
            , "celeritas.features.textures.MixinTextureAtlasSprite"
            , "celeritas.features.textures.MixinStitcherHolder"
            , "celeritas.biome_blending.MixinBlockGrass"
            , "celeritas.biome_blending.MixinBlockLeaves"
            , "celeritas.biome_blending.MixinBlockLiquid"
            , "celeritas.biome_blending.MixinWorld"
            , "celeritas.biome_blending.MixinRenderBlocks"
            , "celeritas.terrain.MixinRenderBlocks_HiddenFluidTops"
            , "celeritas.terrain.MixinRenderBlockFluid_HiddenFluidTops"
            , "celeritas.threading.MixinForgeHooksClient"
            , "celeritas.threading.MixinChunkJobTyped"
            , "celeritas.terrain.MixinChunk"
            , "celeritas.terrain.MixinWorldClient_WorkerAccess"
            , "celeritas.terrain.MixinWorld_WorkerMutationGuard"
            , "celeritas.terrain.MixinTileEntity_AwaitingDescriptor"
            , "celeritas.terrain.MixinNetHandlerPlayClient_DescriptorRepair"
            , "celeritas.terrain.MixinWorld_AwaitingDescriptor"
            , "celeritas.terrain.MixinRenderRegion"
            , "celeritas.terrain.MixinChunkRenderList"
            , "celeritas.terrain.MixinVisibleChunkCollector"
            , "celeritas.terrain.MixinRenderListManager"
            , "celeritas.terrain.MixinSectionRenderDataStorage"
            , "celeritas.terrain.MixinSharedQuadIndexBuffer"
            , "celeritas.terrain.MixinRenderRegionManager"
            , "celeritas.terrain.MixinShaderLoader"
            , "celeritas.terrain.MixinGlUniformMatrix4f"
            , "celeritas.terrain.MixinGlUniformMatrix3f"
        )
    ),

    CELERITAS_CUBIC_CHUNKS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addRequiredMod(TargetedMod.CUBIC_CHUNKS)
        .addClientMixins("celeritas.terrain.MixinCubicChunksCube")
    ),

    CELERITAS_COLORED_LIGHT(new MixinBuilder("Colored light infrastructure for celeritas light pipeline")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> {
            BlockLightProvider.freezeMixinConfig();
            return BlockLightProvider.coloredLightEnabled();
        })
        .addClientMixins(
            "celeritas.light.MixinQuadLightData",
            "celeritas.light.MixinLightDataAccess",
            "celeritas.light.MixinLightDataCache",
            "celeritas.light.MixinAoFaceData",
            "celeritas.light.MixinSmoothLightPipeline",
            "celeritas.light.MixinFlatLightPipeline"
        )
    ),

    IRIS_SHADERS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins(
              "shaders.MixinDroppedItemGlintEdges"
            , "shaders.MixinHeldItemGlintEdges"
            , "shaders.MixinEffectRenderer_Particles"
            , "shaders.MixinEntityDiggingFX"
            , "shaders.MixinEntityFX_ParticleIds"
            , "shaders.MixinEntityPickupFX"
            , "shaders.MixinEntityRenderer"
            , "shaders.MixinEntityRenderer_WeatherParticleIds"
            , "shaders.MixinGuiIngameForge"
            , "shaders.MixinFramebuffer"
            , "angelica.rendering.MixinEntityRenderer_TranslucencyLayers"
            , "angelica.rendering.MixinFramebuffer_TranslucencyLayers"
            , "shaders.MixinItem"
            , "shaders.MixinItemRenderer_ItemId"
            , "shaders.MixinLocale"
            , "shaders.MixinRender"
            , "shaders.MixinRenderBiped"
            , "shaders.MixinRenderBlocks_FaceNormals"
            , "shaders.MixinRenderBlocks_FallingShading"
            , "shaders.MixinRenderBlocks_ItemId"
            , "shaders.MixinRenderDragon"
            , "shaders.MixinRenderEntityFlame"
            , "shaders.MixinRenderFallingBlock"
            , "shaders.MixinRendererLivingEntity"
            , "shaders.MixinRenderGlobal"
            , "shaders.AccessorEntityHorse"
            , "shaders.MixinRenderHorse"
            , "shaders.MixinRenderItem"
            , "shaders.MixinRenderNameTag"
            , "shaders.MixinRenderPlayerArmor"
            , "shaders.MixinScreenShotHelper"
            , "shaders.MixinTileEntityBeaconRenderer"
            , "shaders.MixinWorldNbtCache"
            , "shaders.MixinNetHandlerPlayClient_NbtRemesh"
            , "shaders.MixinRenderEndPortal"
            , "shaders.MixinTileEntityRendererDispatcher"
            , "shaders.MixinGlProgram"
            , "shaders.MixinTextureManager_ReloadCount"
            , "shaders.AccessorModelBox"
            , "shaders.MixinModelBiped"
        )
    ),

    IRIS_SHADERS_RENDER_MANAGER(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addExcludedMod(TargetedMod.DRAGON_API)
        .addClientMixins(
            "shaders.MixinRenderManager"
        )
    ),

    IRIS_SHADERS_RENDER_MANAGER_DAPI(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .addClientMixins(
            "shaders.MixinRenderManagerDAPI"
        )
    ),

    DRAGONAPI_SHADER_REGISTRY_PARSE_ERROR(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .addClientMixins(
            "dragonapi.MixinShaderRegistry_ParseError"
        )
    ),

    DRAGONAPI_SEASONAL_SNOW(new MixinBuilder("Let DragonAPI's Xmas forced-snow event override weather rendering")
        .setPhase(Phase.EARLY)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .addClientMixins(
            "dragonapi.MixinSpecialDayTracker"
        )
    ),

    DRAGONAPI_ENTITY_BATCH(new MixinBuilder("Entity batching through DragonAPI's entity render event")
        .setPhase(Phase.EARLY)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .setApplyIf(() -> AngelicaConfig.enableEntityBatching)
        .addClientMixins(
            "dragonapi.MixinEntityRenderEvent"
        )
    ),

    DRAGONAPI_TESR_BATCH(new MixinBuilder("Tile entity batching through DragonAPI's tile entity render event")
        .setPhase(Phase.EARLY)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .setApplyIf(() -> AngelicaConfig.enableTESRProviderDispatch || AngelicaConfig.enableEntityBatching)
        .addClientMixins(
            "dragonapi.MixinTileEntityRenderEvent"
        )
    ),

    IRIS_RENDERING_NOBACKHAND(new MixinBuilder("Iris Hand Shaders")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addExcludedMod(TargetedMod.BACKHAND)
        .addClientMixins(
            "shaders.MixinItemRenderer"
        )
    ),

    IRIS_RENDERING_BACKHAND(new MixinBuilder("Iris Hand Shaders (Backhand)")
        .addRequiredMod(TargetedMod.BACKHAND)
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins(
            "shaders.MixinItemRendererBackhand"
        )
    ),

    IRIS_SHADERS_CHISEL_BEACON(new MixinBuilder("Iris Chisel Beacon Beam")
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addRequiredMod(TargetedMod.CHISEL)
        .addClientMixins(
            "chisel.MixinRenderCarvableBeacon"
        )
    ),

    SPARK_MOD_SOURCES(new MixinBuilder("Mod versions in spark 1.7.10 profiles")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.SPARK)
        .setApplyIf(SparkKnownSources::mixinApplies)
        .addClientMixins("spark.MixinForge1710SparkPlugin")
    ),

    ANGELICA_TEXTURE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.textures.MixinTextureAtlasSprite"
            , "angelica.textures.MixinTextureUtil"
        )),

    ANGELICA_ZOOM(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableZoom)
        .addClientMixins(
            "angelica.zoom.MixinEntityRenderer_Zoom",
            "angelica.zoom.MixinMinecraft_Zoom",
            "angelica.zoom.MixinMouseFilter"
        )),

    ANGELICA_MENU_BLUR(new MixinBuilder("Blur the world behind open GUIs")
        .setPhase(Phase.EARLY)
        .addExcludedMod(TargetedMod.BLUR)
        .addClientMixins(
            "angelica.blur.MixinEntityRenderer_MenuBlur",
            "angelica.blur.MixinGuiScreen_MenuBlur"
        )),

    ANGELICA_FPS_REDUCER(new MixinBuilder("Reduce frame rate and volume while unfocused, minimized, or idle")
        .setPhase(Phase.EARLY)
        .addClientMixins(
            "angelica.fpsreducer.MixinGameSettings_FpsReducerVolume",
            "angelica.fpsreducer.MixinGuiScreen_FpsReducerInput",
            "angelica.fpsreducer.MixinMinecraft_FpsReducerInput",
            "angelica.fpsreducer.MixinSoundManagerLoader_FpsReducerVolume"
        )),

    HUD_CACHING(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableHudCaching)
        .addClientMixins(
            "angelica.hudcaching.MixinGuiIngame",
            "angelica.hudcaching.MixinGuiIngameForge",
            "angelica.hudcaching.MixinRenderGameOverlayEvent",
            "angelica.hudcaching.MixinEntityRenderer_HUDCaching",
            "angelica.hudcaching.MixinFramebuffer_HUDCaching",
            "angelica.hudcaching.MixinGuiIngame_HUDCaching",
            "angelica.hudcaching.MixinGuiIngameForge_HUDCaching",
            "angelica.hudcaching.MixinRenderItem")
    ),

    OPTIMIZE_WORLD_UPDATE_LIGHT(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addExcludedMod(TargetedMod.ARCHAICFIX)
        .addExcludedMod(TargetedMod.SUPERNOVA)
        .addExcludedMod(TargetedMod.LUMI)
        .setApplyIf(() -> AngelicaConfig.optimizeWorldUpdateLight)
        .addCommonMixins("angelica.lighting.MixinWorld_FixLightUpdateLag")),

    TESR_LIGHT_CACHE(new MixinBuilder("Cache the tile-entity dispatcher's per-tile lightmap lookup for one tick")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableTESRLightCache)
        .addClientMixins("angelica.lighting.MixinTileEntityRendererDispatcher_LightCache")),

    SPEEDUP_VANILLA_ANIMATIONS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.speedupAnimations)
        .addClientMixins(
            "angelica.animation.MixinTextureAtlasSprite",
            "angelica.animation.MixinTextureMap",
            "angelica.animation.MixinChunkCache",
            "angelica.animation.MixinRenderBlocks")),

    SCALED_RESOUTION_UNICODE_FIX(new MixinBuilder("Removes unicode languages gui scaling being forced to even values")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.removeUnicodeEvenScaling)
        .addClientMixins("angelica.bugfixes.MixinScaledResolution_UnicodeFix")),

    FARSEEK_WORLDSLICE_COMPAT(new MixinBuilder("Let Farseek resolve celeritas' WorldSlice so Streams' water renders properly")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.FARSEEK)
        .addClientMixins("client.farseek.MixinFarseekIBlockAccessValue")),

    SECURITYCRAFT_COMPAT(new MixinBuilder("Fix reflection in SecurityCraft for compat with Angelica")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.SECURITYCRAFT)
        .setApplyIf(() -> CompatConfig.fixSecurityCraft)
        .addClientMixins(
            "client.securitycraft.MixinBlockReinforcedFenceGate",
            "client.securitycraft.MixinBlockReinforcedIronBars"
        )),

    EXTRA_UTILITIES_THREAD_SAFETY(new MixinBuilder("Enable thread safety fixes in Extra Utilities")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.EXTRAUTILS)
        .setApplyIf(() -> CompatConfig.fixExtraUtils)
        .addClientMixins(
            "client.extrautils.MixinRenderBlockConnectedTextures",
            "client.extrautils.MixinRenderBlockConnectedTexturesEthereal",
            "client.extrautils.MixinIconConnectedTexture")),

    MFR_THREAD_SAFETY(new MixinBuilder("Enable thread safety fixes for MineFactory Reloaded")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.MINEFACTORY_RELOADED)
        .setApplyIf(() -> CompatConfig.fixMinefactoryReloaded)
        .addClientMixins("client.minefactoryreloaded.MixinRedNetCableRenderer")),

    NTM_SPACE_COMPAT(new MixinBuilder("Multiple fixes for NTM:Space")
            .setPhase(Phase.LATE)
            .addRequiredMod(TargetedMod.NTM_SPACE)
            .setApplyIf(() -> CompatConfig.fixNTMSpace && AngelicaConfig.enableIris)
            .addClientMixins(
                    "client.ntmSpace.MixinSkyProviderCelestial",
                    "client.ntmSpace.MixinSkyProviderOrbit",
                    "client.ntmSpace.MixinSkyProviderLaytheSunset"
            )),

    SPEEDUP_CAMPFIRE_BACKPORT_ANIMATIONS(new MixinBuilder("Add animation speedup support to Campfire Backport")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.CAMPFIRE_BACKPORT)
        .setApplyIf(() -> AngelicaConfig.speedupAnimations)
        .addClientMixins("client.campfirebackport.MixinRenderBlockCampfire")),

    IC2_FLUID_RENDER_FIX(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addRequiredMod(TargetedMod.IC2)
        .setApplyIf(() -> AngelicaConfig.speedupAnimations)
        .addClientMixins("angelica.textures.ic2.MixinRenderLiquidCell")),

    REPLACE_FFP(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.replaceFFPUploads)
        .addClientMixins(
            "angelica.vbo.MixinFramebuffer",
            "angelica.vbo.MixinWavefrontObject")),

    //From NotFine
    NOTFINE_BASE_MOD(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addClientMixins(addPrefix("notfine.",
            "clouds.MixinEntityRenderer",
            "clouds.MixinGameSettings",
            //"clouds.MixinRenderGlobal",
            "clouds.MixinWorldProvider",

            "fix.MixinRenderItem",

            "gui.MixinGuiSlot",

            "glint.MixinRenderBiped",
            "glint.MixinEntityLiving_ArmorEnchantCache",
            "glint.MixinRenderPlayer",

            "optimization.MixinRenderItemFrame",

            "leaves.MixinBlockLeaves",
            "leaves.MixinBlockLeavesBase",

            "particles.MixinBlockEnchantmentTable",
            "particles.MixinEffectRenderer",
            "particles.MixinWorldClient",

            "renderer.MixinRenderGlobal",

            "toggle.MixinEntityRenderer",
            "toggle.MixinGuiIngame",
            "toggle.MixinRender",
            "toggle.MixinRenderItem",

            "interpolatedtexturemap.MixinTextureMap"
        ))
    ),
    BETTER_FACE_CULLING(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> NotFineConfig.betterBlockFaceCulling)
        .addClientMixins(addPrefix("notfine.faceculling.",
            "MixinBlock",
            "MixinBlockCactus",
            "MixinBlockCarpet",
            "MixinBlockEnchantmentTable",
            "MixinBlockFarmland",
            "MixinBlockSlab",
            "MixinBlockSnow",
            "MixinBlockStairs",
            "MixinRenderBlocks"
        ))
    ),
    BOP_FOG_BIOME_CACHE(new MixinBuilder()
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.BIOMES_O_PLENTY)
        .addClientMixins("client.biomesoplenty.MixinFogHandlerBiomeCache")
    ),

    NOTFINE_BOP_FOG(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addRequiredMod(TargetedMod.BIOMES_O_PLENTY)
        .addClientMixins("notfine.toggle.biomesoplenty.MixinFogHandler")
    ),
    NOTFINE_NO_DYNAMIC_SURROUNDINGS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addExcludedMod(TargetedMod.DYNAMIC_SURROUNDINGS_MIST)
        .addExcludedMod(TargetedMod.DYNAMIC_SURROUNDINGS_ORIGINAL)
        .addClientMixins("notfine.toggle.MixinEntityRenderer$RenderRainSnow")
    ),
    NOTFINE_NO_CUSTOM_ITEM_TEXTURES(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addExcludedMod(TargetedMod.DRAGON_API)
        .setApplyIf(() -> !AngelicaConfig.enableMCPatcherForgeFeatures || !MCPatcherForgeConfig.CustomItemTextures.enabled)
        .addClientMixins(addPrefix("notfine.glint.",
            "MixinItemRenderer",
            "MixinRenderItem"
        ))
    ),
    NOTFINE_NATURA_COMPAT(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addRequiredMod(TargetedMod.NATURA)
        .addClientMixins(addPrefix("notfine.leaves.natura.",
            "MixinBerryBush",
            "MixinNetherBerryBush"
        ))
    ),
    NOTFINE_THAUMCRAFT_COMPAT(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addRequiredMod(TargetedMod.THAUMCRAFT)
        .addClientMixins("notfine.leaves.thaumcraft.MixinBlockMagicalLeaves")
    ),
    THAUMCRAFT_BETTER_FACE_CULLING(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> NotFineConfig.betterBlockFaceCulling)
        .addRequiredMod(TargetedMod.THAUMCRAFT)
        .addClientMixins(addPrefix("notfine.faceculling.thaumcraft.",
            "MixinBlockWoodenDevice",
            "MixinBlockStoneDevice",
            "MixinBlockTable"
        ))
    ),
    NOTFINE_TINKERS_CONSTRUCT_COMPAT(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addRequiredMod(TargetedMod.TINKERS_CONSTRUCT)
        .addClientMixins("notfine.leaves.tconstruct.MixinOreberryBush")
    ),
    NOTFINE_WITCHERY_COMPAT(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addRequiredMod(TargetedMod.WITCHERY)
        .addClientMixins("notfine.leaves.witchery.MixinBlockWitchLeaves")
    ),
    NOTFINE_TWILIGHT_FOREST_COMPAT(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addRequiredMod(TargetedMod.TWILIGHT_FOREST)
        .addClientMixins(addPrefix("notfine.leaves.twilightforest.",
            "MixinBlockTFLeaves",
            "MixinBlockTFLeaves3",
            // TODO: Verify 2.3.8.18 or later to support non NH builds?
            "MixinBlockTFMagicLeaves"
        ))
    ),
    NOTFINE_BIOMES_O_PLENTY_COMPAT(new MixinBuilder()
        .setPhase(Phase.LATE)
        .setApplyIf(() -> AngelicaConfig.enableNotFineFeatures)
        .addRequiredMod(TargetedMod.BIOMES_O_PLENTY)
        .addClientMixins(addPrefix("notfine.leaves.biomesoplenty.",
            "MixinBlockBOPLeaves",
            "MixinBlockBOPColorizedLeaves",
            "MixinBlockBOPAppleLeaves",
            "MixinBlockBOPPersimmonLeaves",
            "MixinColorizedLeavesRenderer"
        ))
    ),
    ET_FUTURUM_ELYTRA_CAPE(new MixinBuilder("Set custom item ID for elytra with cape texture")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.ET_FUTURUM_REQUIEM)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins("client.etfuturum.MixinLayerBetterElytra")
    ),
    ET_FUTURUM_BEACON_BEAM(new MixinBuilder("Iris Et Futurum Beacon Beam")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.ET_FUTURUM_REQUIEM)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins("client.etfuturum.MixinTileEntityNewBeaconRenderer")
    ),
    DRACONIC_PLACED_ITEM_RENDERER(new MixinBuilder("Keep custom placed-item renderers live")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.DRACONIC_EVOLUTION)
        .addClientMixins("client.draconicevolution.MixinRenderTilePlacedItem")
    ),
    OPENBLOCKS_TROPHY_ENTITY_GBUFFER(new MixinBuilder("Render OpenBlocks trophies with the entity gbuffer programs")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.OPENBLOCKS)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins("client.openblocks.MixinTileEntityTrophyRenderer")
    ),
    DYNAMIC_SURROUNDINGS_WEATHER_IDS(new MixinBuilder("Tag Dynamic Surroundings rain and snow with shader pack weather particle IDs")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.DYNAMIC_SURROUNDINGS_STORM_RENDERER)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins("client.dsurround.MixinStormRenderer")
    ),
    DRAGONAPI_PARTICLE_SPLIT(new MixinBuilder("Split DragonAPI's replacement particle renderer between the particle gbuffer programs")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .setApplyIf(() -> AngelicaConfig.enableIris)
        .addClientMixins("client.dragonapi.MixinThrottleableEffectRenderer")
    ),
    DRAGONAPI_PARTICLE_CUTOFF(new MixinBuilder("Modern 26.2 mipmap alpha cutoff for DragonAPI's terrain particles")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .addClientMixins("client.dragonapi.MixinThrottleableEffectRenderer_MipmapCutoff")
    ),
    DRAGONAPI_PARTICLE_BATCH(new MixinBuilder("Particle instancing for DragonAPI's replacement particle renderer")
        .setPhase(Phase.LATE)
        .addRequiredMod(TargetedMod.DRAGON_API)
        .addClientMixins("client.dragonapi.MixinThrottleableEffectRenderer_ParticleBatch")
    ),
    MCPATCHER_FORGE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures)
        .addClientMixins(addPrefix("mcpatcherforge.",
            "base.MixinBlockGrass",
            "base.MixinBlockMycelium",
            "base.MixinAbstractTexture",
            "base.MixinTextureAtlasSprite",
            "base.MixinSimpleReloadableResourceManager",
            "base.MixinMinecraft"
        ))
    ),
    MCPATCHER_FORGE_RENDERPASS_BASE(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> NotFineConfig.renderPass)
        .addClientMixins(addPrefix("mcpatcherforge.renderpass.",
            "MixinEntityRenderer",
            "MixinRenderBlocks",
            "MixinWorldRenderer"
        ))
    ),
    MCPATCHER_FORGE_CUSTOM_COLORS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.CustomColors.enabled)
        .addClientMixins(addPrefix("mcpatcherforge.cc.",
            "block.material.MixinMapColor",

            "block.MixinBlock",
            "block.MixinBlockDoublePlant",
            "block.MixinBlockGrass",
            "block.MixinBlockLeaves",
            "block.MixinBlockLilyPad",
            "block.MixinBlockLiquid",
            "block.MixinBlockOldLeaf",
            "block.MixinBlockRedstoneWire",
            "block.MixinBlockReed",
            "block.MixinBlockStem",
            "block.MixinBlockTallGrass",
            "block.MixinBlockVine",

            "client.particle.MixinEntityAuraFX",
            "client.particle.MixinEntityBubbleFX",
            "client.particle.MixinEntityDropParticleFX",
            "client.particle.MixinEntityPortalFX",
            "client.particle.MixinEntityRainFX",
            "client.particle.MixinEntityRedDustFX",
            "client.particle.MixinEntitySplashFX",
            "client.particle.MixinEntitySuspendFX",

            "client.renderer.entity.MixinRenderWolf",
            "client.renderer.entity.MixinRenderXPOrb",

            "client.renderer.tileentity.MixinTileEntitySignRenderer",

            "client.renderer.MixinEntityRenderer",
            "client.renderer.MixinItemRenderer",
            "client.renderer.MixinRenderBlocks",
            "client.renderer.MixinRenderGlobal",

            "entity.MixinEntityList",

            "item.crafting.MixinRecipesArmorDyes",

            "item.MixinItemArmor",
            "item.MixinItemBlock",
            "item.MixinItemMonsterPlacer",

            "potion.MixinPotion",
            "potion.MixinPotionHelper",

            "world.MixinWorld",
            "world.MixinWorldProvider",
            "world.MixinWorldProviderEnd",
            "world.MixinWorldProviderHell"
        ))
    ),
    MCPATCHER_FORGE_CUSTOM_ITEM_TEXTURES(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .addExcludedMod(TargetedMod.DRAGON_API)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.CustomItemTextures.enabled)
        .addClientMixins(addPrefix("mcpatcherforge.cit.",
            "client.renderer.entity.MixinRenderBiped",
            "client.renderer.entity.MixinRenderEntityLiving",
            "client.renderer.entity.MixinRenderItem",
            "client.renderer.entity.MixinRenderPlayer",
            "client.renderer.entity.MixinRenderSnowball",
            "client.renderer.MixinItemRenderer",
            "client.renderer.MixinRenderGlobal",
            "entity.MixinEntityLivingBase",
            "item.MixinItem",
            "nbt.MixinNBTTagCompound",
            "nbt.MixinNBTTagList",
            "world.MixinWorld"
        ))
    ),
    MCPATCHER_FORGE_CONNECTED_TEXTURES(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.ConnectedTextures.enabled)
        .addClientMixins("mcpatcherforge.ctm.MixinRenderBlocks")
    ),
    MCPATCHER_FORGE_EXTENDED_HD(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.ExtendedHD.enabled)
        .addClientMixins(addPrefix("mcpatcherforge.hd.",
            "MixinTextureClock",
            "MixinTextureCompass",
            "MixinTextureManager"
        ))
    ),
    MCPATCHER_FORGE_EXTENDED_HD_FONT(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> (AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.ExtendedHD.enabled && MCPatcherForgeConfig.ExtendedHD.hdFont))
        .addExcludedMod(TargetedMod.COFHCORE)
        .addClientMixins("mcpatcherforge.hd.MixinFontRenderer")
    ),
    MCPATCHER_FORGE_RANDOM_MOBS(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.RandomMobs.enabled)
        .addClientMixins(addPrefix("mcpatcherforge.mob.",
            "MixinRender",
            "MixinRenderEnderman",
            "MixinRenderFish",
            "MixinRenderLiving",
            "MixinRenderMooshroom",
            "MixinRenderSheep",
            "MixinRenderSnowMan",
            "MixinRenderSpider",
            "MixinRenderWolf",
            "MixinEntityLivingBase"
        ))
    ),
    MCPATCHER_FORGE_SKY(new MixinBuilder()
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures && MCPatcherForgeConfig.BetterSkies.enabled)
        .addClientMixins(addPrefix("mcpatcherforge.sky.",
            "MixinEffectRenderer",
            "MixinRenderGlobal"
        ))
    ),
    MCPATCHER_FORGE_CTM_OR_CC(new MixinBuilder("MCP:F Connected Textures or Custom Colors")
        .setPhase(Phase.EARLY)
        .setApplyIf(() -> AngelicaConfig.enableMCPatcherForgeFeatures
                          && (MCPatcherForgeConfig.ConnectedTextures.enabled
                          || MCPatcherForgeConfig.CustomColors.enabled))
        .addClientMixins("mcpatcherforge.ctm_cc.MixinTextureMap")
    ),
    //End from NotFine
    ;

    private final MixinBuilder builder;

    private static String[] addPrefix(String prefix, String... values) {
        final List<String> list = new ArrayList<>(values.length);
        for (String s : values) {
            list.add(prefix + s);
        }
        return list.toArray(new String[values.length]);
    }
}
