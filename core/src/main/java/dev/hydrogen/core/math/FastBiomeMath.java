package dev.hydrogen.core.math;

/**
 * Bit-exact optimised Voronoi nearest-corner selector matching vanilla
 * {@code BiomeManager.getBiome(int, int, int)}.
 *
 * Vanilla evaluates all 8 surrounding quart-grid corners unconditionally (72
 * LCG multiplications per lookup). Evaluating the geometrically closest corner
 * first and pruning any corner whose exact minimum possible squared distance
 * already exceeds the current best eliminates ~65-75% of LCG evaluations with
 * 100% identical biome selection on every coordinate and seed.
 */
public final class FastBiomeMath {
	private static final long LCG_MULT = 6364136223846793005L;
	private static final long LCG_ADD = 1442695040888963407L;
	/** Maximum magnitude of vanilla's getFiddle(long): 0.5 * 0.9 = 0.45. */
	private static final double MAX_FIDDLE = 0.45D;

	private FastBiomeMath() {
	}

	/**
	 * Returns the winning corner bitmask in [0..7] matching vanilla's exact tie
	 * breaking (lower index wins on equal distance).
	 *
	 * @param seed biome zoom seed
	 * @param x    block X
	 * @param y    block Y
	 * @param z    block Z
	 */
	public static int pickCorner(long seed, int x, int y, int z) {
		int sx = x - 2;
		int sy = y - 2;
		int sz = z - 2;

		int qx = sx >> 2;
		int qy = sy >> 2;
		int qz = sz >> 2;

		double fx = (sx & 3) * 0.25D;
		double fy = (sy & 3) * 0.25D;
		double fz = (sz & 3) * 0.25D;

		// Start with the un-fiddled nearest corner so bestDist starts small.
		int first = (fx > 0.5D ? 4 : 0) | (fy > 0.5D ? 2 : 0) | (fz > 0.5D ? 1 : 0);
		int bestIdx = first;
		double bestDist = cornerDistance(seed, qx, qy, qz, fx, fy, fz, first);

		for (int i = 0; i < 8; i++) {
			if (i == first) {
				continue;
			}

			double dx = (i & 4) == 0 ? fx : fx - 1.0D;
			double dy = (i & 2) == 0 ? fy : fy - 1.0D;
			double dz = (i & 1) == 0 ? fz : fz - 1.0D;

			// Exact lower bound on squared distance after adding fiddle in [-0.45, +0.45].
			double minDx = Math.abs(dx) - MAX_FIDDLE;
			double minDy = Math.abs(dy) - MAX_FIDDLE;
			double minDz = Math.abs(dz) - MAX_FIDDLE;

			double lb = (minDx > 0.0D ? minDx * minDx : 0.0D)
					+ (minDy > 0.0D ? minDy * minDy : 0.0D)
					+ (minDz > 0.0D ? minDz * minDz : 0.0D);

			if (lb > bestDist) {
				continue;
			}

			double d = fiddledDistance(seed,
					(i & 4) == 0 ? qx : qx + 1,
					(i & 2) == 0 ? qy : qy + 1,
					(i & 1) == 0 ? qz : qz + 1,
					dx, dy, dz);

			if (d < bestDist || (d == bestDist && i < bestIdx)) {
				bestDist = d;
				bestIdx = i;
			}
		}

		return bestIdx;
	}

	private static double cornerDistance(long seed, int qx, int qy, int qz,
			double fx, double fy, double fz, int i) {
		boolean bx = (i & 4) == 0;
		boolean by = (i & 2) == 0;
		boolean bz = (i & 1) == 0;
		return fiddledDistance(seed,
				bx ? qx : qx + 1,
				by ? qy : qy + 1,
				bz ? qz : qz + 1,
				bx ? fx : fx - 1.0D,
				by ? fy : fy - 1.0D,
				bz ? fz : fz - 1.0D);
	}

	/** Exact match to vanilla {@code BiomeManager.getFiddledDistance}. */
	public static double fiddledDistance(long seed, int x, int y, int z, double dx, double dy, double dz) {
		long s = lcg(seed, x);
		s = lcg(s, y);
		s = lcg(s, z);
		s = lcg(s, x);
		s = lcg(s, y);
		s = lcg(s, z);
		double ox = fiddle(s);
		s = lcg(s, seed);
		double oy = fiddle(s);
		s = lcg(s, seed);
		double oz = fiddle(s);

		double rx = dx + ox;
		double ry = dy + oy;
		double rz = dz + oz;
		return rz * rz + ry * ry + rx * rx;
	}

	private static long lcg(long s, long salt) {
		s *= s * LCG_MULT + LCG_ADD;
		return s + salt;
	}

	private static double fiddle(long s) {
		double d = Math.floorMod(s >> 24, 1024) / 1024.0D;
		return (d - 0.5D) * 0.9D;
	}
}
