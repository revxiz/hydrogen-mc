package dev.hydrogen.core.cull;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.frame.FrameStats;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.HardwareProfile;

/**
 * Adaptive particle budget controller.
 *
 * Vanilla allows 16,384 active particles per render layer, so explosions,
 * waterfalls and mob farms can flood the engine with tens of thousands of quads
 * and tank frame times. This maintains an adaptive cap derived from the GPU and
 * live frame pacing, dropping behind-camera and distant spawns first while
 * keeping nearby particles right in front of the player intact.
 */
public final class ParticleBudget {
	private final HConfig config;
	private final Budget budget;
	private final HardwareProfile hw;

	private volatile int activeCap = 4096;
	private volatile int lastObservedCount;
	private long admitted;
	private long dropped;
	private long renderCulled;

	public ParticleBudget(HConfig config, Budget budget, HardwareProfile hw) {
		this.config = config;
		this.budget = budget;
		this.hw = hw;
	}

	/** Recalculated at the control rate (~20 Hz). */
	public void update(FrameStats stats) {
		int baseMax = baseMaxParticles();

		if (!config.bool("particle.budget.enabled")) {
			activeCap = 16384;
			return;
		}

		if (!stats.usable()) {
			activeCap = baseMax;
			return;
		}

		double target = budget.targetFrameMs();
		double stall = budget.stallMs();
		double p95 = stats.p95Ms();

		if (p95 <= target) {
			activeCap = baseMax;
		} else if (p95 >= stall * 1.45D) {
			activeCap = Math.max(384, baseMax / 4);
		} else if (p95 >= stall) {
			activeCap = Math.max(512, baseMax / 2);
		} else {
			// Linear ramp between target and stall.
			double ratio = (p95 - target) / Math.max(0.5D, stall - target);
			activeCap = Math.max(512, (int) Math.round(baseMax * (1.0D - 0.5D * ratio)));
		}
	}

	public int baseMaxParticles() {
		int derived = hw.gpu().tightVram() ? 2048 : hw.gpu().roomyVram() ? 6144 : 4096;
		return Math.max(256, Math.min(16384, config.integer("particle.budget.max", derived)));
	}

	public int activeCap() {
		return activeCap;
	}

	public void recordObservedCount(int count) {
		this.lastObservedCount = Math.max(0, count);
	}

	public int observedCount() {
		return lastObservedCount;
	}

	/**
	 * Decides whether a newly spawned particle should be dropped under pressure.
	 *
	 * @param currentActive approximate active particle count
	 * @param distSq        squared distance from camera
	 * @param behindCamera  true when spawning behind the player's view plane
	 */
	public boolean shouldDropSpawn(int currentActive, double distSq, boolean behindCamera) {
		if (!config.bool("particle.budget.enabled")) {
			admitted++;
			return false;
		}

		int cap = activeCap;

		// Plenty of headroom: never drop anything.
		if (currentActive < (cap * 65) / 100) {
			admitted++;
			return false;
		}

		// Soft pressure zone (65%..100%): shed behind-camera and far spawns first.
		if (currentActive < cap) {
			if (behindCamera && distSq > 64.0D) {
				dropped++;
				return true;
			}

			if (distSq > 576.0D) { // > 24 blocks away
				dropped++;
				return true;
			}

			admitted++;
			return false;
		}

		// Over hard cap: keep only immediate foreground particles within 10 blocks in front.
		if (!behindCamera && distSq < 100.0D && currentActive < cap + 256) {
			admitted++;
			return false;
		}

		dropped++;
		return true;
	}

	public void recordRenderCull() {
		renderCulled++;
	}

	public long admitted() {
		return admitted;
	}

	public long dropped() {
		return dropped;
	}

	public long renderCulled() {
		return renderCulled;
	}
}
