package net.coderbot.iris.texture.pbr.loader;

import com.gtnewhorizons.angelica.compat.mojang.NativeImage;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.gtnewhorizons.angelica.mixins.interfaces.ISpriteExt;
import com.gtnewhorizons.angelica.rendering.celeritas.SpriteExtension;
import net.coderbot.iris.Iris;
import net.coderbot.iris.texture.format.TextureFormat;
import net.coderbot.iris.texture.format.TextureFormatLoader;
import net.coderbot.iris.texture.mipmap.ChannelMipmapGenerator;
import net.coderbot.iris.texture.mipmap.CustomMipmapGenerator;
import net.coderbot.iris.texture.mipmap.LinearBlendFunction;
import net.coderbot.iris.texture.pbr.PBRAtlasTexture;
import net.coderbot.iris.texture.pbr.PBRResourceIndex;
import net.coderbot.iris.texture.pbr.PBRSpriteHolder;
import net.coderbot.iris.texture.pbr.PBRType;
import net.coderbot.iris.texture.pbr.TextureAtlasSpriteExtension;
import net.coderbot.iris.texture.util.ImageManipulationUtil;
import net.coderbot.iris.texture.util.TextureExporter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;
import org.apache.commons.lang3.tuple.Pair;

import javax.annotation.Nullable;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

public class AtlasPBRLoader implements PBRTextureLoader<TextureMap> {
    public static final ChannelMipmapGenerator LINEAR_MIPMAP_GENERATOR = new ChannelMipmapGenerator(
        LinearBlendFunction.INSTANCE,
        LinearBlendFunction.INSTANCE,
        LinearBlendFunction.INSTANCE,
        LinearBlendFunction.INSTANCE
    );

    @SuppressWarnings("unchecked")
    @Override
    public void load(TextureMap texMap, IResourceManager resourceManager, PBRTextureConsumer pbrTextureConsumer) {
        final TextureInfo textureInfo = TextureInfoCache.INSTANCE.getInfo(texMap.getGlTextureId());
        final int atlasWidth = textureInfo.getWidth();
        final int atlasHeight = textureInfo.getHeight();
        final int mipLevel = fetchAtlasMipLevel(texMap);

        PBRAtlasTexture normalAtlas = null;
        PBRAtlasTexture specularAtlas = null;
        for (TextureAtlasSprite sprite : (Collection<TextureAtlasSprite>) texMap.mapUploadedSprites.values()) {
            if (!(sprite.getIconName().equals("missingno"))) {
                PBRTextureAtlasSprite normalSprite = createPBRSprite(sprite, resourceManager, texMap, atlasWidth, atlasHeight, mipLevel, PBRType.NORMAL);
                PBRTextureAtlasSprite specularSprite = createPBRSprite(sprite, resourceManager, texMap, atlasWidth, atlasHeight, mipLevel, PBRType.SPECULAR);
                if (normalSprite != null) {
                    if (normalAtlas == null) {
                        normalAtlas = new PBRAtlasTexture(texMap, PBRType.NORMAL);
                    }
                    normalAtlas.addSprite(normalSprite);
                    final PBRSpriteHolder pbrSpriteHolder = ((TextureAtlasSpriteExtension) sprite).getOrCreatePBRHolder();
                    pbrSpriteHolder.setNormalSprite(normalSprite);
                }
                if (specularSprite != null) {
                    if (specularAtlas == null) {
                        specularAtlas = new PBRAtlasTexture(texMap, PBRType.SPECULAR);
                    }
                    specularAtlas.addSprite(specularSprite);
                    final PBRSpriteHolder pbrSpriteHolder = ((TextureAtlasSpriteExtension) sprite).getOrCreatePBRHolder();
                    pbrSpriteHolder.setSpecularSprite(specularSprite);
                }
            }
        }

        if (normalAtlas != null) {
            if (normalAtlas.tryUpload(atlasWidth,
                atlasHeight,
                mipLevel,
                texMap.anisotropicFiltering)) {
                pbrTextureConsumer.acceptNormalTexture(normalAtlas);
            }
        }
        if (specularAtlas != null) {
            if (specularAtlas.tryUpload(atlasWidth, atlasHeight, mipLevel, texMap.anisotropicFiltering)) {
                pbrTextureConsumer.acceptSpecularTexture(specularAtlas);
            }
        }

        if (AngelicaConfig.enablePBRDebug && (normalAtlas != null || specularAtlas != null)) {
            final String atlas = texMap == Minecraft.getMinecraft().getTextureMapBlocks() ? "blocks" : "items";
            TextureExporter.exportTextures("pbr_debug/atlas", "base_atlas_" + atlas + ".png", texMap.getGlTextureId(), mipLevel, atlasWidth, atlasHeight);
        }
    }

    // No .mcmeta: animated like the base texture if there are enough frames
    static AnimationMetadataSection defaultAnimation(@Nullable AnimationMetadataSection base, int frames) {
        if (base != null) {
            int last = 0;
            for (int f = 0; f < base.getFrameCount(); f++) last = Math.max(last, base.getFrameIndex(f));
            if (last < frames) return withFrameSize(base, -1, -1);
        }
        return new AnimationMetadataSection(new ArrayList<>(), -1, -1, base != null ? base.getFrameTime() : 1);
    }

