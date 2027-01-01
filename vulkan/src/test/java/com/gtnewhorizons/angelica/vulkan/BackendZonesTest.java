package com.gtnewhorizons.angelica.vulkan;

import com.gtnewhorizons.angelica.glsm.backend.MainThreadPump;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.gpu.display.WindowTakeover;
import com.gtnewhorizons.angelica.vulkan.frame.Submitter;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendZonesTest {

    private static final String TRACY = Type.getInternalName(Tracy.class);

    private static List<String> zones(Class<?> in, String below) throws IOException, URISyntaxException {
        final Path location = Path.of(in.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (Files.isDirectory(location)) return zones(location.resolve(below));
        try (FileSystem jar = FileSystems.newFileSystem(location)) {
            return zones(jar.getPath(below));
        }
    }

    private static List<String> zones(Path classes) throws IOException {
        final List<String> calls = new ArrayList<>();
        try (Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                final ClassNode node = new ClassNode();
                new ClassReader(Files.readAllBytes(file)).accept(node, ClassReader.SKIP_DEBUG);
                for (MethodNode method : node.methods) {
                    for (AbstractInsnNode insn : method.instructions) {
                        if (insn instanceof MethodInsnNode call && call.owner.equals(TRACY) && call.name.startsWith("begin")) {
                            calls.add(call.name + " in " + node.name + "." + method.name);
                        }
                    }
                }
            }
        }
        return calls;
    }

    @Test
    void theOnlyGpuZoneIsAroundTheCommandsOfMods() throws IOException, URISyntaxException {
        final List<String> calls = zones(Submitter.class, "com");
        calls.addAll(zones(MainThreadPump.class, Type.getInternalName(MainThreadPump.class).replace("/MainThreadPump", "")));
        calls.addAll(zones(WindowTakeover.class, "com"));
        for (String seen : List.of("frame/Submitter", "backend/MainThreadPump")) {
            assertTrue(calls.stream().anyMatch(c -> c.contains(seen)), "the scan does not see " + seen + ": " + calls);
        }
        assertEquals(List.of("beginZone in com/gtnewhorizons/angelica/vulkan/gl/VulkanNativeAccess.record"), calls.stream().filter(c -> !c.startsWith("beginCpuZone ")).toList());
    }
}
