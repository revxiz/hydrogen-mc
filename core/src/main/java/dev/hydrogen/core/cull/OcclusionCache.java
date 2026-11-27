package dev.hydrogen.core.cull;

/**
 * Zero-allocation 3D Amanatides-Woo DDA voxel occlusion tester with a small
 * primitive open-addressed result cache.
 *
 * Tests whether an axis-aligned box is strictly hidden behind solid full-cube
 * blocks from the camera. Every visibility test is conservative: the center is
 * checked first and, if blocked, up to four bounding corners are checked as
 * well. An object is only culled when every tested point is strictly occluded,
 * so peeking around walls never pops entities or chests late.
 */
public final class OcclusionCache {
	@FunctionalInterface
	public interface OpaqueVoxel {
		boolean isOpaque(int blockX, int blockY, int blockZ);
	}

	private static final int TABLE_SIZE = 2048;
	private static final int TABLE_MASK = TABLE_SIZE - 1;
	private static final int MAX_STEPS = 96;
	private static final int CACHE_TTL_TICKS = 3;

	private static final byte STATE_VISIBLE = 1;
	private static final byte STATE_OCCLUDED = 2;

	private final long[] keys = new long[TABLE_SIZE];
	private final byte[] values = new byte[TABLE_SIZE];
	private final int[] stamps = new int[TABLE_SIZE];

	// Separate table for point/particle block-cell queries so particles never
	// evict entity/block-entity box results.
	private final long[] pointKeys = new long[TABLE_SIZE];
	private final byte[] pointValues = new byte[TABLE_SIZE];
	private final int[] pointStamps = new int[TABLE_SIZE];

	private int generation = 1;
	private double lastCamX = Double.NaN;
	private double lastCamY = Double.NaN;
	private double lastCamZ = Double.NaN;
	private int lastTick = Integer.MIN_VALUE;
	private volatile boolean cameraInSolid;

	private long tested;
	private long culled;
	private long cacheHits;

	/** Invalidates cached results when the camera moves significantly or time advances. */
	public void updateCamera(double camX, double camY, double camZ, int tick) {
		updateCamera(camX, camY, camZ, tick, false);
	}

	/** Invalidates cached results and stores whether the camera cell itself is opaque. */
	public void updateCamera(double camX, double camY, double camZ, int tick, boolean camInsideSolid) {
		this.cameraInSolid = camInsideSolid;
		double dx = camX - lastCamX;
		double dy = camY - lastCamY;
		double dz = camZ - lastCamZ;

		if (Double.isNaN(lastCamX) || dx * dx + dy * dy + dz * dz >= 0.16D || tick - lastTick >= CACHE_TTL_TICKS) {
			lastCamX = camX;
			lastCamY = camY;
			lastCamZ = camZ;
			lastTick = tick;
			generation++;

			if (generation == Integer.MAX_VALUE) {
				clear();
			}
		}
	}

	public boolean cameraInSolid() {
		return cameraInSolid;
	}

	public void clear() {
		java.util.Arrays.fill(stamps, 0);
		java.util.Arrays.fill(pointStamps, 0);
		generation = 1;
		lastCamX = Double.NaN;
		cameraInSolid = false;
	}

	/**
	 * Block-cell cached point occlusion check for high-volume particle streams.
	 * Particles sharing the same voxel share one cached DDA raycast.
	 */
	public boolean isPointOccludedCached(long blockKey,
			double camX, double camY, double camZ,
			double px, double py, double pz,
			OpaqueVoxel world) {
		int slot = mix(blockKey) & TABLE_MASK;

		if (pointStamps[slot] == generation && pointKeys[slot] == blockKey) {
			cacheHits++;
			return pointValues[slot] == STATE_OCCLUDED;
		}

		boolean occluded = rayOccluded(camX, camY, camZ, px, py, pz, world);
		pointKeys[slot] = blockKey;
		pointValues[slot] = occluded ? STATE_OCCLUDED : STATE_VISIBLE;
		pointStamps[slot] = generation;
		return occluded;
	}

	/**
	 * Cached conservative AABB occlusion check.
	 *
	 * @param cacheKey packed target block coordinates or entity id
	 * @return true only when every tested point of the AABB is strictly hidden behind solid blocks
	 */
	public boolean isBoxOccludedCached(long cacheKey,
			double camX, double camY, double camZ,
			double minX, double minY, double minZ,
			double maxX, double maxY, double maxZ,
			OpaqueVoxel world) {
		tested++;

		int slot = mix(cacheKey) & TABLE_MASK;

		if (stamps[slot] == generation && keys[slot] == cacheKey) {
			cacheHits++;
			boolean occ = values[slot] == STATE_OCCLUDED;

			if (occ) {
				culled++;
			}

			return occ;
		}

		boolean occluded = isBoxOccluded(camX, camY, camZ, minX, minY, minZ, maxX, maxY, maxZ, world);
		keys[slot] = cacheKey;
		values[slot] = occluded ? STATE_OCCLUDED : STATE_VISIBLE;
		stamps[slot] = generation;

		if (occluded) {
			culled++;
		}

		return occluded;
	}

