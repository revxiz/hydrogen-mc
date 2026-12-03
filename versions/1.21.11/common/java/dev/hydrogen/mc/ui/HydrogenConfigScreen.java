package dev.hydrogen.mc.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/**
 * Native configuration screen chrome for Minecraft 1.21.9 through 1.21.11.
 *
 * {@code renderWithTooltipAndSubtitles} runs {@code renderBackground} in its own
 * stratum before invoking {@code render}, so panels draw cleanly ahead of widgets.
 */
public final class HydrogenConfigScreen extends AbstractHydrogenConfigScreen {
	public HydrogenConfigScreen(Screen parent) {
		super(parent);
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		drawChrome(g, mouseX, mouseY);
		super.render(g, mouseX, mouseY, partialTick);
		drawLabels(g, mouseX, mouseY);
	}

	private void drawChrome(GuiGraphics g, int mouseX, int mouseY) {
		int footerTop = height - FOOTER_HEIGHT;
		g.fill(0, 0, width, HEADER_HEIGHT, 0xCC0D1420);
		g.fill(0, HEADER_HEIGHT, width, HEADER_HEIGHT + 1, 0xCC38BDF8);
		g.fill(0, HEADER_HEIGHT + 1, width, footerTop, 0x66080C14);
		g.fill(0, footerTop, width, footerTop + 1, 0x8838BDF8);
		g.fill(0, footerTop + 1, width, height, 0xCC0D1420);

		for (int i = 0; i < visibleRows.size(); i++) {
			RowInfo row = visibleRows.get(i);
			boolean hovered = mouseY >= row.y() && mouseY < row.y() + ROW_HEIGHT;
			int x0 = Math.max(4, row.labelX() - 6);
			int x1 = Math.min(width - 4, width - row.labelX() + 6);

			if (hovered) {
				g.fill(x0, row.y() - 2, x1, row.y() + ROW_HEIGHT - 2, 0x3338BDF8);
			} else if ((i & 1) == 1) {
				g.fill(x0, row.y() - 2, x1, row.y() + ROW_HEIGHT - 2, 0x18FFFFFF);
			}
		}
	}

	private void drawLabels(GuiGraphics g, int mouseX, int mouseY) {
		g.drawCenteredString(font, title, width / 2, 5, 0xFFFFFFFF);
		g.drawCenteredString(font, trimToPixelWidth(liveSummaryLine(), width - 20), width / 2, 16, 0xFF7DD3FC);

		for (RowInfo row : visibleRows) {
			boolean hovered = mouseY >= row.y() && mouseY < row.y() + ROW_HEIGHT;
			g.drawString(font, rowLabelText(row), row.labelX(), row.y() + 6, hovered ? 0xFF7DD3FC : 0xFFF1F5F9);
		}

		String footer = trimToPixelWidth(footerLine(mouseX, mouseY), width - 20);
		int footerColor = isShowingStatusNotice() && !isHoveringRow(mouseY) ? 0xFF86EFAC : 0xFFE2E8F0;
		g.drawCenteredString(font, footer, width / 2, height - FOOTER_HEIGHT + 8, footerColor);
	}

	private boolean isHoveringRow(int mouseY) {
		for (RowInfo row : visibleRows) {
			if (mouseY >= row.y() && mouseY < row.y() + ROW_HEIGHT) {
				return true;
			}
		}

		return false;
	}
}
