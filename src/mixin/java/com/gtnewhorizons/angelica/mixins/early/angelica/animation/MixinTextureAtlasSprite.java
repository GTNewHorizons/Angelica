package com.gtnewhorizons.angelica.mixins.early.angelica.animation;

import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.gtnewhorizons.angelica.utils.AnimationsRenderUtils;
import net.coderbot.iris.texture.pbr.PBRSpriteHolder;
import net.coderbot.iris.texture.pbr.TextureAtlasSpriteExtension;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** Provides animation active-state tracking and lazy dry-run catch-up. */
@Mixin(TextureAtlasSprite.class)
public abstract class MixinTextureAtlasSprite implements IPatchedTextureAtlasSprite {

    @Shadow public abstract void updateAnimation();

    @Unique private boolean angelica$isActive = false;
    @Unique private int angelica$deferredDryRunTicks = 0;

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
        if (this.angelica$deferredDryRunTicks == 0) return;
        AnimationsRenderUtils.skipAnimationTicks((TextureAtlasSprite) (Object) this, this.angelica$deferredDryRunTicks);
        this.angelica$deferredDryRunTicks = 0;
    }
}
