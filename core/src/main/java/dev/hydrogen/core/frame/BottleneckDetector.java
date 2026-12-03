package dev.hydrogen.core.frame;

import dev.hydrogen.core.config.HConfig;

/**
 * Zero-allocation CPU vs. GPU bottleneck classifier with hysteresis.
 *
 * Measures render-thread CPU frame work separately from total frame wall time,
 * and incorporates non-blocking GPU timer query results whenever available on
 * OpenGL backends. On RenderPearl Vulkan, macOS, or drivers without timer
 * queries, falls back cleanly to render-work vs. swap-wait ratio without ever
 * calling {@code glFinish} or stalling the pipeline.
 */
public final class BottleneckDetector {
	public enum Kind {
		BALANCED("OK"),
		GPU_BOUND("GPU"),
		CPU_BOUND("CPU");

		private final String tag;

		Kind(String tag) {
			this.tag = tag;
		}

		public String tag() {
			return tag;
		}
	}

	private static final double EMA_ALPHA = 0.12D;
	private static final int ENTER_TICKS = 4;
	private static final int EXIT_TICKS = 6;
	private static final long MIN_DWELL_MS = 600L;
	private static final int GPU_TIMER_STALE_FRAMES = 120;

	private final HConfig config;

	private double totalEmaMs;
	private double cpuEmaMs;
	private double gpuEmaMs;
	private double swapWaitEmaMs;
	private boolean hasTiming;
	private int framesSinceGpuTimer = GPU_TIMER_STALE_FRAMES + 1;

	private volatile Kind current = Kind.BALANCED;
	private Kind pending = Kind.BALANCED;
	private int pendingTicks;
	private long lastTransitionMs;
	private int transitions;

	public BottleneckDetector(HConfig config) {
		this.config = config;
	}

	/**
	 * Records per-frame timing samples on the render thread. Zero allocations.
	 *
	 * @param totalFrameNanos full frame wall time (including swap/present)
	 * @param cpuWorkNanos    render-thread work time before swap/present (<= 0 falls back to total)
	 * @param gpuWorkNanos    non-blocking GPU timer query result in nanos, or <= 0 when unavailable
	 */
	public void recordFrame(long totalFrameNanos, long cpuWorkNanos, long gpuWorkNanos) {
		if (totalFrameNanos <= 0L || totalFrameNanos > 2_000_000_000L) {
			return;
		}

		double totalMs = totalFrameNanos / 1_000_000.0D;
		double cpuMs = cpuWorkNanos > 0L && cpuWorkNanos <= totalFrameNanos
				? cpuWorkNanos / 1_000_000.0D
				: totalMs;
		double swapMs = Math.max(0.0D, totalMs - cpuMs);

		if (!hasTiming) {
			totalEmaMs = totalMs;
			cpuEmaMs = cpuMs;
			swapWaitEmaMs = swapMs;
			hasTiming = true;
		} else {
			totalEmaMs += EMA_ALPHA * (totalMs - totalEmaMs);
			cpuEmaMs += EMA_ALPHA * (cpuMs - cpuEmaMs);
			swapWaitEmaMs += EMA_ALPHA * (swapMs - swapWaitEmaMs);
		}

		if (gpuWorkNanos > 0L && gpuWorkNanos < 2_000_000_000L) {
			double gpuMs = gpuWorkNanos / 1_000_000.0D;

			if (framesSinceGpuTimer > GPU_TIMER_STALE_FRAMES || gpuEmaMs <= 0.0D) {
				gpuEmaMs = gpuMs;
			} else {
				gpuEmaMs += EMA_ALPHA * (gpuMs - gpuEmaMs);
			}

			framesSinceGpuTimer = 0;
		} else if (framesSinceGpuTimer <= GPU_TIMER_STALE_FRAMES) {
			framesSinceGpuTimer++;
		}
	}

