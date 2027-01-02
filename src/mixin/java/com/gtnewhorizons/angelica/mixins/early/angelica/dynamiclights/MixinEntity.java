package com.gtnewhorizons.angelica.mixins.early.angelica.dynamiclights;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizons.angelica.dynamiclights.DynamicLights;
import com.gtnewhorizons.angelica.dynamiclights.IDynamicLightSource;
import com.gtnewhorizons.angelica.dynamiclights.IDynamicLightWorldRenderer;
import com.gtnewhorizons.angelica.dynamiclights.config.EntityLightConfig;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class MixinEntity implements IDynamicLightSource {
    @Shadow
    public World worldObj;
    @Shadow
    public double posX;
    @Shadow
    public double posY;
    @Shadow
    public double posZ;
    @Shadow
    public int chunkCoordX;
    @Shadow
    public int chunkCoordZ;
    @Shadow
    public abstract float getEyeHeight();
    @Shadow
    public boolean isDead;
    @Shadow
    public int ticksExisted;

    @Unique
    protected int angelica$luminance = 0;
    @Unique
    private int angelica$lastLuminance = 0;
    @Unique
    private double angelica$prevX;
    @Unique
    private double angelica$prevY;
    @Unique
    private double angelica$prevZ;
    @Unique
    private LongOpenHashSet angelica$trackedLitChunkPos = null;
    @Unique
    private LongOpenHashSet angelica$prevTrackedLitChunkPos = null;
    @Unique
    private int angelica$cachedStackLum;
    @Unique
    private int angelica$lumRecheckTick;

    @Override
    public double angelica$getDynamicLightX() {
        return posX;
    }

    @Override
    public double angelica$getDynamicLightY() {
        return posY + getEyeHeight();
    }

    @Override
    public double angelica$getDynamicLightZ() {
        return posZ;
    }

    @Override
    public void angelica$resetDynamicLight() {
        this.angelica$lastLuminance = 0;
    }


    @Inject(method = "onEntityUpdate", at = @At("TAIL"))
    public void angelica$onUpdate(CallbackInfo ci) {
        this.angelica$updateLights();
    }

    @Unique
    public void angelica$updateLights() {
        if (worldObj != null && worldObj.isRemote) {
            if (isDead) {
                angelica$setDynamicLightEnabled(false);
            } else {
                if (EntityLightConfig.isEntityTypeEnabled(this)) {
                    angelica$dynamicLightTick();
                } else {
                    this.angelica$luminance = 0;
                }
                DynamicLights.updateTracking(this);
            }
        }
    }

    @Override
    public void angelica$dynamicLightTick() {
        final Entity self = (Entity) (Object) this;
        if (self instanceof EntityItem item) {
            if (ticksExisted >= this.angelica$lumRecheckTick) {
                this.angelica$cachedStackLum = DynamicLights.getLuminanceFromItemStack(item.getEntityItem());
                this.angelica$lumRecheckTick = ticksExisted + 4;
            }
            this.angelica$luminance = DynamicLights.getLuminanceFromEntityItem(item, this.angelica$cachedStackLum);
        } else {
            this.angelica$luminance = DynamicLights.getLuminanceFromEntity(self);
        }
    }

    @Override
    public int angelica$getLuminance() {
        return this.angelica$luminance;
    }

    @Override
    public boolean angelica$updateDynamicLight(@NotNull IDynamicLightWorldRenderer renderer) {
        double deltaX = this.posX - this.angelica$prevX;
        double deltaY = this.posY - this.angelica$prevY;
        double deltaZ = this.posZ - this.angelica$prevZ;

        int luminance = this.angelica$getLuminance();

        if (Math.abs(deltaX) > 0.1D || Math.abs(deltaY) > 0.1D || Math.abs(deltaZ) > 0.1D || luminance != this.angelica$lastLuminance) {
            this.angelica$prevX = this.posX;
            this.angelica$prevY = this.posY;
            this.angelica$prevZ = this.posZ;
            this.angelica$lastLuminance = luminance;

            if (this.angelica$prevTrackedLitChunkPos == null) {
                this.angelica$prevTrackedLitChunkPos = new LongOpenHashSet();
                this.angelica$trackedLitChunkPos = new LongOpenHashSet();
            }
            final LongOpenHashSet newPos = this.angelica$prevTrackedLitChunkPos;
            newPos.clear();

            if (luminance > 0) {
                this.angelica$scheduleSurroundingSections(renderer, newPos);
            }
            // Schedules the rebuild of removed chunks.
            if (!this.angelica$trackedLitChunkPos.isEmpty()) {
                this.angelica$scheduleTrackedChunksRebuild(renderer);
            }
            // Swap tracked sets
            this.angelica$prevTrackedLitChunkPos = this.angelica$trackedLitChunkPos;
            this.angelica$trackedLitChunkPos = newPos;
            return true;
        }
        return false;
    }

    @Override
    public void angelica$scheduleTrackedChunksRebuild(@NotNull IDynamicLightWorldRenderer renderer) {
        if (this.angelica$trackedLitChunkPos == null || this.angelica$trackedLitChunkPos.isEmpty()) {
            this.angelica$scheduleSurroundingSections(renderer, null);
        } else {
            var iter = this.angelica$trackedLitChunkPos.iterator();
            while (iter.hasNext()) {
                DynamicLights.scheduleChunkRebuildForRemoval(renderer, iter.nextLong());
            }
        }
    }

    /**
     * Schedules the 2x2x2 sections nearest the light.
     *
     * @param newPos receives the sections, or null when the light is being removed
     */
    @Unique
    private void angelica$scheduleSurroundingSections(IDynamicLightWorldRenderer renderer, @Nullable LongOpenHashSet newPos) {
        final int eyeY = MathHelper.floor_double(posY + getEyeHeight());
        final int sectionY = eyeY >> 4;
        final int offsetX = (MathHelper.floor_double(posX) & 15) >= 8 ? 1 : -1;
        final int offsetY = (eyeY & 15) >= 8 ? 1 : -1;
        final int offsetZ = (MathHelper.floor_double(posZ) & 15) >= 8 ? 1 : -1;

        for (int i = 0; i < 8; i++) {
            final int x = chunkCoordX + (i & 1) * offsetX;
            final int y = sectionY + (i >> 1 & 1) * offsetY;
            final int z = chunkCoordZ + (i >> 2) * offsetZ;
            if (newPos == null) {
                DynamicLights.scheduleChunkRebuildForRemoval(renderer, x, y, z);
                continue;
            }
            final long section = CoordinatePacker.pack(x, y, z);
            DynamicLights.scheduleChunkRebuild(renderer, x, y, z);
            this.angelica$trackedLitChunkPos.remove(section);
            newPos.add(section);
        }
    }
}
