package net.coderbot.iris.gui.element.widget;

import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.GuiUtil;
import net.coderbot.iris.gui.NavigationController;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.shaderpack.option.StringOption;
import net.coderbot.iris.shaderpack.option.menu.OptionMenuStringOptionElement;

import java.util.List;

public class StringElementWidget extends BaseOptionElementWidget<OptionMenuStringOptionElement> {
	protected final StringOption option;

	protected String appliedValue;
	protected int valueCount;
	protected int valueIndex;

	public StringElementWidget(OptionMenuStringOptionElement element) {
		super(element);

		this.option = element.option;
	}

	@Override
	public void init(ShaderPackScreen screen, NavigationController navigation) {
		super.init(screen, navigation);

		// The yet-to-be-applied value that has been queued (if that is the case)
		// Might be equal to the applied value
		final String actualPendingValue = this.element.getPendingOptionValues().getStringValueOrDefault(this.option.getName());

		// The value currently in use by the shader pack
		this.appliedValue = this.element.getAppliedOptionValues().getStringValueOrDefault(this.option.getName());

		this.setLabel(GuiUtil.translateOrDefault(this.option.getName(), "option." + this.option.getName()));

		List<String> values = this.option.getAllowedValues();

		this.valueCount = values.size();
		this.valueIndex = values.indexOf(actualPendingValue);
	}

	@Override
	public void drawScreen(int x, int y, int width, int height, int mouseX, int mouseY, float tickDelta, boolean hovered) {
		this.updateRenderParams(width, 0);

		this.renderOptionWithValue(x, y, width, height, hovered);
		this.tryRenderTooltip(mouseX, mouseY, hovered);
	}

	private void increment(int amount) {
		this.valueIndex = Math.max(this.valueIndex, 0);

		this.valueIndex = Math.floorMod(this.valueIndex + amount, this.valueCount);
	}

	@Override
	protected String createValueLabel() {
		return GuiUtil.translateOrDefault(getValue(), "value." + this.option.getName() + "." + getValue());
	}

	@Override
	protected int getValueColor() {
		return 0x6688FF;
	}

	@Override
	public String getCommentKey() {
		return "option." + this.option.getName() + ".comment";
	}

	public String getValue() {
		if (this.valueIndex < 0) {
			return this.appliedValue;
		}
		return this.option.getAllowedValues().get(this.valueIndex);
	}

	protected void queue() {
		if (this.applyRealtime(true)) {
			return;
		}

		Iris.getShaderPackOptionQueue().put(this.option.getName(), this.getValue());

		if (isRealtime() && isValueModified()) {
			this.screen.applyChanges();
		}
	}

	private RealtimeSettings getRealtimeSettings() {
		return Iris.getCurrentPack().map(pack -> pack.getShaderPackOptions().getRealtimeSettings()).orElse(RealtimeSettings.NONE);
	}

	protected boolean isRealtime() {
		return getRealtimeSettings().isRealtime(this.option.getName());
	}

	protected boolean applyRealtime(boolean save) {
		final RealtimeSettings realtime = getRealtimeSettings();
		if (!realtime.canApplyLive(this.option.getName(), this.getValue())) {
			return false;
		}

		if (realtime.set(this.option.getName(), this.getValue())) {
			this.appliedValue = this.getValue();

			if (save) {
				Iris.saveShaderPackConfig();
			}
		}

		return true;
	}

	@Override
	public boolean applyNextValue() {
		this.increment(1);
		this.queue();

		return true;
	}

	@Override
	public boolean applyPreviousValue() {
		this.increment(-1);
		this.queue();

		return true;
	}

	@Override
	public boolean applyOriginalValue() {
		this.valueIndex = this.option.getAllowedValues().indexOf(this.option.getDefaultValue());
		this.queue();

		return true;
	}

	@Override
	public boolean isValueModified() {
		return !this.appliedValue.equals(this.getValue());
	}
}
