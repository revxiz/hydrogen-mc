package dev.hydrogen.mc;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.cull.OcclusionCache;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

/**
 * Zero-allocation conservative wall occlusion culling for entities, block
 * entities and particles.
 *
 * Uses a thread-local reusable {@link ChunkCachedVoxel} (zero lambda/object
 * allocations per call, caching the last visited {@link LevelChunk} across
 * consecutive DDA voxel steps) and block-cell caching for particles so
 * thousands of particles in a plume share a handful of cached checks.
 *
 * Automatically stepped aside when EntityCulling is installed.
 */
public final class WorldOcclusion {
	private static final ThreadLocal<ChunkCachedVoxel> LOOKUP =
			ThreadLocal.withInitial(ChunkCachedVoxel::new);

	/** Never wall-cull huge entities (dragons, ghasts, giant displays). */
	private static final double MAX_ENTITY_SIZE = 4.2D;

	private WorldOcclusion() {
	}

	/** Called once per client tick to cache whether the camera sits inside a solid block. */
	public static boolean isCameraInSolid(ClientLevel level, double camX, double camY, double camZ) {
		if (level == null) {
			return false;
		}

		ChunkCachedVoxel lookup = LOOKUP.get();
		lookup.bind(level);
		return lookup.isOpaque((int) Math.floor(camX), (int) Math.floor(camY), (int) Math.floor(camZ));
	}

	public static boolean isEntityOccluded(Entity entity, AABB box, double camX, double camY, double camZ) {
		Hydrogen h = Hydrogen.get();

		if (h == null || box == null || !h.compat().allowed(Feature.OCCLUSION_CULL)) {
			return false;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.occlusionCull() || h.occlusion().cameraInSolid()) {
			return false;
		}

		if (entity instanceof Player || entity instanceof EnderDragon || entity instanceof WitherBoss
				|| entity.isCurrentlyGlowing() || entity.isVehicle() || entity.isPassenger()) {
			return false;
		}

		double sx = box.maxX - box.minX;
		double sy = box.maxY - box.minY;
		double sz = box.maxZ - box.minZ;

		if (sx > MAX_ENTITY_SIZE || sy > MAX_ENTITY_SIZE || sz > MAX_ENTITY_SIZE || sx <= 0.0D || sy <= 0.0D) {
			return false;
		}

		double cx = (box.minX + box.maxX) * 0.5D;
		double cy = (box.minY + box.maxY) * 0.5D;
		double cz = (box.minZ + box.maxZ) * 0.5D;
		double dx = cx - camX;
		double dy = cy - camY;
		double dz = cz - camZ;
		double distSq = dx * dx + dy * dy + dz * dz;

		if (distSq < t.occlusionMinDistanceSq() || distSq > 16384.0D) {
			return false;
		}

		return testBox(h, OcclusionCache.packBlock((int) Math.floor(cx), (int) Math.floor(cy), (int) Math.floor(cz)),
				camX, camY, camZ, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
	}

	public static boolean isBlockEntityOccluded(BlockPos pos, double camX, double camY, double camZ) {
		Hydrogen h = Hydrogen.get();

		if (h == null || pos == null || !h.compat().allowed(Feature.OCCLUSION_CULL)) {
			return false;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.occlusionCull() || !t.blockEntityCull() || h.occlusion().cameraInSolid()) {
			return false;
		}

		double cx = pos.getX() + 0.5D;
		double cy = pos.getY() + 0.5D;
		double cz = pos.getZ() + 0.5D;
		double dx = cx - camX;
		double dy = cy - camY;
		double dz = cz - camZ;
		double distSq = dx * dx + dy * dy + dz * dz;

		if (distSq < t.occlusionMinDistanceSq() || distSq > 16384.0D) {
			return false;
		}

		return testBox(h, OcclusionCache.packBlock(pos.getX(), pos.getY(), pos.getZ()),
				camX, camY, camZ,
				pos.getX(), pos.getY(), pos.getZ(),
				pos.getX() + 1.0D, pos.getY() + 1.0D, pos.getZ() + 1.0D);
	}

	public static boolean isPointOccluded(double px, double py, double pz, double camX, double camY, double camZ) {
		Hydrogen h = Hydrogen.get();

		if (h == null || !h.compat().allowed(Feature.OCCLUSION_CULL)) {
			return false;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.occlusionCull() || h.occlusion().cameraInSolid()) {
			return false;
		}

		double dx = px - camX;
		double dy = py - camY;
		double dz = pz - camZ;
		double distSq = dx * dx + dy * dy + dz * dz;

		if (distSq < t.occlusionMinDistanceSq() || distSq > 12000.0D) {
			return false;
		}

		try {
			ClientLevel level = Minecraft.getInstance().level;

			if (level == null) {
				return false;
			}

			int bx = (int) Math.floor(px);
			int by = (int) Math.floor(py);
			int bz = (int) Math.floor(pz);
			long key = OcclusionCache.packBlock(bx, by, bz);

			ChunkCachedVoxel lookup = LOOKUP.get();
			lookup.bind(level);
			return h.occlusion().isPointOccludedCached(key, camX, camY, camZ, bx + 0.5D, by + 0.5D, bz + 0.5D, lookup);
		} catch (Throwable tErr) {
			h.compat().tripBreaker(Feature.OCCLUSION_CULL, "WorldOcclusion.isPointOccluded", tErr);
			return false;
		}
	}

	private static boolean testBox(Hydrogen h, long key,
			double camX, double camY, double camZ,
			double minX, double minY, double minZ,
			double maxX, double maxY, double maxZ) {
		try {
			ClientLevel level = Minecraft.getInstance().level;

			if (level == null) {
				return false;
			}

			ChunkCachedVoxel lookup = LOOKUP.get();
			lookup.bind(level);
			return h.occlusion().isBoxOccludedCached(key, camX, camY, camZ,
					minX, minY, minZ, maxX, maxY, maxZ, lookup);
		} catch (Throwable t) {
			h.compat().tripBreaker(Feature.OCCLUSION_CULL, "WorldOcclusion.testBox", t);
			return false;
		}
	}

	/**
	 * Reusable zero-allocation voxel opacity reader that caches the last
	 * {@link LevelChunk} across consecutive DDA steps so rays crossing a chunk
	 * avoid repeated chunk-map hash lookups.
	 */
	private static final class ChunkCachedVoxel implements OcclusionCache.OpaqueVoxel {
		private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		private ClientLevel level;
		private LevelChunk cachedChunk;
		private int cachedCx = Integer.MIN_VALUE;
		private int cachedCz = Integer.MIN_VALUE;

		void bind(ClientLevel level) {
			if (this.level != level) {
				this.level = level;
				this.cachedChunk = null;
				this.cachedCx = Integer.MIN_VALUE;
				this.cachedCz = Integer.MIN_VALUE;
			}
		}

		@Override
		public boolean isOpaque(int x, int y, int z) {
			ClientLevel lvl = this.level;

			if (lvl == null) {
				return false;
			}

			int cx = x >> 4;
			int cz = z >> 4;
			LevelChunk chunk = this.cachedChunk;

			if (cx != cachedCx || cz != cachedCz || chunk == null) {
				chunk = lvl.getChunkSource().getChunkNow(cx, cz);
				this.cachedChunk = chunk;
				this.cachedCx = cx;
				this.cachedCz = cz;
			}

			if (chunk == null) {
				return false;
			}

			cursor.set(x, y, z);
			BlockState state = chunk.getBlockState(cursor);

			if (state.isAir() || !state.canOcclude()) {
				return false;
			}

			return state.isCollisionShapeFullBlock(lvl, cursor);
		}
	}
}
