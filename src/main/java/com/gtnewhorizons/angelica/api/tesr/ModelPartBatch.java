package com.gtnewhorizons.angelica.api.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.client.model.ModelRenderer;

import java.util.function.Predicate;

/** For parts that override {@code ModelRenderer.render} */
public final class ModelPartBatch {

    private ModelPartBatch() {}

    /** Return true for parts whose draw state cannot be captured by the batch. */
    public static Predicate<ModelRenderer> setImmediateFilter(Predicate<ModelRenderer> filter) {
        return ModelPartBatcher.setImmediateFilter(filter);
    }

    /** @return false if it cannot be batched */
    public static boolean partDraw(ModelRenderer part, float scale) {
        return ModelPartBatcher.partDraw(part, scale, null);
    }

    public static boolean partDraw(ModelRenderer part, float scale, ModelPartMeshBuilder builder) {
        return ModelPartBatcher.partDraw(part, scale, builder);
    }

    public static boolean isActive() {
        return BatchEligibility.batchingAllowed() && ModelPartBatcher.INSTANCE.isActive();
    }

    public static long drawCount() {
        return GLSMDraws.drawCalls;
    }

    public static void onPartFallback(long before, long after) {
        BatchEligibility.onPartFallback(before, after);
    }
}
