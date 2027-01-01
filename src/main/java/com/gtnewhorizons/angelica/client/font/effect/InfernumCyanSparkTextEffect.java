package com.gtnewhorizons.angelica.client.font.effect;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.client.font.GlyphSpan;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.FloatBuffer;
import java.util.List;
import java.util.Random;

public class InfernumCyanSparkTextEffect extends GlyphShader {

    private static final int MAX_SHADER_PARTICLES = 32;
    private static final int SPAWN_CHANCE = 6;
    private static final double TICK_SECONDS = 1.0 / 60.0;
    private static final float PARTICLE_PADDING = 32.0f;
    private static final float HALF_PI = (float) (Math.PI * 0.5);
    private static final ResourceLocation BASE_GLOW = new ResourceLocation(
        AngelicaMod.MOD_ID,
        "textures/effects/infernum_base_rarity_glow.png");
    private static final ResourceLocation GLEAM = new ResourceLocation(
        AngelicaMod.MOD_ID,
        "textures/effects/infernum_gleam.png");

    private final Random random = new Random();
    private final List<CyanSparkle> sparkles = new ObjectArrayList<>();
    private final FloatBuffer particlePositions = BufferUtils.createFloatBuffer(MAX_SHADER_PARTICLES * 2);
    private final FloatBuffer particleScales = BufferUtils.createFloatBuffer(MAX_SHADER_PARTICLES);
    private final FloatBuffer particleRotations = BufferUtils.createFloatBuffer(MAX_SHADER_PARTICLES);
    private final FloatBuffer particleColorAmounts = BufferUtils.createFloatBuffer(MAX_SHADER_PARTICLES);
    private double lastSimulationSeconds = Double.NaN;
    private double simulationAccumulator;

    public InfernumCyanSparkTextEffect(ResourceLocation fragment, int... colors) {
        super(fragment, 1, true, colors);
    }

    @Override
    public float padding(float width, float height) {
        float glowHalfWidth = width * 0.115f * 6.0f;
        float glowHalfHeight = 66.0f * 0.6f * 0.5f;
        float glowCenterY = height / 3.0f;
        float glowPadding = Math.max(glowHalfHeight - glowCenterY, glowHalfHeight + glowCenterY - height);
        return Math.max(height, Math.max(PARTICLE_PADDING, Math.max(glowPadding, glowHalfWidth - width * 0.5f)));
    }

    @Override
    protected void configureUniforms(TextShader shader, GlyphSpan context) {
        GLSMPrograms.glUniform1i(shader.uniform("baseRarityGlow"), 2);
        GLSMPrograms.glUniform1i(shader.uniform("gleam"), 3);

        updateSparkles(
            context.seconds(),
            context.width(),
            context.height());
        int count = Math.min(MAX_SHADER_PARTICLES, sparkles.size());
        GLSMPrograms.glUniform1i(shader.uniform("particleCount"), count);
        if (count == 0) return;
        particlePositions.clear();
        particleScales.clear();
        particleRotations.clear();
        particleColorAmounts.clear();
        for (int i = 0; i < count; i++) {
            CyanSparkle sparkle = sparkles.get(i);
            particlePositions.put(sparkle.x).put(sparkle.y);
            particleScales.put(sparkle.scale);
            particleRotations.put(sparkle.rotation);
            particleColorAmounts.put(sparkle.colorAmount);
        }
        particlePositions.flip();
        particleScales.flip();
        particleRotations.flip();
        particleColorAmounts.flip();
        shader.uniform2fv("particlePosition", particlePositions);
        shader.uniform1fv("particleScale", particleScales);
        shader.uniform1fv("particleRotation", particleRotations);
        shader.uniform1fv("particleColorAmount", particleColorAmounts);
    }

    @Override
    protected void configureTextures(TextShader shader, GlyphSpan context) {
        shader.bindTexture(2, BASE_GLOW);
        prepareTexture();
        shader.bindTexture(3, GLEAM);
        prepareTexture();
    }

    private static void prepareTexture() {
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
    }

    @Override
    public void close() {
        sparkles.clear();
        lastSimulationSeconds = Double.NaN;
        simulationAccumulator = 0;
        super.close();
    }

    private void updateSparkles(double seconds, float textWidth, float textHeight) {
        if (!Double.isFinite(lastSimulationSeconds)) {
            lastSimulationSeconds = seconds;
            return;
        }
        double elapsed = seconds - lastSimulationSeconds;
        lastSimulationSeconds = seconds;
        if (elapsed <= 0) return;
        if (elapsed > 0.25) {
            simulationAccumulator = 0;
            return;
        }
        simulationAccumulator += elapsed;
        while (simulationAccumulator >= TICK_SECONDS) {
            updateSparkleTick(textWidth, textHeight);
            simulationAccumulator -= TICK_SECONDS;
        }
    }

    private void updateSparkleTick(float textWidth, float textHeight) {
        if (random.nextInt(SPAWN_CHANCE) == 0) {
            for (int i = 0; i < 2; i++) sparkles.add(new CyanSparkle(textWidth, textHeight, random));
        }

        for (CyanSparkle sparkle : sparkles) sparkle.update();
        sparkles.removeIf(sparkle -> sparkle.time >= sparkle.lifetime);
    }

    private static class CyanSparkle {

        private final int lifetime;
        private final float maxScale;
        private final float velocityX;
        private final float velocityY;
        private final float rotation;
        private final float colorAmount;
        private int time;
        private float x;
        private float y;
        private float scale;

        private CyanSparkle(float textWidth, float textHeight, Random random) {
            lifetime = 32 + random.nextInt(13);
            maxScale = (0.8f + random.nextFloat() * 0.3f) * 0.4f;
            x = -(int) (textWidth * 0.5f) + random.nextFloat() * (int) textWidth;
            y = -(int) (textHeight * 0.3f) + random.nextFloat() * (int) (textHeight * 0.35f);

            float length = (float) Math.sqrt(x * x + y * y);
            float directionX = length == 0 ? 0 : x / length;
            float directionY = length == 0 ? 1 : y / length;
            float angle = (random.nextFloat() - 0.5f) * 0.3f;
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            float rotatedX = directionX * cos - directionY * sin;
            float rotatedY = directionX * sin + directionY * cos;
            float speed = 0.1f + random.nextFloat() * 0.2f;
            velocityX = rotatedX * speed;
            velocityY = rotatedY * speed - 0.1f;
            rotation = (float) Math.atan2(velocityY, velocityX) + HALF_PI;

            colorAmount = ultrasmoothStep(random.nextFloat());
        }

        private void update() {
            x += velocityX;
            y += velocityY;
            time++;
            if (time <= 20) scale = maxScale * time / 20f;
            if (lifetime - time <= 20) scale = maxScale * (lifetime - time) / 20f;
        }

        private static float ultrasmoothStep(float value) {
            float first = smoothStep(value);
            return smoothStep(first);
        }

        private static float smoothStep(float value) {
            value = Math.max(0, Math.min(1, value));
            return value * value * (3 - 2 * value);
        }
    }
}
