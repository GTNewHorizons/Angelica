package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.spirv.object.ShaderObject;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StageDiskCacheTest {

    private static final String RAW = """
        #version 460 core
        in vec3 a_PosId;
        void main() {
            gl_Position = vec4(a_PosId, 1.0);
        }
        """;

    private static final String PFB_FRAG = """
        #version 460 core
        uniform float frameTimeCounter;
        layout(location = 0) out vec4 fragColor;
        void main() {
            fragColor = vec4(frameTimeCounter);
        }
        """;

    private static final String BROKEN = """
        #version 460 core
        void main() { undeclared_var = 1.0; }
        """;

    private static final String REDEFINES_CLAMP = """
        #version 330 core
        in vec4 uv;
        layout(location = 0) out vec4 color;
        float clamp(float min, float f, float max) {
            if (f > max) f = max;
            if (f < min) f = min;
            return f;
        }
        void main() {
            color = vec4(clamp(0.0, uv.x, 1.0), clamp(0.0, uv.y, 1.0), 0.0, 1.0);
        }
        """;

    private static final byte[] POISON_SPIRV = {1, 2, 3, 4, 5, 6, 7, 8};

    private static final SdlStageStore STORE = new SdlStageStore(Device::new);

    private static final PerFrameUniformBlock BLOCK_A = new PerFrameUniformBlock(List.of(new Member("frameTimeCounter", UniformType.FLOAT)));

    private static final PerFrameUniformBlock BLOCK_B = new PerFrameUniformBlock(List.of(
        new Member("frameTimeCounter", UniformType.FLOAT),
        new Member("rainStrength", UniformType.FLOAT)));

    @BeforeEach
    @AfterEach
    void cleanup() {
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
        ShaderManager.clearPrewarmCache();
        GlslVulkanPreprocess.clearCache();
        GLSMHooks.perFrameUniformBlock = null;
        GLSMHooks.perPassUniformBlock = null;
        Reflect.setStatic(BackendOptions.class, "configPrecisePosition", true);
    }

    private static byte[] poison(String marker) {
        final StageReflection reflection = new StageReflection(
            ResourceCounts.EMPTY, List.of(marker), List.of(), List.of(), List.of(), 0, List.of(), List.of(), List.of(),
            -1, 0, 0, 0, 0, BlockReflection.emptyBlocks(), List.of(), false);
        return ShaderStageSerializer.encode(POISON_SPIRV, reflection, ShaderManager.GraphicsBindingMap.EMPTY, Set.of("poison_bool"), Map.of("poison_default", new int[] {7}), "poison_source");
    }

    @Test
    void prewarmHitReturnsTheStoredEntry(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        ShaderManager.prewarmSpirv(RAW, GL20.GL_VERTEX_SHADER);
        final ShaderDiskCache.Key key = STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, null, null, false);
        assertNotNull(ShaderDiskCache.get(key), "a successful prewarm must be stored");

        ShaderManager.clearPrewarmCache();
        ShaderDiskCache.put(key, poison("poison_sampler"));
        ShaderManager.prewarmSpirv(RAW, GL20.GL_VERTEX_SHADER);

        final ShaderManager sm = new ShaderManager(new Device());
        final int shader = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(shader, RAW);
        assertEquals("poison_source", sm.getShader(shader).source);
        sm.compileShader(shader);

        final ShaderObject<ShaderManager.GraphicsBindingMap> obj = sm.getShader(shader);
        assertTrue(obj.compiled);
        assertEquals(List.of("poison_sampler"), obj.reflection.samplerNames());
        assertEquals(Set.of("poison_bool"), obj.boolUniforms);
        assertArrayEquals(new int[] {7}, obj.compiledUniformDefaults.get("poison_default"));
        assertArrayEquals(POISON_SPIRV, ShaderCacheIO.toHeap(obj.spirv));
        sm.deleteShader(shader);
    }

    @Test
    void prewarmHitDoesNotShareTheSpirvBufferBetweenShaders(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        ShaderManager.prewarmSpirv(RAW, GL20.GL_VERTEX_SHADER);
        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(RAW, GL20.GL_VERTEX_SHADER);

        final ShaderManager sm = new ShaderManager(new Device());
        final int a = sm.createShader(GL20.GL_VERTEX_SHADER);
        final int b = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(a, RAW);
        sm.shaderSource(b, RAW);
        sm.compileShader(a);
        sm.compileShader(b);

        final ShaderObject<ShaderManager.GraphicsBindingMap> objA = sm.getShader(a);
        final ShaderObject<ShaderManager.GraphicsBindingMap> objB = sm.getShader(b);
        assertTrue(objA.compiled && objB.compiled);
        assertTrue(objA.spirv != objB.spirv);
        assertArrayEquals(ShaderCacheIO.toHeap(objA.spirv), ShaderCacheIO.toHeap(objB.spirv));
        sm.deleteShader(a);
        sm.deleteShader(b);
    }

    @Test
    void shaderSourceFallbackHitReturnsTheStoredEntry(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        final ShaderManager first = new ShaderManager(new Device());
        final int a = first.createShader(GL20.GL_VERTEX_SHADER);
        first.shaderSource(a, RAW);
        first.compileShader(a);
        assertTrue(first.getShader(a).compiled);
        final String transformed = first.getShader(a).source;
        final ShaderDiskCache.Key key = STORE.stageKey(transformed, GL20.GL_VERTEX_SHADER, false);
        assertNotNull(ShaderDiskCache.get(key), "a successful stage compile must be stored");
        assertFalse(Files.exists(dir.resolve("spirv")), "the stage entry already holds the SPIR-V");
        first.deleteShader(a);

        ShaderManager.clearPrewarmCache();
        ShaderDiskCache.put(key, poison("poison_sampler"));

        final ShaderManager sm = new ShaderManager(new Device());
        final int b = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(b, RAW);
        assertEquals(transformed, sm.getShader(b).source, "the transformed source must be available without compiling");
        sm.compileShader(b);

        final ShaderObject<ShaderManager.GraphicsBindingMap> obj = sm.getShader(b);
        assertTrue(obj.compiled);
        assertEquals(List.of("poison_sampler"), obj.reflection.samplerNames());
        assertArrayEquals(POISON_SPIRV, ShaderCacheIO.toHeap(obj.spirv));
        sm.deleteShader(b);
    }

    @Test
    void failedCompileStoresNothing(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        ShaderManager.prewarmSpirv(BROKEN, GL20.GL_VERTEX_SHADER);
        assertNull(ShaderDiskCache.get(STORE.prewarmKey(BROKEN, GL20.GL_VERTEX_SHADER, null, null, false)));

        final ShaderManager sm = new ShaderManager(new Device());
        final int shader = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(shader, BROKEN);
        sm.compileShader(shader);
        assertFalse(sm.getShader(shader).compiled);
        assertNull(ShaderDiskCache.get(STORE.stageKey(sm.getShader(shader).source, GL20.GL_VERTEX_SHADER, false)));
        sm.deleteShader(shader);
    }

    @Test
    void redefinedBuiltinCompilesAndIsStored(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        ShaderManager.prewarmSpirv(REDEFINES_CLAMP, GL20.GL_FRAGMENT_SHADER);
        assertNotNull(ShaderDiskCache.get(STORE.prewarmKey(REDEFINES_CLAMP, GL20.GL_FRAGMENT_SHADER, null, null, false)));

        ShaderManager.clearPrewarmCache();
        final ShaderManager sm = new ShaderManager(new Device());
        final int shader = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(shader, REDEFINES_CLAMP);
        sm.compileShader(shader);
        assertTrue(sm.getShader(shader).compiled);
        assertNotNull(ShaderDiskCache.get(STORE.stageKey(sm.getShader(shader).source, GL20.GL_FRAGMENT_SHADER, false)));
        sm.deleteShader(shader);
    }

    @Test
    void linkLogNamesTheMissingAndUncompiledStages() {
        final ShaderManager sm = new ShaderManager(new Device());
        final int program = sm.createProgram();
        sm.linkProgram(program);
        assertEquals("Vertex shader missing; Fragment shader missing", sm.getProgramInfoLog(program));

        final int shader = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(shader, BROKEN);
        sm.compileShader(shader);
        sm.attachShader(program, shader);
        sm.linkProgram(program);
        assertEquals("Vertex shader not compiled; Fragment shader missing", sm.getProgramInfoLog(program));
    }

    @Test
    void corruptEntryFallsBackToCompilingAndIsReplaced(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        final ShaderDiskCache.Key key = STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, null, null, false);
        ShaderDiskCache.put(key, new byte[] {9, 9, 9});
        ShaderManager.prewarmSpirv(RAW, GL20.GL_VERTEX_SHADER);
        assertNotNull(ShaderStageSerializer.decode(ShaderDiskCache.get(key)));
    }

    @Test
    void computePrewarmRoundTripsThroughTheDisk(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        final String compute = """
            #version 460 core
            layout(local_size_x = 1) in;
            layout(std430, binding = 0) buffer B { uint data[]; } b;
            void main() { b.data[0] = 1u; }
            """;
        ShaderManager.prewarmSpirv(compute, GL43.GL_COMPUTE_SHADER);
        final ShaderDiskCache.Key key = STORE.prewarmKey(compute, GL43.GL_COMPUTE_SHADER, null, null, false);
        assertNotNull(ShaderDiskCache.get(key));

        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(compute, GL43.GL_COMPUTE_SHADER);
        final ShaderManager sm = new ShaderManager(new Device());
        final int shader = sm.createShader(GL43.GL_COMPUTE_SHADER);
        sm.shaderSource(shader, compute);
        sm.compileShader(shader);
        final ShaderObject<ShaderManager.GraphicsBindingMap> obj = sm.getShader(shader);
        assertTrue(obj.compiled);
        assertTrue(obj.reflection == StageReflection.EMPTY, "a compute hit must keep the shared EMPTY reflection so link reflects the remapped copy");
        sm.deleteShader(shader);
    }

    @Test
    void prewarmEntryIsNotReusedAcrossPerFrameBlocks() {
        GLSMHooks.perFrameUniformBlock = BLOCK_A;
        ShaderManager.prewarmSpirv(PFB_FRAG, GL20.GL_FRAGMENT_SHADER);

        GLSMHooks.perFrameUniformBlock = BLOCK_B;
        final ShaderManager sm = new ShaderManager(new Device());
        final int viaTransform = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(viaTransform, PFB_FRAG);
        assertTrue(sm.getShader(viaTransform).source.contains("rainStrength"), "the first prewarm's block must not leak into a different block");

        ShaderManager.prewarmSpirv(PFB_FRAG, GL20.GL_FRAGMENT_SHADER);
        final int viaPrewarm = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(viaPrewarm, PFB_FRAG);
        assertTrue(sm.getShader(viaPrewarm).source.contains("rainStrength"));

        GLSMHooks.perFrameUniformBlock = BLOCK_A;
        final int back = sm.createShader(GL20.GL_FRAGMENT_SHADER);
        sm.shaderSource(back, PFB_FRAG);
        assertFalse(sm.getShader(back).source.contains("rainStrength"));
        sm.shutdown();
    }

    private static byte[] poisonTransform() {
        return ShaderStageSerializer.encodeTransform("poison_transform", Set.of("poison_bool"), Map.of("poison_default", new int[] {7}));
    }

    @Test
    void transformDiskHitReturnsTheStoredEntry(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        final ShaderManager first = new ShaderManager(new Device());
        final int a = first.createShader(GL20.GL_VERTEX_SHADER);
        first.shaderSource(a, RAW);
        final String transformed = first.getShader(a).source;
        final ShaderDiskCache.Key key = STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, null, null);
        final ShaderTransform.Transformed stored = ShaderStageSerializer.decodeTransform(ShaderDiskCache.get(key));
        assertNotNull(stored, "a successful transform must be stored");
        assertEquals(transformed, stored.source());
        first.compileShader(a);
        first.deleteShader(a);

        ShaderManager.clearPrewarmCache();
        ShaderDiskCache.put(key, poisonTransform());

        final ShaderManager sm = new ShaderManager(new Device());
        final int b = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(b, RAW);
        assertEquals("poison_transform", sm.getShader(b).source);
        assertEquals(Set.of("poison_bool"), sm.getShader(b).boolUniforms);
        assertArrayEquals(new int[] {7}, sm.getShader(b).uniformDefaults.get("poison_default"));
        sm.compileShader(b);
        sm.deleteShader(b);
    }

    @Test
    void corruptTransformEntryFallsBackToTransformingAndIsReplaced(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        final ShaderDiskCache.Key key = STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, null, null);
        ShaderDiskCache.put(key, new byte[] {9, 9, 9});

        final ShaderManager sm = new ShaderManager(new Device());
        final int shader = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(shader, RAW);
        assertEquals(ShaderManager.applyPrewarmTransformsFull(RAW, GL20.GL_VERTEX_SHADER, null, null).source(), sm.getShader(shader).source);
        assertNotNull(ShaderStageSerializer.decodeTransform(ShaderDiskCache.get(key)));
        sm.compileShader(shader);
        sm.deleteShader(shader);
    }

    private static final String NOT_CONSTANT = """
        #version 460 core
        uniform float signed = sqrt(4.0);
        void main() { gl_Position = vec4(signed); }
        """;

    private static List<String> warningsWhileSourcing() {
        final List<String> messages = new ArrayList<>();
        final AbstractAppender appender = new AbstractAppender("captured", null, null) {
            @Override
            public void append(LogEvent event) {
                messages.add(event.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        final Logger logger = (Logger) LogManager.getLogger("Angelica-SPIRV");
        final Level level = logger.getLevel();
        logger.addAppender(appender);
        logger.setLevel(Level.WARN);
        final ShaderManager sm = new ShaderManager(new Device());
        final int shader = sm.createShader(GL20.GL_VERTEX_SHADER);
        try {
            sm.shaderSource(shader, NOT_CONSTANT);
            sm.compileShader(shader);
            assertTrue(sm.getShader(shader).compiled);
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(level);
            sm.deleteShader(shader);
        }
        return messages;
    }

    @Test
    void initializerThatIsNotEvaluatedWarnsOnEveryLaunch(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        final List<String> expected = List.of("Shader 1: uniform 'signed' starts at 0, its initializer cannot be evaluated");
        assertEquals(expected, warningsWhileSourcing(), "first launch");
        assertNotNull(ShaderDiskCache.get(STORE.transformKey(NOT_CONSTANT, GL20.GL_VERTEX_SHADER, null, null)), "setup: transform entry stored");
        assertEquals(expected, warningsWhileSourcing(), "transform from the disk cache");

        ShaderManager.prewarmSpirv(NOT_CONSTANT, GL20.GL_VERTEX_SHADER);
        assertEquals(expected, warningsWhileSourcing(), "prewarmed");
        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(NOT_CONSTANT, GL20.GL_VERTEX_SHADER);
        assertEquals(expected, warningsWhileSourcing(), "prewarmed from the disk cache");
    }

    @Test
    void transformKeyChangesWithEveryInput() {
        final String base = STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_A, null).hex();

        assertEquals(base, STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, new PerFrameUniformBlock(List.of(new Member("frameTimeCounter", UniformType.FLOAT))), null).hex());
        assertNotEquals(base, STORE.transformKey(RAW + " ", GL20.GL_VERTEX_SHADER, BLOCK_A, null).hex(), "source");
        assertNotEquals(base, STORE.transformKey(RAW, GL20.GL_FRAGMENT_SHADER, BLOCK_A, null).hex(), "type");
        assertNotEquals(base, STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_B, null).hex(), "per-frame block");
        assertNotEquals(base, STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, null, null).hex(), "no per-frame block");
        assertNotEquals(base, STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_A, BLOCK_B).hex(), "per-pass block");
        assertNotEquals(base, STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, null, BLOCK_A).hex(), "slots are not interchangeable");
        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, null, null, false).hex(), "layer and toolchain ids");
    }

    @Test
    void flippingPrecisePositionMissesTheOtherSettingsDiskEntries(@TempDir Path dir) {
        ShaderDiskCache.configure(dir, "t");
        assertTrue(transformedSource(RAW).contains("precise gl_Position"), "setup: precise positions are on by default");
        ShaderManager.prewarmSpirv(RAW, GL20.GL_VERTEX_SHADER);
        assertNotNull(ShaderDiskCache.get(STORE.transformKey(RAW, GL20.GL_VERTEX_SHADER, null, null)), "setup: transform entry stored");
        assertNotNull(ShaderDiskCache.get(STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, null, null, false)), "setup: prewarm entry stored");

        Reflect.setStatic(BackendOptions.class, "configPrecisePosition", false);
        ShaderManager.clearPrewarmCache();
        assertFalse(transformedSource(RAW).contains("precise gl_Position"), "the precise sdl-transform entry was reused");

        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(RAW, GL20.GL_VERTEX_SHADER);
        assertFalse(transformedSource(RAW).contains("precise gl_Position"), "the precise sdl-prewarm entry was reused");
    }

    private static String transformedSource(String raw) {
        final ShaderManager sm = new ShaderManager(new Device());
        final int shader = sm.createShader(GL20.GL_VERTEX_SHADER);
        sm.shaderSource(shader, raw);
        final String source = sm.getShader(shader).source;
        sm.deleteShader(shader);
        return source;
    }

    @Test
    void stageKeyIgnoresUniformBlocks() {
        GLSMHooks.perFrameUniformBlock = BLOCK_A;
        final String base = STORE.stageKey(RAW, GL20.GL_VERTEX_SHADER, false).hex();
        GLSMHooks.perFrameUniformBlock = BLOCK_B;
        GLSMHooks.perPassUniformBlock = BLOCK_A;
        assertEquals(base, STORE.stageKey(RAW, GL20.GL_VERTEX_SHADER, false).hex());
        assertNotEquals(base, STORE.stageKey(RAW + " ", GL20.GL_VERTEX_SHADER, false).hex());
        assertNotEquals(base, STORE.stageKey(RAW, GL20.GL_FRAGMENT_SHADER, false).hex());
        assertNotEquals(base, STORE.stageKey(RAW, GL20.GL_VERTEX_SHADER, true).hex(), "the position-chain bit");
    }

    @Test
    void prewarmKeyChangesWithEveryInput() {
        final String base = STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_A, null, false).hex();

        assertEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_A, null, false).hex());
        assertEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, new PerFrameUniformBlock(List.of(new Member("frameTimeCounter", UniformType.FLOAT))), null, false).hex(), "equal blocks built separately must agree");

        assertNotEquals(base, STORE.stageKey(RAW, GL20.GL_VERTEX_SHADER, false).hex());
        assertNotEquals(base, STORE.prewarmKey(RAW + " ", GL20.GL_VERTEX_SHADER, BLOCK_A, null, false).hex());
        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_FRAGMENT_SHADER, BLOCK_A, null, false).hex());

        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_B, null, false).hex(), "an added per-frame member");
        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, new PerFrameUniformBlock(List.of(new Member("frameTimeCounter", UniformType.INT))), null, false).hex(), "a changed member type");
        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, new PerFrameUniformBlock(List.of(new Member("rainStrength", UniformType.FLOAT))), null, false).hex(), "a renamed member");
        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, null, null, false).hex(), "no per-frame block");
        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_A, BLOCK_B, false).hex(), "a per-pass block");
        assertNotEquals(base, STORE.prewarmKey(RAW, GL20.GL_VERTEX_SHADER, BLOCK_A, null, true).hex(), "the position-chain bit");
    }

    @Test
    void variantKeyChangesWithThePositionChainBit() {
        assertNotEquals(variantKey(false).hex(), variantKey(true).hex());
    }

    private static ShaderDiskCache.Key variantKey(boolean positionChain) {
        return Reflect.invokeStatic(ShaderManager.class, "variantKey", new Class<?>[] {String.class, List.class, boolean.class}, RAW, List.of(), positionChain);
    }
}