	/**
	 * Uncached conservative visibility test for an axis-aligned box: checks center,
	 * then 4 opposite corners of the box. Returns true only if every single ray
	 * strikes an opaque voxel before reaching the box.
	 */
	public static boolean isBoxOccluded(
			double camX, double camY, double camZ,
			double minX, double minY, double minZ,
			double maxX, double maxY, double maxZ,
			OpaqueVoxel world) {
		double cx = (minX + maxX) * 0.5D;
		double cy = (minY + maxY) * 0.5D;
		double cz = (minZ + maxZ) * 0.5D;

		if (!rayOccluded(camX, camY, camZ, cx, cy, cz, world)) {
			return false;
		}

		// Slight outward margin (0.05) ensures peeking around corners shows entities early.
		double x0 = minX - 0.05D;
		double x1 = maxX + 0.05D;
		double y0 = minY - 0.05D;
		double y1 = maxY + 0.05D;
		double z0 = minZ - 0.05D;
		double z1 = maxZ + 0.05D;

		if (!rayOccluded(camX, camY, camZ, x0, y1, z0, world)) {
			return false;
		}

		if (!rayOccluded(camX, camY, camZ, x1, y1, z1, world)) {
			return false;
		}

		if (!rayOccluded(camX, camY, camZ, x0, y0, z1, world)) {
			return false;
		}

		return rayOccluded(camX, camY, camZ, x1, y0, z0, world);
	}

	/**
	 * Exact 3D DDA voxel traversal from camera to target point.
	 * The starting voxel (camera) and ending voxel (target) are never treated as
	 * occluders, so an object sitting inside or flush against a block is never
	 * falsely hidden by its own cell.
	 */
	public static boolean rayOccluded(
			double sx, double sy, double sz,
			double ex, double ey, double ez,
			OpaqueVoxel world) {
		int x = floor(sx);
		int y = floor(sy);
		int z = floor(sz);

		int endX = floor(ex);
		int endY = floor(ey);
		int endZ = floor(ez);

		if (x == endX && y == endY && z == endZ) {
			return false;
		}

		double dx = ex - sx;
		double dy = ey - sy;
		double dz = ez - sz;

		int stepX = dx > 0.0D ? 1 : dx < 0.0D ? -1 : 0;
		int stepY = dy > 0.0D ? 1 : dy < 0.0D ? -1 : 0;
		int stepZ = dz > 0.0D ? 1 : dz < 0.0D ? -1 : 0;

		double tDeltaX = stepX != 0 ? Math.abs(1.0D / dx) : Double.POSITIVE_INFINITY;
		double tDeltaY = stepY != 0 ? Math.abs(1.0D / dy) : Double.POSITIVE_INFINITY;
		double tDeltaZ = stepZ != 0 ? Math.abs(1.0D / dz) : Double.POSITIVE_INFINITY;

		double tMaxX = stepX > 0 ? (x + 1.0D - sx) * tDeltaX : stepX < 0 ? (sx - x) * tDeltaX : Double.POSITIVE_INFINITY;
		double tMaxY = stepY > 0 ? (y + 1.0D - sy) * tDeltaY : stepY < 0 ? (sy - y) * tDeltaY : Double.POSITIVE_INFINITY;
		double tMaxZ = stepZ > 0 ? (z + 1.0D - sz) * tDeltaZ : stepZ < 0 ? (sz - z) * tDeltaZ : Double.POSITIVE_INFINITY;

		for (int i = 0; i < MAX_STEPS; i++) {
			if (tMaxX < tMaxY) {
				if (tMaxX < tMaxZ) {
					if (tMaxX >= 1.0D) {
						return false;
					}

					x += stepX;
					tMaxX += tDeltaX;
				} else {
					if (tMaxZ >= 1.0D) {
						return false;
					}

					z += stepZ;
					tMaxZ += tDeltaZ;
				}
			} else if (tMaxY < tMaxZ) {
				if (tMaxY >= 1.0D) {
					return false;
				}

				y += stepY;
				tMaxY += tDeltaY;
			} else {
				if (tMaxZ >= 1.0D) {
					return false;
				}

				z += stepZ;
				tMaxZ += tDeltaZ;
			}

			if (x == endX && y == endY && z == endZ) {
				return false;
			}

			if (world.isOpaque(x, y, z)) {
				return true;
			}
		}

		// Exceeded ray budget -> conservative fallback (visible).
		return false;
	}

	public static long packBlock(int x, int y, int z) {
		return ((long) x & 0x3FFFFFFL) << 38 | ((long) y & 0xFFFL) << 26 | ((long) z & 0x3FFFFFFL);
	}

	private static int mix(long z) {
		z ^= (z >>> 33);
		z *= 0xff51afd7ed558ccdL;
		z ^= (z >>> 33);
		return (int) z;
	}

	private static int floor(double v) {
		int i = (int) v;
		return v < i ? i - 1 : i;
	}

	public long tested() {
		return tested;
	}

	public long culled() {
		return culled;
	}

	public long cacheHits() {
		return cacheHits;
	}

	public void resetCounters() {
		tested = 0L;
		culled = 0L;
		cacheHits = 0L;
	}
}
