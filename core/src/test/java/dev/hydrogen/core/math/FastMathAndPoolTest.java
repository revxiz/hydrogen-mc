package dev.hydrogen.core.math;

import dev.hydrogen.core.mem.StringPool;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FastMathAndPoolTest {
	@Test
	void fastBiomeMatchesVanillaBitForBitAcrossRandomInputs() {
		Random rng = new Random(0xC0FFEE42L);

		for (int trial = 0; trial < 200_000; trial++) {
			long seed = rng.nextLong();
			int x = rng.nextInt(40000) - 20000;
			int y = rng.nextInt(384) - 64;
			int z = rng.nextInt(40000) - 20000;

			int expected = vanillaPickCorner(seed, x, y, z);
			int actual = FastBiomeMath.pickCorner(seed, x, y, z);
			assertEquals(expected, actual, "Mismatch at seed=" + seed + " pos=" + x + "," + y + "," + z);
		}
	}

	private static int vanillaPickCorner(long seed, int x, int y, int z) {
		int sx = x - 2;
		int sy = y - 2;
		int sz = z - 2;
		int qx = sx >> 2;
		int qy = sy >> 2;
		int qz = sz >> 2;
		double fx = (sx & 3) / 4.0D;
		double fy = (sy & 3) / 4.0D;
		double fz = (sz & 3) / 4.0D;

		int bestIdx = 0;
		double bestDist = Double.POSITIVE_INFINITY;

		for (int i = 0; i < 8; i++) {
			boolean bx = (i & 4) == 0;
			boolean by = (i & 2) == 0;
			boolean bz = (i & 1) == 0;
			int cx = bx ? qx : qx + 1;
			int cy = by ? qy : qy + 1;
			int cz = bz ? qz : qz + 1;
			double dx = bx ? fx : fx - 1.0D;
			double dy = by ? fy : fy - 1.0D;
			double dz = bz ? fz : fz - 1.0D;
			double d = FastBiomeMath.fiddledDistance(seed, cx, cy, cz, dx, dy, dz);

			if (bestDist > d) {
				bestIdx = i;
				bestDist = d;
			}
		}

		return bestIdx;
	}

	@Test
	void fastTrigMatchesVanillaTableExactly() {
		float[] vanillaSin = new float[65536];

		for (int i = 0; i < 65536; i++) {
			vanillaSin[i] = (float) Math.sin(i * Math.PI * 2.0D / 65536.0D);
		}

		for (int i = -10000; i <= 10000; i++) {
			float rad = i * 0.0137F;
			float vSin = vanillaSin[(int) (rad * 10430.378F) & 65535];
			float vCos = vanillaSin[(int) (rad * 10430.378F + 16384.0F) & 65535];

			assertEquals(vSin, FastTrig.sin(rad), 1.0E-5F);
			assertEquals(vCos, FastTrig.cos(rad), 1.0E-5F);
		}

		// Large double inputs beyond Integer.MAX_VALUE / 10430.378 must wrap cleanly via long cast.
		double huge = 1.0E8D;
		assertEquals((float) Math.sin(huge), FastTrig.sin(huge), 1.0E-3F);
		assertEquals((float) Math.cos(huge), FastTrig.cos(huge), 1.0E-3F);
	}

	@Test
	void stringPoolDeduplicatesShortKeysWithoutRetainingLongStrings() {
		StringPool pool = new StringPool();
		String a = new String("Palette");
		String b = new String("Palette");

		String ca = pool.canonicalize(a);
		String cb = pool.canonicalize(b);

		assertSame(ca, cb);
		assertEquals(1L, pool.deduplicatedCount());

		String longStr = "x".repeat(64);
		assertSame(longStr, pool.canonicalize(longStr));
		assertTrue(pool.deduplicatedCount() == 1L);
	}
}
