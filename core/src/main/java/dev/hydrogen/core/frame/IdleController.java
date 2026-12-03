package dev.hydrogen.core.frame;

import dev.hydrogen.core.config.HConfig;

/**
 * Throttles framerate and background chunk meshing when the game window is
 * minimized, unfocused, or sitting on a static pause screen.
 *
 * Critically, it exposes {@link #shouldSuppressMetrics(long)} so artificially
 * slowed idle frames (e.g. 66 ms at 15 FPS) and the brief wake-up transition
 * never poison frame statistics, trigger DRS downshifts, or wake the CPU
 * frequency governor.
 */
public final class IdleController {
	public enum Mode {
		ACTIVE,
		PAUSED,
		UNFOCUSED,
		MINIMIZED
	}

	private static final long WAKE_GRACE_MS = 350L;
	private static final long UNFOCUSED_MESH_PAUSE_DELAY_MS = 2_500L;

	private final HConfig config;

	private volatile Mode mode = Mode.ACTIVE;
	private volatile int effectiveFpsLimit = -1;
	private volatile boolean pauseMeshing;
	private volatile boolean onBattery;
	private volatile boolean guardDisabled;
	private long unfocusedSinceMs;
	private long wakeGraceUntilMs;
	private long throttledFrames;

	public IdleController(HConfig config) {
		this.config = config;
	}

	/**
	 * Updates idle state once per frame or tick (desktop/AC default).
	 *
	 * @return true if background chunk meshing just resumed from a paused state
	 */
	public boolean update(boolean focused, boolean minimized, boolean paused, boolean inWorld, long nowMs) {
		return update(focused, minimized, paused, inWorld, false, true, nowMs);
	}

	/**
	 * Updates idle power saver state with optional battery power awareness and
	 * Mod-Conflict Auto-Guard gating.
	 *
	 * When {@code idle.enabled=false} or {@code guardAllowed=false}, this controller
	 * never throttles FPS and never interferes with chunk loading/meshing.
	 *
	 * @return true if background chunk meshing just resumed from a paused state
	 */
	public boolean update(boolean focused, boolean minimized, boolean paused, boolean inWorld,
			boolean batteryPower, boolean guardAllowed, long nowMs) {
		boolean prevPauseMesh = pauseMeshing;
		this.onBattery = batteryPower;
		this.guardDisabled = !guardAllowed;

		if (!guardAllowed || !config.bool("idle.enabled")) {
			clearToActive(nowMs);
			return prevPauseMesh && !pauseMeshing;
		}

		Mode next;

		if (minimized) {
			next = Mode.MINIMIZED;
		} else if (!focused) {
			next = Mode.UNFOCUSED;
		} else if (paused && inWorld && config.bool("idle.throttleOnPause")) {
			next = Mode.PAUSED;
		} else {
			next = Mode.ACTIVE;
		}

		if (next == Mode.UNFOCUSED || next == Mode.MINIMIZED) {
			if (unfocusedSinceMs == 0L) {
				unfocusedSinceMs = nowMs;
			}
		} else {
			unfocusedSinceMs = 0L;
		}

		if (mode != Mode.ACTIVE && next == Mode.ACTIVE) {
			wakeGraceUntilMs = nowMs + WAKE_GRACE_MS;
		}

		mode = next;
		boolean batterySaver = batteryPower && config.bool("idle.batterySaver");
		int batteryActiveCap = (int) config.fixed("idle.batteryActiveFps");

		effectiveFpsLimit = switch (next) {
			case ACTIVE -> (batterySaver && batteryActiveCap > 0) ? clampFps(batteryActiveCap, 15, 240) : -1;
			case PAUSED -> {
				int cap = clampFps((int) config.fixed("idle.pausedFps"), 10, 120);
				yield batterySaver ? Math.min(cap, clampFps((int) config.fixed("idle.batteryUnfocusedFps"), 5, 60)) : cap;
			}
			case UNFOCUSED -> {
				int cap = clampFps((int) config.fixed("idle.unfocusedFps"), 5, 60);
				yield batterySaver ? Math.min(cap, clampFps((int) config.fixed("idle.batteryUnfocusedFps"), 5, 60)) : cap;
			}
			case MINIMIZED -> clampFps((int) config.fixed("idle.minimizedFps"), 1, 30);
		};

		boolean pauseCfg = config.bool("idle.pauseMeshing");
		pauseMeshing = pauseCfg && (next == Mode.MINIMIZED
				|| (next == Mode.UNFOCUSED && unfocusedSinceMs > 0L
						&& nowMs - unfocusedSinceMs >= UNFOCUSED_MESH_PAUSE_DELAY_MS));

		if (next != Mode.ACTIVE) {
			throttledFrames++;
		}

		return prevPauseMesh && !pauseMeshing;
	}

	private void clearToActive(long nowMs) {
		if (mode != Mode.ACTIVE) {
			wakeGraceUntilMs = nowMs + WAKE_GRACE_MS;
		}

		mode = Mode.ACTIVE;
		effectiveFpsLimit = -1;
		pauseMeshing = false;
		unfocusedSinceMs = 0L;
	}

	/**
	 * Applies the idle FPS ceiling on top of Minecraft's own limit. Never raises
	 * a lower limit the user or vanilla already chose.
	 */
	public int clampLimit(int vanillaLimit) {
		int cap = effectiveFpsLimit;

		if (cap <= 0) {
			return vanillaLimit;
		}

		return vanillaLimit <= 0 ? cap : Math.min(vanillaLimit, cap);
	}

	public Mode mode() {
		return mode;
	}

	public boolean throttled() {
		return mode != Mode.ACTIVE;
	}

	public boolean pauseMeshing() {
		return pauseMeshing;
	}

	public int activeCap() {
		return effectiveFpsLimit;
	}

	public boolean onBattery() {
		return onBattery;
	}

	public boolean guardDisabled() {
		return guardDisabled;
	}

	/** True when non-essential background sweeps and calibration should pause. */
	public boolean shouldPauseBackgroundWork() {
		return mode == Mode.UNFOCUSED || mode == Mode.MINIMIZED;
	}

	public boolean shouldSuppressMetrics(long nowMs) {
		return mode != Mode.ACTIVE || nowMs < wakeGraceUntilMs;
	}

	public long throttledFrames() {
		return throttledFrames;
	}

	private static int clampFps(int fps, int lo, int hi) {
		return fps < lo ? lo : Math.min(fps, hi);
	}
}
