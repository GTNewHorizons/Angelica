package com.gtnewhorizons.angelica.vulkan.window;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VulkanBindingsTest {

    static final class Bindings {}

    static final class Lwjgl {}

    @TempDir Path jar;

    private void version(String version) throws IOException {
        Files.createDirectories(jar.resolve("META-INF"));
        Files.writeString(jar.resolve("META-INF/angelica-lwjgl-vulkan.properties"), "lwjgl.bindings.version=" + version + "\n");
    }

    private Class<?> load(Class<?> type) throws Exception {
        final URL classes = getClass().getProtectionDomain().getCodeSource().getLocation();
        return new URLClassLoader(new URL[] {jar.toUri().toURL(), classes}, null).loadClass(type.getName());
    }

    private String problemOnOneLoader(String version, String runtime) throws Exception {
        version(version);
        final Class<?> bindings = load(Bindings.class);
        return VulkanBindings.problem(bindings, bindings.getClassLoader().loadClass(Lwjgl.class.getName()), runtime);
    }

    @Test
    void theSameReleaseFits() throws Exception {
        assertNull(problemOnOneLoader("3.4.3", "3.4.3+7"));
    }

    @Test
    void anotherReleaseIsRefusedAndTheReasonNamesBoth() throws Exception {
        assertEquals("the game runs on LWJGL 3.4.3, but angelica-lwjgl-vulkan is made for 3.0.0; update lwjgl3ify or angelica-lwjgl-vulkan, whichever is older", problemOnOneLoader("3.0.0", "3.4.3"));
    }

    @Test
    void bindingsThatDoNotLoadAreRefused() throws Exception {
        final ClassLoader withoutVulkan = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("org.lwjgl.vulkan.") || name.equals(VulkanBindings.class.getName())) throw new ClassNotFoundException(name);
                return super.loadClass(name, resolve);
            }
        };
        final URL classes = VulkanBindings.class.getProtectionDomain().getCodeSource().getLocation();
        final Object problem = new URLClassLoader(new URL[] {classes}, withoutVulkan).loadClass(VulkanBindings.class.getName()).getMethod("problem").invoke(null);
        assertEquals("the Vulkan bindings (angelica-lwjgl-vulkan) do not load: java.lang.ClassNotFoundException: org.lwjgl.vulkan.VK10", problem);
    }

    @Test
    void bindingsOnAnotherLoaderAreRefused() throws Exception {
        version("3.4.3");
        final String problem = VulkanBindings.problem(load(Bindings.class), Lwjgl.class, "3.4.3");
        assertTrue(problem.startsWith("the Vulkan bindings were loaded by "), problem);
    }

    @Test
    void bindingsWithoutAVersionAreRefused() {
        assertEquals("the Vulkan bindings (angelica-lwjgl-vulkan) are missing or name no LWJGL version", VulkanBindings.problem());
    }
}
