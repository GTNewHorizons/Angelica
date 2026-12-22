package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.states.TextureBinding;

public final class TextureBindingStack extends TextureBinding implements CowStateStack<TextureBindingStack> {

    protected final TextureBinding[] stack;
    private final CowDepths cow;

    public TextureBindingStack(int id, int unit) {
        cow = new CowDepths(StateSet.R_TEXTURE, unit);
        cow.id = id;
        stack = new TextureBinding[GLStateManager.STATE_SLOTS];
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public boolean slotChanged(int slot) {
        final TextureBinding saved = stack[slot];
        return slot == GLStateManager.RETAINED_SLOT ? !sameAs(saved) || lastTargetIndex() != saved.lastTargetIndex() : !savedSameAs(saved);
    }

    @Override
    public void captureSlot(int s) {
        TextureBinding slot = stack[s];
        if (slot == null) {
            slot = new TextureBinding();
            stack[s] = slot;
        }
        slot.set(this);
    }

    @Override
    public void restoreSlot(int s) {
        if (s == GLStateManager.RETAINED_SLOT) set(stack[s]);
        else restoreSavedFrom(stack[s]);
    }

    public void clearSaved(int texture) {
        for (TextureBinding saved : stack) {
            if (saved != null) saved.clearBinding(texture);
        }
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && !savedSameAs(stack[cow.top()]);
    }

    @Override
    public int stackId() {
        return cow.id;
    }
}
