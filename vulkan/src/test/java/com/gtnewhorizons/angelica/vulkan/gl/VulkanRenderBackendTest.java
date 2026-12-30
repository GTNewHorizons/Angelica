package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VulkanRenderBackendTest {

    private static final Set<String> BASE_IS_RIGHT = Set.of(
        "applyHonored()Z",
        "abandonTextureStaging(Lcom/gtnewhorizons/angelica/glsm/texture/TextureStaging;)V",
        "beginComputeDispatchBatch()V",
        "beginTextureStaging(IIIII)Lcom/gtnewhorizons/angelica/glsm/texture/TextureStaging;",
        "beginVoxelizationBatch(I)J",
        "commitTextureStaging(Lcom/gtnewhorizons/angelica/glsm/texture/TextureStaging;)Z",
        "endComputeDispatchBatch()V",
        "endVoxelizationBatch(J)V",
        "getProgramBinary(ILjava/nio/IntBuffer;Ljava/nio/IntBuffer;Ljava/nio/ByteBuffer;)V",
        "getProgramInfoLog(I)Ljava/lang/String;",
        "getShaderInfoLog(I)Ljava/lang/String;",
        "getTransferDebugInfo()Ljava/lang/String;",
        "getVertexAttribIiv(IILjava/nio/IntBuffer;)V",
        "getVertexAttribIuiv(IILjava/nio/IntBuffer;)V",
        "getVertexAttribPointer(II)J",
        "getVertexAttribdv(IILjava/nio/DoubleBuffer;)V",
        "getVertexAttribfv(IILjava/nio/FloatBuffer;)V",
        "getVertexAttribi(II)I",
        "getVertexAttribiv(IILjava/nio/IntBuffer;)V",
        "multiDrawArraysIndirectCount(IJJII)V",
        "multiDrawElementsIndirectCount(IIJJII)V",
        "programBinary(IILjava/nio/ByteBuffer;)V",
        "onPostWindowCreate(J)V",
        "onPreSwapchainInvalidatingChange(Ljava/lang/Object;)V",
        "programParameteri(III)V",
        "setVertexWriteReplay(ILcom/gtnewhorizons/angelica/glsm/backend/VertexWriteReplaySetup;)V",
        "specializeShader(ILjava/lang/CharSequence;Ljava/nio/IntBuffer;Ljava/nio/IntBuffer;)V",
        "supportsProgramBinary()Z",
        "trimTextureStaging()V",
        "uniformWords(IILjava/nio/IntBuffer;)V",
        "updateDisplayFromWorkerThread(Z)V",
        "useCompilerThreads(I)Z",
        "voxelizeRegion(JZFFFIII)V");

    private static final Pattern ALLOWED_AFTER_SHUTDOWN = Pattern.compile("delete.*|bind(?!AttribLocation|FragDataLocation).*|unmapBuffer|useProgram|flush|finish|handleMakeCurrent|handleReleaseContext|handleSwapBuffers");

    @Test
    void everyMethodWithADefaultIsOverriddenOrNamedHere() throws IOException {
        final Set<String> inherited = new TreeSet<>();
        for (MethodModel m : methods(RenderBackend.class)) {
            if (isOverridable(m)) inherited.add(signature(m));
        }
        for (Class<?> c = VulkanRenderBackend.class; c != RenderBackend.class; c = c.getSuperclass()) {
            for (MethodModel m : methods(c)) {
                inherited.remove(signature(m));
            }
        }
        assertEquals(new TreeSet<>(BASE_IS_RIGHT), inherited);
    }

    @Test
    void whatTheGameCallsAfterTheShutdownReturns() throws IOException {
        final Set<String> expected = methods(RenderBackend.class).stream().filter(VulkanRenderBackendTest::isOverridable).map(m -> m.methodName().stringValue())
            .filter(name -> ALLOWED_AFTER_SHUTDOWN.matcher(name).matches()).collect(Collectors.toCollection(TreeSet::new));
        final List<Method> guarded = new ArrayList<>();
        for (Class<?> c = VulkanRenderBackend.class; c != RenderBackend.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isPublic(m.getModifiers()) && !m.isSynthetic() && ALLOWED_AFTER_SHUTDOWN.matcher(m.getName()).matches()) guarded.add(m);
            }
        }
        assertEquals(expected, guarded.stream().map(Method::getName).collect(Collectors.toCollection(TreeSet::new)));
        final VulkanRenderBackend backend = new VulkanRenderBackend();
        for (Method m : guarded) {
            assertDoesNotThrow(() -> m.invoke(backend, Arrays.stream(m.getParameterTypes()).map(t -> t == IntBuffer.class ? IntBuffer.allocate(1) : Array.get(Array.newInstance(t, 1), 0)).toArray()), m.toString());
        }
    }

    private static boolean isOverridable(MethodModel m) {
        final Set<AccessFlag> flags = m.flags().flags();
        final boolean visible = flags.contains(AccessFlag.PUBLIC) || flags.contains(AccessFlag.PROTECTED);
        return visible && !flags.contains(AccessFlag.STATIC) && !flags.contains(AccessFlag.FINAL) && !m.methodName().equalsString("<init>");
    }

    private static List<MethodModel> methods(Class<?> type) throws IOException {
        try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            return ClassFile.of().parse(in.readAllBytes()).methods();
        }
    }

    private static String signature(MethodModel m) {
        return m.methodName().stringValue() + m.methodType().stringValue();
    }

    @Test
    void theServiceAnswersWithoutASession() {
        final RenderBackend backend = ServiceLoader.load(RenderBackend.class).stream().filter(p -> p.type() == VulkanRenderBackend.class).findFirst().orElseThrow().get();
        assertFalse(backend.isAvailable());
        assertFalse(backend.hasContext());
        assertFalse(backend.hasContextOnThread());
        assertFalse(backend.isCurrent());
        assertTrue(backend.getPriority() > 150);
        assertEquals("Vulkan (not engaged)", backend.getName());
        assertEquals(0, backend.getError());
        assertDoesNotThrow(backend::shutdown);
    }
}
