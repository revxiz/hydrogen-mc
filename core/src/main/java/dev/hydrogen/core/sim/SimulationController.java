package dev.hydrogen.core.sim;

import dev.hydrogen.core.HLog;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.frame.FrameStats;
import dev.hydrogen.core.frame.FrameTimeline;

/**
 * Dynamically tightens server simulation distance when the integrated (or
 * dedicated) server thread falls behind 20 TPS (50 ms/tick), while leaving
 * visual render distance completely untouched.
 *
 * Uses deliberate hysteresis (sustained overload before tightening, long calm
 * period before relaxing, plus minimum cooldown between steps) so chunk ticket
 * updates never churn. Never modifies saved {@code options.txt}.
 */
public final class SimulationController {
	private static final long OVERLOAD_SUSTAIN_MS = 5_000L;
	private static final long CALM_SUSTAIN_MS = 15_000L;
	private static final long STEP_COOLDOWN_MS = 8_000L;

	private final HConfig config;
	private final FrameTimeline tickTimeline = new FrameTimeline();

	private volatile FrameStats tickStats = FrameStats.EMPTY;
	private volatile int capChunks = -1;
	private volatile int lastConfiguredDistance = -1;
	private long overloadSinceMs;
	private long calmSinceMs;
	private long lastStepMs;
	private int tightenCount;
	private int relaxCount;

	public SimulationController(HConfig config) {
		this.config = config;
	}

	/** Called at the end of every server tick from the server thread. */
	public void onServerTick(long tickNanos, int configuredDistance, long nowMs) {
		tickTimeline.push(tickNanos);

		if (!config.bool("sim.dynamic.enabled")) {
			if (capChunks >= 0) {
				capChunks = -1;
			}

			return;
		}

		// Snapshot once every ~10 ticks (~500ms) so tick overhead stays near zero.
		if (tickTimeline.frameCount() % 10L != 0L) {
			return;
		}

		double targetMspt = clamp(config.fixed("sim.dynamic.targetMspt"), 25.0D, 48.0D);
		double recoverMspt = targetMspt * 0.72D;
		FrameStats s = tickTimeline.snapshot(targetMspt);
		tickStats = s;

		if (!s.usable()) {
			return;
		}

		int minDist = Math.max(2, Math.min(32, (int) config.fixed("sim.dynamic.minDistance")));
		int current = capChunks > 0 ? Math.min(capChunks, configuredDistance) : configuredDistance;

		if (s.p95Ms() > targetMspt) {
			calmSinceMs = 0L;

			if (overloadSinceMs == 0L) {
				overloadSinceMs = nowMs;
				return;
			}

			if (current > minDist
					&& nowMs - overloadSinceMs >= OVERLOAD_SUSTAIN_MS
					&& nowMs - lastStepMs >= STEP_COOLDOWN_MS) {
				int next = Math.max(minDist, current - 1);
				capChunks = next;
				lastStepMs = nowMs;
				overloadSinceMs = 0L;
				// Measure the new simulation distance cleanly instead of reacting to pre-step spikes.
				tickTimeline.reset();
				tightenCount++;
				HLog.LOG.info("Hydrogen: server MSPT p95 {}ms, tightening simulation distance to {} chunks (visual render distance unchanged)",
						String.format("%.1f", s.p95Ms()), next);
			}

			return;
		}

		overloadSinceMs = 0L;

		if (capChunks < 0) {
			return;
		}

		if (s.p95Ms() <= recoverMspt) {
			if (calmSinceMs == 0L) {
				calmSinceMs = nowMs;
				return;
			}

			if (nowMs - calmSinceMs >= CALM_SUSTAIN_MS && nowMs - lastStepMs >= STEP_COOLDOWN_MS) {
				int next = capChunks + 1;
				capChunks = next >= configuredDistance ? -1 : next;
				lastStepMs = nowMs;
				calmSinceMs = nowMs;
				relaxCount++;

				if (config.bool("log.verbose")) {
					HLog.LOG.info("Hydrogen: server MSPT recovered ({}ms), relaxing simulation distance to {}",
							String.format("%.1f", s.p95Ms()), capChunks < 0 ? "native (" + configuredDistance + ")" : capChunks);
				}
			}
		} else {
			calmSinceMs = 0L;
		}
	}

	/** Effective simulation distance after applying Hydrogen's temporary cap. */
	public int effectiveDistance(int configuredDistance) {
		if (configuredDistance > 0) {
			lastConfiguredDistance = configuredDistance;
		}

		int cap = capChunks;

		if (!config.bool("sim.dynamic.enabled") || cap < 0) {
			return configuredDistance;
		}

		return Math.min(configuredDistance, cap);
	}

	/** Most recent uncapped simulation distance observed from the client options. */
	public int lastConfiguredDistance() {
		return lastConfiguredDistance;
	}

	public int capChunks() {
		return capChunks;
	}

	public FrameStats stats() {
		return tickStats;
	}

	public int tightenCount() {
		return tightenCount;
	}

	public int relaxCount() {
		return relaxCount;
	}

	public void reset() {
		capChunks = -1;
		lastConfiguredDistance = -1;
		overloadSinceMs = 0L;
		calmSinceMs = 0L;
		lastStepMs = 0L;
		tickTimeline.reset();
		tickStats = FrameStats.EMPTY;
	}

	private static double clamp(double v, double lo, double hi) {
		return v < lo ? lo : Math.min(v, hi);
	}
}
