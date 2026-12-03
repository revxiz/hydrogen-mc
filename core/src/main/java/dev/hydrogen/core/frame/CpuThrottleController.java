package dev.hydrogen.core.frame;

import dev.hydrogen.core.config.HConfig;

/**
 * Split CPU-bound governor response.
 *
 * When {@link BottleneckDetector} identifies a CPU bottleneck (where dropping
 * resolution would blur the picture without relieving the CPU), this controller
 * gently dials back safe CPU-side knobs — particle budget, effective entity
 * render distance multiplier, and deferred chunk rebuild replay rate — and
 * restores them cleanly to 1.0 once CPU frametimes recover.
 *
 * All hot-path state uses plain primitives (zero allocations).
 */
public final class CpuThrottleController {
	public static final int MAX_LEVEL = 4;

	private static final double[] PARTICLE_SCALE = {1.00D, 0.85D, 0.72D, 0.58D, 0.45D};
	private static final double[] ENTITY_DIST_SCALE = {1.00D, 0.92D, 0.84D, 0.75D, 0.65D};
	private static final double[] CHUNK_BUDGET_SCALE = {1.00D, 0.80D, 0.65D, 0.50D, 0.35D};

	private final HConfig config;

	private volatile int level;
	private long lastStepMs;
	private long calmSinceMs;
	private int throttleSteps;
	private int recoverySteps;

	public CpuThrottleController(HConfig config) {
		this.config = config;
	}

	/**
	 * Updates CPU throttle tier at the control rate (~20 Hz).
	 *
	 * @param bottleneck     active bottleneck classification
	 * @param stats          recent frame statistics
	 * @param targetMs       frame target in ms
	 * @param aggressiveness activity-profile multiplier (>1 reacts faster, <1 gentler)
	 * @param nowMs          current timestamp in ms
	 */
	public void update(BottleneckDetector.Kind bottleneck, FrameStats stats, double targetMs,
			double aggressiveness, long nowMs) {
		if (!config.bool("governor.cpuThrottle.enabled")) {
			reset();
			return;
		}

		double aggr = Math.max(0.4D, Math.min(2.0D, aggressiveness));
		boolean cpuOverrun = bottleneck == BottleneckDetector.Kind.CPU_BOUND
				&& stats.usable()
				&& stats.p95Ms() > targetMs * 1.05D;

		if (cpuOverrun) {
			calmSinceMs = 0L;
			long stepCooldown = Math.round(350L / aggr);
			int maxAllowed = aggr < 0.75D ? Math.min(2, MAX_LEVEL) : MAX_LEVEL;

			if (level < maxAllowed && (lastStepMs == 0L || nowMs - lastStepMs >= stepCooldown)) {
				level++;
				lastStepMs = nowMs;
				throttleSteps++;
			}

			return;
		}

		if (level == 0) {
			calmSinceMs = 0L;
			return;
		}

		// Recover once bottleneck clears or frame times drop cleanly under target.
		boolean recovered = bottleneck != BottleneckDetector.Kind.CPU_BOUND
				|| !stats.usable()
				|| stats.p95Ms() <= targetMs * 0.90D;

		if (!recovered) {
			calmSinceMs = 0L;
			return;
		}

		if (calmSinceMs == 0L) {
			calmSinceMs = nowMs;
			return;
		}

		long recoveryWait = Math.round(1_200L * Math.max(0.6D, Math.min(1.5D, aggr)));

		if (nowMs - calmSinceMs >= recoveryWait) {
			level = Math.max(0, level - 1);
			lastStepMs = nowMs;
			calmSinceMs = nowMs;
			recoverySteps++;
		}
	}

	public int level() {
		return level;
	}

	public boolean active() {
		return level > 0;
	}

	/** Multiplier applied to {@code ParticleBudget} max cap (0.45..1.0). */
	public double particleScale() {
		return PARTICLE_SCALE[level];
	}

	/** Multiplier applied to distant entity render culling radius (0.65..1.0). */
	public double entityDistanceScale() {
		return ENTITY_DIST_SCALE[level];
	}

	/** Multiplier applied to deferred chunk rebuild replay budget (0.35..1.0). */
	public double chunkBudgetScale() {
		return CHUNK_BUDGET_SCALE[level];
	}

	public int throttleSteps() {
		return throttleSteps;
	}

	public int recoverySteps() {
		return recoverySteps;
	}

	public void reset() {
		level = 0;
		calmSinceMs = 0L;
		lastStepMs = 0L;
	}
}
