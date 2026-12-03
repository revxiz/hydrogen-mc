package dev.hydrogen.mc.ui;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.diag.StutterTracker;
import dev.hydrogen.core.hud.MiniHudModel;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** Lightweight Mini-HUD and frametime sparkline renderer for GuiGraphics (1.20.1, 1.21.1). */
public final class MiniHudRenderer {
	private MiniHudRenderer() {
	}

	public static void render(GuiGraphics g, Minecraft mc, Hydrogen h) {
		Tuning t = h.tuning();

		if (!t.enabled() || !t.miniHud()) {
			return;
		}

		Font font = mc.font;

		if (font == null) {
			return;
		}

		int x = MiniHudModel.panelX(t.miniHudPosition(), g.guiWidth());
		int y = MiniHudModel.panelY(t.miniHudPosition(), g.guiHeight());
		int w = MiniHudModel.PANEL_WIDTH;
		int hgt = MiniHudModel.PANEL_HEIGHT;

		// Panel background + 1px accent border.
		g.fill(x, y, x + w, y + hgt, MiniHudModel.COLOR_BG);
		g.fill(x, y, x + w, y + 1, MiniHudModel.COLOR_BORDER);
		g.fill(x, y + hgt - 1, x + w, y + hgt, MiniHudModel.COLOR_BORDER);
		g.fill(x, y, x + 1, y + hgt, MiniHudModel.COLOR_BORDER);
		g.fill(x + w - 1, y, x + w, y + hgt, MiniHudModel.COLOR_BORDER);

		g.drawString(font, MiniHudModel.lineOne(h), x + 4, y + 3, MiniHudModel.COLOR_TEXT_PRIMARY, false);
		g.drawString(font, MiniHudModel.lineTwo(h), x + 4, y + 13,
				MiniHudModel.bottleneckColor(h.bottleneck().kind()), false);

		// Compact color-coded frametime sparkline reading directly from StutterTracker's ring buffer.
		int gx = x + 4;
		int gy = y + 25;
		int gw = w - 8;
		int gh = MiniHudModel.GRAPH_HEIGHT;

		g.fill(gx, gy, gx + gw, gy + gh, 0x80040812);

		double targetMs = h.budget().targetFrameMs();
		double stallMs = h.budget().stallMs();
		double stutterMs = h.budget().stutterThresholdMs();

		int targetY = gy + gh - MiniHudModel.targetLineOffset(targetMs, gh);
		g.fill(gx, targetY, gx + gw, targetY + 1, MiniHudModel.COLOR_TARGET_LINE);

		StutterTracker stutters = h.stutters();
		int count = stutters.historyCount();
		int bars = Math.min(MiniHudModel.GRAPH_BARS, count);
		int startIdx = count - bars;
		int barW = Math.max(1, gw / MiniHudModel.GRAPH_BARS);
		int drawStartX = gx + gw - bars * barW;

		for (int i = 0; i < bars; i++) {
			float ms = stutters.historyMsAt(startIdx + i);
			byte tag = stutters.historyTagAt(startIdx + i);
			int bh = MiniHudModel.barHeight(ms, targetMs, gh - 1);
			int col = MiniHudModel.barColor(ms, tag, targetMs, stallMs, stutterMs);
			int bx = drawStartX + i * barW;
			g.fill(bx, gy + gh - bh, bx + barW, gy + gh, col);
		}
	}
}
