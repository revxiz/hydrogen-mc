package dev.hydrogen.core.frame;

import dev.hydrogen.core.config.HConfig;

/**
 * Lightweight client gameplay context tracker with hysteresis and cooldowns.
 *
 * Tunes governor responsiveness based on what the player is actually doing:
 * <ul>
 *   <li>{@link Profile#STATIONARY} — locks to crisp native resolution (unless VRAM is critical)
 *       with gentler adjustments while standing still or building indoors.</li>
 *   <li>{@link Profile#EXPLORING} — balanced default walking/exploration behavior.</li>
 *   <li>{@link Profile#COMBAT} — responsive scaling during active combat or dense mob scenes.</li>
 *   <li>{@link Profile#FAST_TRAVEL} — faster DRS downshifts and stricter CPU throttling during
 *       high-speed elytra, boat, or minecart travel.</li>
 *   <li>{@link Profile#CHUNK_BURST} — faster downshifts and chunk deferral during heavy chunk
 *       generation or teleport load bursts.</li>
 * </ul>
 *
 * Hysteresis entry delays and minimum dwell timers prevent brief camera turns
 * or single-step movements from flickering resolution scale.
 */
public final class ActivityProfileTracker {
	public enum Profile {
		STATIONARY("Still", false, 350L, 4, 0.65D, 0.55D),
		EXPLORING("Explore", true, 250L, 3, 1.00D, 1.00D),
		COMBAT("Combat", true, 160L, 2, 1.15D, 1.15D),
		FAST_TRAVEL("Flight", true, 140L, 2, 1.40D, 1.35D),
		CHUNK_BURST("Chunks", true, 140L, 2, 1.35D, 1.40D);

		private final String label;
		private final boolean allowDrsDownshift;
		private final long drsDownshiftCooldownMs;
		private final int drsRequiredPressureTicks;
		private final double drsRecoveryScale;
		private final double cpuThrottleAggressiveness;

		Profile(String label, boolean allowDrsDownshift, long drsDownshiftCooldownMs,
				int drsRequiredPressureTicks, double drsRecoveryScale, double cpuThrottleAggressiveness) {
			this.label = label;
			this.allowDrsDownshift = allowDrsDownshift;
			this.drsDownshiftCooldownMs = drsDownshiftCooldownMs;
			this.drsRequiredPressureTicks = drsRequiredPressureTicks;
			this.drsRecoveryScale = drsRecoveryScale;
			this.cpuThrottleAggressiveness = cpuThrottleAggressiveness;
		}

		public String label() {
			return label;
		}

		/** False for STATIONARY so building/standing still stays razor-sharp native (unless VRAM critical). */
		public boolean allowDrsDownshift() {
			return allowDrsDownshift;
		}

		public long drsDownshiftCooldownMs() {
			return drsDownshiftCooldownMs;
		}

		public int drsRequiredPressureTicks() {
			return drsRequiredPressureTicks;
		}

		public double drsRecoveryScale() {
			return drsRecoveryScale;
		}

		public double cpuThrottleAggressiveness() {
			return cpuThrottleAggressiveness;
		}
	}

	private static final long STATIONARY_ENTER_MS = 2_500L;
	private static final long ACTIVE_ENTER_MS = 350L;
	private static final long STATIONARY_EXIT_MS = 600L;
	private static final long ACTIVE_MIN_DWELL_MS = 1_500L;
	private static final long WORLD_BURST_MS = 4_000L;

	private final HConfig config;

	private volatile Profile current = Profile.EXPLORING;
	private Profile candidate = Profile.EXPLORING;
	private long candidateSinceMs;
	private long enteredCurrentMs;
	private long worldJoinedMs;
	private int transitions;

	// Sliding 1-second chunk dirty counter (zero allocation).
	private long chunkWindowStartMs;
	private int chunkEventsInWindow;
	private volatile int chunkRatePerSec;

	public ActivityProfileTracker(HConfig config) {
		this.config = config;
	}

	public void onWorldJoin(long nowMs) {
		worldJoinedMs = nowMs;
		chunkWindowStartMs = nowMs;
		chunkEventsInWindow = 0;
		chunkRatePerSec = 0;
		current = Profile.EXPLORING;
		candidate = Profile.EXPLORING;
		candidateSinceMs = 0L;
		enteredCurrentMs = nowMs;
	}

	/** Called when a chunk section is marked dirty / scheduled for rebuild. Zero allocation. */
	public void recordChunkRebuild(long nowMs) {
		if (chunkWindowStartMs == 0L) {
			chunkWindowStartMs = nowMs;
		}

		chunkEventsInWindow++;
		long elapsed = nowMs - chunkWindowStartMs;

		if (elapsed >= 1_000L) {
			chunkRatePerSec = (int) Math.round(chunkEventsInWindow * 1_000.0D / elapsed);
			chunkEventsInWindow = 0;
			chunkWindowStartMs = nowMs;
		}
	}

