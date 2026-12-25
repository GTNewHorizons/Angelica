package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.config.SystemProperties;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

public final class MacVulkanDriver {

    public enum Source {
        ENV,
        JAR,
        SYSTEM,
        NONE
    }

    public enum Driver {
        KOSMICKRISP("angelica-kosmickrisp",
            new Bundle("/macos/arm64/kosmickrisp/", "libvulkan.1.dylib", "libkosmickrisp_icd.json", "libvulkan_kosmickrisp.dylib"),
            new Install("/usr/local/lib/libvulkan.1.dylib", "/usr/local/share/vulkan/icd.d/libkosmickrisp_icd.json", "/usr/local/lib/libvulkan_kosmickrisp.dylib")),
        MOLTENVK("angelica-moltenvk",
            new Bundle("/macos/" + ARCH + "/org/lwjgl/vulkan/", "libMoltenVK.dylib", null),
            new Install("/opt/homebrew/lib/libMoltenVK.dylib", null),
            new Install("/usr/local/lib/libMoltenVK.dylib", null));

        public final String jarName;
        final Bundle bundle;
        private final Install[] installs;

        Driver(String jarName, Bundle bundle, Install... installs) {
            this.jarName = jarName;
            this.bundle = bundle;
            this.installs = installs;
        }

        Install installed() {
            for (final Install install : installs) {
                if (install.exists()) return install;
            }
            return null;
        }
    }

    record Bundle(String prefix, String library, String icd, String... others) {
        List<String> files() {
            final List<String> files = new ArrayList<>(others.length + 2);
            files.add(library);
            files.addAll(Arrays.asList(others));
            if (icd != null) files.add(icd);
            return files;
        }
    }

    record Install(String library, String icd, String... others) {
        boolean exists() {
            if (!new File(library).isFile() || (icd != null && !new File(icd).isFile())) return false;
            for (final String other : others) {
                if (!new File(other).isFile()) return false;
            }
            return true;
        }
    }

    public record Located(Driver driver, Source source, String library, String icd) {}

    public static final String ENV_VULKAN_LIBRARY = "SDL_VULKAN_LIBRARY";
    public static final Located NONE = new Located(null, Source.NONE, null, null);

    private static final Logger LOGGER = LogManager.getLogger("Angelica/MacVulkan");
    private static final String ARCH = archName(System.getProperty("os.arch", ""));
    private static final boolean KOSMICKRISP_SUPPORTED = kosmicKrispSupported(ARCH, System.getProperty("os.version", ""));

    private static Located selected;
    private static Located located;

    private MacVulkanDriver() {}

    public static synchronized Located selected() {
        if (located != null) return located;
        if (selected == null) {
            final List<Located> candidates = candidates();
            selected = candidates.isEmpty() ? NONE : candidates.get(0);
        }
        return selected;
    }

    public static synchronized Located locate() {
        if (located == null) {
            if (BackendOptions.configMacVulkanDriver() == Driver.KOSMICKRISP && !KOSMICKRISP_SUPPORTED) {
                LOGGER.info("Vulkan driver: KosmicKrisp needs macOS 26+ on Apple Silicon, choosing automatically");
            }
            located = firstResolved(candidates(), new File(SystemProperties.MAC_VULKAN_DIR), d -> d.bundle);
        }
        return located;
    }

    public static boolean kosmicKrispSupported() {
        return KOSMICKRISP_SUPPORTED;
    }

    public static String icdToExport(Located vk) {
        return icdToExport(vk, System.getenv("VK_DRIVER_FILES"), System.getenv("VK_ICD_FILENAMES"));
    }

    static String icdToExport(Located vk, String driverFiles, String icdFilenames) {
        return isEmpty(driverFiles) && isEmpty(icdFilenames) ? vk.icd() : null;
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static List<Located> candidates() {
        final boolean macos = System.getProperty("os.name", "").toLowerCase().contains("mac");
        return candidates(macos, System.getenv(ENV_VULKAN_LIBRARY), BackendOptions.configMacVulkanDriver(), KOSMICKRISP_SUPPORTED,
            d -> MacVulkanDriver.class.getResource(d.bundle.prefix() + d.bundle.library()) != null, Driver::installed);
    }

    static String archName(String osArch) {
        final String arch = osArch.toLowerCase();
        return arch.contains("aarch64") || arch.contains("arm64") ? "arm64" : "x64";
    }

    static boolean kosmicKrispSupported(String arch, String osVersion) {
        final int dot = osVersion.indexOf('.');
        final int major;
        try {
            major = Integer.parseInt(dot < 0 ? osVersion : osVersion.substring(0, dot));
        } catch (NumberFormatException e) {
            return false;
        }
        // JDKs built against a pre-26 SDK report macOS 26 as 16.x.
        return "arm64".equals(arch) && (major >= 26 || major == 16);
    }

    static List<Located> candidates(boolean macos, String env, Driver choice, boolean kosmicKrispSupported, Predicate<Driver> bundled, Function<Driver, Install> installed) {
        final List<Located> candidates = new ArrayList<>(4);
        if (!macos) return candidates;
        if (env != null && !env.isEmpty()) {
            candidates.add(new Located(null, Source.ENV, env, null));
            return candidates;
        }
        final Driver effective = choice == Driver.KOSMICKRISP && !kosmicKrispSupported ? null : choice;
        for (final Driver driver : Driver.values()) {
            if (effective != null && driver != effective) continue;
            if (driver == Driver.KOSMICKRISP && !kosmicKrispSupported) continue;
            if (bundled.test(driver)) candidates.add(new Located(driver, Source.JAR, null, null));
            final Install install = installed.apply(driver);
            if (install != null) candidates.add(new Located(driver, Source.SYSTEM, install.library(), install.icd()));
        }
        return candidates;
    }

    static Located firstResolved(List<Located> candidates, File dir, Function<Driver, Bundle> bundleOf) {
        for (final Located candidate : candidates) {
            final Located resolved = resolve(candidate, candidate.source() == Source.JAR ? bundleOf.apply(candidate.driver()) : null, dir);
            if (resolved != null) return resolved;
        }
        return NONE;
    }

    static Located resolve(Located candidate, Bundle bundle, File dir) {
        if (candidate.source() != Source.JAR) return candidate;
        for (final String name : bundle.files()) {
            if (!extract(bundle.prefix() + name, new File(dir, name))) return null;
        }
        final String icd = bundle.icd() == null ? null : new File(dir, bundle.icd()).getAbsolutePath();
        return new Located(candidate.driver(), Source.JAR, new File(dir, bundle.library()).getAbsolutePath(), icd);
    }

    private static boolean extract(String resource, File target) {
        try {
            NativeExtract.extractIfChanged(MacVulkanDriver.class, resource, target);
            return true;
        } catch (IOException e) {
            LOGGER.warn("Vulkan driver: failed extracting to {}: {}", target, e.toString());
            return false;
        }
    }
}
