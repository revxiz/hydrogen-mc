package dev.hydrogen.core.hud;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.diag.StutterTracker;
import dev.hydrogen.core.frame.ActivityProfileTracker;
import dev.hydrogen.core.frame.BottleneckDetector;
import dev.hydrogen.core.frame.FrameStats;

import java.util.Locale;

/**
 * Pure-Java layout, metric formatting, and frametime sparkline calculations
 * for Hydrogen's toggleable corner Mini-HUD.
 *
 * Reads directly from {@link StutterTracker}'s existing primitive frametime
 * ring buffer so zero duplicate history buffers are allocated.
 */
public final class MiniHudModel {
	public enum Position {
		TOP_LEFT("top_left"),
		TOP_RIGHT("top_right"),
		BOTTOM_LEFT("bottom_left"),
		BOTTOM_RIGHT("bottom_right");

		private final String configValue;

		Position(String configValue) {
			this.configValue = configValue;
		}

		public String configValue() {
			return configValue;
		}

		public Position next() {
			Position[] all = values();
			return all[(ordinal() + 1) % all.length];
		}

		public static Position parse(String raw) {
			if (raw == null || raw.isEmpty()) {
				return TOP_LEFT;
			}

			String norm = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
			return switch (norm) {
				case "top_right", "tr", "topright" -> TOP_RIGHT;
				case "bottom_left", "bl", "bottomleft" -> BOTTOM_LEFT;
				case "bottom_right", "br", "bottomright" -> BOTTOM_RIGHT;
				default -> TOP_LEFT;
			};
		}
	}

	public static final int PANEL_WIDTH = 152;
	public static final int PANEL_HEIGHT = 48;
	public static final int GRAPH_HEIGHT = 18;
	public static final int GRAPH_BARS = 72;
	public static final int MARGIN = 6;

	public static final int COLOR_BG = 0xB80B1220;
	public static final int COLOR_BORDER = 0x9938BDF8;
	public static final int COLOR_TEXT_PRIMARY = 0xFFF1F5F9;
	public static final int COLOR_TEXT_SUB = 0xFF94A3B8;
	public static final int COLOR_TARGET_LINE = 0x6638BDF8;

	public static final int COLOR_GOOD = 0xFF22C55E;
	public static final int COLOR_WARN = 0xFFEAB308;
	public static final int COLOR_HIGH = 0xFFF97316;
	public static final int COLOR_SPIKE = 0xFFE11D48;
	public static final int COLOR_CPU_BADGE = 0xFFF59E0B;
	public static final int COLOR_GPU_BADGE = 0xFF38BDF8;

	private MiniHudModel() {
	}

	/** Computes top-left X coordinate for the requested screen corner. */
	public static int panelX(Position pos, int guiWidth) {
		return switch (pos) {
			case TOP_RIGHT, BOTTOM_RIGHT -> Math.max(MARGIN, guiWidth - PANEL_WIDTH - MARGIN);
			case TOP_LEFT, BOTTOM_LEFT -> MARGIN;
		};
	}

	/** Computes top-left Y coordinate for the requested screen corner. */
	public static int panelY(Position pos, int guiHeight) {
		return switch (pos) {
			case BOTTOM_LEFT, BOTTOM_RIGHT -> Math.max(MARGIN, guiHeight - PANEL_HEIGHT - MARGIN);
			case TOP_LEFT, TOP_RIGHT -> MARGIN;
		};
	}

	/** Compact first line: live FPS, 1% low FPS, and active DRS scale %. */
	public static String lineOne(Hydrogen h) {
		int fps = (int) Math.round(h.timeline().fps());
		FrameStats s = h.stats();
		int low1 = s.usable() ? (int) Math.round(s.onePercentLowFps()) : fps;
		int drs = (int) Math.round(h.resolution().scale() * 100.0D);
		return fps + " FPS  1%:" + low1 + "  DRS:" + drs + "%";
	}

	/** Compact second line: bottleneck state (OK/CPU/GPU), activity profile, and frame time. */
	public static String lineTwo(Hydrogen h) {
		BottleneckDetector.Kind b = h.bottleneck().kind();
		ActivityProfileTracker.Profile p = h.activity().profile();
		double ms = h.timeline().smoothedMs();
		return String.format(Locale.ROOT, "%s | %s | %.1fms", b.tag(), p.label(), ms);
	}

	/** Badge color for bottleneck indicator text. */
	public static int bottleneckColor(BottleneckDetector.Kind kind) {
		return switch (kind) {
			case CPU_BOUND -> COLOR_CPU_BADGE;
			case GPU_BOUND -> COLOR_GPU_BADGE;
			case BALANCED -> COLOR_GOOD;
		};
	}

	/**
	 * Maps a single frametime sample (in ms) from {@link StutterTracker}'s ring
	 * to a bar pixel height in {@code [1, maxHeight]}.
	 */
	public static int barHeight(float frameMs, double targetMs, int maxHeight) {
		if (frameMs <= 0.0F || maxHeight <= 1) {
			return 1;
		}

		double ceiling = Math.max(33.3D, targetMs * 3.0D);
		double ratio = Math.min(1.0D, frameMs / ceiling);
		return Math.max(1, (int) Math.round(ratio * maxHeight));
	}

	/** Color-codes a sparkline bar by frame severity / hitch cause tag. */
	public static int barColor(float frameMs, byte tag, double targetMs, double stallMs, double stutterMs) {
		if (tag == StutterTracker.TAG_GC || frameMs >= stutterMs) {
			return COLOR_SPIKE;
		}

		if (frameMs >= stallMs) {
			return COLOR_HIGH;
		}

		if (frameMs > targetMs * 1.06D) {
			return COLOR_WARN;
		}

		return COLOR_GOOD;
	}

	/** Computes target-frametime reference line offset from bottom of graph. */
	public static int targetLineOffset(double targetMs, int maxHeight) {
		double ceiling = Math.max(33.3D, targetMs * 3.0D);
		return Math.max(1, Math.min(maxHeight - 1, (int) Math.round((targetMs / ceiling) * maxHeight)));
	}
}