	/**
	 * Updates gameplay context (called once per client tick ~20 Hz). Zero allocation.
	 *
	 * @param horizontalSpeedBpt horizontal player speed in blocks per tick
	 * @param gliding            true when flying with elytra
	 * @param inVehicle          true when riding a boat, minecart, or mount
	 * @param inCombat           true when recently attacking, hurt, or actively fighting
	 * @param nearbyEntities     rendered/loaded client entity count
	 * @param nowMs              current timestamp in milliseconds
	 */
	public Profile update(double horizontalSpeedBpt, boolean gliding, boolean inVehicle,
			boolean inCombat, int nearbyEntities, long nowMs) {
		return update(horizontalSpeedBpt, gliding, inVehicle, inCombat, nearbyEntities, -1, nowMs);
	}

	/** Overload accepting an explicit chunk rebuild rate for deterministic tests. */
	public Profile update(double horizontalSpeedBpt, boolean gliding, boolean inVehicle,
			boolean inCombat, int nearbyEntities, int explicitChunkRatePerSec, long nowMs) {
		if (!config.bool("profile.activity.enabled")) {
			current = Profile.EXPLORING;
			return current;
		}

		int rate = explicitChunkRatePerSec >= 0 ? explicitChunkRatePerSec : currentChunkRate(nowMs);
		Profile raw = classifyRaw(horizontalSpeedBpt, gliding, inVehicle, inCombat, nearbyEntities, rate, nowMs);

		if (raw == current) {
			candidate = current;
			candidateSinceMs = 0L;
			return current;
		}

		if (raw != candidate) {
			candidate = raw;
			candidateSinceMs = nowMs;
			return current;
		}

		long heldFor = nowMs - candidateSinceMs;
		long dwellInCurrent = nowMs - enteredCurrentMs;

		if (raw == Profile.STATIONARY) {
			if (heldFor >= STATIONARY_ENTER_MS && dwellInCurrent >= ACTIVE_MIN_DWELL_MS) {
				switchTo(Profile.STATIONARY, nowMs);
			}

			return current;
		}

		// High-urgency profiles (fast travel, chunk burst, combat) preempt stationary quickly
		// after a brief anti-flicker window, while normal walking needs a slightly longer exit.
		boolean urgent = raw == Profile.FAST_TRAVEL || raw == Profile.CHUNK_BURST || raw == Profile.COMBAT;
		long requiredHold = urgent ? ACTIVE_ENTER_MS
				: (current == Profile.STATIONARY ? STATIONARY_EXIT_MS : ACTIVE_ENTER_MS);
		long requiredDwell = urgent ? 300L : ACTIVE_MIN_DWELL_MS;

		if (heldFor >= requiredHold && dwellInCurrent >= requiredDwell) {
			switchTo(raw, nowMs);
		}

		return current;
	}

	private Profile classifyRaw(double speed, boolean gliding, boolean inVehicle,
			boolean inCombat, int nearbyEntities, int chunkRate, long nowMs) {
		boolean joinBurst = worldJoinedMs > 0L && nowMs - worldJoinedMs <= WORLD_BURST_MS && chunkRate >= 20;

		if (chunkRate >= 45 || joinBurst) {
			return Profile.CHUNK_BURST;
		}

		if (gliding || (inVehicle && speed >= 0.30D) || speed >= 0.48D) {
			return Profile.FAST_TRAVEL;
		}

		if (inCombat || nearbyEntities >= 48) {
			return Profile.COMBAT;
		}

		if (speed <= 0.015D && !gliding && !inVehicle && !inCombat && nearbyEntities < 28 && chunkRate < 8) {
			return Profile.STATIONARY;
		}

		return Profile.EXPLORING;
	}

	private int currentChunkRate(long nowMs) {
		if (chunkWindowStartMs == 0L) {
			return 0;
		}

		long elapsed = nowMs - chunkWindowStartMs;

		if (elapsed >= 1_000L) {
			chunkRatePerSec = (int) Math.round(chunkEventsInWindow * 1_000.0D / elapsed);
			chunkEventsInWindow = 0;
			chunkWindowStartMs = nowMs;
		}

		return Math.max(chunkRatePerSec, chunkEventsInWindow);
	}

	private void switchTo(Profile next, long nowMs) {
		current = next;
		candidate = next;
		candidateSinceMs = 0L;
		enteredCurrentMs = nowMs;
		transitions++;
	}

	public Profile profile() {
		return config.bool("profile.activity.enabled") ? current : Profile.EXPLORING;
	}

	public int chunkRatePerSec() {
		return chunkRatePerSec;
	}

	public int transitions() {
		return transitions;
	}

	public void reset() {
		current = Profile.EXPLORING;
		candidate = Profile.EXPLORING;
		candidateSinceMs = 0L;
		enteredCurrentMs = 0L;
		worldJoinedMs = 0L;
		chunkWindowStartMs = 0L;
		chunkEventsInWindow = 0;
		chunkRatePerSec = 0;
	}
}
