package dev.hydrogen.core.tune;

/**
 * Result of the calibration pass.
 *
 * @param p50Ms         median frame time at baseline
 * @param p95Ms         95th percentile frame time
 * @param p99Ms         99th percentile frame time
 * @param jitterMs      standard deviation of frame time
 * @param churnMbPerSec heap allocation rate measured over the window
 * @param vramGrowthKb  video memory the scene claimed during the window
 * @param samples       frames collected
 */
public record Baseline(
		double p50Ms,
		double p95Ms,
		double p99Ms,
		double jitterMs,
		double churnMbPerSec,
		long vramGrowthKb,
		int samples) {

	public static final Baseline NONE = new Baseline(0, 0, 0, 0, 0, 0, 0);

	public boolean valid() {
		return samples >= 60 && p50Ms > 0.0D && p95Ms > 0.0D
				&& Double.isFinite(p50Ms) && Double.isFinite(p95Ms);
	}

	/** Relative frametime jitter (stddev / p50). Lower indicates a calmer, more settled capture. */
	public double relativeJitter() {
		return valid() ? jitterMs / Math.max(0.5D, p50Ms) : Double.POSITIVE_INFINITY;
	}

	/**
	 * Returns true when this baseline represents a cleaner / warmer measurement
	 * than {@code other} (lower p95 frametime, or lower p50/jitter on close ties).
	 */
	public boolean isBetterThan(Baseline other) {
		if (!valid()) {
			return false;
		}

		if (other == null || !other.valid()) {
			return true;
		}

		// Clearly faster p95 (warmer JIT / settled chunks).
		if (p95Ms < other.p95Ms * 0.97D) {
			return true;
		}

		if (other.p95Ms < p95Ms * 0.97D) {
			return false;
		}

		// Within 3% on p95: prefer lower median, then lower relative jitter.
		if (p50Ms < other.p50Ms * 0.98D) {
			return true;
		}

		if (other.p50Ms < p50Ms * 0.98D) {
			return false;
		}

		return relativeJitter() < other.relativeJitter();
	}

	/**
	 * How much headroom the machine has against a target frame time.
	 * Above 1.0 means it comfortably beats the target.
	 */
	public double headroom(double targetMs) {
		return valid() && p95Ms > 0.0D ? targetMs / p95Ms : 1.0D;
	}

	public String describe(double targetMs) {
		return String.format(
				"baseline p50 %.2fms p95 %.2fms jitter %.2fms churn %.0fMB/s headroom %.2fx",
				p50Ms, p95Ms, jitterMs, churnMbPerSec, headroom(targetMs));
	}
}
