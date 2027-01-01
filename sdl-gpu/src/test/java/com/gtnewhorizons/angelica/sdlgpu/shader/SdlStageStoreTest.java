package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransformChain;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.assertReflectionEquals;
import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.MemoryUtil.memFree;

class SdlStageStoreTest {

    private static final SdlStageStore STORE = new SdlStageStore(ShaderTransformChain.SDL_OPTIONS, Device::new);

    @TempDir Path dir;

    @BeforeEach
    void openCache() {
        ShaderDiskCache.configure(dir, "t");
    }

    @AfterEach
    void closeCache() {
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
    }

    private static PrewarmCache.Stage<ShaderManager.GraphicsBindingMap> stored(Staged s, Set<String> bools, Map<String, int[]> defaults, String source) {
        final ShaderDiskCache.Key key = STORE.stageKey(source, GL20.GL_VERTEX_SHADER, false);
        STORE.save(key, s.spirv(), s.reflection(), s.map(), bools, defaults, source);
        return STORE.load(key, GL20.GL_VERTEX_SHADER);
    }

    private static final PerFrameUniformBlock BLOCK = new PerFrameUniformBlock(List.of(
        new Member("cameraPosition", UniformType.VEC3),
        new Member("rainStrength", UniformType.FLOAT)));

    private static final String VERTEX = """
        #version 460 core
        layout(location = 0) in vec3 a_Position;
        layout(location = 1) in vec2 a_TexCoord;
        layout(location = 0) out vec2 v_TexCoord;
        layout(location = 1) out vec3 v_Color;
        uniform vec3 cameraPosition;
        uniform float rainStrength;
        layout(std140, binding = 0) uniform Scene { mat4 u_Mvp; vec4 u_Tints[3]; float u_Scale; } scene;
        void main() {
            v_TexCoord = a_TexCoord;
            v_Color = cameraPosition * rainStrength * scene.u_Tints[1].xyz * scene.u_Scale;
            gl_Position = scene.u_Mvp * vec4(a_Position, 1.0);
        }
        """;

    private static final String FRAGMENT = """
        #version 460 core
        layout(binding = 0) uniform sampler2D u_TexA;
        layout(binding = 1) uniform sampler2D u_TexB;
        layout(binding = 2, rgba8) readonly uniform image2D u_Img;
        layout(binding = 3) uniform sampler u_Smp;
        layout(binding = 4) uniform texture2D u_Tex;
        layout(std430, binding = 33) readonly buffer _AngelicaTbo_1_u_Records { uint _angelica_tbo_u_Records[]; };
        layout(location = 0) in vec2 v_TexCoord;
        layout(location = 1) in vec3 v_Color;
        layout(location = 0) out vec4 fragColor;
        layout(location = 1) out vec4 fragColor1;
        void main() {
            fragColor = texture(u_TexA, v_TexCoord) + texture(u_TexB, v_TexCoord) + imageLoad(u_Img, ivec2(0)) + texture(sampler2D(u_Tex, u_Smp), v_TexCoord);
            fragColor1 = vec4(v_Color, float(_angelica_tbo_u_Records[0]));
        }
        """;

    private static final String GEOMETRY = """
        #version 460 core
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 3) out;
        layout(location = 0) flat in vec4 v_Color[];
        layout(location = 0) out vec4 g_Color;
        layout(location = 1) out vec2 g_Uv[2];
        void main() {
            for (int i = 0; i < 3; i++) {
                gl_Position = gl_in[i].gl_Position;
                g_Color = v_Color[i];
                g_Uv[0] = v_Color[i].xy;
                g_Uv[1] = v_Color[i].zw;
                EmitVertex();
            }
            EndPrimitive();
        }
        """;

    private record Staged(byte[] spirv, StageReflection reflection, ShaderManager.GraphicsBindingMap map) {}

    private static Staged stage(String source, int shaderKind, int glType) {
        final ByteBuffer spirv = compileOrFail(source, shaderKind);
        try {
            final ShaderManager.GraphicsBindingMap map = ShaderManager.remapSpirvForSDLGPU(spirv, glType);
            final StageReflection reflection = ShaderManager.reflectStage(spirv, ShaderTransform.shaderTypeFor(glType));
            return new Staged(ShaderCacheIO.toHeap(spirv), reflection, map);
        } finally {
            memFree(spirv);
        }
    }