    // Read the base texture's .mcmeta again, its sprite has already thrown out the frames it doesn't use and renumbered the rest
    static @Nullable AnimationMetadataSection baseAnimation(IResourceManager resourceManager, ResourceLocation image) throws IOException {
        try {
            final IResource resource = resourceManager.getResource(image);
            resource.getInputStream().close();
            return (AnimationMetadataSection) resource.getMetadata("animation");
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    private static AnimationMetadataSection withFrameSize(AnimationMetadataSection src, int frameWidth, int frameHeight) {
        final List<AnimationFrame> frames = new ArrayList<>(src.getFrameCount());
        for (int f = 0; f < src.getFrameCount(); f++) {
            frames.add(new AnimationFrame(src.getFrameIndex(f), src.frameHasTime(f) ? src.getFrameTimeSingle(f) : -1));
        }
        return new AnimationMetadataSection(frames,
            src.getFrameWidth() != -1 ? frameWidth : -1,
            src.getFrameHeight() != -1 ? frameHeight : -1,
            src.getFrameTime());
    }

    protected static int fetchAtlasMipLevel(TextureMap texMap) {
        return texMap.mipmapLevels;
    }

    @Nullable
    protected PBRTextureAtlasSprite createPBRSprite(TextureAtlasSprite sprite, IResourceManager resourceManager, TextureMap texMap, int atlasWidth, int atlasHeight, int mipLevel, PBRType pbrType) {
        final ResourceLocation spriteName = new ResourceLocation(sprite.getIconName());
        final ResourceLocation imageLocation = texMap.completeResourceLocation(spriteName, 0);
        final ResourceLocation pbrImageLocation = pbrType.appendToFileLocation(imageLocation);

        if (!PBRResourceIndex.mayExist(resourceManager, pbrImageLocation)) {
            return null;
        }

        PBRTextureAtlasSprite pbrSprite = null;

        try  {
            // This is no longer closable. Not sure about this.
            final IResource resource = resourceManager.getResource(pbrImageLocation);
            NativeImage nativeImage = NativeImage.read(resource.getInputStream());
            AnimationMetadataSection animationMetadata = (AnimationMetadataSection) resource.getMetadata("animation");
            if (animationMetadata == null) {
                final int frames = nativeImage.getHeight() / nativeImage.getWidth();
                animationMetadata = defaultAnimation(frames > 1 ? baseAnimation(resourceManager, imageLocation) : null, frames);
            }

            final Pair<Integer, Integer> frameSize = this.getFrameSize(nativeImage.getWidth(), nativeImage.getHeight(), animationMetadata);
            int frameWidth = frameSize.getLeft();
            int frameHeight = frameSize.getRight();
            final int targetFrameWidth = sprite.getIconWidth();
            final int targetFrameHeight = sprite.getIconHeight();
            if (frameWidth != targetFrameWidth || frameHeight != targetFrameHeight) {
                final int imageWidth = nativeImage.getWidth();
                final int imageHeight = nativeImage.getHeight();

                // We can assume the following is always true as a result of getFrameSize's check:
                // imageWidth % frameWidth == 0 && imageHeight % frameHeight == 0
                final int targetImageWidth = imageWidth / frameWidth * targetFrameWidth;
                final int targetImageHeight = imageHeight / frameHeight * targetFrameHeight;

                final NativeImage scaledImage;
                if (targetImageWidth % imageWidth == 0 && targetImageHeight % imageHeight == 0) {
                    scaledImage = ImageManipulationUtil.scaleNearestNeighbor(nativeImage, targetImageWidth, targetImageHeight);
                } else {
                    scaledImage = ImageManipulationUtil.scaleBilinear(nativeImage, targetImageWidth, targetImageHeight);
                }

                // This is no longer closeable either
//                nativeImage.close();
                nativeImage = scaledImage;

                frameWidth = targetFrameWidth;
                frameHeight = targetFrameHeight;

                if (animationMetadata.getFrameWidth() != -1 || animationMetadata.getFrameHeight() != -1) {
                    animationMetadata = withFrameSize(animationMetadata, frameWidth, frameHeight);
                }
            }

            final ResourceLocation pbrSpriteName = new ResourceLocation(spriteName.getResourceDomain(), spriteName.getResourcePath() + pbrType.getSuffix());
            final TextureAtlasSpriteInfo pbrSpriteInfo = new PBRTextureAtlasSpriteInfo(pbrSpriteName, frameWidth, frameHeight, pbrType);

            final int gutter = ((SpriteExtension) sprite).angelica$getGutterWidth();

            pbrSprite = new PBRTextureAtlasSprite(pbrSpriteInfo, animationMetadata, atlasWidth, atlasHeight,
                sprite.getOriginX(), sprite.getOriginY(), gutter, nativeImage, false, mipLevel, sprite);
            syncAnimation(sprite, pbrSprite);
        } catch (FileNotFoundException e) {
            //
        } catch (RuntimeException e) {
            Iris.logger.error("Unable to parse metadata from {} : {}", pbrImageLocation, e);
        } catch (IOException e) {
            Iris.logger.error("Unable to load {} : {}", pbrImageLocation, e);
        }

        return pbrSprite;
    }


	protected void syncAnimation(TextureAtlasSprite source, TextureAtlasSprite target) {
        if (!((ISpriteExt)source).isAnimation() || !((ISpriteExt)target).isAnimation()) {
			return;
		}

        if ((Object) source instanceof IPatchedTextureAtlasSprite patched) {
            patched.angelica$flushDryRunTicks();
        }

        final AnimationMetadataSection sourceMetadata = source.animationMetadata;

		int ticks = 0;
		for (int f = 0; f < source.frameCounter; f++) {
			ticks += sourceMetadata.getFrameTimeSingle(f);
		}

        final AnimationMetadataSection targetMetadata = target.animationMetadata;

		int cycleTime = 0;
        final int frameCount = targetMetadata.getFrameCount();
		for (int f = 0; f < frameCount; f++) {
			cycleTime += targetMetadata.getFrameTimeSingle(f);
		}
		ticks %= cycleTime;

		int targetFrame = 0;
		while (true) {
            final int time = targetMetadata.getFrameTimeSingle(targetFrame);
			if (ticks >= time) {
				targetFrame++;
				ticks -= time;
			} else {
				break;
			}
		}

		target.frameCounter = targetFrame;
		target.tickCounter = ticks + source.tickCounter;
	}

	protected static class PBRTextureAtlasSpriteInfo extends TextureAtlasSpriteInfo {
		protected final PBRType pbrType;

		public PBRTextureAtlasSpriteInfo(ResourceLocation name, int width, int height, PBRType pbrType) {
			super(name, width, height);
			this.pbrType = pbrType;
		}
	}

    public static class PBRTextureAtlasSprite extends TextureAtlasSprite implements CustomMipmapGenerator.Provider {
        protected final TextureAtlasSprite baseSprite;

        // This feels super janky
        protected PBRTextureAtlasSprite(TextureAtlasSpriteInfo info, AnimationMetadataSection animationMetaDataSection, int atlasWidth, int atlasHeight, int x, int y, int gutter, NativeImage nativeImage, boolean useAnisotropicFiltering, int miplevel, TextureAtlasSprite baseSprite) {
            super(info.name().toString());
            this.baseSprite = baseSprite;
            ((SpriteExtension) this).angelica$setGutterWidth(gutter);
            super.loadSprite(Objects.requireNonNull(getMipmapGenerator(info, atlasWidth, atlasHeight)).generateMipLevels(nativeImage, miplevel), animationMetaDataSection, useAnisotropicFiltering);
            super.initSprite(atlasWidth, atlasHeight, x - gutter, y - gutter, false);
        }

        public TextureAtlasSprite getBaseSprite() {
            return baseSprite;
        }

        @Override
        public CustomMipmapGenerator getMipmapGenerator(TextureAtlasSpriteInfo info, int atlasWidth, int atlasHeight) {
            if (info instanceof PBRTextureAtlasSpriteInfo pbrInfo) {
                final PBRType pbrType = pbrInfo.pbrType;
                final TextureFormat format = TextureFormatLoader.getFormat();
                if (format != null) {
                    final CustomMipmapGenerator generator = format.getMipmapGenerator(pbrType);
                    if (generator != null) {
                        return generator;
                    }
                }
            }
            return LINEAR_MIPMAP_GENERATOR;
        }
    }

    private Pair<Integer, Integer> getFrameSize(int i, int j, AnimationMetadataSection animationMetadataSection) {
        final Pair<Integer, Integer> pair = this.calculateFrameSize(i, j, animationMetadataSection);
        final int k = pair.getLeft();
        final int l = pair.getRight();
        if (isDivisionInteger(i, k) && isDivisionInteger(j, l)) {
            return pair;
        } else {
            throw new IllegalArgumentException(String.format("Image size %s,%s is not multiply of frame size %s,%s", i, j, k, l));
        }
    }

    private Pair<Integer, Integer> calculateFrameSize(int i, int j, AnimationMetadataSection animationMetadataSection) {
        if (animationMetadataSection.getFrameWidth() != -1) {
            return animationMetadataSection.getFrameHeight() != -1 ? Pair.of(animationMetadataSection.getFrameWidth(), animationMetadataSection.getFrameHeight()) : Pair.of(animationMetadataSection.getFrameWidth(), j);
        } else if (animationMetadataSection.getFrameHeight() != -1) {
            return Pair.of(i, animationMetadataSection.getFrameHeight());
        } else {
            int k = Math.min(i, j);
            return Pair.of(k, k);
        }
    }

    private static boolean isDivisionInteger(int i, int j) {
        return i / j * j == i;
    }

}
