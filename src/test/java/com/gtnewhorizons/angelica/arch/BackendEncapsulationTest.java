package com.gtnewhorizons.angelica.arch;

import com.gtnewhorizons.angelica.arch.ArchScan.Access;
import com.gtnewhorizons.angelica.arch.ArchScan.ClassConstant;
import com.gtnewhorizons.angelica.arch.ArchScan.Dir;
import com.gtnewhorizons.angelica.arch.ArchScan.ScannedClass;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendEncapsulationTest {

    enum Backend {
        SDL_GPU(Dir.SDL_GPU, "com.gtnewhorizons.angelica.sdlgpu.", "SDLGPUGate"),
        VULKAN(Dir.VULKAN, "com.gtnewhorizons.angelica.vulkan.", "VulkanGate");

        final Dir dir;
        final String root;
        final String gate;

        Backend(Dir dir, String root, String gate) {
            this.dir = dir;
            this.root = root;
            this.gate = root + gate;
        }

        boolean isBehindTheGate(String name) {
            return name.startsWith(root) && !gate.equals(name);
        }
    }

    private static final Dir[] OUTSIDE = { Dir.MAIN, Dir.MIXIN, Dir.GLSM };

    private static final String SPIRV_ROOT = "com.gtnewhorizons.angelica.spirv.";
    private static final String GPU_COMMON_ROOT = "com.gtnewhorizons.angelica.gpu.";

    private static final String LWJGL3_AWARE = "me.eigenraven.lwjgl3ify.api.Lwjgl3Aware";

    @ParameterizedTest
    @EnumSource(Backend.class)
    void aBackendIsReachedOnlyThroughItsGate(Backend backend) {
        assertNoReferences(backend.gate + " is the only class of its module safe to load without LWJGL3", backend::isBehindTheGate, OUTSIDE);
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void theBackendsDoNotKnowEachOther(Backend backend) {
        for (Backend other : Backend.values()) {
            if (other != backend) assertNoReferences("the backends meet only in the root project", name -> name.startsWith(other.root), backend.dir);
        }
    }

    @Test
    void spirvShaderIsNotReachedFromMainMixinOrGlsm() {
        assertNoReferences("main, mixin and glsm load on an LWJGL2 launch, where :spirv-shader cannot", name -> name.startsWith(SPIRV_ROOT), OUTSIDE);
    }

    @Test
    void gpuCommonIsNotReachedFromMainMixinOrGlsm() {
        assertNoReferences("main, mixin and glsm load on an LWJGL2 launch, where :gpu-common cannot", name -> name.startsWith(GPU_COMMON_ROOT), OUTSIDE);
    }

    @Test
    void noLwjgl3OnlyTypesOutsideTheBackends() {
        assertNoReferences("main, mixin and glsm all load on an LWJGL2 launch, where these types are absent", BackendEncapsulationTest::isLwjgl3OnlyType, OUTSIDE);
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void gateStaticInitIsLwjgl3Free(Backend backend) {
        final ScannedClass gate = ArchScan.get(backend.gate);
        assertTrue(gate.methods().stream().anyMatch(m -> m.name().equals("<clinit>")), backend.gate + " has no static initializer to check; the scan path is likely wrong");

        final List<String> violations = new ArrayList<>();
        for (Access access : gate.accesses()) {
            if (isStaticInit(access.method()) && isLwjgl3(access.owner())) violations.add("  " + access.target());
        }
        for (ClassConstant constant : gate.classConstants()) {
            if (isStaticInit(constant.method()) && isLwjgl3(constant.type())) violations.add("  " + constant.type() + ".class");
        }
        assertTrue(violations.isEmpty(), backend.gate + " static init resolves LWJGL3 types:\n" + String.join("\n", violations));
    }

    private static void assertNoReferences(String reason, Predicate<String> forbidden, Dir... origins) {
        final List<String> violations = new ArrayList<>();
        for (ScannedClass origin : ArchScan.in(origins)) {
            for (String reference : origin.references()) {
                if (forbidden.test(reference)) violations.add("  " + origin.name() + " -> " + reference);
            }
        }
        Collections.sort(violations);
        assertTrue(violations.isEmpty(), reason + ":\n" + String.join("\n", violations));
    }

    private static boolean isLwjgl3OnlyType(String name) {
        if (LWJGL3_AWARE.equals(name)) return false;
        return name.startsWith("org.lwjglx.") || name.startsWith("me.eigenraven.lwjgl3ify.") || name.startsWith("org.lwjgl.sdl.")
            || name.startsWith("org.lwjgl.vulkan.") || name.startsWith("org.lwjgl.util.vma.");
    }

    private static boolean isLwjgl3(String name) {
        return isLwjgl3OnlyType(name) || name.startsWith("org.lwjgl.");
    }

    private static boolean isStaticInit(String method) {
        return method.startsWith("<clinit>") || method.startsWith("lambda$static$");
    }
}
