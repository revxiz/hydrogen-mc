package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.math.FastTrig;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Cache-friendly 64 KB quadrant-folded sine/cosine lookup table for 1.21.11
 * through 26.x (replaces vanilla's 256 KB table). Automatically stepped aside
 * when Lithium/Radium is installed.
 */
@Mixin(Mth.class)
public abstract class FastTrigMixin {
	@Inject(method = "sin(D)F", at = @At("HEAD"), cancellable = true)
	private static void hydrogen$sin(double value, CallbackInfoReturnable<Float> cir) {
		cir.setReturnValue(FastTrig.sin(value));
	}

	@Inject(method = "cos(D)F", at = @At("HEAD"), cancellable = true)
	private static void hydrogen$cos(double value, CallbackInfoReturnable<Float> cir) {
		cir.setReturnValue(FastTrig.cos(value));
	}
}
