package dev.hydrogen.core.diag;

import dev.hydrogen.core.HLog;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.hw.Budget;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Zero-allocation ring buffer of frame hitches with automatic root-cause
 * attribution. Correlates every stutter above the active threshold with live
 * GC pauses, VRAM pressure, integrated server MSPT spikes, DRS transitions,
 * and world-join bursts so players can diagnose stutters with
 * {@code /hydrogen stutters} without attaching an external profiler.
 */
public final class StutterTracker {
	public enum Cause {
		GC_PAUSE("GC pause"),
		VRAM_PRESSURE("VRAM pressure"),
		SERVER_TICK("Server tick spike"),
		DRS_TRANSITION("DRS resize"),
		WORLD_BURST("World/chunk burst"),
		RENDER_SPIKE("Render/CPU spike");

		private final String label;

		Cause(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	public record Event(long timestampMs, double frameMs, Cause cause, String detail) {
		public String format(long nowMs) {
			long ageSec = Math.max(0L, (nowMs - timestampMs) / 1_000L);
			String suffix = detail == null || detail.isEmpty() ? "" : " (" + detail + ")";
			return String.format(Locale.ROOT, " - %4ds ago: %6.1f ms [%s%s]", ageSec, frameMs, cause.label(), suffix);
		}
	}

	public static final int HISTORY_CAPACITY = 128;
	public static final byte TAG_NORMAL = 0;
	public static final byte TAG_GC = 1;
	public static final byte TAG_HITCH = 2;

	private static final int CAPACITY = 32;
	private static final long WORLD_BURST_WINDOW_MS = 8_000L;

	private final HConfig config;
	private final Budget budget;
	private final Event[] ring = new Event[CAPACITY];
	private final int[] countsByCause = new int[Cause.values().length];

	// Shared zero-allocation primitive frametime ring read directly by the Mini-HUD sparkline.
	private final float[] historyMs = new float[HISTORY_CAPACITY];
	private final byte[] historyTag = new byte[HISTORY_CAPACITY];
	private volatile int historyCursor;
	private volatile int historyFilled;

	private int cursor;
	private int filled;
	private long totalHitches;
	private double worstHitchMs;
	private long worldJoinedAtMs;
	private long lastDrsChangeAtMs;

	public StutterTracker(HConfig config, Budget budget) {
		this.config = config;
		this.budget = budget;
	}

	public void onWorldJoin(long nowMs) {
		worldJoinedAtMs = nowMs;
	}

	public void onDrsTransition(long nowMs) {
		lastDrsChangeAtMs = nowMs;
	}

	/**
	 * Evaluates the frame just finished. On normal frames (below threshold),
	 * performs only a single floating-point comparison and allocates nothing.
	 */
	public void observe(
			double frameMs,
			long nowMs,
			long lastGcPauseAtMs,
			long lastGcPauseMs,
			String lastGcName,
			boolean vramHigh,
			double serverMsptP95) {
		if (frameMs <= 0.0D || frameMs > 5_000.0D) {
			return;
		}

		double threshold = budget.stutterThresholdMs();

		if (frameMs < threshold) {
			pushHistory((float) frameMs, TAG_NORMAL);
			return;
		}

		Cause cause;
		String detail = "";

		if (lastGcPauseAtMs > 0L && nowMs - lastGcPauseAtMs <= Math.max(300L, (long) frameMs + 150L)
				&& lastGcPauseMs >= Math.min(15L, (long) (threshold * 0.4D))) {
			cause = Cause.GC_PAUSE;
			detail = (lastGcName == null || lastGcName.isEmpty() ? "GC" : lastGcName) + " " + lastGcPauseMs + "ms";
		} else if (lastDrsChangeAtMs > 0L && nowMs - lastDrsChangeAtMs <= 300L) {
			cause = Cause.DRS_TRANSITION;
		} else if (vramHigh) {
			cause = Cause.VRAM_PRESSURE;
		} else if (serverMsptP95 > 45.0D) {
			cause = Cause.SERVER_TICK;
			detail = String.format(Locale.ROOT, "MSPT p95 %.1fms", serverMsptP95);
		} else if (worldJoinedAtMs > 0L && nowMs - worldJoinedAtMs <= WORLD_BURST_WINDOW_MS) {
			cause = Cause.WORLD_BURST;
		} else {
			cause = Cause.RENDER_SPIKE;
		}

		pushHistory((float) frameMs, cause == Cause.GC_PAUSE ? TAG_GC : TAG_HITCH);

		Event event = new Event(nowMs, frameMs, cause, detail);

		synchronized (this) {
			ring[cursor] = event;
			cursor = (cursor + 1) % CAPACITY;

			if (filled < CAPACITY) {
				filled++;
			}

			countsByCause[cause.ordinal()]++;
			totalHitches++;

			if (frameMs > worstHitchMs) {
				worstHitchMs = frameMs;
			}
		}

		if (config.bool("diagnostics.stutterLog.enabled")) {
			String extra = detail.isEmpty() ? "" : " (" + detail + ")";
			HLog.LOG.warn("Hydrogen stutter: {} ms [{}]{}",
					String.format(Locale.ROOT, "%.1f", frameMs), cause.label(), extra);
		}
	}

	public synchronized List<Event> recent(int maxCount) {
		int n = Math.min(maxCount, filled);
		List<Event> out = new ArrayList<>(n);

		for (int i = 0; i < n; i++) {
			int idx = (cursor - 1 - i + CAPACITY) % CAPACITY;
			Event e = ring[idx];

			if (e != null) {
				out.add(e);
			}
		}

		return out;
	}

	public synchronized Map<Cause, Integer> breakdown() {
		EnumMap<Cause, Integer> map = new EnumMap<>(Cause.class);

		for (Cause c : Cause.values()) {
			int count = countsByCause[c.ordinal()];

			if (count > 0) {
				map.put(c, count);
			}
		}

		return map;
	}

	public synchronized Cause topCause() {
		Cause best = null;
		int bestCount = 0;

		for (Cause c : Cause.values()) {
			int count = countsByCause[c.ordinal()];

			if (count > bestCount) {
				bestCount = count;
				best = c;
			}
		}

		return best;
	}

	public synchronized long totalHitches() {
		return totalHitches;
	}

	public synchronized double worstHitchMs() {
		return worstHitchMs;
	}

	/** Records a frame into the shared zero-allocation sparkline ring. */
	private void pushHistory(float frameMs, byte tag) {
		int idx = historyCursor;
		historyMs[idx] = frameMs;
		historyTag[idx] = tag;
		historyCursor = (idx + 1) % HISTORY_CAPACITY;

		if (historyFilled < HISTORY_CAPACITY) {
			historyFilled++;
		}
	}

	/** Number of retained frametime samples available for the Mini-HUD sparkline (0..128). */
	public int historyCount() {
		return historyFilled;
	}

	/** Zero-allocation read of frametime (ms) at offset {@code i} from oldest retained sample. */
	public float historyMsAt(int indexFromOldest) {
		int filledCount = historyFilled;

		if (filledCount <= 0 || indexFromOldest < 0 || indexFromOldest >= filledCount) {
			return 0.0F;
		}

		int oldest = filledCount < HISTORY_CAPACITY ? 0 : historyCursor;
		return historyMs[(oldest + indexFromOldest) % HISTORY_CAPACITY];
	}

	/** Zero-allocation read of severity/cause tag at offset {@code i} from oldest retained sample. */
	public byte historyTagAt(int indexFromOldest) {
		int filledCount = historyFilled;

		if (filledCount <= 0 || indexFromOldest < 0 || indexFromOldest >= filledCount) {
			return TAG_NORMAL;
		}

		int oldest = filledCount < HISTORY_CAPACITY ? 0 : historyCursor;
		return historyTag[(oldest + indexFromOldest) % HISTORY_CAPACITY];
	}

	public synchronized void reset() {
		for (int i = 0; i < CAPACITY; i++) {
			ring[i] = null;
		}

		for (int i = 0; i < countsByCause.length; i++) {
			countsByCause[i] = 0;
		}

		for (int i = 0; i < HISTORY_CAPACITY; i++) {
			historyMs[i] = 0.0F;
			historyTag[i] = TAG_NORMAL;
		}

		cursor = 0;
		filled = 0;
		historyCursor = 0;
		historyFilled = 0;
		totalHitches = 0L;
		worstHitchMs = 0.0D;
	}
}
