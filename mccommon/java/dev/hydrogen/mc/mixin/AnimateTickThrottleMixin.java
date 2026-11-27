package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Thins off-screen ambient block {@code animateTick} work (1,334 random block
 * lookups per client tick in vanilla!) when frames are tight or the window is
 * idle/unfocused. Nearby blocks within the inner 16-block ring are untouched
 * during active play.
 */
@Mixin(ClientLevel.class)
public abstract class AnimateTickThrottleMixin {
	@Unique
	private int hydrogen$sampleCounter;

	@Inject(
			method = "doAnimateTick(IIIILnet/minecraft/util/RandomSource;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/BlockPos$MutableBlockPos;)V",
			at = @At("HEAD"),
			cancellable = true)
	private void hydrogen$throttleAmbientTicks(int x, int y, int z, int radius, RandomSource random,
			Block marker, BlockPos.MutableBlockPos cursor, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.animateTickThrottle()) {
			return;
		}

		// When idle/minimized, skip ambient particle generation completely.
		if (h.idle().throttled()) {
			h.recordAnimateTickSkip();
			ci.cancel();
			return;
		}

		// Outer ring (radius 32): skip 75% of samples while frames exceed target.
		if (radius > 16 && h.lastFrameMs() > t.targetFrameMs()) {
			if ((++hydrogen$sampleCounter & 3) != 0) {
				h.recordAnimateTickSkip();
				ci.cancel();
			}
		}
	}
}