    private static void assertBindingMapEquals(ShaderManager.GraphicsBindingMap e, ShaderManager.GraphicsBindingMap a) {
        assertNotNull(a);
        assertArrayEquals(e.roStorageTextureGlSlots(), a.roStorageTextureGlSlots());
        assertArrayEquals(e.rwStorageTextureGlSlots(), a.rwStorageTextureGlSlots());
        assertArrayEquals(e.roSsboGlSlots(), a.roSsboGlSlots());
        assertEquals(e.externalUboSlot(), a.externalUboSlot());
        assertEquals(e.externalUboSize(), a.externalUboSize());
    }

    private static void assertDefaults(Map<String, int[]> defaults) {
        assertEquals(Set.of("u_scale", "u_weights"), defaults.keySet());
        assertArrayEquals(new int[] {-1}, defaults.get("u_scale"));
        assertArrayEquals(new int[] {1, 2, 3}, defaults.get("u_weights"));
    }

    @Test
    void vertexStageRoundTrips() {
        final String src = ShaderTransformChain.inject(VERTEX, BLOCK, null);
        final Staged s = stage(src, Shaderc.shaderc_vertex_shader, GL20.GL_VERTEX_SHADER);
        assertFalse(s.reflection().inputs().isEmpty());
        assertFalse(s.reflection().outputs().isEmpty());
        assertTrue(s.reflection().uboMembers().stream().anyMatch(m -> m.arrayLen() > 1), "needs an array member");
        assertFalse(s.reflection().blocks()[PerFrameBlockInjector.BLOCK_PER_FRAME].members().isEmpty(), "needs the per-frame block");

        final PrewarmCache.Stage<ShaderManager.GraphicsBindingMap> d = stored(s, Set.of("u_flag", "u_other"), Map.of("u_scale", new int[] {-1}, "u_weights", new int[] {1, 2, 3}), src);
        assertNotNull(d);
        assertArrayEquals(s.spirv(), d.spirv());
        assertReflectionEquals(s.reflection(), d.reflection());
        assertBindingMapEquals(s.map(), d.bindingMap());
        assertEquals(Set.of("u_flag", "u_other"), d.boolUniforms());
        assertDefaults(d.uniformDefaults());
        assertEquals(src, d.source());
    }

    @Test
    void fragmentStageRoundTrips() {
        final Staged s = stage(FRAGMENT, Shaderc.shaderc_fragment_shader, GL20.GL_FRAGMENT_SHADER);
        assertEquals(List.of("u_TexA", "u_TexB"), s.reflection().samplerNames());
        assertFalse(s.reflection().storageImageNames().isEmpty(), "needs a storage image");
        assertTrue(s.reflection().extraUniformNames().contains("u_Smp"), "needs a separate sampler");
        assertFalse(s.reflection().inputs().isEmpty());
        assertEquals(List.of("", "u_Records"), s.reflection().bufferTextureNames(), "the list index is the slot in the block name");
        assertEquals(1, s.reflection().maxOutputLocation());

        final PrewarmCache.Stage<ShaderManager.GraphicsBindingMap> d = stored(s, Set.of(), Map.of(), FRAGMENT);
        assertNotNull(d);
        assertArrayEquals(s.spirv(), d.spirv());
        assertReflectionEquals(s.reflection(), d.reflection());
        assertBindingMapEquals(s.map(), d.bindingMap());
        assertTrue(d.boolUniforms().isEmpty());
        assertEquals(FRAGMENT, d.source());
    }

    @Test
    void geometryStageRoundTrips() {
        final Staged s = stage(GEOMETRY, Shaderc.shaderc_geometry_shader, GL32.GL_GEOMETRY_SHADER);
        assertTrue(s.reflection().outputs().stream().anyMatch(v -> v.locationCount() > 1), "needs an array output");
        assertTrue(s.reflection().hasFlatInputs(), "needs a flat input");

        final PrewarmCache.Stage<ShaderManager.GraphicsBindingMap> d = stored(s, Set.of(), Map.of(), GEOMETRY);
        assertNotNull(d);
        assertReflectionEquals(s.reflection(), d.reflection());
    }
}
