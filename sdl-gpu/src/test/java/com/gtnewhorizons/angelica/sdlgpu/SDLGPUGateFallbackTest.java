package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestPaths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SDLGPUGateFallbackTest {

    private static final String SERVICE = SystemProperties.KEY_CELERITAS_LWJGL_SERVICE;

    @TempDir
    static Path fakes;

    @TempDir
    Path dir;

    private Class<?> gate;
    private Class<?> service;
    private Class<?> display;
    private Object guard;

    private static final class GameLoader extends ClassLoader {
        GameLoader() {
            super(SDLGPUGateFallbackTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            final boolean fake = name.startsWith("org.lwjglx.") || name.startsWith("me.eigenraven.");
            if (!fake && !name.startsWith("com.gtnewhorizons.angelica.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                final Class<?> loaded = findLoadedClass(name);
                if (loaded != null) return loaded;
                final String file = name.replace('.', '/') + ".class";
                try (InputStream in = fake ? Files.newInputStream(fakes.resolve(file)) : getParent().getResourceAsStream(file)) {
                    if (in == null) throw new ClassNotFoundException(name);
                    final byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }
    }

    private static void compileFakes() throws IOException {
        final List<String> arguments = new ArrayList<>(List.of("-d", fakes.toString()));
        for (String root : List.of("org/lwjglx", "me/eigenraven")) {
            try (Stream<Path> files = Files.walk(TestPaths.resolve("gpu-common/src/test/java/" + root))) {
                files.filter(f -> f.toString().endsWith(".java")).forEach(f -> arguments.add(f.toString()));
            }
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(new String[0])));
    }

    @BeforeEach
    void start() throws Exception {
        if (!Files.exists(fakes.resolve("org"))) compileFakes();
        final ClassLoader game = new GameLoader();
        gate = game.loadClass(SDLGPUGate.class.getName());
        service = game.loadClass(SDLGPULWJGLService.class.getName());
        display = game.loadClass("org.lwjglx.opengl.Display");
        guard = Reflect.getStatic(game.loadClass("com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard"), "SDL_GPU");
        Reflect.invoke(guard, "beginUntilVerified", new Class<?>[] {File.class, boolean.class, boolean.class, int.class, String.class}, dir.toFile(), true, false, 1, "");
        Reflect.invoke(guard, "arm", new Class<?>[0]);
        Reflect.setStatic(gate, "deviceReady", true);
        assertNull(System.getProperty(SERVICE));
    }

    @AfterEach
    void unbind() {
        System.clearProperty(SERVICE);
    }

    private Object createDisplay() throws ReflectiveOperationException {
        return gate.getMethod("createSDLGPUDisplay", Object.class, Object.class).invoke(null, null, null);
    }

    private void fallBack() throws ReflectiveOperationException {
        gate.getMethod("fallBackToGL").invoke(null);
    }

    private boolean counted() {
        return Files.exists(dir.resolve("sdlgpu-starting"));
    }

    @Test
    void aClaimThatFailsDoesNotCountAndLeavesNoServiceBehind() throws Exception {
        assertEquals(false, createDisplay());
        Reflect.invokeStatic(service, "bind", new Class<?>[0]);
        assertNotNull(System.getProperty(SERVICE));
        assertTrue(counted());

        fallBack();
        assertFalse(counted());
        assertNull(System.getProperty(SERVICE));
    }

    @Test
    void aProbeStuckInTheDriverCounts() throws Exception {
        final Object device = gate.getMethod("device").invoke(null);
        Reflect.set(device, "storageLimitProbe", new CompletableFuture<Long>());
        Reflect.set(device, "storageLimitDeadline", System.nanoTime());

        fallBack();
        Reflect.invoke(guard, "disarm", new Class<?>[0]);
        assertTrue(counted());
    }

    @Test
    void aWindowThatWasThereBeforeIsNotTaken() throws Exception {
        Reflect.setStatic(display, "created", true);
        assertEquals(false, createDisplay());
    }
}
