package com.gtnewhorizons.angelica.vulkan.window;

import org.apache.logging.log4j.LogManager;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.Version;
import org.lwjgl.system.Library;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VulkanBindings {

    private static final String PROPERTIES = "/META-INF/angelica-lwjgl-vulkan.properties";
    private static final String BINDINGS_VERSION_KEY = "lwjgl.bindings.version";
    private static final Pattern VERSION = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)");

    private VulkanBindings() {}

    public static @Nullable String problem() {
        try {
            return problem(load(), Library.class, Version.getVersion());
        } catch (ClassNotFoundException | LinkageError e) {
            return "the Vulkan bindings (angelica-lwjgl-vulkan) do not load: " + e;
        }
    }

    static @Nullable String problem(Class<?> bindings, Class<?> lwjgl, String runtimeVersion) {
        if (bindings.getClassLoader() != lwjgl.getClassLoader()) {
            return "the Vulkan bindings were loaded by " + bindings.getClassLoader() + ", LWJGL by " + lwjgl.getClassLoader();
        }
        final String bindingsVersion = version(bindings);
        if (bindingsVersion == null) return "the Vulkan bindings (angelica-lwjgl-vulkan) are missing or name no LWJGL version";
        final String runtime = releaseOf(runtimeVersion);
        if (runtime != null && runtime.equals(releaseOf(bindingsVersion))) return null;
        return "the game runs on LWJGL " + runtimeVersion + ", but angelica-lwjgl-vulkan is made for " + bindingsVersion + "; update lwjgl3ify or angelica-lwjgl-vulkan, whichever is older";
    }

    private static @Nullable String version(Class<?> bindings) {
        try (InputStream in = bindings.getResourceAsStream(PROPERTIES)) {
            if (in == null) return null;
            final Properties props = new Properties();
            props.load(in);
            return props.getProperty(BINDINGS_VERSION_KEY);
        } catch (IOException e) {
            LogManager.getLogger("Angelica/Vulkan").warn("Could not read {}", PROPERTIES, e);
            return null;
        }
    }

    private static @Nullable String releaseOf(String version) {
        final Matcher m = VERSION.matcher(version.trim());
        return m.find() ? Integer.parseInt(m.group(1)) + "." + Integer.parseInt(m.group(2)) + "." + Integer.parseInt(m.group(3)) : null;
    }

    private static Class<?> load() throws ClassNotFoundException {
        return Class.forName("org.lwjgl.vulkan.VK10", false, VulkanBindings.class.getClassLoader());
    }

    public static void log() throws ClassNotFoundException {
        LogManager.getLogger("Angelica/Vulkan").info("LWJGL {} matches the Vulkan bindings, from {}", Version.getVersion(), load().getResource(PROPERTIES));
    }
}
