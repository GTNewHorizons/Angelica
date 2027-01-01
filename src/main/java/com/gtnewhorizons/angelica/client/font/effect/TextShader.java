package com.gtnewhorizons.angelica.client.font.effect;

import com.google.common.collect.ImmutableSet;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;
import org.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.lwjgl.opengl.GL13;

import java.nio.FloatBuffer;

public class TextShader implements AutoCloseable {

    private final ResourceLocation fragment;
    private final Object2IntOpenHashMap<String> locations = new Object2IntOpenHashMap<>();
    private Program program;

    public TextShader(ResourceLocation fragment) {
        this.fragment = fragment;
        locations.defaultReturnValue(Integer.MIN_VALUE);
    }

    public void bind() {
        if (program == null) {
            final String vertex = ShaderLoader.getShaderSource("angelica:text/text.vert.glsl");
            final String source = ShaderLoader.getShaderSource(fragment.toString())
                .replace("#include \"common.glsl\"", ShaderLoader.getShaderSource("angelica:text/common.glsl"))
                .replace("#include \"rarity_primitives.glsl\"", ShaderLoader.getShaderSource("angelica:text/rarity_primitives.glsl"));
            program = ProgramBuilder.begin(fragment.toString(), vertex, null, source, ImmutableSet.of(0, 1, 2, 3)).build();
        }
        GLSMPrograms.glUseProgram(program.getProgramId());
    }

    public int uniform(String name) {
        int location = locations.getInt(name);
        if (location == Integer.MIN_VALUE) {
            location = GLSMPrograms.glGetUniformLocation(program.getProgramId(), name);
            locations.put(name, location);
        }
        return location;
    }

    public void uniform1f(String name, float value) {
        GLSMPrograms.glUniform1f(uniform(name), value);
    }

    public void uniform1fv(String name, FloatBuffer values) {
        GLSMPrograms.glUniform1(uniform(name), values);
    }

    public void uniform2fv(String name, FloatBuffer values) {
        GLSMPrograms.glUniform2(uniform(name), values);
    }

    public void bindTexture(int unit, ResourceLocation location) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        Minecraft.getMinecraft().getTextureManager().bindTexture(location);
    }

    @Override
    public void close() {
        if (program != null) program.destroy();
        program = null;
        locations.clear();
    }
}
