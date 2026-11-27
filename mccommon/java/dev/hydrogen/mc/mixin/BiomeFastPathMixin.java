package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.core.math.FastBiomeMath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Bit-exact early-pruned Voronoi biome lookup.
 *
 * Uses {@code getNoiseBiomeAtQuart(int, int, int)} which is identical across
 * 1.20.1 through 26.3+, avoiding the 26.3 NoiseBiomeSource -> BiomeResolver
 * type rename. Automatically stepped aside when Lithium/Radium is installed.
 */
@Mixin(BiomeManager.class)
public abstract class BiomeFastPathMixin {
	@Shadow
	@Final
	private long biomeZoomSeed;

	@Shadow
	public abstract Holder<Biome> getNoiseBiomeAtQuart(int x, int y, int z);

	@Inject(method = "getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;",
			at = @At("HEAD"), cancellable = true)
	private void hydrogen$fastBiome(BlockPos pos, CallbackInfoReturnable<Holder<Biome>> cir) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.fastBiome() || !h.compat().allowed(Feature.BIOME_FASTPATH)) {
			return;
		}

		int x = pos.getX();
		int y = pos.getY();
		int z = pos.getZ();
		int sx = x - 2;
		int sy = y - 2;
		int sz = z - 2;
		int qx = sx >> 2;
		int qy = sy >> 2;
		int qz = sz >> 2;
		int winner = FastBiomeMath.pickCorner(biomeZoomSeed, x, y, z);

		cir.setReturnValue(getNoiseBiomeAtQuart(
				(winner & 4) == 0 ? qx : qx + 1,
				(winner & 2) == 0 ? qy : qy + 1,
				(winner & 1) == 0 ? qz : qz + 1));
	}
}
