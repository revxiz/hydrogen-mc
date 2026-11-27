package dev.hydrogen.mc;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Visual-preserving depth-2 interior leaf culling.
 *
 * A leaf face is culled only when BOTH the adjacent block ({@code neighborPos})
 * AND the next block past it ({@code neighborPos + face}) are leaves (or solid
 * occluders). That guarantees every exterior canopy surface always renders at
 * least two full overlapping leaf layers so dense trees stay dark and lush with
 * zero hollow sky bleed-through, while eliminating interior faces deep inside
 * dense forest canopies. Zero heap allocation per check.
 */
public final class LeafCullHelper {
	private static final ThreadLocal<BlockPos.MutableBlockPos> SCRATCH =
			ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

	private LeafCullHelper() {
	}

	public static boolean shouldCullLeafFace(BlockGetter level, BlockState state, Direction face, BlockPos neighborPos) {
		if (!(state.getBlock() instanceof LeavesBlock)) {
			return false;
		}

		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return false;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.leafCull() || !h.compat().allowed(Feature.LEAF_CULL)) {
			return false;
		}

		BlockState adj1 = level.getBlockState(neighborPos);

		if (!matchesLeaf(state, adj1, t.leafSameTypeOnly())) {
			return false;
		}

		BlockPos.MutableBlockPos pos2 = SCRATCH.get().setWithOffset(neighborPos, face);
		BlockState adj2 = level.getBlockState(pos2);
		return matchesLeaf(state, adj2, t.leafSameTypeOnly()) || adj2.canOcclude();
	}

	private static boolean matchesLeaf(BlockState self, BlockState other, boolean sameTypeOnly) {
		return sameTypeOnly
				? other.getBlock() == self.getBlock()
				: other.getBlock() instanceof LeavesBlock;
	}
}
