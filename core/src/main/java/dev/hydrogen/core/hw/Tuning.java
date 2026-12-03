package dev.hydrogen.core.hw;

import dev.hydrogen.core.hud.MiniHudModel;

/**
 * Every value a per-object hook reads, resolved once.
 *
 * Entity, particle, sound, leaf, shadow and chunk-queue hooks run thousands of
 * times a frame. Reading the config there costs a synchronized Properties lookup
 * and a parse per call, so {@link Budget#refresh()} folds config, hardware and
 * calibration into this record at the control rate (about 20 Hz) and hooks read
 * plain fields.
 */
public record Tuning(
		boolean enabled,
		boolean subPixel,
		double subPixelThreshold,
		double subPixelMinDistance,
		boolean blockEntityCull,
		boolean occlusionCull,
		double occlusionMinDistanceSq,
		boolean leafCull,
		boolean leafSameTypeOnly,
		boolean shadowCull,
		double shadowMaxDistanceSq,
		boolean particleCull,
		boolean particleBehindOnly,
		double particleMinDistanceSq,
		boolean particleRenderCull,
		boolean animateTickThrottle,
		boolean audio,
		int audioPool,
		double audioPressure,
		double audioCullDistanceSq,
		boolean cone,
		double coneCos,
		double conePenalty,
		boolean coneDefer,
		double coneDeferFrameMs,
		boolean fastBiome,
		boolean fastTrig,
		boolean dedupStrings,
		boolean aiThrottle,
		double aiDistance,
		int aiInterval,
		boolean hopperThrottle,
		int hopperInterval,
		boolean f3Overlay,
		boolean f3Detailed,
		boolean miniHud,
		MiniHudModel.Position miniHudPosition,
		String miniHudKeybind,
		double targetFrameMs) {

	/** Everything off. Used before the config has been read. */
	public static final Tuning OFF = new Tuning(
			false,
			false, 1.0D, 16.0D,
			false,
			false, 36.0D,
			false, true,
			false, 1600.0D,
			false, true, 256.0D,
			false,
			false,
			false, 247, 0.75D, 4096.0D,
			false, 0.866D, 1.0D, false, 1000.0D,
			false, false, false,
			false, 48.0D, 4,
			false, 4,
			false,
			false,
			false,
			MiniHudModel.Position.TOP_LEFT,
			"none",
			16.67D);
}
