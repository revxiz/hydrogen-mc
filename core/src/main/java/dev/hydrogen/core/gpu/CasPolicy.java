package dev.hydrogen.core.gpu;

import dev.hydrogen.core.config.HConfig;

/**
 * Policy for single-pass AMD FidelityFX Contrast-Adaptive Sharpening (CAS)
 * applied during dynamic resolution upscaling.
 *
 * At native resolution (scale >= 0.999) CAS is bypassed completely. When the 3D
 * world renders below native, sharpness ramps gently with the downscale ratio so
 * light scaling (e.g. 92%) does not over-sharpen while deeper scaling (70%)
 * restores crisp block edges without halo artifacts.
 */
public final class CasPolicy {
	private final HConfig config;

	public CasPolicy(HConfig config) {
		this.config = config;
	}

	public boolean enabled() {
		return config.bool("drs.cas.enabled");
	}

	/**
	 * Effective CAS sharpness in [0.0, 1.0] for the given active DRS scale.
	 * Returns 0.0 when CAS is disabled or when no upscaling is active.
	 */
	public float sharpnessFor(double scale) {
		if (!enabled() || scale >= 0.999D) {
			return 0.0F;
		}

		// Scale 0.95 -> ~0.25, scale 0.85 -> ~0.48, scale 0.70 -> ~0.82.
		double down = Math.max(0.0D, 1.0D - scale);
		double derived = clamp(0.15D + down * 2.25D, 0.20D, 0.85D);
		return (float) clamp(config.number("drs.cas.sharpness", derived), 0.0D, 1.0D);
	}

	/**
	 * Maps sharpness in [0, 1] to the negative CAS peak lobe weight used in the
	 * 5-tap cross filter: -1 / mix(8.0, 5.0, sharpness).
	 */
	public static float peakWeight(float sharpness) {
		float s = Math.max(0.0F, Math.min(1.0F, sharpness));
		return -1.0F / (8.0F - 3.0F * s);
	}

	private static double clamp(double v, double lo, double hi) {
		return v < lo ? lo : Math.min(v, hi);
	}
}
