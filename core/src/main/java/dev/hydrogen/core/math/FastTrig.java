package dev.hydrogen.core.math;

/**
 * Quadrant-folded sine/cosine lookup table matching vanilla {@code Mth.sin}
 * precision while occupying 64 KB instead of 256 KB, keeping hot trig lookups
 * resident inside L1/L2 CPU cache during entity animation, particle and camera
 * math.
 */
public final class FastTrig {
	private static final float RAD_TO_INDEX = 10430.378F;
	private static final double RAD_TO_INDEX_D = 65536.0D / (Math.PI * 2.0D);
	private static final float[] QUADRANT = new float[16385];

	static {
		for (int i = 0; i <= 16384; i++) {
			QUADRANT[i] = (float) Math.sin(i * Math.PI * 2.0D / 65536.0D);
		}
	}

	private FastTrig() {
	}

	public static float sin(float radians) {
		return lookup((int) (radians * RAD_TO_INDEX) & 65535);
	}

	public static float cos(float radians) {
		return lookup((int) (radians * RAD_TO_INDEX + 16384.0F) & 65535);
	}

	public static float sin(double radians) {
		return lookup((int) ((long) (radians * RAD_TO_INDEX_D) & 65535L));
	}

	public static float cos(double radians) {
		return lookup((int) ((long) (radians * RAD_TO_INDEX_D + 16384.0D) & 65535L));
	}

	private static float lookup(int idx) {
		int neg = idx >>> 15;
		int q = idx & 32767;
		int folded = q <= 16384 ? q : 32768 - q;
		float v = QUADRANT[folded];
		return neg == 0 ? v : -v;
	}
}
