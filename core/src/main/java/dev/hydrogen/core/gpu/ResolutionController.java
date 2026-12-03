package dev.hydrogen.core.gpu;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.frame.ActivityProfileTracker;
import dev.hydrogen.core.frame.BottleneckDetector;
import dev.hydrogen.core.frame.FrameStats;
import dev.hydrogen.core.hw.Budget;

/**
 * Decides the 3D viewport scale. The HUD is never scaled, so the only thing that
 * moves is the internal world resolution.
 *
 * Scaling down requires sustained GPU frame pressure (or VRAM pressure) when
 * {@code drs.spikeGuard} is enabled, so an isolated CPU/GC stutter never blurs
 * the screen unnecessarily. Scaling back up waits for a quiet period so the
 * picture does not pulse.
 */
public final class ResolutionController {
	private final HConfig config;
	private final Budget budget;

	private double scale = 1.0D;
	private long lastChangeMs;
	private long calmSinceMs;
	private int sustainedPressureTicks;
	private int downshifts;
	private int upshifts;
	private String reason = "native";

	public ResolutionController(HConfig config, Budget budget) {
		this.config = config;
		this.budget = budget;
	}

	public double scale() {
		return config.bool("drs.enabled") ? scale : 1.0D;
	}

	public boolean scaling() {
		return scale() < 0.999D;
	}

	public String reason() {
		return reason;
	}

	public int downshifts() {
		return downshifts;
	}

	public int upshifts() {
		return upshifts;
	}

	public void update(FrameStats frame, VramSnapshot vram, long nowMs) {
		update(frame, vram, nowMs, false, BottleneckDetector.Kind.BALANCED, ActivityProfileTracker.Profile.EXPLORING);
	}

	/**
	 * @param gcJustPaused true when a JVM GC pause was observed in the current
	 *                     control window; suppresses GPU downshifts caused purely
	 *                     by a stop-the-world GC hitch
	 */
	public void update(FrameStats frame, VramSnapshot vram, long nowMs, boolean gcJustPaused) {
		update(frame, vram, nowMs, gcJustPaused, BottleneckDetector.Kind.BALANCED, ActivityProfileTracker.Profile.EXPLORING);
	}

	/**
	 * Split-governor, activity-aware resolution update.
	 *
	 * <ul>
	 *   <li>When CPU-bound (and VRAM is healthy), avoids pointlessly blurring the
	 *       world because reducing pixel count cannot relieve CPU-side bottlenecks.</li>
	 *   <li>When stationary/building ({@link ActivityProfileTracker.Profile#STATIONARY}),
	 *       locks to crisp native resolution unless VRAM pressure demands relief.</li>
	 *   <li>During fast travel or chunk bursts, responds faster to GPU pressure.</li>
	 * </ul>
	 */
	public void update(
			FrameStats frame,
			VramSnapshot vram,
			long nowMs,
			boolean gcJustPaused,
			BottleneckDetector.Kind bottleneck,
			ActivityProfileTracker.Profile profile) {
		if (!config.bool("drs.enabled")) {
			scale = 1.0D;
			sustainedPressureTicks = 0;
			reason = "off";
			return;
		}

		BottleneckDetector.Kind bound = bottleneck == null ? BottleneckDetector.Kind.BALANCED : bottleneck;
		ActivityProfileTracker.Profile prof = profile == null ? ActivityProfileTracker.Profile.EXPLORING : profile;

		double min = budget.drsMinScale();
		double max = budget.drsMaxScale();
		double step = budget.drsStep();
		double budgetMs = budget.drsBudgetMs();

		boolean vramPressure = vram.known() && vram.usedPercent() >= budget.drsVramHighPercent();
		boolean spikeGuard = config.bool("drs.spikeGuard");
		boolean rawGpuPressure = frame.usable() && frame.p95Ms() > budgetMs;

		// Split response: if CPU-bound with healthy VRAM, skip DRS downshifts so
		// CPU-side knobs handle the load instead of unnecessarily lowering resolution.
		boolean cpuBoundSuppressesDrs = bound == BottleneckDetector.Kind.CPU_BOUND && !vramPressure;
		boolean stationaryLocksNative = !prof.allowDrsDownshift() && !vramPressure;

		boolean gpuPressure = false;

		if (rawGpuPressure
				&& !cpuBoundSuppressesDrs
				&& !stationaryLocksNative
				&& !(spikeGuard && gcJustPaused && frame.p50Ms() <= budgetMs)) {
			sustainedPressureTicks++;
			int neededTicks = prof.drsRequiredPressureTicks();
			boolean severe = frame.p50Ms() > budgetMs || frame.stallRatio() > 0.20D;
			gpuPressure = !spikeGuard || severe || sustainedPressureTicks >= neededTicks;
		} else {
			sustainedPressureTicks = 0;
		}

		if (vramPressure || gpuPressure) {
			calmSinceMs = 0L;
			long downshiftCooldown = prof.drsDownshiftCooldownMs();

			if (nowMs - lastChangeMs < downshiftCooldown || scale <= min + 1.0E-6D) {
				if (scale <= min + 1.0E-6D) {
					reason = "at floor " + Math.round(min * 100.0D) + "%";
				}

				return;
			}

			scale = Math.max(min, round(scale - step));
			lastChangeMs = nowMs;
			sustainedPressureTicks = 0;
			downshifts++;
			reason = vramPressure
					? "vram " + Math.round(vram.usedPercent()) + "%"
					: String.format("gpu %.1fms", frame.p95Ms());
			return;
		}

		if (scale >= max - 1.0E-6D) {
			scale = max;
			reason = cpuBoundSuppressesDrs ? "cpu-bound (held)"
					: stationaryLocksNative ? "stationary native" : "native";
			return;
		}

		// Require sustained headroom (or stationary native lock / CPU-bound relief) before giving resolution back.
		boolean headroomOk = (frame.usable() && frame.p95Ms() <= budgetMs * 0.82D)
				|| cpuBoundSuppressesDrs
				|| stationaryLocksNative;

		if (!headroomOk) {
			calmSinceMs = 0L;
			return;
		}

		if (calmSinceMs == 0L) {
			calmSinceMs = nowMs;
			return;
		}

		long recoveryMs = (long) (config.fixed("drs.recoverySeconds") * 1000.0D * prof.drsRecoveryScale());

		if (nowMs - calmSinceMs < Math.max(500L, recoveryMs)) {
			return;
		}

		scale = Math.min(max, round(scale + step));
		lastChangeMs = nowMs;
		calmSinceMs = nowMs;
		upshifts++;
		reason = stationaryLocksNative ? "stationary restore" : "recovering";
	}

	/** Drops resolution at once when the evictor is fighting for memory. */
	public void emergencyDrop(long nowMs) {
		if (!config.bool("drs.enabled")) {
			return;
		}

		double min = budget.drsMinScale();

		if (scale > min) {
			scale = Math.max(min, round(scale - budget.drsStep() * 2.0D));
			lastChangeMs = nowMs;
			calmSinceMs = 0L;
			sustainedPressureTicks = 0;
			downshifts++;
			reason = "vram critical";
		}
	}

	public void reset() {
		scale = 1.0D;
		calmSinceMs = 0L;
		sustainedPressureTicks = 0;
		reason = "native";
	}

	private static double round(double v) {
		return Math.round(v * 1000.0D) / 1000.0D;
	}
}
