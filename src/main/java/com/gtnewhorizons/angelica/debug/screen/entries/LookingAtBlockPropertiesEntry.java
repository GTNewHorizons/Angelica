package com.gtnewhorizons.angelica.debug.screen.entries;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockProperty;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.api.blockstate.ContextualState;
import com.gtnewhorizon.gtnhlib.api.blockstate.PropertyDefinition;
import com.gtnewhorizons.angelica.api.debug.DebugContext;
import com.gtnewhorizons.angelica.api.debug.DebugScreenDisplayer;
import com.gtnewhorizons.angelica.api.debug.DebugScreenEntry;
import com.gtnewhorizons.angelica.debug.screen.DebugGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.util.MovingObjectPosition;

import java.util.List;

public final class LookingAtBlockPropertiesEntry implements DebugScreenEntry {

    private static final String TRUE = "\u00a7atrue";
    private static final String FALSE = "\u00a7cfalse";

    private final Minecraft mc = Minecraft.getMinecraft();

    @Override
    public void display(DebugScreenDisplayer displayer, DebugContext context) {
        final MovingObjectPosition hit = mc.objectMouseOver;
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) return;
        final ContextualState state = BlockStates.getContextualState(context.world(), hit.blockX, hit.blockY, hit.blockZ);
        final PropertyDefinition definition = state.getState().getDefinition();
        displayValues(displayer, state, definition.getStateProperties());
        displayValues(displayer, state, definition.getContextualProperties());
    }

    private static void displayValues(DebugScreenDisplayer displayer, ContextualState state, List<? extends BlockProperty<?>> properties) {
        for (int i = 0, n = properties.size(); i < n; i++) {
            final BlockProperty<?> property = properties.get(i);
            final String text = formatValue(state, property);
            if (!text.isEmpty()) displayer.fact(DebugGroup.LOOKING_AT_BLOCK, property.getName()).value(text);
        }
    }

    private static String formatValue(ContextualState state, BlockProperty<?> property) {
        if (state.get(property) instanceof Boolean isTrue) return isTrue ? TRUE : FALSE;
        // the `text` property of a sign has line breaks
        return state.getValueName(property).replace("\n", " / ");
    }
}
