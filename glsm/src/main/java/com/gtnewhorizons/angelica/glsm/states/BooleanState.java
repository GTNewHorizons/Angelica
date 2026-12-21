package com.gtnewhorizons.angelica.glsm.states;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import lombok.Getter;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public class BooleanState implements ISettableState<BooleanState> {
    protected final int glCap;
    protected final boolean ffpStateOnly;

    @Getter protected boolean enabled;
    protected boolean stateUnknown;
    private int[] generations;
    private int generationGroup;

    public BooleanState(int glCap) {
        this(glCap, false);
    }

    public BooleanState(int glCap, boolean ffpStateOnly) {
        this.glCap = glCap;
        this.ffpStateOnly = ffpStateOnly;
    }

    protected boolean forwardsToBackend() {
        return !ffpStateOnly;
    }

    public void applyToBackend() {
        if (!forwardsToBackend()) return;
        if (enabled) {
            RENDER_BACKEND.enable(glCap);
        } else {
            RENDER_BACKEND.disable(glCap);
        }
    }

    public void trackGeneration(int[] generations, int group) {
        this.generations = generations;
        generationGroup = group;
    }

    private void bumpGeneration() {
        if (generations != null) generations[generationGroup]++;
    }

    public void setUnknownState() {
        stateUnknown = true;
    }

    public void disable() {
        this.setEnabled(false);
    }

    public void enable() {
        this.setEnabled(true);
    }

    public void setEnabled(boolean enabled) {
        final boolean bypass = !GLStateManager.isCachingEnabled();
        if (stateUnknown || bypass || enabled != this.enabled || (this.glCap == GL11.GL_BLEND && GLStateManager.vendorIsAMD() && GLSMAttribStack.isPoppingAttributes())) {
            GLStateManager.beforeUncapturedCapabilityChange(glCap);
            if (stateUnknown || enabled != this.enabled) bumpGeneration();
            stateUnknown = false;
            this.enabled = enabled;
            onEnabledChanged();
            if (forwardsToBackend()) {
                if (enabled) {
                    RENDER_BACKEND.enable(this.glCap);
                } else {
                    RENDER_BACKEND.disable(this.glCap);
                }
            }
        }
    }

    public void storeEnabled(boolean enabled) {
        if (stateUnknown || enabled != this.enabled) bumpGeneration();
        stateUnknown = false;
        this.enabled = enabled;
        onEnabledChanged();
    }

    protected void onEnabledChanged() {}

    @Override
    public BooleanState set(BooleanState state) {
        this.enabled = state.enabled;
        return this;
    }

    @Override
    public boolean sameAs(Object state) {
        if (this == state) return true;
        if (!(state instanceof BooleanState booleanState)) return false;
        return enabled == booleanState.enabled;
    }

    @Override
    public BooleanState copy() {
        return new BooleanState(this.glCap).set(this);
    }
}
