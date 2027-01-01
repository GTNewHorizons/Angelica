package com.gtnewhorizons.angelica.mixins.early.angelica.animation;

import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.gtnewhorizons.angelica.utils.AnimationsRenderUtils;
import net.coderbot.iris.texture.pbr.PBRSpriteHolder;
import net.coderbot.iris.texture.pbr.TextureAtlasSpriteExtension;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Provides animation active-state tracking and lazy dry-run catch-up. */
@Mixin(TextureAtlasSprite.class)
public abstract class MixinTextureAtlasSprite implements IPatchedTextureAtlasSprite {

    @Shadow protected int tickCounter;
    @Shadow protected int frameCounter;
    @Shadow private AnimationMetadataSection animationMetadata;
    @Shadow protected List<?> framesTextureData;
    @Shadow public abstract void updateAnimation();

    @Unique private boolean angelica$isActive = false;
    @Unique private int angelica$deferredDryRunTicks = 0;

    @Inject(method = "clearFramesTextureData", at = @At("HEAD"))
    private void angelica$resetDeferredOnClear(CallbackInfo ci) {
        this.angelica$deferredDryRunTicks = 0;
    }

    @Override
    public void angelica$markNeedsAnimationUpdate() {
        this.angelica$isActive = true;
        AnimationsRenderUtils.recordSpriteUsage(this);
    }

    @Override
    public boolean angelica$needsAnimationUpdate() {
        if (this.angelica$isActive) {
            this.angelica$isActive = false;
            // PBR sprites are never UV-sampled; they inherit visibility when the base sprite's mark is consumed
            if (this instanceof TextureAtlasSpriteExtension extension) {
                final PBRSpriteHolder pbrHolder = extension.getPBRHolder();
                if (pbrHolder != null) {
                    final TextureAtlasSprite normalSprite = pbrHolder.getNormalSprite();
                    final TextureAtlasSprite specularSprite = pbrHolder.getSpecularSprite();
                    if (normalSprite != null) ((IPatchedTextureAtlasSprite) normalSprite).angelica$markNeedsAnimationUpdate();
                    if (specularSprite != null) ((IPatchedTextureAtlasSprite) specularSprite).angelica$markNeedsAnimationUpdate();
                }
            }
            return true;
        }
        return false;
    }

    @Override
    public void angelica$unmarkNeedsAnimationUpdate() {
        this.angelica$isActive = false;
    }

    @Override
    public boolean angelica$tickAnimation(boolean onlyVisible) {
        if (!onlyVisible || angelica$needsAnimationUpdate()) {
            angelica$flushDryRunTicks();
            updateAnimation();
            return true;
        }
        this.angelica$deferredDryRunTicks++;
        return false;
    }

    @Override
    public void angelica$flushDryRunTicks() {
        int remaining = this.angelica$deferredDryRunTicks;
        this.angelica$deferredDryRunTicks = 0;
        if (remaining <= 0 || animationMetadata == null || framesTextureData == null) return;

        final int count = this.animationMetadata.getFrameCount() == 0 ? framesTextureData.size()
                : this.animationMetadata.getFrameCount();
        if (count <= 0) return;

        // One real step first: it brings a state outside the cycle (e.g. copied by syncAnimation) into it
        angelica$advanceFrameDryRun(count);
        if (--remaining == 0) return;

        int cycle = 0;
        for (int i = 0; i < count; i++) {
            cycle += Math.max(1, animationMetadata.getFrameTimeSingle(i));
        }
        for (remaining %= cycle; remaining > 0; remaining--) {
            angelica$advanceFrameDryRun(count);
        }
    }

    @Unique
    private void angelica$advanceFrameDryRun(int count) {
        this.tickCounter++;
        if (this.tickCounter >= animationMetadata.getFrameTimeSingle(this.frameCounter)) {
            this.frameCounter = (this.frameCounter + 1) % count;
            this.tickCounter = 0;
        }
    }
}