	/**
	 * Classifies the active bottleneck at the control rate (~20 Hz) with
	 * asymmetric hysteresis and dwell time so the governor never thrashes.
	 */
	public Kind update(FrameStats stats, double targetMs, long nowMs) {
		if (!config.bool("governor.bottleneck.enabled")) {
			current = Kind.BALANCED;
			pending = Kind.BALANCED;
			pendingTicks = 0;
			return current;
		}

		if (!hasTiming || !stats.usable() || targetMs <= 0.1D) {
			return current;
		}

		Kind candidate = classifyRaw(stats, targetMs);

		if (candidate == current) {
			pending = current;
			pendingTicks = 0;
			return current;
		}

		if (candidate == pending) {
			pendingTicks++;
		} else {
			pending = candidate;
			pendingTicks = 1;
		}

		int needed = candidate == Kind.BALANCED ? EXIT_TICKS : ENTER_TICKS;

		if (pendingTicks >= needed && (lastTransitionMs == 0L || nowMs - lastTransitionMs >= MIN_DWELL_MS)) {
			current = candidate;
			pendingTicks = 0;
			lastTransitionMs = nowMs;
			transitions++;
		}

		return current;
	}

	private Kind classifyRaw(FrameStats stats, double targetMs) {
		boolean overBudget = stats.p95Ms() > targetMs * 1.04D || stats.p50Ms() > targetMs * 0.96D;
		boolean clearlyCalm = stats.p95Ms() <= targetMs * 0.95D && stats.p50Ms() <= targetMs * 0.85D;

		if (clearlyCalm || !overBudget) {
			return Kind.BALANCED;
		}

		if (gpuTimerActive()) {
			double gpuMargin = current == Kind.GPU_BOUND ? 1.05D : 1.15D;
			double cpuMargin = current == Kind.CPU_BOUND ? 1.05D : 1.15D;
			double boundFloor = targetMs * 0.72D;

			if (gpuEmaMs >= boundFloor && gpuEmaMs >= cpuEmaMs * gpuMargin) {
				return Kind.GPU_BOUND;
			}

			if (cpuEmaMs >= boundFloor && cpuEmaMs >= gpuEmaMs * cpuMargin) {
				return Kind.CPU_BOUND;
			}

			// Both CPU and GPU are close while over target: lean toward the heavier side if it clearly exceeds target.
			if (gpuEmaMs > targetMs * 0.92D && gpuEmaMs >= cpuEmaMs) {
				return Kind.GPU_BOUND;
			}

			if (cpuEmaMs > targetMs * 0.92D && cpuEmaMs > gpuEmaMs) {
				return Kind.CPU_BOUND;
			}

			return Kind.BALANCED;
		}

		// Fallback path (RenderPearl Vulkan, macOS, or no GL_ARB_timer_query):
		// Distinguish render-thread CPU work from GPU/present backpressure wait.
		double cpuRatio = cpuEmaMs / Math.max(0.1D, totalEmaMs);
		double cpuEnter = current == Kind.CPU_BOUND ? 0.68D : 0.78D;
		double gpuEnter = current == Kind.GPU_BOUND ? 0.70D : 0.60D;

		if (cpuEmaMs >= targetMs * 0.80D && cpuRatio >= cpuEnter) {
			return Kind.CPU_BOUND;
		}

		if (cpuRatio <= gpuEnter && swapWaitEmaMs >= targetMs * 0.25D) {
			return Kind.GPU_BOUND;
		}

		if (cpuEmaMs >= targetMs * 0.95D) {
			return Kind.CPU_BOUND;
		}

		return Kind.GPU_BOUND;
	}

	public Kind kind() {
		return current;
	}

	public String tag() {
		return current.tag();
	}

	public double cpuMs() {
		return cpuEmaMs;
	}

	public double gpuMs() {
		return gpuTimerActive() ? gpuEmaMs : swapWaitEmaMs;
	}

	public double swapWaitMs() {
		return swapWaitEmaMs;
	}

	public double totalMs() {
		return totalEmaMs;
	}

	public boolean gpuTimerActive() {
		return framesSinceGpuTimer <= GPU_TIMER_STALE_FRAMES && gpuEmaMs > 0.0D;
	}

	public int transitions() {
		return transitions;
	}

	public void reset() {
		totalEmaMs = 0.0D;
		cpuEmaMs = 0.0D;
		gpuEmaMs = 0.0D;
		swapWaitEmaMs = 0.0D;
		hasTiming = false;
		framesSinceGpuTimer = GPU_TIMER_STALE_FRAMES + 1;
		current = Kind.BALANCED;
		pending = Kind.BALANCED;
		pendingTicks = 0;
		lastTransitionMs = 0L;
	}
}
