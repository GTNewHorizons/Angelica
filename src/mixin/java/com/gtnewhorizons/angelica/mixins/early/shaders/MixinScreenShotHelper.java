package com.gtnewhorizons.angelica.mixins.early.shaders;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.coderbot.iris.Iris;
import net.coderbot.iris.screenshot.ShaderSettingsScreenshots;
import net.minecraft.util.ScreenShotHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.RenderedImage;
import java.io.File;
import java.io.IOException;

@Mixin(ScreenShotHelper.class)
public class MixinScreenShotHelper {

    @WrapOperation(
        method = "saveScreenshot(Ljava/io/File;Ljava/lang/String;IILnet/minecraft/client/shader/Framebuffer;)Lnet/minecraft/util/IChatComponent;",
        at = @At(value = "INVOKE", target = "Ljavax/imageio/ImageIO;write(Ljava/awt/image/RenderedImage;Ljava/lang/String;Ljava/io/File;)Z", remap = false))
    private static boolean iris$embedShaderSettings(RenderedImage image, String format, File file, Operation<Boolean> original) throws IOException {
        if (image instanceof BufferedImage buffered
            && Iris.getIrisConfig().shouldEmbedShaderSettingsInScreenshots()
            && Iris.getCurrentPack().isPresent()) {
            try {
                final String text = ShaderSettingsScreenshots.readEmbeddableText();
                if (text != null) {
                    ShaderSettingsScreenshots.embed(buffered, text);
                }
            } catch (RuntimeException t) {
                Iris.logger.warn("Failed to embed shader settings in screenshot", t);
            }
        }
        return original.call(image, format, file);
    }
}
