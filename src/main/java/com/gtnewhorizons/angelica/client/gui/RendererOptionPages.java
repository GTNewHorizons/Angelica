package com.gtnewhorizons.angelica.client.gui;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.config.GLVersionChoice;
import com.gtnewhorizons.angelica.config.MacVulkanDriverChoice;
import com.gtnewhorizons.angelica.config.RenderBackendChoice;
import com.gtnewhorizons.angelica.config.SdlGpuDriver;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.vulkan.VulkanGate;
import me.flashyreese.mods.reeses_sodium_options.client.gui.ReeseSodiumVideoOptionsScreen;
import me.jellysquid.mods.sodium.client.gui.options.ActionOption;
import me.jellysquid.mods.sodium.client.gui.options.Option;
import me.jellysquid.mods.sodium.client.gui.options.OptionFlag;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpl;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import me.jellysquid.mods.sodium.client.gui.options.control.CyclingControl;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.AngelicaOptionsStorage;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

public class RendererOptionPages {

    private static final AngelicaOptionsStorage angelicaOpts = new AngelicaOptionsStorage();

    public static OptionPage renderer(Option<?> precisePosition) {
        final Util.EnumOS os = Util.getOSType();
        final boolean sdlAvailable = SDLGPUGate.isSDLGPUAvailable();
        final boolean vulkanAvailable = VulkanGate.isAvailable();
        final BackendOptions.Choice shown = shownBackend();
        final RenderBackendChoice[] backends = offeredBackends(sdlAvailable, vulkanAvailable, SystemProperties.VULKAN_OVERRIDE, shown);
        final boolean offersVulkan = Arrays.asList(backends).contains(RenderBackendChoice.VULKAN);
        final String vulkanProblem = sdlAvailable || offersVulkan ? VulkanGate.problem() : null;
        final String backendFlag = lockingFlag(SystemProperties.SDL_GPU_OVERRIDE, SystemProperties.VULKAN_OVERRIDE, AngelicaConfig.backend());
        final SdlGpuDriver[] drivers = allowedDrivers(os);
        final GLVersionChoice[] glVersions = allowedGlVersions(glVersionCeiling(os));
        final String active = activeLabel();

        final OptionGroup.Builder status = OptionGroup.createBuilder()
            .add(ActionOption.label(I18n.format("options.angelica.renderer.status"), I18n.format("options.angelica.renderer.status.tooltip"), statusLabel()))
            .add(ActionOption.label(I18n.format("options.angelica.renderer.active"), I18n.format("options.angelica.renderer.active.tooltip"), () -> active));
        final MacVulkanDriver.Located macVulkan = os == Util.EnumOS.OSX ? MacVulkanDriver.selected() : null;
        if (macVulkan != null) {
            final String found = macVulkanLabel(macVulkan);
            status.add(ActionOption.label(I18n.format("options.angelica.renderer.macvulkan"), I18n.format("options.angelica.renderer.macvulkan.tooltip"), () -> found));
        }

        final OptionGroup.Builder settings = OptionGroup.createBuilder()
                .add(OptionImpl.createBuilder(RenderBackendChoice.class, angelicaOpts)
                        .setName(I18n.format("options.angelica.renderer.backend"))
                        .setTooltip(overrideTooltip(backendTooltip(sdlAvailable, offersVulkan, vulkanProblem), backendFlag, backendFlag != null))
                        .setControl(o -> new CyclingControl<>(o, RenderBackendChoice.class, backends))
                        .setBinding((opts, value) -> AngelicaConfig.renderBackend = value, opts -> RenderBackendChoice.valueOf(shownBackend().name()))
                        .setEnabled(backendFlag == null)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .build())
                .add(OptionImpl.createBuilder(SdlGpuDriver.class, angelicaOpts)
                        .setName(I18n.format("options.angelica.renderer.driver"))
                        .setTooltip(overrideTooltip(driverTooltip(os), SystemProperties.KEY_SDL_GPU_DRIVER, SystemProperties.SDL_GPU_DRIVER_OVERRIDE != null))
                        .setControl(o -> new CyclingControl<>(o, SdlGpuDriver.class, drivers))
                        .setBinding((opts, value) -> AngelicaConfig.sdlGpuDriver = value, opts -> shownDriver())
                        .setEnabled(SystemProperties.SDL_GPU_DRIVER_OVERRIDE == null)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .build());
        if (macVulkan != null) {
            final boolean envOverride = macVulkan.source() == MacVulkanDriver.Source.ENV;
            final MacVulkanDriverChoice[] macVulkanChoices = MacVulkanDriver.kosmicKrispSupported()
                ? MacVulkanDriverChoice.values()
                : new MacVulkanDriverChoice[] { MacVulkanDriverChoice.AUTO, MacVulkanDriverChoice.MOLTENVK };
            settings.add(OptionImpl.createBuilder(MacVulkanDriverChoice.class, angelicaOpts)
                        .setName(I18n.format("options.angelica.renderer.macvulkan.choice"))
                        .setTooltip(overrideTooltip(I18n.format("options.angelica.renderer.macvulkan.choice.tooltip"), MacVulkanDriver.ENV_VULKAN_LIBRARY, envOverride))
                        .setControl(o -> new CyclingControl<>(o, MacVulkanDriverChoice.class, macVulkanChoices))
                        .setBinding((opts, value) -> AngelicaConfig.macVulkanDriver = value, opts -> shownMacVulkanDriver())
                        .setEnabled(!envOverride)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .build());
            if (offersVulkan) {
                settings.add(OptionImpl.createBuilder(boolean.class, angelicaOpts)
                        .setName(I18n.format("options.angelica.renderer.metalpresenter"))
                        .setTooltip(I18n.format("options.angelica.renderer.metalpresenter.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> AngelicaConfig.metalPresenter = value, opts -> AngelicaConfig.metalPresenter)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .build());
            }
        }
        if (sdlAvailable || offersVulkan) {
            settings.add(OptionImpl.createBuilder(boolean.class, angelicaOpts)
                        .setName(I18n.format("options.angelica.renderer.asyncShaderCompilation"))
                        .setTooltip(I18n.format("options.angelica.renderer.asyncShaderCompilation.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> AngelicaConfig.asyncShaderCompilation = value, opts -> AngelicaConfig.asyncShaderCompilation)
                        .build());
        }
        settings.add(OptionImpl.createBuilder(GLVersionChoice.class, angelicaOpts)
                        .setName(I18n.format("options.angelica.renderer.glVersion"))
                        .setTooltip(I18n.format("options.angelica.renderer.glVersion.tooltip"))
                        .setControl(o -> new CyclingControl<>(o, GLVersionChoice.class, glVersions, glVersionNames()))
                        .setBinding((opts, value) -> AngelicaConfig.glVersion = value.version(), opts -> GLVersionChoice.of(AngelicaConfig.glVersion, GLVersionChoice.GL46.version()))
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .build());
        settings.add(precisePosition);

        return new OptionPage(I18n.format("options.angelica.renderer.page"), ImmutableList.of(settings.build(), status.build()));
    }

    private static String macVulkanLabel(MacVulkanDriver.Located vk) {
        final String source = I18n.format("options.angelica.renderer.macvulkan." + vk.source().name().toLowerCase(Locale.ROOT), vk.driver() == null ? "" : vk.driver().jarName);
        return vk.driver() == null ? source : I18n.format("options.angelica.renderer.macvulkan.found", I18n.format(MacVulkanDriverChoice.of(vk.driver()).getKey()), source);
    }

    private static MacVulkanDriverChoice shownMacVulkanDriver() {
        final MacVulkanDriverChoice configured = MacVulkanDriverChoice.of(AngelicaConfig.macVulkanDriver());
        return configured == MacVulkanDriverChoice.KOSMICKRISP && !MacVulkanDriver.kosmicKrispSupported() ? MacVulkanDriverChoice.AUTO : configured;
    }

    public static OptionPage withLink(OptionPage general, ReeseSodiumVideoOptionsScreen gui) {
        final String rendererPage = I18n.format("options.angelica.renderer.page");
        final String active = activeLabel();
        return new OptionPage(general.getName(), ImmutableList.<OptionGroup>builder()
            .add(OptionGroup.createBuilder()
                .add(new ActionOption(I18n.format("options.angelica.renderer.link"), I18n.format("options.angelica.renderer.link.tooltip"),
                        () -> active, () -> gui.showPage(rendererPage), () -> true))
                .build())
            .addAll(general.getGroups())
            .build());
    }

    private static BackendOptions.Choice shownBackend() {
        return shownBackend(SystemProperties.SDL_GPU_OVERRIDE, SystemProperties.VULKAN_OVERRIDE, AngelicaConfig.backend());
    }

    static BackendOptions.Choice shownBackend(Boolean sdlGpuFlag, Boolean vulkanFlag, BackendOptions.Choice config) {
        if (BackendOptions.vulkanRequested(vulkanFlag, config)) return BackendOptions.Choice.VULKAN;
        return BackendOptions.sdlGpuRequested(sdlGpuFlag, vulkanFlag, config) ? BackendOptions.Choice.SDL_GPU : BackendOptions.Choice.OPENGL;
    }

    static String lockingFlag(Boolean sdlGpuFlag, Boolean vulkanFlag, BackendOptions.Choice config) {
        if (BackendOptions.vulkanRequested(vulkanFlag, config)) return vulkanFlag != null ? SystemProperties.KEY_USE_VULKAN : null;
        return sdlGpuFlag != null ? SystemProperties.KEY_USE_SDL_GPU : null;
    }

    static String statusKey(BackendOptions.Choice shown, String resetKey, boolean vulkanRuns, boolean sdlGpuRuns, boolean backendForced, boolean driverForced) {
        if (resetKey != null && shown == BackendOptions.Choice.OPENGL) return resetKey;
        final String failed = failureKey(shown, vulkanRuns, sdlGpuRuns);
        if (failed != null) return failed;
        final boolean driverCounts = driverForced && shown != BackendOptions.Choice.VULKAN;
        return backendForced || driverCounts ? "options.angelica.renderer.status.forced" : "options.angelica.renderer.status.active";
    }

    static RenderBackendChoice[] offeredBackends(boolean sdlAvailable, boolean vulkanAvailable, Boolean vulkanFlag, BackendOptions.Choice shown) {
        final List<RenderBackendChoice> offered = new ArrayList<>(3);
        offered.add(RenderBackendChoice.OPENGL);
        if (sdlAvailable) offered.add(RenderBackendChoice.SDL_GPU);
        if (!Boolean.FALSE.equals(vulkanFlag) && (vulkanAvailable || shown == BackendOptions.Choice.VULKAN)) offered.add(RenderBackendChoice.VULKAN);
        return offered.toArray(new RenderBackendChoice[0]);
    }

    static String failureKey(BackendOptions.Choice chosen, boolean vulkanRuns, boolean sdlGpuRuns) {
        return switch (chosen) {
            case VULKAN -> vulkanRuns ? null : "options.angelica.renderer.status.failed.vulkan";
            case SDL_GPU -> sdlGpuRuns ? null : "options.angelica.renderer.status.failed";
            case OPENGL -> null;
        };
    }

    private static SdlGpuDriver shownDriver() {
        final SdlGpuDriver forced = SystemProperties.SDL_GPU_DRIVER_OVERRIDE != null ? SdlGpuDriver.fromSdlName(SystemProperties.SDL_GPU_DRIVER_OVERRIDE) : null;
        if (forced != null) return forced;
        return AngelicaConfig.sdlGpuDriver != null ? AngelicaConfig.sdlGpuDriver : SdlGpuDriver.AUTO;
    }

    static SdlGpuDriver[] allowedDrivers(Util.EnumOS os) {
        return switch (os) {
            case OSX -> new SdlGpuDriver[] { SdlGpuDriver.AUTO, SdlGpuDriver.METAL, SdlGpuDriver.VULKAN };
            case WINDOWS -> new SdlGpuDriver[] { SdlGpuDriver.AUTO, SdlGpuDriver.VULKAN, SdlGpuDriver.D3D12 };
            default -> new SdlGpuDriver[] { SdlGpuDriver.AUTO, SdlGpuDriver.VULKAN };
        };
    }

    private static int glVersionCeiling(Util.EnumOS os) {
        final int platformMax = os == Util.EnumOS.OSX ? 41 : 46;
        final int pinned = AngelicaConfig.pinnedGLVersion;
        return pinned >= 33 && pinned < platformMax ? pinned : platformMax;
    }

    static GLVersionChoice[] allowedGlVersions(int ceiling) {
        final List<GLVersionChoice> allowed = new ArrayList<>();
        for (final GLVersionChoice choice : GLVersionChoice.values()) {
            if (choice.version() <= ceiling) allowed.add(choice);
        }
        return allowed.toArray(new GLVersionChoice[0]);
    }

    private static String[] glVersionNames() {
        final GLVersionChoice[] universe = GLVersionChoice.values();
        final String[] names = new String[universe.length];
        for (int i = 0; i < universe.length; i++) {
            names[i] = universe[i] == GLVersionChoice.AUTO ? I18n.format("options.angelica.renderer.glVersion.auto") : universe[i].label();
        }
        return names;
    }

    private static String backendTooltip(boolean sdlAvailable, boolean offersVulkan, String vulkanProblem) {
        final String warning = I18n.format(offersVulkan ? "options.angelica.renderer.backend.experimental.vulkan" : "options.angelica.renderer.backend.experimental");
        String tooltip = EnumChatFormatting.RED + warning + EnumChatFormatting.RESET + " " + I18n.format("options.angelica.renderer.backend.tooltip");
        if (offersVulkan) tooltip += " " + I18n.format("options.angelica.renderer.backend.tooltip.vulkan");
        if (!sdlAvailable) tooltip += " " + I18n.format("options.angelica.renderer.backend.unavailable", SDLGPUGate.missingRequirement());
        if (vulkanProblem != null) tooltip += " " + I18n.format("options.angelica.renderer.backend.unavailable.vulkan", vulkanProblem);
        return tooltip;
    }

    private static String driverTooltip(Util.EnumOS os) {
        final String base = I18n.format("options.angelica.renderer.driver.tooltip");
        return switch (os) {
            case OSX -> base + " " + I18n.format("options.angelica.renderer.driver.tooltip.macos");
            case WINDOWS -> base + " " + I18n.format("options.angelica.renderer.driver.tooltip.windows") + " " + EnumChatFormatting.RED + I18n.format("options.angelica.renderer.driver.tooltip.d3d12") + EnumChatFormatting.RESET;
            default -> base + " " + I18n.format("options.angelica.renderer.driver.tooltip.other");
        };
    }

    private static String resetKey() {
        if (BackendStartGuard.VULKAN.tripped()) return "options.angelica.renderer.status.reset.vulkan";
        return BackendStartGuard.SDL_GPU.tripped() ? "options.angelica.renderer.status.reset" : null;
    }

    private static Supplier<String> statusLabel() {
        final String restartLabel = I18n.format("options.angelica.status.restart");
        final String settledLabel = I18n.format(statusKey(
            shownBackend(SystemProperties.SDL_GPU_OVERRIDE, SystemProperties.VULKAN_OVERRIDE, BackendOptions.configBackend()),
            resetKey(), VulkanGate.isActive(), SDLGPUGate.isActive(),
            lockingFlag(SystemProperties.SDL_GPU_OVERRIDE, SystemProperties.VULKAN_OVERRIDE, BackendOptions.configBackend()) != null,
            SystemProperties.SDL_GPU_DRIVER_OVERRIDE != null));
        return () -> {
            if (AngelicaConfig.backend() != BackendOptions.configBackend()
                || !AngelicaConfig.sdlGpuDriverName().equals(BackendOptions.configDriver())
                || AngelicaConfig.glVersion != BackendOptions.configGlVersion()
                || AngelicaConfig.macVulkanDriver() != BackendOptions.configMacVulkanDriver()
                || AngelicaConfig.metalPresenter != BackendOptions.metalPresenter()
                || AngelicaConfig.precisePosition != BackendOptions.precisePosition()) {
                return restartLabel;
            }
            return settledLabel;
        };
    }

    private static String activeLabel() {
        final String name = GLStateManager.getRenderBackendName();
        return RenderSystem.isOpenGL() ? name + " " + RenderSystem.getGlMajor() + "." + RenderSystem.getGlMinor() : name;
    }

    static String overrideTooltip(String base, String flag, boolean overridden) {
        return overridden ? base + " " + I18n.format("options.angelica.overriddenBy", flag) : base;
    }
}
