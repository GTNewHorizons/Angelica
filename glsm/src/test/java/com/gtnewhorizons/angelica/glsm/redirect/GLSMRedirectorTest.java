package com.gtnewhorizons.angelica.glsm.redirect;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.config.SystemProperties.UnmappedGLMode;
import com.gtnewhorizons.angelica.glsm.testutil.GlsmClasses;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GLSMRedirectorTest {

    private static final String GLSM = "com/gtnewhorizons/angelica/glsm/GLStateManager";

    private static Set<String> unmappedSeen() { return Reflect.getStatic(GLSMRedirector.class, "UNMAPPED_SEEN"); }
    private static Set<String> debugSeen() { return Reflect.getStatic(GLSMRedirector.class, "DEBUG_SEEN"); }

    @BeforeEach
    void reset() {
        unmappedSeen().clear();
        debugSeen().clear();
        Reflect.setStaticFinal(SystemProperties.class, "UNMAPPED_GL", UnmappedGLMode.class, UnmappedGLMode.WARN);
    }

    private static ClassNode makeClassWithMethodCall(String owner, String name, String desc) {
        final ClassNode cn = new ClassNode();
        cn.version = Opcodes.V1_8;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = "com/example/TestClass";
        cn.superName = "java/lang/Object";
        cn.methods = new ArrayList<>();

        final MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "test", "()V", null, null);
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, owner, name, desc, false));
        mn.instructions.add(new InsnNode(Opcodes.RETURN));
        cn.methods.add(mn);

        return cn;
    }

    private static MethodInsnNode firstCall(ClassNode cn) {
        for (AbstractInsnNode node : cn.methods.get(0).instructions.toArray()) {
            if (node instanceof MethodInsnNode) return (MethodInsnNode) node;
        }
        return null;
    }

    private static final Handle LAMBDA_METAFACTORY = new Handle(
            Opcodes.H_INVOKESTATIC,
            "java/lang/invoke/LambdaMetafactory",
            "metafactory",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                    + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                    + "Ljava/lang/invoke/CallSite;",
            false);

    private static ClassNode makeClassWithInvokeDynamic(Handle implHandle) {
        final ClassNode cn = new ClassNode();
        cn.version = Opcodes.V1_8;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = "com/example/TestClass";
        cn.superName = "java/lang/Object";
        cn.methods = new ArrayList<>();

        final MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "test", "()V", null, null);
        mn.instructions.add(new InvokeDynamicInsnNode(
                "run",
                "()Ljava/lang/Runnable;",
                LAMBDA_METAFACTORY,
                Type.getType("()V"),
                implHandle,
                Type.getType("()V")));
        mn.instructions.add(new InsnNode(Opcodes.RETURN));
        cn.methods.add(mn);

        return cn;
    }

    private static Handle getResultHandle(ClassNode cn) {
        final InvokeDynamicInsnNode dyn = (InvokeDynamicInsnNode) cn.methods.get(0).instructions.get(0);
        return (Handle) dyn.bsmArgs[1];
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "GL11, org/lwjgl/opengl/GL11, glPopMatrix, ()V, glPopMatrix",
        "extension class with a renamed target, org/lwjgl/opengl/EXTBlendFuncSeparate, glBlendFuncSeparateEXT, (IIII)V, tryBlendFuncSeparate",
        "GLxxC variant, org/lwjgl/opengl/GL11C, glDrawArrays, (III)V, glDrawArrays"
    })
    void invokeDynamicHandleIsRedirected(String name, String owner, String method, String desc, String expectedName) {
        final ClassNode cn = makeClassWithInvokeDynamic(new Handle(Opcodes.H_INVOKESTATIC, owner, method, desc, false));

        final boolean changed = new GLSMRedirector().transformClassNode("com.example.TestClass", cn);

        assertTrue(changed);
        final Handle result = getResultHandle(cn);
        assertEquals(GLSMRedirector.getTargetOwner(expectedName), result.getOwner());
        assertEquals(expectedName, result.getName());
        assertEquals(desc, result.getDesc());
        assertEquals(Opcodes.H_INVOKESTATIC, result.getTag());
        assertDoesNotThrow(() -> cn.accept(new ClassWriter(ClassWriter.COMPUTE_MAXS)));
    }

    @ParameterizedTest(name = "{0}.{1}")
    @CsvSource({
        "Drawable, isCurrent, ()Z, isCurrent",
        "SharedDrawable, isCurrent, ()Z, isCurrent",
        "Drawable, makeCurrent, ()V, makeCurrent",
        "SharedDrawable, releaseContext, ()V, releaseContext"
    })
    void aCallOnADrawableBecomesAStaticOneThatTakesIt(String owner, String method, String desc, String expectedName) throws Exception {
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/" + owner, method, desc);

        assertTrue(new GLSMRedirector().transformClassNode("com.example.TestClass", cn));

        final MethodInsnNode call = firstCall(cn);
        assertEquals(List.of(Opcodes.INVOKESTATIC, GLSM, expectedName, desc.replace("()", "(Lorg/lwjgl/opengl/Drawable;)")), List.of(call.getOpcode(), call.owner, call.name, call.desc));
        assertTrue(glsmDeclares(call.name, call.desc), () -> GLSM + " has no " + call.name + call.desc);
    }

    @ParameterizedTest
    @CsvSource({"org/lwjgl/opengl/Display, destroy, ()V", "org/lwjgl/opengl/Pbuffer, destroy, ()V", "com/example/Drawable, isCurrent, ()Z"})
    void theSameNamesOnOtherClassesStay(String owner, String method, String desc) {
        final ClassNode cn = makeClassWithMethodCall(owner, method, desc);
        assertFalse(new GLSMRedirector().transformClassNode("com.example.TestClass", cn));
        assertEquals(owner, firstCall(cn).owner);
    }

    @Test
    void invokeDynamicNonGLHandleIsNotTouched() {
        final Handle impl = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/System", "currentTimeMillis", "()J", false);
        final ClassNode cn = makeClassWithInvokeDynamic(impl);

        final boolean changed = new GLSMRedirector().transformClassNode("com.example.TestClass", cn);

        assertFalse(changed);
        final Handle result = getResultHandle(cn);
        assertEquals("java/lang/System", result.getOwner());
        assertEquals("currentTimeMillis", result.getName());
    }

    @Test
    void invokeDynamicUnknownGLMethodIsNotTouched() {
        final Handle impl = new Handle(Opcodes.H_INVOKESTATIC, "org/lwjgl/opengl/GL11", "glNonexistent", "()V", false);
        final ClassNode cn = makeClassWithInvokeDynamic(impl);

        final boolean changed = new GLSMRedirector().transformClassNode("com.example.TestClass", cn);

        assertFalse(changed);
        final Handle result = getResultHandle(cn);
        assertEquals("org/lwjgl/opengl/GL11", result.getOwner());
        assertTrue(unmappedSeen().contains("org/lwjgl/opengl/GL11.glNonexistent()V"));
    }

    @Test
    void unmappedMethodCallIsRecordedAndNotRedirected() {
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/ARBSparseTexture", "glTexPageCommitmentARB", "()V");

        final boolean changed = new GLSMRedirector().transformClassNode("com.example.TestClass", cn);

        assertFalse(changed);
        assertEquals("org/lwjgl/opengl/ARBSparseTexture", firstCall(cn).owner);
        assertTrue(unmappedSeen().contains("org/lwjgl/opengl/ARBSparseTexture.glTexPageCommitmentARB()V"));
    }

    @Test
    void debugOwnerAndWrongDescriptorArePassthrough() {
        makeAndTransform("org/lwjgl/opengl/AMDDebugOutput", "glDebugMessageEnableAMD", "(IILjava/nio/IntBuffer;Z)V");
        makeAndTransform("org/lwjgl/opengl/KHRDebug", "glObjectLabel", "(IIILjava/nio/ByteBuffer;)V");
        assertTrue(unmappedSeen().isEmpty());
        assertTrue(debugSeen().contains("org/lwjgl/opengl/AMDDebugOutput.glDebugMessageEnableAMD(IILjava/nio/IntBuffer;Z)V"));
        assertTrue(debugSeen().contains("org/lwjgl/opengl/KHRDebug.glObjectLabel(IIILjava/nio/ByteBuffer;)V"));
    }

    @Test
    void failModeDoesNotThrowOnDebugPassthrough() {
        Reflect.setStaticFinal(SystemProperties.class, "UNMAPPED_GL", UnmappedGLMode.class, UnmappedGLMode.FAIL);
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/GL43C", "glDebugMessageCallback", "(Lorg/lwjgl/opengl/GLDebugMessageCallbackI;J)V");
        new GLSMRedirector().transformClassNode("com.example.TestClass", cn);
        assertTrue(debugSeen().contains("org/lwjgl/opengl/GL43C.glDebugMessageCallback(Lorg/lwjgl/opengl/GLDebugMessageCallbackI;J)V"));
    }

    private static void makeAndTransform(String owner, String name, String desc) {
        new GLSMRedirector().transformClassNode("com.example.TestClass", makeClassWithMethodCall(owner, name, desc));
    }

    @Test
    void nonGlNamedCallIsNotRecorded() {
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/DisplayMode", "<init>", "(II)V");

        new GLSMRedirector().transformClassNode("com.example.TestClass", cn);

        assertTrue(unmappedSeen().isEmpty());
    }

    @Test
    void failModeThrowsOnUnmapped() {
        Reflect.setStaticFinal(SystemProperties.class, "UNMAPPED_GL", UnmappedGLMode.class, UnmappedGLMode.FAIL);
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/ARBSparseTexture", "glTexPageCommitmentARB", "()V");

        assertThrows(IllegalStateException.class, () -> new GLSMRedirector().transformClassNode("com.example.TestClass", cn));
    }

    @Test
    void offModeSuppressesRecording() {
        Reflect.setStaticFinal(SystemProperties.class, "UNMAPPED_GL", UnmappedGLMode.class, UnmappedGLMode.OFF);
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/ARBSparseTexture", "glTexPageCommitmentARB", "()V");

        new GLSMRedirector().transformClassNode("com.example.TestClass", cn);

        assertTrue(unmappedSeen().isEmpty());
    }

    private MethodInsnNode assertRedirected(String owner, String name, String desc, String expectedName) {
        final ClassNode cn = makeClassWithMethodCall(owner, name, desc);
        final boolean changed = new GLSMRedirector().transformClassNode("com.example.TestClass", cn);
        assertTrue(changed, owner + "." + name + " should redirect");
        assertEquals(GLSMRedirector.getTargetOwner(expectedName), firstCall(cn).owner);
        assertEquals(expectedName, firstCall(cn).name);
        assertTrue(unmappedSeen().isEmpty(), owner + "." + name + " should not be recorded");
        return firstCall(cn);
    }

    @Test
    void ownerIndexAndSearchStrings() {
        assertFalse(GLSMRedirector.getNamedClassMethodRedirects().containsKey(GLSM));
        assertTrue(Arrays.asList(new GLSMRedirector().getConstantPoolSearchStrings()).contains(GLSM));
        assertEquals("com/gtnewhorizons/angelica/glsm/GLSMMatrices", GLSMRedirector.getTargetOwner("glPushMatrix"));
    }

    @Test
    void ownerTableMatchesGlsmClasses() {
        final Map<String, List<String>> methods = new TreeMap<>();
        final Map<String, List<String>> fields = new TreeMap<>();
        for (String type : GlsmClasses.packageClasses()) {
            if (type.equals(GLSM)) continue;
            final ClassNode node = GlsmClasses.load(type);
            final List<String> m = node.methods.stream().filter(x -> isPublicStatic(x.access)).map(x -> x.name).distinct().sorted().toList();
            final List<String> f = node.fields.stream().filter(x -> isPublicStatic(x.access)).map(x -> x.name).sorted().toList();
            if (!m.isEmpty()) methods.put(type, m);
            if (!f.isEmpty()) fields.put(type, f);
        }
        final String expected = renderTable("METHODS", methods) + "\n" + renderTable("FIELDS", fields);
        final String actual = renderTable("METHODS", rows(GLSMOwners.METHODS)) + "\n" + renderTable("FIELDS", rows(GLSMOwners.FIELDS));
        assertEquals(expected, actual, "GLSMOwners is out of date. Replace its tables with:\n" + expected);
    }

    @Test
    void everyRedirectTargetResolves() {
        final List<String> missing = new ArrayList<>();
        for (String target : GLSMRedirector.redirectTargets()) {
            final String owner = GLSMRedirector.getTargetOwner(target);
            if (GlsmClasses.load(owner).methods.stream().noneMatch(m -> m.name.equals(target) && isPublicStatic(m.access))) missing.add(owner + "." + target);
        }
        assertTrue(missing.isEmpty(), "Redirect targets not declared: " + missing);
        for (String name : GLSMRedirector.CORE_REWRITE_TARGETS) {
            assertEquals(GLSM, GLSMRedirector.getTargetOwner(name), name);
        }
    }

    private static boolean isPublicStatic(int access) {
        return (access & Opcodes.ACC_PUBLIC) != 0 && (access & Opcodes.ACC_STATIC) != 0 && (access & Opcodes.ACC_SYNTHETIC) == 0;
    }

    private static Map<String, List<String>> rows(String[][] table) {
        final Map<String, List<String>> rows = new LinkedHashMap<>();
        for (String[] row : table) rows.put(row[0], Arrays.asList(row).subList(1, row.length));
        return rows;
    }

    private static String renderTable(String name, Map<String, List<String>> rows) {
        if (rows.isEmpty()) return "    static final String[][] " + name + " = {};\n";
        final StringBuilder out = new StringBuilder("    static final String[][] " + name + " = {\n");
        for (Map.Entry<String, List<String>> row : rows.entrySet()) {
            out.append("        {\"").append(row.getKey()).append("\",\n");
            StringBuilder line = new StringBuilder("            ");
            final List<String> names = row.getValue();
            for (int i = 0; i < names.size(); i++) {
                final String token = "\"" + names.get(i) + "\"" + (i == names.size() - 1 ? "}," : ",");
                if (line.length() > 12 && line.length() + 1 + token.length() > 120) {
                    out.append(line).append('\n');
                    line = new StringBuilder("            ");
                }
                if (line.length() > 12) line.append(' ');
                line.append(token);
            }
            out.append(line).append('\n');
        }
        return out.append("    };\n").toString();
    }

    @Test
    void legacyOwnerIsRewrittenToItsGroup() {
        final String fogStateDesc = "()Lcom/gtnewhorizons/angelica/glsm/stacks/FogStateStack;";
        final ClassNode moved = makeClassWithMethodCall(GLSM, "getFogState", fogStateDesc);
        assertTrue(new GLSMRedirector().transformClassNode("com.example.TestClass", moved));
        assertEquals("com/gtnewhorizons/angelica/glsm/GLSMFog", firstCall(moved).owner);

        final ClassNode core = makeClassWithMethodCall(GLSM, "ctx", "()Lcom/gtnewhorizons/angelica/glsm/GLContextState;");
        assertFalse(new GLSMRedirector().transformClassNode("com.example.TestClass", core));
        assertEquals(GLSM, firstCall(core).owner);

        final ClassNode field = makeClassWithMethodCall("java/lang/Object", "hashCode", "()I");
        final FieldInsnNode read = new FieldInsnNode(Opcodes.GETSTATIC, GLSM, "DEFAULT_DRAW_BUFFER", "I");
        field.methods.get(0).instructions.insert(read);
        assertTrue(new GLSMRedirector().transformClassNode("com.example.TestClass", field));
        assertEquals("com/gtnewhorizons/angelica/glsm/GLSMFramebuffer", read.owner);

        final ClassNode handle = makeClassWithInvokeDynamic(new Handle(Opcodes.H_INVOKESTATIC, GLSM, "getFogState", fogStateDesc, false));
        assertTrue(new GLSMRedirector().transformClassNode("com.example.TestClass", handle));
        assertEquals("com/gtnewhorizons/angelica/glsm/GLSMFog", getResultHandle(handle).getOwner());
    }

    private static boolean glsmDeclares(String name, String desc) throws ClassNotFoundException {
        final Class<?> glsm = Class.forName(GLSMRedirector.getTargetOwner(name).replace('/', '.'), false, GLSMRedirectorTest.class.getClassLoader());
        for (Method m : glsm.getDeclaredMethods()) {
            final int mods = m.getModifiers();
            if (!Modifier.isPublic(mods) || !Modifier.isStatic(mods) || !m.getName().equals(name)) continue;
            if (Type.getMethodDescriptor(m).equals(desc)) return true;
        }
        return false;
    }

    @ParameterizedTest(name = "{0}.{1}{2}")
    @CsvSource(delimiter = '|', value = {
        "org/lwjgl/opengl/EXTFramebufferObject | glBindFramebufferEXT | (II)V | glBindFramebuffer",
        "org/lwjgl/opengl/EXTFramebufferObject | glFramebufferTexture3DEXT | (IIIIII)V | glFramebufferTexture3D",
        "org/lwjgl/opengl/ARBFramebufferObject | glGenerateMipmap | (I)V | glGenerateMipmap",
        "org/lwjgl/opengl/EXTFramebufferObject | glGenerateMipmapEXT | (I)V | glGenerateMipmap",
        "org/lwjgl/opengl/GL11 | glReadPixels | (IIIIIILjava/nio/IntBuffer;)V | glReadPixels",
        "org/lwjgl/opengl/ARBOcclusionQuery | glGenQueriesARB | (Ljava/nio/IntBuffer;)V | glGenQueries",
        "org/lwjgl/opengl/KHRDebug | glPushDebugGroup | (IILjava/lang/CharSequence;)V | glPushDebugGroup",
        "org/lwjgl/opengl/GL43C | glObjectLabel | (IILjava/lang/CharSequence;)V | glObjectLabel",
        "org/lwjgl/opengl/GL43 | glDebugMessageCallback | (Lorg/lwjgl/opengl/KHRDebugCallback;)V | glDebugMessageCallback",
        "org/lwjgl/opengl/KHRDebug | glDebugMessageCallback | (Lorg/lwjgl/opengl/KHRDebugCallback;)V | glDebugMessageCallback",
        "org/lwjgl/opengl/GL32C | glFenceSync | (II)J | glFenceSync",
        "org/lwjgl/opengl/GL32C | glDeleteSync | (J)V | glDeleteSync",
        "org/lwjgl/opengl/GL15C | nglMapBuffer | (II)J | nglMapBuffer",
        "org/lwjgl/opengl/GL33C | glQueryCounter | (II)V | glQueryCounter",
        "org/lwjgl/opengl/GL33C | glGetQueryObjectui64 | (II)J | glGetQueryObjectui64",
        "org/lwjgl/opengl/ARBTimerQuery | glGetQueryObjectui64 | (II)J | glGetQueryObjectui64",
        "org/lwjgl/opengl/EXTTimerQuery | glGetQueryObjectuEXT | (II)J | glGetQueryObjectui64",
        "org/lwjgl/opengl/EXTTimerQuery | glGetQueryObjectui64EXT | (II)J | glGetQueryObjectui64",
        "org/lwjgl/opengl/GL30C | glBindFragDataLocation | (IILjava/lang/CharSequence;)V | glBindFragDataLocation",
        "org/lwjgl/opengl/GL11C | glGetIntegerv | (I[I)V | glGetInteger",
        "org/lwjgl/opengl/GL20C | glUniform4fv | (I[F)V | glUniform4",
        "org/lwjgl/opengl/GL20C | glUniform4fv | (ILjava/nio/FloatBuffer;)V | glUniform4",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribIPointerEXT | (IIIIJ)V | glVertexAttribIPointer",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribIPointerEXT | (IIIIJ)V | glVertexAttribIPointer",
        "org/lwjgl/opengl/ARBUniformBufferObject | glGetUniformBlockIndex | (ILjava/lang/CharSequence;)I | glGetUniformBlockIndex",
        "org/lwjgl/opengl/GL30C | glBindBufferBase | (III)V | glBindBufferBase",
        "org/lwjgl/opengl/GL31C | glUniformBlockBinding | (III)V | glUniformBlockBinding",
        "org/lwjgl/opengl/GL32C | glDrawElementsBaseVertex | (IIIJI)V | glDrawElementsBaseVertex",
        "org/lwjgl/opengl/GL43C | glMultiDrawElementsIndirect | (IIJII)V | glMultiDrawElementsIndirect",
        "org/lwjgl/opengl/GL20C | glUniform1fv | (ILjava/nio/FloatBuffer;)V | glUniform1",
        "org/lwjgl/opengl/GL11 | glLoadMatrixf | (Ljava/nio/FloatBuffer;)V | glLoadMatrix",
        "org/lwjgl/opengl/ARBVertexArrayObject | glGenVertexArrays | ()I | glGenVertexArrays",
        "org/lwjgl/opengl/APPLEVertexArrayObject | glGenVertexArraysAPPLE | ()I | glGenVertexArrays",
        "org/lwjgl/opengl/ARBGeometryShader4 | glFramebufferTextureFaceARB | (IIIII)V | glFramebufferTextureFace",
        "org/lwjgl/opengl/EXTGeometryShader4 | glFramebufferTextureEXT | (IIII)V | glFramebufferTexture",
        "org/lwjgl/opengl/EXTTextureArray | glFramebufferTextureLayerEXT | (IIIII)V | glFramebufferTextureLayer",
        "org/lwjgl/opengl/EXTShaderImageLoadStore | glBindImageTextureEXT | (IIIZIII)V | glBindImageTexture",
        "org/lwjgl/opengl/EXTFramebufferObject | glDeleteFramebuffersEXT | (Ljava/nio/IntBuffer;)V | glDeleteFramebuffers",
        "org/lwjgl/opengl/ARBTextureBufferObject | glTexBufferARB | (III)V | glTexBuffer",
        "org/lwjgl/opengl/EXTTextureBufferObject | glTexBufferEXT | (III)V | glTexBuffer",
        "org/lwjgl/opengl/GL11 | glGetBooleanv | (ILjava/nio/ByteBuffer;)V | glGetBoolean",
        "org/lwjgl/opengl/ARBDrawBuffersBlend | glBlendFunciARB | (III)V | glBlendFunci",
        "org/lwjgl/opengl/ARBDrawBuffersBlend | glBlendFuncSeparateiARB | (IIIII)V | glBlendFuncSeparatei",
        "org/lwjgl/opengl/ARBDrawBuffersBlend | glBlendEquationiARB | (II)V | glBlendEquationi",
        "org/lwjgl/opengl/ARBDrawBuffersBlend | glBlendEquationSeparateiARB | (III)V | glBlendEquationSeparatei",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glColorMaskIndexedEXT | (IZZZZ)V | glColorMaski",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glEnableIndexedEXT | (II)V | glEnablei",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glDisableIndexedEXT | (II)V | glDisablei",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glIsEnabledIndexedEXT | (II)Z | glIsEnabledi",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glGetBooleanIndexedEXT | (II)Z | glGetBooleani",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glGetBooleanIndexedEXT | (IILjava/nio/ByteBuffer;)V | glGetBooleani",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glGetBooleanIndexedvEXT | (IILjava/nio/ByteBuffer;)V | glGetBooleani_v",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glGetIntegerIndexedEXT | (II)I | glGetIntegeri",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glGetIntegerIndexedEXT | (IILjava/nio/IntBuffer;)V | glGetIntegeri",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glGetIntegerIndexedvEXT | (IILjava/nio/IntBuffer;)V | glGetIntegeri_v",
        "org/lwjgl/opengl/EXTDrawBuffers2 | glGetIntegerIndexedvEXT | (II[I)V | glGetIntegeri_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glEnableIndexedEXT | (II)V | glEnablei",
        "org/lwjgl/opengl/EXTDirectStateAccess | glDisableIndexedEXT | (II)V | glDisablei",
        "org/lwjgl/opengl/EXTDirectStateAccess | glIsEnabledIndexedEXT | (II)Z | glIsEnabledi",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetBooleanIndexedEXT | (II)Z | glGetBooleani",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetBooleanIndexedvEXT | (IILjava/nio/ByteBuffer;)V | glGetBooleani_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetIntegerIndexedEXT | (II)I | glGetIntegeri",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetIntegerIndexedvEXT | (IILjava/nio/IntBuffer;)V | glGetIntegeri_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetIntegerIndexedvEXT | (II[I)V | glGetIntegeri_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetFloatIndexedEXT | (II)F | glGetFloati",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetFloatIndexedEXT | (IILjava/nio/FloatBuffer;)V | glGetFloati",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetFloatIndexedvEXT | (IILjava/nio/FloatBuffer;)V | glGetFloati_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetFloatIndexedvEXT | (II[F)V | glGetFloati_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetFloati_vEXT | (IILjava/nio/FloatBuffer;)V | glGetFloati_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetFloati_vEXT | (II[F)V | glGetFloati_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetDoubleIndexedEXT | (II)D | glGetDoublei",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetDoubleIndexedEXT | (IILjava/nio/DoubleBuffer;)V | glGetDoublei",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetDoubleIndexedvEXT | (IILjava/nio/DoubleBuffer;)V | glGetDoublei_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetDoubleIndexedvEXT | (II[D)V | glGetDoublei_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetDoublei_vEXT | (IILjava/nio/DoubleBuffer;)V | glGetDoublei_v",
        "org/lwjgl/opengl/EXTDirectStateAccess | glGetDoublei_vEXT | (II[D)V | glGetDoublei_v",
        "org/lwjgl/opengl/ARBSampleShading | glMinSampleShadingARB | (F)V | glMinSampleShading",
        "org/lwjgl/opengl/ARBColorBufferFloat | glClampColorARB | (II)V | glClampColor",
        "org/lwjgl/opengl/EXTProvokingVertex | glProvokingVertexEXT | (I)V | glProvokingVertex",
        "org/lwjgl/opengl/ARBMultisample | glSampleCoverageARB | (FZ)V | glSampleCoverage",
        "org/lwjgl/opengl/ARBDrawBuffers | glDrawBuffersARB | (Ljava/nio/IntBuffer;)V | glDrawBuffers",
        "org/lwjgl/opengl/ARBDrawBuffers | glDrawBuffersARB | ([I)V | glDrawBuffers",
        "org/lwjgl/opengl/ARBDrawBuffers | glDrawBuffersARB | (I)V | glDrawBuffers",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribARB | (IILjava/nio/FloatBuffer;)V | glGetVertexAttrib",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribARB | (IILjava/nio/DoubleBuffer;)V | glGetVertexAttrib",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribARB | (IILjava/nio/IntBuffer;)V | glGetVertexAttrib",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribPointerARB | (IIJ)Ljava/nio/ByteBuffer; | glGetVertexAttribPointer",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribiARB | (II)I | glGetVertexAttribi",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribivARB | (IILjava/nio/IntBuffer;)V | glGetVertexAttribiv",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribivARB | (II[I)V | glGetVertexAttribiv",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribfvARB | (IILjava/nio/FloatBuffer;)V | glGetVertexAttribfv",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribfvARB | (II[F)V | glGetVertexAttribfv",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribdvARB | (IILjava/nio/DoubleBuffer;)V | glGetVertexAttribdv",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribdvARB | (II[D)V | glGetVertexAttribdv",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribPointerARB | (II)J | glGetVertexAttribPointer",
        "org/lwjgl/opengl/ARBVertexShader | glGetVertexAttribPointervARB | (IILorg/lwjgl/PointerBuffer;)V | glGetVertexAttribPointerv",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribARB | (IILjava/nio/FloatBuffer;)V | glGetVertexAttrib",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribARB | (IILjava/nio/DoubleBuffer;)V | glGetVertexAttrib",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribARB | (IILjava/nio/IntBuffer;)V | glGetVertexAttrib",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribPointerARB | (IIJ)Ljava/nio/ByteBuffer; | glGetVertexAttribPointer",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribiARB | (II)I | glGetVertexAttribi",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribivARB | (IILjava/nio/IntBuffer;)V | glGetVertexAttribiv",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribivARB | (II[I)V | glGetVertexAttribiv",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribfvARB | (IILjava/nio/FloatBuffer;)V | glGetVertexAttribfv",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribfvARB | (II[F)V | glGetVertexAttribfv",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribdvARB | (IILjava/nio/DoubleBuffer;)V | glGetVertexAttribdv",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribdvARB | (II[D)V | glGetVertexAttribdv",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribPointerARB | (II)J | glGetVertexAttribPointer",
        "org/lwjgl/opengl/ARBVertexProgram | glGetVertexAttribPointervARB | (IILorg/lwjgl/PointerBuffer;)V | glGetVertexAttribPointerv",
        "org/lwjgl/opengl/EXTGpuShader4 | glGetVertexAttribIEXT | (IILjava/nio/IntBuffer;)V | glGetVertexAttribI",
        "org/lwjgl/opengl/EXTGpuShader4 | glGetVertexAttribIuEXT | (IILjava/nio/IntBuffer;)V | glGetVertexAttribIu",
        "org/lwjgl/opengl/EXTGPUShader4 | glGetVertexAttribIiEXT | (II)I | glGetVertexAttribIi",
        "org/lwjgl/opengl/EXTGPUShader4 | glGetVertexAttribIivEXT | (IILjava/nio/IntBuffer;)V | glGetVertexAttribIiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glGetVertexAttribIivEXT | (II[I)V | glGetVertexAttribIiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glGetVertexAttribIuiEXT | (II)I | glGetVertexAttribIui",
        "org/lwjgl/opengl/EXTGPUShader4 | glGetVertexAttribIuivEXT | (IILjava/nio/IntBuffer;)V | glGetVertexAttribIuiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glGetVertexAttribIuivEXT | (II[I)V | glGetVertexAttribIuiv",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib1fARB | (IF)V | glVertexAttrib1f",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1fARB | (IF)V | glVertexAttrib1f",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib1sARB | (IS)V | glVertexAttrib1s",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1sARB | (IS)V | glVertexAttrib1s",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib1dARB | (ID)V | glVertexAttrib1d",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1dARB | (ID)V | glVertexAttrib1d",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib2dARB | (IDD)V | glVertexAttrib2d",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib2dARB | (IDD)V | glVertexAttrib2d",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib3sARB | (ISSS)V | glVertexAttrib3s",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3sARB | (ISSS)V | glVertexAttrib3s",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib3dARB | (IDDD)V | glVertexAttrib3d",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3dARB | (IDDD)V | glVertexAttrib3d",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib4sARB | (ISSSS)V | glVertexAttrib4s",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4sARB | (ISSSS)V | glVertexAttrib4s",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib4dARB | (IDDDD)V | glVertexAttrib4d",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4dARB | (IDDDD)V | glVertexAttrib4d",
        "org/lwjgl/opengl/ARBVertexShader | glVertexAttrib4NubARB | (IBBBB)V | glVertexAttrib4Nub",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NubARB | (IBBBB)V | glVertexAttrib4Nub",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI1iEXT | (II)V | glVertexAttribI1i",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI1iEXT | (II)V | glVertexAttribI1i",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI1uiEXT | (II)V | glVertexAttribI1ui",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI1uiEXT | (II)V | glVertexAttribI1ui",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI2iEXT | (III)V | glVertexAttribI2i",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI2iEXT | (III)V | glVertexAttribI2i",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI2uiEXT | (III)V | glVertexAttribI2ui",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI2uiEXT | (III)V | glVertexAttribI2ui",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI3iEXT | (IIII)V | glVertexAttribI3i",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI3iEXT | (IIII)V | glVertexAttribI3i",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI3uiEXT | (IIII)V | glVertexAttribI3ui",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI3uiEXT | (IIII)V | glVertexAttribI3ui",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4iEXT | (IIIII)V | glVertexAttribI4i",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4iEXT | (IIIII)V | glVertexAttribI4i",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4uiEXT | (IIIII)V | glVertexAttribI4ui",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4uiEXT | (IIIII)V | glVertexAttribI4ui",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1fvARB | (ILjava/nio/FloatBuffer;)V | glVertexAttrib1fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1fvARB | (I[F)V | glVertexAttrib1fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1svARB | (ILjava/nio/ShortBuffer;)V | glVertexAttrib1sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1svARB | (I[S)V | glVertexAttrib1sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1dvARB | (ILjava/nio/DoubleBuffer;)V | glVertexAttrib1dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib1dvARB | (I[D)V | glVertexAttrib1dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib2fvARB | (ILjava/nio/FloatBuffer;)V | glVertexAttrib2fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib2fvARB | (I[F)V | glVertexAttrib2fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib2svARB | (ILjava/nio/ShortBuffer;)V | glVertexAttrib2sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib2svARB | (I[S)V | glVertexAttrib2sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib2dvARB | (ILjava/nio/DoubleBuffer;)V | glVertexAttrib2dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib2dvARB | (I[D)V | glVertexAttrib2dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3fvARB | (ILjava/nio/FloatBuffer;)V | glVertexAttrib3fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3fvARB | (I[F)V | glVertexAttrib3fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3svARB | (ILjava/nio/ShortBuffer;)V | glVertexAttrib3sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3svARB | (I[S)V | glVertexAttrib3sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3dvARB | (ILjava/nio/DoubleBuffer;)V | glVertexAttrib3dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib3dvARB | (I[D)V | glVertexAttrib3dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4fvARB | (ILjava/nio/FloatBuffer;)V | glVertexAttrib4fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4fvARB | (I[F)V | glVertexAttrib4fv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4svARB | (ILjava/nio/ShortBuffer;)V | glVertexAttrib4sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4svARB | (I[S)V | glVertexAttrib4sv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4dvARB | (ILjava/nio/DoubleBuffer;)V | glVertexAttrib4dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4dvARB | (I[D)V | glVertexAttrib4dv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4ivARB | (ILjava/nio/IntBuffer;)V | glVertexAttrib4iv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4ivARB | (I[I)V | glVertexAttrib4iv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4bvARB | (ILjava/nio/ByteBuffer;)V | glVertexAttrib4bv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4ubvARB | (ILjava/nio/ByteBuffer;)V | glVertexAttrib4ubv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4usvARB | (ILjava/nio/ShortBuffer;)V | glVertexAttrib4usv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4usvARB | (I[S)V | glVertexAttrib4usv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4uivARB | (ILjava/nio/IntBuffer;)V | glVertexAttrib4uiv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4uivARB | (I[I)V | glVertexAttrib4uiv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NbvARB | (ILjava/nio/ByteBuffer;)V | glVertexAttrib4Nbv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NsvARB | (ILjava/nio/ShortBuffer;)V | glVertexAttrib4Nsv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NsvARB | (I[S)V | glVertexAttrib4Nsv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NivARB | (ILjava/nio/IntBuffer;)V | glVertexAttrib4Niv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NivARB | (I[I)V | glVertexAttrib4Niv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NubvARB | (ILjava/nio/ByteBuffer;)V | glVertexAttrib4Nubv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NusvARB | (ILjava/nio/ShortBuffer;)V | glVertexAttrib4Nusv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NusvARB | (I[S)V | glVertexAttrib4Nusv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NuivARB | (ILjava/nio/IntBuffer;)V | glVertexAttrib4Nuiv",
        "org/lwjgl/opengl/ARBVertexProgram | glVertexAttrib4NuivARB | (I[I)V | glVertexAttrib4Nuiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI1ivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI1iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI1ivEXT | (I[I)V | glVertexAttribI1iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI1uivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI1uiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI1uivEXT | (I[I)V | glVertexAttribI1uiv",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI1EXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI1",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI1uEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI1u",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI2ivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI2iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI2ivEXT | (I[I)V | glVertexAttribI2iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI2uivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI2uiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI2uivEXT | (I[I)V | glVertexAttribI2uiv",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI2EXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI2",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI2uEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI2u",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI3ivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI3iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI3ivEXT | (I[I)V | glVertexAttribI3iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI3uivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI3uiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI3uivEXT | (I[I)V | glVertexAttribI3uiv",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI3EXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI3",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI3uEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI3u",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4ivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI4iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4ivEXT | (I[I)V | glVertexAttribI4iv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4uivEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI4uiv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4uivEXT | (I[I)V | glVertexAttribI4uiv",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4EXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI4",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4uEXT | (ILjava/nio/IntBuffer;)V | glVertexAttribI4u",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4bvEXT | (ILjava/nio/ByteBuffer;)V | glVertexAttribI4bv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4svEXT | (ILjava/nio/ShortBuffer;)V | glVertexAttribI4sv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4svEXT | (I[S)V | glVertexAttribI4sv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4ubvEXT | (ILjava/nio/ByteBuffer;)V | glVertexAttribI4ubv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4usvEXT | (ILjava/nio/ShortBuffer;)V | glVertexAttribI4usv",
        "org/lwjgl/opengl/EXTGPUShader4 | glVertexAttribI4usvEXT | (I[S)V | glVertexAttribI4usv",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4EXT | (ILjava/nio/ByteBuffer;)V | glVertexAttribI4",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4EXT | (ILjava/nio/ShortBuffer;)V | glVertexAttribI4",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4uEXT | (ILjava/nio/ByteBuffer;)V | glVertexAttribI4u",
        "org/lwjgl/opengl/EXTGpuShader4 | glVertexAttribI4uEXT | (ILjava/nio/ShortBuffer;)V | glVertexAttribI4u",
    })
    void aliasIsRedirected(String owner, String name, String desc, String expectedName) throws ClassNotFoundException {
        assertEquals(desc, assertRedirected(owner, name, desc, expectedName).desc);
        assertTrue(glsmDeclares(expectedName, desc), () -> GLSMRedirector.getTargetOwner(expectedName) + " lacks " + expectedName + desc);
        assertTrue(debugSeen().isEmpty());
    }

    @ParameterizedTest(name = "{0}.{1}{2}")
    @CsvSource(delimiter = '|', value = {
        "org/lwjgl/opengl/GL11 | glPopMatrix | ()V",
        "org/lwjgl/opengl/GL11 | glReadPixels | (IIIIIIJ)V",
        "org/lwjgl/opengl/GL11C | glReadPixels | (IIIIIIJ)V",
        "org/lwjgl/opengl/GL11 | glGetTexImage | (IIIIJ)V",
        "org/lwjgl/opengl/Util | checkGLError | ()V",
        "org/lwjgl/opengl/GL30 | glGetInteger | (II)I",
        "org/lwjgl/opengl/GL31C | glGetIntegeri | (II)I",
        "org/lwjgl/opengl/GL30 | glGetIntegeri_v | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30 | glGetBooleani_v | (IILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL33 | glGenSamplers | ()I",
        "org/lwjgl/opengl/GL33 | glGenSamplers | (Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL33C | glGenSamplers | ([I)V",
        "org/lwjgl/opengl/GL33 | glGenSamplers | ([I)V",
        "org/lwjgl/opengl/GL33 | glDeleteSamplers | (I)V",
        "org/lwjgl/opengl/GL33 | glDeleteSamplers | (Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL33C | glDeleteSamplers | ([I)V",
        "org/lwjgl/opengl/GL33 | glDeleteSamplers | ([I)V",
        "org/lwjgl/opengl/GL44 | glBindSamplers | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44C | glBindSamplers | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44 | glBindSamplers | (I[I)V",
        "org/lwjgl/opengl/ARBMultiBind | glBindSamplers | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBMultiBind | glBindSamplers | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBMultiBind | glBindSamplers | (I[I)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glGenSamplers | ()I",
        "org/lwjgl/opengl/ARBSamplerObjects | glGenSamplers | (Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glGenSamplers | ([I)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glDeleteSamplers | (I)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glDeleteSamplers | (Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glDeleteSamplers | ([I)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glIsSampler | (I)Z",
        "org/lwjgl/opengl/ARBSamplerObjects | glBindSampler | (II)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glSamplerParameteri | (III)V",
        "org/lwjgl/opengl/ARBSamplerObjects | glSamplerParameterf | (IIF)V",
        "org/lwjgl/opengl/GL43 | glGetDebugMessageLog | (ILjava/nio/IntBuffer;Ljava/nio/IntBuffer;Ljava/nio/IntBuffer;Ljava/nio/IntBuffer;Ljava/nio/IntBuffer;Ljava/nio/ByteBuffer;)I",
        "org/lwjgl/opengl/GL30 | glFramebufferTexture1D | (IIIII)V",
        "org/lwjgl/opengl/GL30 | glFramebufferTexture3D | (IIIIII)V",
        "org/lwjgl/opengl/GL30 | glFramebufferTextureLayer | (IIIII)V",
        "org/lwjgl/opengl/GL30C | glDeleteFramebuffers | ([I)V",
        "org/lwjgl/opengl/GL11C | glDeleteTextures | ([I)V",
        "org/lwjgl/opengl/GL11C | glGenTextures | ([I)V",
        "org/lwjgl/opengl/GL44 | glBindTextures | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44C | glBindTextures | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44 | glBindTextures | (I[I)V",
        "org/lwjgl/opengl/GL44 | glBindImageTextures | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44C | glBindImageTextures | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44 | glBindImageTextures | (I[I)V",
        "org/lwjgl/opengl/GL45 | glBindTextureUnit | (II)V",
        "org/lwjgl/opengl/GL45 | glCreateTextures | (I)I",
        "org/lwjgl/opengl/GL45C | glCreateTextures | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL45C | glCreateTextures | (I[I)V",
        "org/lwjgl/opengl/GL45 | glNamedFramebufferTexture | (IIII)V",
        "org/lwjgl/opengl/GL45 | glNamedFramebufferTextureLayer | (IIIII)V",
        "org/lwjgl/opengl/ARBDirectStateAccess | glNamedFramebufferRenderbuffer | (IIII)V",
        "org/lwjgl/opengl/EXTDirectStateAccess | glNamedFramebufferTexture1DEXT | (IIIII)V",
        "org/lwjgl/opengl/EXTDirectStateAccess | glNamedFramebufferTexture2DEXT | (IIIII)V",
        "org/lwjgl/opengl/EXTDirectStateAccess | glNamedFramebufferTexture3DEXT | (IIIIII)V",
        "org/lwjgl/opengl/EXTDirectStateAccess | glNamedFramebufferTextureEXT | (IIII)V",
        "org/lwjgl/opengl/EXTDirectStateAccess | glNamedFramebufferTextureFaceEXT | (IIIII)V",
        "org/lwjgl/opengl/EXTDirectStateAccess | glBindMultiTextureEXT | (III)V",
        "org/lwjgl/opengl/ARBShaderImageLoadStore | glBindImageTexture | (IIIZIII)V",
        "org/lwjgl/opengl/GL30 | glEnablei | (II)V",
        "org/lwjgl/opengl/GL30 | glDisablei | (II)V",
        "org/lwjgl/opengl/GL33C | glEnablei | (II)V",
        "org/lwjgl/opengl/GL33C | glDisablei | (II)V",
        "org/lwjgl/opengl/GL43 | glCopyImageSubData | (IIIIIIIIIIIIIII)V",
        "org/lwjgl/opengl/GL31 | glTexBuffer | (III)V",
        "org/lwjgl/opengl/GL31C | glTexBuffer | (III)V",
        "org/lwjgl/opengl/GL43 | glTexBufferRange | (IIIJJ)V",
        "org/lwjgl/opengl/GL43C | glTexBufferRange | (IIIJJ)V",
        "org/lwjgl/opengl/ARBTextureBufferRange | glTexBufferRange | (IIIJJ)V",
        "org/lwjgl/opengl/GL11 | glTexImage1D | (IIIIIIILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexImage1D | (IIIIIIILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexImage1D | (IIIIIIILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexImage1D | (IIIIIIILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexImage1D | (IIIIIIIJ)V",
        "org/lwjgl/opengl/GL11 | glTexImage2D | (IIIIIIIILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexImage3D | (IIIIIIIIILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexImage3D | (IIIIIIIIILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexImage3D | (IIIIIIIIILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexImage3D | (IIIIIIIIIJ)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage1D | (IIIIIILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage1D | (IIIIIILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage1D | (IIIIIILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage1D | (IIIIIILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage1D | (IIIIIIJ)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage2D | (IIIIIIIILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage2D | (IIIIIIIILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL11 | glTexSubImage2D | (IIIIIIIILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexSubImage3D | (IIIIIIIIIILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexSubImage3D | (IIIIIIIIIILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexSubImage3D | (IIIIIIIIIILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexSubImage3D | (IIIIIIIIIILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL12 | glTexSubImage3D | (IIIIIIIIIIJ)V",
        "org/lwjgl/opengl/GL40 | glBlendFunci | (III)V",
        "org/lwjgl/opengl/GL40 | glBlendFuncSeparatei | (IIIII)V",
        "org/lwjgl/opengl/GL40 | glBlendEquationi | (II)V",
        "org/lwjgl/opengl/GL40 | glBlendEquationSeparatei | (III)V",
        "org/lwjgl/opengl/GL30 | glColorMaski | (IZZZZ)V",
        "org/lwjgl/opengl/GL30 | glIsEnabledi | (II)Z",
        "org/lwjgl/opengl/GL30 | glClampColor | (II)V",
        "org/lwjgl/opengl/GL30 | glGetBoolean | (IILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL30 | glGetInteger | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL41 | glGetFloat | (IILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL41 | glGetDouble | (IILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL30 | glGetBooleani | (II)Z",
        "org/lwjgl/opengl/GL30 | glGetIntegeri_v | (II[I)V",
        "org/lwjgl/opengl/GL41 | glGetFloati | (II)F",
        "org/lwjgl/opengl/GL41 | glGetFloati_v | (IILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL41 | glGetFloati_v | (II[F)V",
        "org/lwjgl/opengl/GL41 | glGetDoublei | (II)D",
        "org/lwjgl/opengl/GL41 | glGetDoublei_v | (IILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL41 | glGetDoublei_v | (II[D)V",
        "org/lwjgl/opengl/GL32 | glGetInteger64 | (I)J",
        "org/lwjgl/opengl/GL32 | glGetInteger64 | (IILjava/nio/LongBuffer;)V",
        "org/lwjgl/opengl/GL32 | glGetInteger64 | (ILjava/nio/LongBuffer;)V",
        "org/lwjgl/opengl/GL32 | glGetInteger64v | (ILjava/nio/LongBuffer;)V",
        "org/lwjgl/opengl/GL32 | glGetInteger64v | (I[J)V",
        "org/lwjgl/opengl/GL32 | glGetInteger64i | (II)J",
        "org/lwjgl/opengl/GL32 | glGetInteger64i_v | (IILjava/nio/LongBuffer;)V",
        "org/lwjgl/opengl/GL32 | glGetInteger64i_v | (II[J)V",
        "org/lwjgl/opengl/GL32 | glProvokingVertex | (I)V",
        "org/lwjgl/opengl/GL32 | glSampleMaski | (II)V",
        "org/lwjgl/opengl/GL40 | glMinSampleShading | (F)V",
        "org/lwjgl/opengl/GL40 | glPatchParameteri | (II)V",
        "org/lwjgl/opengl/GL40 | glPatchParameterfv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL40 | glPatchParameterfv | (I[F)V",
        "org/lwjgl/opengl/GL40 | glPatchParameter | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL41 | glViewportIndexedf | (IFFFF)V",
        "org/lwjgl/opengl/GL41 | glViewportIndexedfv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL41 | glViewportIndexedfv | (I[F)V",
        "org/lwjgl/opengl/GL41 | glViewportIndexed | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL41 | glViewportArrayv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL41 | glViewportArrayv | (I[F)V",
        "org/lwjgl/opengl/GL41 | glViewportArray | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL41 | glScissorIndexed | (IIIII)V",
        "org/lwjgl/opengl/GL41 | glScissorIndexed | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL41 | glScissorIndexedv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL41 | glScissorIndexedv | (I[I)V",
        "org/lwjgl/opengl/GL41 | glScissorArrayv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL41 | glScissorArrayv | (I[I)V",
        "org/lwjgl/opengl/GL41 | glScissorArray | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL41 | glDepthRangeIndexed | (IDD)V",
        "org/lwjgl/opengl/GL41 | glDepthRangeArrayv | (ILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL41 | glDepthRangeArrayv | (I[D)V",
        "org/lwjgl/opengl/GL41 | glDepthRangeArray | (ILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL45 | glClipControl | (II)V",
        "org/lwjgl/opengl/GL43 | glPushDebugGroup | (IILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glViewportIndexedf | (IFFFF)V",
        "org/lwjgl/opengl/ARBViewportArray | glViewportIndexedfv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glViewportIndexedfv | (I[F)V",
        "org/lwjgl/opengl/ARBViewportArray | glViewportArrayv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glViewportArrayv | (I[F)V",
        "org/lwjgl/opengl/ARBViewportArray | glScissorIndexed | (IIIII)V",
        "org/lwjgl/opengl/ARBViewportArray | glScissorIndexedv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glScissorIndexedv | (I[I)V",
        "org/lwjgl/opengl/ARBViewportArray | glScissorArrayv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glScissorArrayv | (I[I)V",
        "org/lwjgl/opengl/ARBViewportArray | glDepthRangeIndexed | (IDD)V",
        "org/lwjgl/opengl/ARBViewportArray | glDepthRangeArrayv | (ILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glDepthRangeArrayv | (I[D)V",
        "org/lwjgl/opengl/ARBViewportArray | glGetFloati | (II)F",
        "org/lwjgl/opengl/ARBViewportArray | glGetFloati_v | (IILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glGetFloati_v | (II[F)V",
        "org/lwjgl/opengl/ARBViewportArray | glGetDoublei | (II)D",
        "org/lwjgl/opengl/ARBViewportArray | glGetDoublei_v | (IILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/ARBViewportArray | glGetDoublei_v | (II[D)V",
        "org/lwjgl/opengl/ARBClipControl | glClipControl | (II)V",
        "org/lwjgl/opengl/ARBTextureMultisample | glSampleMaski | (II)V",
        "org/lwjgl/opengl/ARBTessellationShader | glPatchParameteri | (II)V",
        "org/lwjgl/opengl/ARBTessellationShader | glPatchParameterfv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/ARBTessellationShader | glPatchParameterfv | (I[F)V",
        "org/lwjgl/opengl/ARBCopyImage | glCopyImageSubData | (IIIIIIIIIIIIIII)V",
        "org/lwjgl/opengl/ARBProvokingVertex | glProvokingVertex | (I)V",
        "org/lwjgl/opengl/ARBSync | glGetInteger64 | (I)J",
        "org/lwjgl/opengl/ARBSync | glGetInteger64 | (ILjava/nio/LongBuffer;)V",
        "org/lwjgl/opengl/ARBSync | glGetInteger64v | (ILjava/nio/LongBuffer;)V",
        "org/lwjgl/opengl/ARBSync | glGetInteger64v | (I[J)V",
        "org/lwjgl/opengl/ARBUniformBufferObject | glGetIntegeri | (II)I",
        "org/lwjgl/opengl/ARBUniformBufferObject | glGetIntegeri_v | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBUniformBufferObject | glGetIntegeri_v | (II[I)V",
        "org/lwjgl/opengl/GL43 | glBindVertexBuffer | (IIJI)V",
        "org/lwjgl/opengl/GL43 | glVertexAttribFormat | (IIIZI)V",
        "org/lwjgl/opengl/GL43 | glVertexAttribIFormat | (IIII)V",
        "org/lwjgl/opengl/GL43 | glVertexAttribBinding | (II)V",
        "org/lwjgl/opengl/GL43 | glVertexBindingDivisor | (II)V",
        "org/lwjgl/opengl/GL43C | glBindVertexBuffer | (IIJI)V",
        "org/lwjgl/opengl/GL43C | glVertexAttribFormat | (IIIZI)V",
        "org/lwjgl/opengl/GL43C | glVertexAttribIFormat | (IIII)V",
        "org/lwjgl/opengl/GL43C | glVertexAttribBinding | (II)V",
        "org/lwjgl/opengl/GL43C | glVertexBindingDivisor | (II)V",
        "org/lwjgl/opengl/ARBVertexAttribBinding | glBindVertexBuffer | (IIJI)V",
        "org/lwjgl/opengl/ARBVertexAttribBinding | glVertexAttribFormat | (IIIZI)V",
        "org/lwjgl/opengl/ARBVertexAttribBinding | glVertexAttribIFormat | (IIII)V",
        "org/lwjgl/opengl/ARBVertexAttribBinding | glVertexAttribBinding | (II)V",
        "org/lwjgl/opengl/ARBVertexAttribBinding | glVertexBindingDivisor | (II)V",
        "org/lwjgl/opengl/GL44 | glBindVertexBuffers | (IILjava/nio/IntBuffer;Lorg/lwjgl/PointerBuffer;Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44 | glBindVertexBuffers | (ILjava/nio/IntBuffer;Lorg/lwjgl/PointerBuffer;Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44 | glBindVertexBuffers | (I[ILorg/lwjgl/PointerBuffer;[I)V",
        "org/lwjgl/opengl/GL44C | glBindVertexBuffers | (ILjava/nio/IntBuffer;Lorg/lwjgl/PointerBuffer;Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL44C | glBindVertexBuffers | (I[ILorg/lwjgl/PointerBuffer;[I)V",
        "org/lwjgl/opengl/ARBMultiBind | glBindVertexBuffers | (IILjava/nio/IntBuffer;Lorg/lwjgl/PointerBuffer;Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBMultiBind | glBindVertexBuffers | (ILjava/nio/IntBuffer;Lorg/lwjgl/PointerBuffer;Ljava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/ARBMultiBind | glBindVertexBuffers | (I[ILorg/lwjgl/PointerBuffer;[I)V",
        "org/lwjgl/opengl/GL20 | glGetVertexAttrib | (IILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL20 | glGetVertexAttrib | (IILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL20 | glGetVertexAttrib | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL20 | glGetVertexAttribPointer | (IIJ)Ljava/nio/ByteBuffer;",
        "org/lwjgl/opengl/GL20 | glGetVertexAttribPointer | (IILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribi | (II)I",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribiv | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribiv | (II[I)V",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribfv | (IILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribfv | (II[F)V",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribdv | (IILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribdv | (II[D)V",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribPointer | (II)J",
        "org/lwjgl/opengl/GL20C | glGetVertexAttribPointerv | (IILorg/lwjgl/PointerBuffer;)V",
        "org/lwjgl/opengl/GL30 | glGetVertexAttribI | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30 | glGetVertexAttribIu | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glGetVertexAttribIi | (II)I",
        "org/lwjgl/opengl/GL30C | glGetVertexAttribIiv | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glGetVertexAttribIiv | (II[I)V",
        "org/lwjgl/opengl/GL30C | glGetVertexAttribIui | (II)I",
        "org/lwjgl/opengl/GL30C | glGetVertexAttribIuiv | (IILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glGetVertexAttribIuiv | (II[I)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib1f | (IF)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1f | (IF)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib1s | (IS)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1s | (IS)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib1d | (ID)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1d | (ID)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib2d | (IDD)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib2d | (IDD)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib3s | (ISSS)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3s | (ISSS)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib3d | (IDDD)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3d | (IDDD)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib4s | (ISSSS)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4s | (ISSSS)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib4d | (IDDDD)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4d | (IDDDD)V",
        "org/lwjgl/opengl/GL20 | glVertexAttrib4Nub | (IBBBB)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nub | (IBBBB)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI1i | (II)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI1i | (II)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI1ui | (II)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI1ui | (II)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI2i | (III)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI2i | (III)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI2ui | (III)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI2ui | (III)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI3i | (IIII)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI3i | (IIII)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI3ui | (IIII)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI3ui | (IIII)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4i | (IIIII)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4i | (IIIII)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4ui | (IIIII)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4ui | (IIIII)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1fv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1fv | (I[F)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1sv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1sv | (I[S)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1dv | (ILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib1dv | (I[D)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib2fv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib2fv | (I[F)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib2sv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib2sv | (I[S)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib2dv | (ILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib2dv | (I[D)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3fv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3fv | (I[F)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3sv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3sv | (I[S)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3dv | (ILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib3dv | (I[D)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4fv | (ILjava/nio/FloatBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4fv | (I[F)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4sv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4sv | (I[S)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4dv | (ILjava/nio/DoubleBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4dv | (I[D)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4iv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4iv | (I[I)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4bv | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4ubv | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4usv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4usv | (I[S)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4uiv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4uiv | (I[I)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nbv | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nsv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nsv | (I[S)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Niv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Niv | (I[I)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nubv | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nusv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nusv | (I[S)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nuiv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL20C | glVertexAttrib4Nuiv | (I[I)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI1iv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI1iv | (I[I)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI1uiv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI1uiv | (I[I)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI1 | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI1u | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI2iv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI2iv | (I[I)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI2uiv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI2uiv | (I[I)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI2 | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI2u | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI3iv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI3iv | (I[I)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI3uiv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI3uiv | (I[I)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI3 | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI3u | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4iv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4iv | (I[I)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4uiv | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4uiv | (I[I)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4 | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4u | (ILjava/nio/IntBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4bv | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4sv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4sv | (I[S)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4ubv | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4usv | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL30C | glVertexAttribI4usv | (I[S)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4 | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4 | (ILjava/nio/ShortBuffer;)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4u | (ILjava/nio/ByteBuffer;)V",
        "org/lwjgl/opengl/GL30 | glVertexAttribI4u | (ILjava/nio/ShortBuffer;)V",
    })
    void redirectsToADeclaredGlsmTarget(String owner, String name, String desc) throws ClassNotFoundException {
        for (boolean aware : new boolean[]{false, true}) {
            final String call = owner + "." + name + desc + (aware ? " aware" : "");
            final ClassNode cn = makeClassWithMethodCall(owner, name, desc);
            assertTrue(new GLSMRedirector().transformClassNode("com.example.TestClass", cn, aware), call);
            final MethodInsnNode target = firstCall(cn);
            assertEquals(GLSMRedirector.getTargetOwner(name), target.owner, call);
            assertEquals(name, target.name, call);
            assertEquals(desc, target.desc, call);
            assertTrue(glsmDeclares(target.name, target.desc), () -> target.owner + " lacks the target of " + call);
        }
        assertTrue(unmappedSeen().isEmpty(), () -> "unexpected reports: " + unmappedSeen());
    }

    @Test
    void glSyncObjectFormsAreNotReported() {
        final String[][] cases = {
            {"org/lwjgl/opengl/GL32", "glFenceSync", "(II)Lorg/lwjgl/opengl/GLSync;"},
            {"org/lwjgl/opengl/GL32", "glClientWaitSync", "(Lorg/lwjgl/opengl/GLSync;IJ)I"},
            {"org/lwjgl/opengl/ARBSync", "glWaitSync", "(Lorg/lwjgl/opengl/GLSync;IJ)V"},
            {"org/lwjgl/opengl/ARBSync", "glDeleteSync", "(Lorg/lwjgl/opengl/GLSync;)V"},
        };
        for (String[] c : cases) {
            final ClassNode cn = makeClassWithMethodCall(c[0], c[1], c[2]);
            assertFalse(new GLSMRedirector().transformClassNode("com.example.TestClass", cn));
        }
        assertTrue(unmappedSeen().isEmpty());
    }

    private static final String AWARE_SHIM = "com/gtnewhorizons/angelica/gpu/compat/AwareGLDebugShim";
    private static final String CALLBACK_I = "Lorg/lwjgl/opengl/GLDebugMessageCallbackI;";

    @ParameterizedTest(name = "{0}.{1}{2}")
    @CsvSource(delimiter = '|', value = {
        "org/lwjgl/opengl/GL43 | glDebugMessageCallback | (Lorg/lwjgl/opengl/GLDebugMessageCallbackI;J)V",
        "org/lwjgl/opengl/GLUtil | setupDebugMessageCallback | ()Lorg/lwjgl/system/Callback;",
        "org/lwjgl/opengl/GLUtil | setupDebugMessageCallback | (Ljava/io/PrintStream;)Lorg/lwjgl/system/Callback;",
    })
    void awareDebugCallbackSetupTargetsTheAwareShim(String owner, String name, String desc) {
        final ClassNode cn = makeClassWithMethodCall(owner, name, desc);

        assertTrue(new GLSMRedirector().transformClassNode("com.example.TestClass", cn, true));

        assertEquals(AWARE_SHIM, firstCall(cn).owner, "GLSM cannot carry an org.lwjgl-typed descriptor for an aware caller");
        assertEquals(name, firstCall(cn).name);
    }

    @ParameterizedTest(name = "{0}.{1}{2}")
    @CsvSource(delimiter = '|', value = {
        "org/lwjgl/opengl/GL | getCapabilities | ()Lorg/lwjgl/opengl/GLCapabilities;",
        "org/lwjgl/opengl/GL | setCapabilities | (Lorg/lwjgl/opengl/GLCapabilities;)V",
        "org/lwjgl/opengl/GL | getFunctionProvider | ()Lorg/lwjgl/system/FunctionProvider;",
        "org/lwjgl/opengl/GLCapabilities | getAddressBuffer | ()Lorg/lwjgl/PointerBuffer;",
        "org/lwjgl/opengl/GLDebugMessageCallback | create | (Lorg/lwjgl/opengl/GLDebugMessageCallbackI;)Lorg/lwjgl/opengl/GLDebugMessageCallback;",
    })
    void awareSafeLwjglTypedMembersAreNeitherRedirectedNorReported(String owner, String name, String desc) {
        final ClassNode cn = makeClassWithMethodCall(owner, name, desc);

        assertFalse(new GLSMRedirector().transformClassNode("com.example.TestClass", cn, true));

        assertEquals(owner, firstCall(cn).owner);
        assertTrue(unmappedSeen().isEmpty(), () -> "must not be reported: " + unmappedSeen());
    }

    @Test
    void awareUnroutableCallIsReported() {
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/GL32C", "glSomethingExotic", "(" + CALLBACK_I + ")V");

        new GLSMRedirector().transformClassNode("com.example.TestClass", cn, true);

        assertTrue(unmappedSeen().stream().anyMatch(s -> s.startsWith("aware ") && s.contains("glSomethingExotic")), () -> "expected an aware-unroutable report, got " + unmappedSeen());
    }

    @Test
    void nonAwareCallerNeverTargetsTheAwareShim() {
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/GL43", "glDebugMessageCallback", "(" + CALLBACK_I + "J)V");

        new GLSMRedirector().transformClassNode("com.example.TestClass", cn, false);

        assertFalse(AWARE_SHIM.equals(firstCall(cn).owner));
    }

    @Test
    void awareGetCapabilitiesDoesNotFailFastEvenInStrictMode() {
        Reflect.setStaticFinal(SystemProperties.class, "UNMAPPED_GL", UnmappedGLMode.class, UnmappedGLMode.STRICT);
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/GL", "getCapabilities", "()Lorg/lwjgl/opengl/GLCapabilities;");

        assertDoesNotThrow(() -> new GLSMRedirector().transformClassNode("com.example.TestClass", cn, true));
    }

    @Test
    void awareDispatchingMembersOnTheGLClassAreStillReported() {
        final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/GL", "createCapabilities", "(Z)Lorg/lwjgl/opengl/GLCapabilities;");

        new GLSMRedirector().transformClassNode("com.example.TestClass", cn, true);

        assertTrue(unmappedSeen().stream().anyMatch(s -> s.startsWith("aware ") && s.contains("createCapabilities")), () -> "expected a report, got " + unmappedSeen());
    }

    @Test
    void awareUnroutableFailFastIsNotOneShot() {
        Reflect.setStaticFinal(SystemProperties.class, "UNMAPPED_GL", UnmappedGLMode.class, UnmappedGLMode.STRICT);
        for (int i = 0; i < 2; i++) {
            final ClassNode cn = makeClassWithMethodCall("org/lwjgl/opengl/GL32C", "glSomethingExotic", "(" + CALLBACK_I + ")V");
            final int attempt = i;
            assertThrows(IllegalStateException.class, () -> new GLSMRedirector().transformClassNode("com.example.TestClass", cn, true), () -> "attempt " + attempt + " must still fail");
        }
    }
}
