package dev.hydrogen.core.cull;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OcclusionCacheTest {
	@Test
	void openSpaceIsVisible() {
		OcclusionCache.OpaqueVoxel empty = (x, y, z) -> false;
		assertFalse(OcclusionCache.isBoxOccluded(0.5, 64.5, 0.5, 10.0, 64.0, 0.0, 11.0, 65.0, 1.0, empty));
	}

	@Test
	void solidWallBetweenCameraAndTargetOccludes() {
		OcclusionCache.OpaqueVoxel wallAtX5 = (x, y, z) -> x == 5;
		assertTrue(OcclusionCache.isBoxOccluded(0.5, 64.5, 0.5, 10.0, 64.0, 0.0, 11.0, 65.0, 1.0, wallAtX5));
	}

	@Test
	void peekingAroundWallCornerRemainsVisible() {
		// Wall covers z <= 0 at x = 5; target box protrudes clearly past z = 0 so corner ray clears it.
		OcclusionCache.OpaqueVoxel halfWall = (x, y, z) -> x == 5 && z <= 0;
		assertFalse(OcclusionCache.isBoxOccluded(0.5, 64.5, 0.5, 10.0, 64.0, -0.5, 11.0, 65.0, 2.2, halfWall));
	}

	@Test
	void targetInsideOwnSolidCellIsNotSelfOccluded() {
		OcclusionCache.OpaqueVoxel onlyTarget = (x, y, z) -> x == 10 && y == 64 && z == 0;
		assertFalse(OcclusionCache.rayOccluded(0.5, 64.5, 0.5, 10.5, 64.5, 0.5, onlyTarget));
	}

	@Test
	void cacheReusesResultUntilCameraMoves() {
		OcclusionCache cache = new OcclusionCache();
		cache.updateCamera(0.5, 64.5, 0.5, 1, false);
		int[] lookups = {0};
		OcclusionCache.OpaqueVoxel wall = (x, y, z) -> {
			lookups[0]++;
			return x == 5;
		};

		long key = OcclusionCache.packBlock(10, 64, 0);
		assertTrue(cache.isBoxOccludedCached(key, 0.5, 64.5, 0.5, 10.0, 64.0, 0.0, 11.0, 65.0, 1.0, wall));
		int firstLookups = lookups[0];
		assertTrue(firstLookups > 0);

		assertTrue(cache.isBoxOccludedCached(key, 0.5, 64.5, 0.5, 10.0, 64.0, 0.0, 11.0, 65.0, 1.0, wall));
		assertEquals(firstLookups, lookups[0]);
		assertEquals(1L, cache.cacheHits());

		cache.updateCamera(2.0, 64.5, 0.5, 2, false);
		assertTrue(cache.isBoxOccludedCached(key, 2.0, 64.5, 0.5, 10.0, 64.0, 0.0, 11.0, 65.0, 1.0, wall));
		assertTrue(lookups[0] > firstLookups);
	}

	@Test
	void pointOcclusionUsesSeparateCellCache() {
		OcclusionCache cache = new OcclusionCache();
		cache.updateCamera(0.5, 64.5, 0.5, 1, false);
		int[] lookups = {0};
		OcclusionCache.OpaqueVoxel wall = (x, y, z) -> {
			lookups[0]++;
			return x == 5;
		};

		long cell = OcclusionCache.packBlock(10, 64, 0);
		assertTrue(cache.isPointOccludedCached(cell, 0.5, 64.5, 0.5, 10.5, 64.5, 0.5, wall));
		int afterFirst = lookups[0];
		assertTrue(afterFirst > 0);
		assertTrue(cache.isPointOccludedCached(cell, 0.5, 64.5, 0.5, 10.5, 64.5, 0.5, wall));
		assertEquals(afterFirst, lookups[0]);
		assertEquals(1L, cache.cacheHits());
	}
}
