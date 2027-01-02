package net.coderbot.iris.gui.element.widget;

import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.GuiUtil;
import net.coderbot.iris.shaderpack.option.menu.OptionMenuStringOptionElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.MathHelper;

public class SliderElementWidget extends StringElementWidget {
	private static final int PREVIEW_SLIDER_WIDTH = 4;
	private static final int ACTIVE_SLIDER_WIDTH = 6;

	private boolean mouseDown = false;
	private int lastX, lastY, lastWidth, lastHeight;

	public SliderElementWidget(OptionMenuStringOptionElement element) {
		super(element);
	}

	@Override
	public void drawScreen(int x, int y, int width, int height, int mouseX, int mouseY, float tickDelta, boolean hovered) {
		this.updateRenderParams(width, 35);

		this.lastX = x;
		this.lastY = y;
		this.lastWidth = width;
		this.lastHeight = height;

		if (!hovered && !mouseDown) {
			this.renderOptionWithValue(x, y, width, height, false, (float)valueIndex / (valueCount - 1), PREVIEW_SLIDER_WIDTH);
		} else {
			this.renderSlider(x, y, width, height, mouseX, mouseY, tickDelta);
		}

		if (GuiScreen.isShiftKeyDown()) {
			renderTooltip(setToDefault(), mouseX, mouseY, hovered);
		} else if (!this.screen.isDisplayingComment()) {
			renderTooltip(this.unmodifiedLabel, mouseX, mouseY, hovered);
		}

		if (mouseDown) {
			whileDragging(x, width, mouseX);
		}
	}

	public void drawDragged(int mouseX, int mouseY, float tickDelta) {
		Iris.getRealtimeSettings().markChanging();
		this.drawScreen(lastX, lastY, lastWidth, lastHeight, mouseX, mouseY, tickDelta, false);
	}

	private void renderSlider(int x, int y, int width, int height, int mouseX, int mouseY, float tickDelta) {
		GuiUtil.bindIrisWidgetsTexture();

		// Draw background button
		GuiUtil.drawButton(x, y, width, height, false, false);
		// Draw slider area
		GuiUtil.drawButton(x + 2, y + 2, width - 4, height - 4, false, true);

		// Range of x values the slider can occupy
		final int sliderSpace = (width - 8) - ACTIVE_SLIDER_WIDTH;
		// Position of slider
		final int sliderPos = (x + 4) + (int)(((float)valueIndex / (valueCount - 1)) * sliderSpace);
		// Draw slider
		GuiUtil.drawButton(sliderPos, y + 4, ACTIVE_SLIDER_WIDTH, height - 8, this.mouseDown, false);

		// Draw value label
		final FontRenderer font = Minecraft.getMinecraft().fontRenderer;
		font.drawStringWithShadow(this.valueLabel, (int)(x + (width * 0.5)) - (int)(font.getStringWidth(this.valueLabel) * 0.5), y + 7, 0xFFFFFF);
	}

	private void whileDragging(int x, int width, int mouseX) {
		final float mousePositionAcrossWidget = MathHelper.clamp_float((float)(mouseX - (x + 4)) / (width - 8), 0, 1);

		final int newValueIndex = Math.min(valueCount - 1, (int)(mousePositionAcrossWidget * valueCount));

		if (valueIndex != newValueIndex) {
			this.valueIndex = newValueIndex;

			this.updateLabels();
			this.applyRealtime(false);
		}
	}

	private void onReleased() {
		mouseDown = false;

		this.queue();
		this.navigation.refresh();

		GuiUtil.playButtonClickSound();
	}

	public void commitDragOnClose() {
		mouseDown = false;
		if (!applyRealtime(true) && isValueModified()) {
			Iris.getShaderPackOptionQueue().put(this.option.getName(), getValue());
		}
	}

	@Override
	public boolean mouseClicked(int mouseX, int mouseY, int button) {
		if (button == 0) {
			if (GuiScreen.isShiftKeyDown()) {
				if (this.applyOriginalValue()) {
					this.navigation.refresh();
				}
				GuiUtil.playButtonClickSound();

				return true;
			}

			mouseDown = true;
			if (isRealtime() && Minecraft.getMinecraft().theWorld != null) {
				this.screen.setDraggedButton(this);
			}
			this.screen.runOnNextMouseRelease(() -> {
				if (mouseDown) {
					onReleased();
				}
			});
			GuiUtil.playButtonClickSound();

			return true;
		}

		// Do not use base widget's button click behavior
		return false;
	}

	@Override
	public boolean mouseReleased(double mx, double my, int button) {
		if (button == 0 && mouseDown) {
			this.onReleased();

			return true;
		}
		return super.mouseReleased(mx, my, button);
	}
}
