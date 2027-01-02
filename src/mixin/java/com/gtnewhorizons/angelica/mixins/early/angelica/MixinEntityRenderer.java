package com.gtnewhorizons.angelica.mixins.early.angelica;

import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.experimental.surround.Surround;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.mixins.interfaces.EntityRendererAccessor;
import com.gtnewhorizons.angelica.render.LavaFog;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import jss.notfine.core.Settings;
import jss.notfine.gui.options.named.BobviewMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import org.lwjgl.opengl.NVFogDistance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class MixinEntityRenderer implements EntityRendererAccessor {

    @Invoker
    public abstract float invokeGetNightVisionBrightness(EntityPlayer entityPlayer, float partialTicks);

    @Accessor("lightmapTexture")
    public abstract DynamicTexture getLightmapTexture();

    @Accessor("rendererUpdateCount")
    public abstract int getRendererUpdateCount();

    @Surround(method = "renderWorld(FJ)V")
    private void angelica$beginWorldRendering() {
        @Surround.Carry("renderingWorld") final boolean renderingWorld = RenderingState.INSTANCE.isRenderingWorld();
        @Surround.Carry("leftOut") final boolean leftOut = GLSMDraws.leaveOutUnbuiltDraws(AngelicaConfig.asyncShaderCompilation);
        GLSMFramebuffer.markRedrawnEachFrame(Math.max(0, Minecraft.getMinecraft().getFramebuffer().framebufferObject));
        RenderingState.INSTANCE.setRenderingWorld(true);
    }

    @Surround.Finally
    private void angelica$endWorldRendering(@Surround.Carry("renderingWorld") boolean renderingWorld, @Surround.Carry("leftOut") boolean leftOut) {
        RenderingState.INSTANCE.setRenderingWorld(renderingWorld);
        GLSMDraws.leaveOutUnbuiltDraws(leftOut);
    }

    @Inject(method = "renderWorld", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ActiveRenderInfo;updateRenderInfo(Lnet/minecraft/entity/player/EntityPlayer;Z)V", shift = At.Shift.AFTER))
    private void angelica$captureCameraMatrix(float partialTicks, long finishTimeNano, CallbackInfo ci) {
        final Minecraft mc = Minecraft.getMinecraft();
        final EntityLivingBase viewEntity = mc.renderViewEntity;

        Camera.INSTANCE.update(viewEntity, partialTicks);

        // Use entity eye position for cameraPosition uniform, not the third-person camera position.
        RenderingState.INSTANCE.setCameraPosition(
            Camera.INSTANCE.getEntityPos().x,
            Camera.INSTANCE.getEntityPos().y,
            Camera.INSTANCE.getEntityPos().z
        );
    }

    @ModifyArg(method = "setupCameraTransform", at = @At(value = "INVOKE", target = "Lorg/lwjgl/util/glu/Project;gluPerspective(FFFF)V", ordinal = 0, remap = false), index = 0)
    private float captureFov(float fov) {
        RenderingState.INSTANCE.setFov(fov);
        return fov;
    }

    @Inject(method = "setupFog", at = @At("HEAD"))
    private void angelica$restoreFogDistances(int startCoords, float partialTicks, CallbackInfo ci) {
        LavaFog.restoreDistances();
    }

    @Inject(method = "setupFog", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glFogf(IF)V", ordinal = 11, shift = At.Shift.AFTER, remap = false))
    private void angelica$modernLavaFog(int startCoords, float partialTicks, CallbackInfo ci) {
        LavaFog.apply(Minecraft.getMinecraft().renderViewEntity);
    }

    // Terrain fog is always radial. Vanilla asks for that on NVIDIA only, and for the sky too.
    @Inject(method = "setupFog", at = @At("RETURN"))
    private void angelica$fogDistance(int startCoords, float partialTicks, CallbackInfo ci) {
        GLSMFog.glFogi(NVFogDistance.GL_FOG_DISTANCE_MODE_NV, startCoords < 0 ? NVFogDistance.GL_EYE_PLANE_ABSOLUTE_NV : NVFogDistance.GL_EYE_RADIAL_NV);
    }

    @ModifyConstant(method = "hurtCameraEffect", constant = @Constant(floatValue = 14.0F))
    private float angelica$hurtCameraEffect(float orig) {
        int value = (int) Settings.HURT_SHAKE.option.getStore();
        return orig * (value/100F);
    }

    @WrapWithCondition(method = "setupCameraTransform", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;setupViewBobbing(F)V"))
    private boolean angelica$cameraBobbing(EntityRenderer entity, float partialTicks) {
        return Settings.BOBVIEW_MODE.option.getStore() != BobviewMode.HAND;
    }

    @WrapWithCondition(method = "renderHand", at= @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;setupViewBobbing(F)V"))
    private boolean angelica$handBobbing(EntityRenderer entity, float partialTicks) {
        return Settings.BOBVIEW_MODE.option.getStore() != BobviewMode.CAMERA;
    }
}
