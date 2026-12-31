package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.redirect.GLSMRedirector;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.gpu.compat.Lwjgl3GLCapabilitiesShim;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLCapabilities;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.taumc.celeritas.lwjgl.GLExtension;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VulkanCapabilityNamesTest {

    private static final GLCapabilities FLAGS = Lwjgl3GLCapabilitiesShim.create(VulkanCapabilityNames.ALL);

    private static final Map<String, String> NOT_REDIRECTED = Map.ofEntries(
        Map.entry("GL_ARB_buffer_storage", "glNamedBufferStorageEXT"),
        Map.entry("GL_ARB_draw_elements_base_vertex", "glDrawElementsInstancedBaseVertex glDrawRangeElementsBaseVertex glMultiDrawElementsBaseVertex"),
        Map.entry("GL_ARB_framebuffer_object", "glBlitFramebuffer glGetFramebufferAttachmentParameteri glGetFramebufferAttachmentParameteriv glGetRenderbufferParameteri "
            + "glGetRenderbufferParameteriv glIsFramebuffer glIsRenderbuffer glRenderbufferStorageMultisample"),
        Map.entry("GL_ARB_instanced_arrays", "glVertexArrayVertexAttribDivisorEXT"),
        Map.entry("GL_ARB_multi_draw_indirect", "glMultiDrawArraysIndirect"),
        Map.entry("GL_ARB_multitexture", "glMultiTexCoord1dARB glMultiTexCoord1dvARB glMultiTexCoord1fARB glMultiTexCoord1fvARB glMultiTexCoord1iARB glMultiTexCoord1ivARB "
            + "glMultiTexCoord1sARB glMultiTexCoord1svARB glMultiTexCoord2dARB glMultiTexCoord2dvARB glMultiTexCoord2fvARB glMultiTexCoord2iARB glMultiTexCoord2ivARB "
            + "glMultiTexCoord2sARB glMultiTexCoord2svARB glMultiTexCoord3dARB glMultiTexCoord3dvARB glMultiTexCoord3fARB glMultiTexCoord3fvARB glMultiTexCoord3iARB "
            + "glMultiTexCoord3ivARB glMultiTexCoord3sARB glMultiTexCoord3svARB glMultiTexCoord4dARB glMultiTexCoord4dvARB glMultiTexCoord4fARB glMultiTexCoord4fvARB "
            + "glMultiTexCoord4iARB glMultiTexCoord4ivARB glMultiTexCoord4sARB glMultiTexCoord4svARB"),
        Map.entry("GL_ARB_sampler_objects", "glGetSamplerParameterIi glGetSamplerParameterIiv glGetSamplerParameterIui glGetSamplerParameterIuiv glGetSamplerParameterf "
            + "glGetSamplerParameterfv glGetSamplerParameteri glGetSamplerParameteriv glSamplerParameterIiv glSamplerParameterIuiv glSamplerParameterfv glSamplerParameteriv"),
        Map.entry("GL_ARB_shader_image_load_store", "glMemoryBarrier"),
        Map.entry("GL_ARB_shader_objects", "glGetObjectParameterfvARB glGetObjectParameterivARB glGetUniformfARB glGetUniformfvARB glGetUniformiARB glGetUniformivARB "
            + "glUniform1fvARB glUniform1ivARB glUniform2fvARB glUniform2ivARB glUniform3fvARB glUniform3ivARB glUniform4fvARB glUniform4ivARB "
            + "glUniformMatrix2fvARB glUniformMatrix3fvARB glUniformMatrix4fvARB"),
        Map.entry("GL_ARB_shader_storage_buffer_object", "glShaderStorageBlockBinding"),
        Map.entry("GL_ARB_sync", "glClientWaitSync glDeleteSync glFenceSync glGetSynci glGetSynciv glIsSync glWaitSync"),
        Map.entry("GL_ARB_timer_query", "glGetQueryObjecti64 glGetQueryObjecti64v glGetQueryObjectui64v"),
        Map.entry("GL_ARB_uniform_buffer_object", "glGetActiveUniformBlockName glGetActiveUniformBlocki glGetActiveUniformBlockiv glGetActiveUniformName glGetActiveUniformsi " + "glGetActiveUniformsiv glGetUniformIndices"),
        Map.entry("GL_ARB_vertex_array_object", "glIsVertexArray"),
        Map.entry("GL_ARB_vertex_buffer_object", "glGetBufferPointerARB glGetBufferPointervARB"),
        Map.entry("GL_ARB_vertex_shader", "glBindAttribLocationARB glDisableVertexAttribArrayARB glEnableVertexAttribArrayARB glGetActiveAttribARB glVertexAttribPointerARB"),
        Map.entry("GL_EXT_framebuffer_object", "glGetFramebufferAttachmentParameteriEXT glGetFramebufferAttachmentParameterivEXT glGetRenderbufferParameteriEXT " + "glGetRenderbufferParameterivEXT glIsFramebufferEXT glIsRenderbufferEXT"),
        Map.entry("GL_EXT_shader_image_load_store", "glMemoryBarrierEXT"),
        Map.entry("GL_KHR_debug", "glGetObjectPtrLabel glObjectPtrLabel"));

    @Test
    void theFlagsAreTheAdvertisedNamesAndNoOthers() {
        assertEquals(new TreeSet<>(VulkanCapabilityNames.ALL), GlRigAccess.flags(FLAGS));
    }

    @Test
    void theVersionNumberIsTheHighestFlag() {
        final GlLimits limits = new GlLimits(TestCaps.without());
        final String number = (int) limits.get(GL30.GL_MAJOR_VERSION, 0) + "." + (int) limits.get(GL30.GL_MINOR_VERSION, 0);
        final String highest = VulkanCapabilityNames.ALL.stream().filter(name -> name.startsWith("OpenGL")).sorted().reduce("", (_, b) -> b);
        assertEquals("OpenGL" + number.replace(".", ""), highest);
        assertTrue(limits.string(GL11.GL_VERSION).startsWith(number + " "));
    }

    @Test
    void theVendorHasTheNameOfItsDriver() {
        assertEquals("NVIDIA Corporation", new GlLimits(TestCaps.without()).string(GL11.GL_VENDOR));
    }

    @Test
    void theCeleritasServiceNeedsASession() {
        assertThrows(IllegalStateException.class, VulkanLWJGLService::create);
    }

    @Test
    void theCeleritasServiceNamesTheSameVersions() {
        final VulkanLWJGLService service = Reflect.construct(VulkanLWJGLService.class);
        final int[] minors = {5, 1, 3, 9};
        for (int major = 1; major <= minors.length; major++) {
            for (int minor = major == 1 ? 1 : 0; minor <= minors[major - 1]; minor++) {
                assertEquals(VulkanCapabilityNames.ALL.contains("OpenGL" + major + minor), service.isOpenGLVersionSupported(major, minor), major + "." + minor);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(GLExtension.class)
    void theCeleritasServiceGivesTheSameAnswer(GLExtension extension) {
        final VulkanLWJGLService service = Reflect.construct(VulkanLWJGLService.class);
        assertEquals(VulkanCapabilityNames.ALL.contains("GL_" + extension), service.isExtensionSupported(extension));
    }

    @ParameterizedTest(name = "a mod that knows LWJGL 3: {0}")
    @ValueSource(booleans = {false, true})
    void theFunctionsOfAnAdvertisedExtensionAreRedirected(boolean lwjgl3Aware) {
        final Map<String, String> missing = new TreeMap<>();
        for (String name : VulkanCapabilityNames.EXTENSIONS) {
            final Set<String> functions = functions(name).stream().map(Method::getName).collect(Collectors.toCollection(TreeSet::new));
            functions(name).stream().filter(function -> isRedirected(function, lwjgl3Aware)).map(Method::getName).forEach(functions::remove);
            if (!functions.isEmpty()) missing.put(name, String.join(" ", functions));
        }
        assertEquals(new TreeMap<>(NOT_REDIRECTED), missing, "redirect a new function, an entry here lets the call jump to a made-up address");
    }

    private static List<Method> functions(String extension) {
        final StringBuilder type = new StringBuilder("org.lwjgl.opengl.");
        for (String word : extension.substring("GL_".length()).split("_")) {
            type.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        try {
            final Class<?> declaring = Class.forName(type.toString(), false, VulkanCapabilityNamesTest.class.getClassLoader());
            return Arrays.stream(declaring.getDeclaredMethods()).filter(m -> m.getName().startsWith("gl")).toList();
        } catch (ClassNotFoundException _) {
            return List.of();
        }
    }

    private static boolean isRedirected(Method function, boolean lwjgl3Aware) {
        final String lwjgl3 = Type.getMethodDescriptor(function);
        final String descriptor = lwjgl3Aware ? lwjgl3 : lwjgl3.replace("Lorg/lwjgl/opengl/GLDebugMessageCallbackI;J", "Lorg/lwjgl/opengl/KHRDebugCallback;");
        final MethodInsnNode call = new MethodInsnNode(Opcodes.INVOKESTATIC, Type.getInternalName(function.getDeclaringClass()), function.getName(), descriptor, false);
        final MethodNode caller = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "caller", "()V", null, null);
        caller.instructions.add(call);
        final ClassNode node = new ClassNode();
        node.methods.add(caller);
        return new GLSMRedirector().transformClassNode("caller", node, lwjgl3Aware);
    }
}
